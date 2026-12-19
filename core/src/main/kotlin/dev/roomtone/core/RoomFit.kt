package dev.roomtone.core

import kotlin.math.abs

enum class Axis { X, Y, Z }

/**
 * One flat surface the headset reports: a label, its centre in the headset's world coordinates (metres),
 * the axis it faces along, and its half-size along each axis (zero along the axis it faces).
 */
data class Plane(val label: String, val centre: Point, val normal: Axis, val halfX: Float, val halfY: Float, val halfZ: Float)

/** A box-shaped room fitted to reported planes, with what was found on its faces. */
data class Fitted(
    val room: Room,
    /** The room's origin corner in world coordinates: add it to a room point to get a world point. */
    val origin: Point,
    /** Areas nothing should cover: windows, doors, openings, and wall hidden behind furniture. */
    val keepClear: List<Patch>,
    /** Planes that were on no face of the box (shelves, alcoves, furniture tops) and were left out. */
    val ignored: Int,
    /**
     * Per wall and for the ceiling: the stretches where the headset actually saw that surface lying on the box.
     * A real room is not a box; where a wall curves away or a soffit hangs below the ceiling there is nothing
     * at the box's face to hang a panel on, and those stretches are missing from this list.
     */
    val support: Map<Face, List<Patch>> = emptyMap(),
)

/**
 * Turns the planes a headset reports into the box-shaped room the acoustics model works on.
 * The box is the main space: its footprint is set by the largest walls, its height by the main ceiling.
 *
 * The floor plane gives the footprint and the highest large ceiling plane gives the height. Curtains and beds
 * become absorbing patches; windows and doors become keep-clear areas. Wall, floor and ceiling materials are
 * assumptions (plaster and wood), because the headset reports shape and label but not material.
 */
object RoomFit {
    /** How far from a face a plane may sit and still be counted as lying on it, metres. */
    private const val NEAR = 0.6f
    /** How far from a face a wall or ceiling plane may sit and still be somewhere a panel on that face would touch, metres. */
    private const val FLUSH = 0.25f
    /** How far past a wall a plane's centre may lie and still be counted as in the room (a bay, an alcove), metres. */
    private const val OUTSIDE = 1.0f

    /**
     * Planes as reported, set at the right height for a head at [headY].
     *
     * The emulator has been seen to report planes two ways: with heights in the same frame as the head, and with
     * heights measured from the head's own level, so that the floor comes out about an eye height below zero.
     * A floor that would put the eyes less than 0.8 m or more than 2.2 m above it is taken to be the second
     * case when adding the head's height back gives a believable eye height; the planes are then raised by it.
     */
    fun level(planes: List<Plane>, headY: Float?): List<Plane> {
        if (headY == null) return planes
        val floor = planes.filter { it.label == "FLOOR" && it.normal == Axis.Y }.maxByOrNull { it.halfX * it.halfZ } ?: return planes
        val eyes = headY - floor.centre.y
        if (eyes in 0.8f..2.2f) return planes
        if (-floor.centre.y !in 0.8f..2.2f) return planes
        return planes.map { it.copy(centre = it.centre.copy(y = it.centre.y + headY)) }
    }

    /**
     * [viewer] is where the wearer stands, in the planes' own coordinates, when that is known. A home is several
     * spaces on one floor plane, under ceilings of different heights; the room that matters is the one they are in.
     * So the floor and the ceiling are the ones over and under them, and "left" and "right" are taken from them.
     *
     * The headset reports shape and label, not material, so [walls] and [ground] are what the user says the walls
     * and floor are made of; the defaults are painted plaster and a wood floor. The ceiling is taken to be plaster.
     */
    fun fit(planes: List<Plane>, viewer: Point? = null, walls: Material = Material.PLASTER, ground: Material = Material.WOOD_FLOOR): Fitted {
        fun over(p: Plane) = viewer != null && kotlin.math.abs(viewer.x - p.centre.x) <= p.halfX && kotlin.math.abs(viewer.z - p.centre.z) <= p.halfZ
        val floors = planes.filter { it.label == "FLOOR" && it.normal == Axis.Y }
        val floor = (floors.filter { over(it) }.ifEmpty { floors }).maxByOrNull { it.halfX * it.halfZ }
            ?: error("no floor plane reported")
        // No ceiling seen: a courtyard, or a hall too tall to scan. The room is taken to be as tall as its walls and
        // open above, where sound leaves and does not return, and nothing can be hung.
        val roofs = planes.filter { it.label == "CEILING" && it.normal == Axis.Y && it.centre.y > floor.centre.y + 1.8f }
        val roof = (roofs.filter { over(it) }.ifEmpty { roofs }).maxByOrNull { it.halfX * it.halfZ }
        val open = roof == null
        val middleX = viewer?.x ?: floor.centre.x
        val middleZ = viewer?.z ?: floor.centre.z
        val ceiling = roof ?: run {
            val top = planes.filter { it.label == "WALL" && it.normal != Axis.Y }.maxOfOrNull { it.centre.y + it.halfY } ?: (floor.centre.y + 3f)
            floor.copy(centre = floor.centre.copy(y = top.coerceIn(floor.centre.y + 2.2f, floor.centre.y + 8f)))
        }
        // The floor plane can run on under walls into the next space, so the walls decide where the room ends:
        // on each side, the position where the most wall area stands. Where little wall was seen (a side that is
        // mostly window and curtain, say), the floor's edge is used.
        val tall = ceiling.centre.y - floor.centre.y
        val x0 = side(planes, Axis.X, middleX, true, tall * floor.halfZ * 2) ?: (floor.centre.x - floor.halfX)
        val x1 = side(planes, Axis.X, middleX, false, tall * floor.halfZ * 2) ?: (floor.centre.x + floor.halfX)
        val z0 = side(planes, Axis.Z, middleZ, true, tall * floor.halfX * 2) ?: (floor.centre.z - floor.halfZ)
        val z1 = side(planes, Axis.Z, middleZ, false, tall * floor.halfX * 2) ?: (floor.centre.z + floor.halfZ)
        val origin = Point(x0, floor.centre.y, z0)
        val bare = Room(
            length = x1 - x0, height = tall, width = z1 - z0,
            base = mapOf(
                Face.FLOOR to ground, Face.CEILING to (if (open) Material.OPEN_SKY else Material.PLASTER), Face.WALL_X0 to walls,
                Face.WALL_X1 to walls, Face.WALL_Z0 to walls, Face.WALL_Z1 to walls,
            ),
        )
        val patches = ArrayList<Patch>()
        val clear = ArrayList<Patch>()
        val furnishings = ArrayList<Furnishing>()
        var ignored = 0
        // The headset reports planes in no fixed order, and where two overlap only the first is kept. So the order is
        // fixed here: what sound meets first (a curtain before the window behind it), then larger before smaller.
        val ordered = planes.sortedWith(
            compareBy<Plane> { RANK.indexOf(it.label).let { i -> if (i < 0) RANK.size else i } }
                .thenByDescending { area(it) }.thenBy { it.centre.x }.thenBy { it.centre.y }.thenBy { it.centre.z })
        for (plane in ordered) {
            // Something standing beyond the walls belongs to another space.
            if (plane.centre.x < x0 - OUTSIDE || plane.centre.x > x1 + OUTSIDE || plane.centre.z < z0 - OUTSIDE || plane.centre.z > z1 + OUTSIDE) {
                if (plane.label !in STRUCTURE) ignored++
                continue
            }
            val material = when (plane.label) {
                "CURTAIN" -> Material.CURTAIN
                "BED" -> Material.BEDDING
                "WINDOW" -> Material.GLASS
                "DOOR" -> Material.DOOR
                "SCREEN" -> Material.GLASS
                "CABINET", "TABLE" -> Material.WOOD_FURNITURE
                "CHAIR", "SOFA" -> Material.UPHOLSTERY
                else -> null
            }
            if (material == null) { if (plane.label !in STRUCTURE) ignored++; continue }
            val opening = plane.label == "WINDOW" || plane.label == "DOOR" || plane.label == "SCREEN"
            val fixed = opening || plane.label == "CURTAIN" || plane.label == "BED"
            val patch = if (fixed) onFace(bare, origin, plane, material) else null
            if (patch != null) {
                if (opening) clear += patch
                // Later patches sit on top of earlier ones; drop one that overlaps so absorption is not counted twice.
                if (patches.none { it.overlaps(patch) }) patches += patch
            } else if (!opening) {
                // Not on a face of the box (furniture, a curtain in an alcove): it still soaks up sound.
                furnishings += Furnishing(area(plane), material)
            } else ignored++
        }
        val support = HashMap<Face, MutableList<Patch>>()
        for (face in listOf(Face.WALL_X0, Face.WALL_X1, Face.WALL_Z0, Face.WALL_Z1, Face.CEILING)) support[face] = ArrayList()
        for (plane in planes) {
            if (plane.label != "WALL" && plane.label != "CEILING") continue
            val on = onFace(bare, origin, plane, Material.PLASTER, FLUSH) ?: continue
            if ((plane.label == "CEILING") == (on.face == Face.CEILING) && on.face != Face.FLOOR) support.getValue(on.face) += on
        }
        // Where no ceiling of any height was seen over part of the room, that part is open to the sky: a courtyard, a
        // light well. Found on a half-metre grid and gathered into strips.
        if (!open) {
            val any = planes.filter { it.label == "CEILING" && it.normal == Axis.Y && it.centre.y > floor.centre.y + 1.8f }
            fun roofed(x: Float, z: Float) = any.any { kotlin.math.abs(x0 + x - it.centre.x) <= it.halfX + 0.25f && kotlin.math.abs(z0 + z - it.centre.z) <= it.halfZ + 0.25f }
            val step = 0.5f
            var z = 0f
            var strip: Triple<Float, Float, Float>? = null // start along x, end along x, start along z
            val gaps = ArrayList<Patch>()
            fun close(until: Float) { strip?.let { (a, b, from) -> gaps += Patch(Face.CEILING, a, from, b - a, until - from, Material.OPEN_SKY) }; strip = null }
            while (z < bare.width) {
                // The widest run without a roof at this depth.
                var best: Pair<Float, Float>? = null
                var start = -1f
                var x = 0f
                while (x <= bare.length + 1e-3f) {
                    val bare0 = x < bare.length && !roofed(x + step / 2, z + step / 2)
                    if (bare0 && start < 0f) start = x
                    if (!bare0 && start >= 0f) { if (best == null || x - start > best.second - best.first) best = start to x.coerceAtMost(bare.length); start = -1f }
                    x += step
                }
                val now = best?.takeIf { it.second - it.first >= 1f }
                val running = strip
                if (now == null || running == null || kotlin.math.abs(running.first - now.first) > 0.01f || kotlin.math.abs(running.second - now.second) > 0.01f) {
                    close(z)
                    if (now != null) strip = Triple(now.first, now.second, z)
                }
                z += step
            }
            close(bare.width)
            for (g in gaps) if (g.height >= 1f && patches.none { it.overlaps(g) }) { patches += g; clear += g }
        }

        // Where the floor carries on past a wall line and no wall was seen, the room is open to the next space.
        // Sound that goes through mostly does not come back; half is assumed to (the next space is not modelled).
        val beyond = mapOf(
            Face.WALL_X0 to (x0 - (floor.centre.x - floor.halfX)), Face.WALL_X1 to (floor.centre.x + floor.halfX - x1),
            Face.WALL_Z0 to (z0 - (floor.centre.z - floor.halfZ)), Face.WALL_Z1 to (floor.centre.z + floor.halfZ - z1))
        for ((face, past) in beyond) {
            if (past < 0.5f) continue
            val (w, h) = bare.faceSize(face)
            val seen = (support.getValue(face) + patches.filter { it.face == face } + clear.filter { it.face == face })
                .filter { it.height >= 1.5f }.sortedBy { it.u }
            var u = 0f
            for (s in seen + Patch(face, w, 0f, 0f, h, Material.PLASTER)) {
                if (s.u - u >= 0.7f) {
                    val gap = Patch(face, u, 0f, s.u - u, h, Material.OPENING)
                    if (patches.none { it.overlaps(gap) }) { patches += gap; clear += gap }
                }
                u = maxOf(u, s.u + s.width)
            }
        }

        // Furniture standing against a wall: nothing can be hung behind it, from the floor to its top.
        for (plane in planes) {
            if (plane.label !in STANDING) continue
            val x = plane.centre.x - x0; val z = plane.centre.z - z0
            val top = (plane.centre.y - origin.y + plane.halfY + 0.15f).coerceAtMost(bare.height)
            if (top < 0.3f) continue
            val reach = AGAINST
            val spots = listOf(
                Triple(Face.WALL_X0, x - plane.halfX, z to plane.halfZ), Triple(Face.WALL_X1, bare.length - x - plane.halfX, z to plane.halfZ),
                Triple(Face.WALL_Z0, z - plane.halfZ, x to plane.halfX), Triple(Face.WALL_Z1, bare.width - z - plane.halfZ, x to plane.halfX))
            for ((face, distance, along) in spots) {
                if (distance > reach) continue
                val (w, _) = bare.faceSize(face)
                val half = along.second.coerceAtLeast(0.1f) + 0.1f
                val u0 = (along.first - half).coerceIn(0f, w); val u1 = (along.first + half).coerceIn(0f, w)
                if (u1 - u0 >= 0.1f) clear += Patch(face, u0, 0f, u1 - u0, top, bare.base.getValue(face))
            }
        }
        return Fitted(bare.copy(patches = patches, furnishings = furnishings), origin, clear, ignored, support)
    }

    private val STRUCTURE = setOf("FLOOR", "CEILING", "WALL")
    /** Things that stand on the floor or hang on a wall and get in a panel's way. */
    private val STANDING = setOf("CABINET", "TABLE", "CHAIR", "SOFA", "BED", "UNKNOWN")
    /** How close to a wall something must be to block it, metres. */
    private const val AGAINST = 0.6f

    /**
     * Where the room ends on one side: wall planes facing along [axis] on that side of [middle] are grouped by
     * position (within 15 cm), and the group with the most area wins, provided it covers a quarter of [faceArea],
     * the size that side would have if the floor's edge were the wall. Null otherwise.
     */
    private fun side(planes: List<Plane>, axis: Axis, middle: Float, low: Boolean, faceArea: Float): Float? {
        fun at(p: Plane) = if (axis == Axis.X) p.centre.x else p.centre.z
        val walls = planes.filter { it.label == "WALL" && it.normal == axis && (at(it) < middle) == low }
        var best: Float? = null
        var bestArea = 0f
        for (w in walls) {
            val group = walls.filter { abs(at(it) - at(w)) <= 0.15f }
            val total = group.sumOf { area(it).toDouble() }.toFloat()
            if (total > bestArea) { bestArea = total; best = (group.sumOf { (at(it) * area(it)).toDouble() } / total).toFloat() }
        }
        return if (bestArea >= 0.25f * faceArea) best else null
    }
    private val RANK = listOf("CURTAIN", "BED", "DOOR", "WINDOW")

    private fun area(p: Plane): Float = when (p.normal) {
        Axis.X -> 4f * p.halfY * p.halfZ
        Axis.Y -> 4f * p.halfX * p.halfZ
        Axis.Z -> 4f * p.halfX * p.halfY
    }

    /** The rectangle a plane covers on the face of the box it lies against, or null when it lies against none. */
    private fun onFace(room: Room, origin: Point, plane: Plane, material: Material, near: Float = NEAR): Patch? {
        val x = plane.centre.x - origin.x
        val y = plane.centre.y - origin.y
        val z = plane.centre.z - origin.z
        val face = when (plane.normal) {
            Axis.X -> if (abs(x) <= near) Face.WALL_X0 else if (abs(x - room.length) <= near) Face.WALL_X1 else null
            Axis.Z -> if (abs(z) <= near) Face.WALL_Z0 else if (abs(z - room.width) <= near) Face.WALL_Z1 else null
            // A bed stands a little above the floor; it still takes that patch of floor out of play.
            Axis.Y -> if (y <= 1.2f) Face.FLOOR else if (abs(y - room.height) <= near) Face.CEILING else null
        } ?: return null
        val (cu, cv, hu, hv) = when (face) {
            Face.FLOOR, Face.CEILING -> listOf(x, z, plane.halfX, plane.halfZ)
            Face.WALL_X0, Face.WALL_X1 -> listOf(z, y, plane.halfZ, plane.halfY)
            Face.WALL_Z0, Face.WALL_Z1 -> listOf(x, y, plane.halfX, plane.halfY)
        }
        val (w, h) = room.faceSize(face)
        val u0 = (cu - hu).coerceIn(0f, w); val u1 = (cu + hu).coerceIn(0f, w)
        val v0 = (cv - hv).coerceIn(0f, h); val v1 = (cv + hv).coerceIn(0f, h)
        if (u1 - u0 < 0.05f || v1 - v0 < 0.05f) return null
        return Patch(face, u0, v0, u1 - u0, v1 - v0, material)
    }
}
