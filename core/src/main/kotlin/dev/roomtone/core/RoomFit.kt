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
    /** Windows and doors, as areas nothing should cover. */
    val keepClear: List<Patch>,
    /** Planes that were on no face of the box (shelves, alcoves, furniture tops) and were left out. */
    val ignored: Int,
)

/**
 * Turns the planes a headset reports into the box-shaped room the acoustics model works on.
 *
 * The floor plane gives the footprint and the highest large ceiling plane gives the height. Curtains and beds
 * become absorbing patches; windows and doors become keep-clear areas. Wall, floor and ceiling materials are
 * assumptions (plaster and wood), because the headset reports shape and label but not material.
 */
object RoomFit {
    /** How far from a face a plane may sit and still be counted as lying on it, metres. */
    private const val NEAR = 0.6f

    fun fit(planes: List<Plane>): Fitted {
        val floor = planes.filter { it.label == "FLOOR" && it.normal == Axis.Y }.maxByOrNull { it.halfX * it.halfZ }
            ?: error("no floor plane reported")
        val ceiling = planes.filter { it.label == "CEILING" && it.normal == Axis.Y }.maxByOrNull { it.halfX * it.halfZ }
            ?: error("no ceiling plane reported")
        val origin = Point(floor.centre.x - floor.halfX, floor.centre.y, floor.centre.z - floor.halfZ)
        val bare = Room(
            length = floor.halfX * 2, height = ceiling.centre.y - floor.centre.y, width = floor.halfZ * 2,
            base = mapOf(
                Face.FLOOR to Material.WOOD_FLOOR, Face.CEILING to Material.PLASTER, Face.WALL_X0 to Material.PLASTER,
                Face.WALL_X1 to Material.PLASTER, Face.WALL_Z0 to Material.PLASTER, Face.WALL_Z1 to Material.PLASTER,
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
            val material = when (plane.label) {
                "CURTAIN" -> Material.CURTAIN
                "BED" -> Material.BEDDING
                "WINDOW" -> Material.GLASS
                "DOOR" -> Material.DOOR
                "CABINET", "TABLE" -> Material.WOOD_FURNITURE
                "CHAIR" -> Material.UPHOLSTERY
                else -> null
            }
            if (material == null) { if (plane.label !in STRUCTURE) ignored++; continue }
            val opening = plane.label == "WINDOW" || plane.label == "DOOR"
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
        return Fitted(bare.copy(patches = patches, furnishings = furnishings), origin, clear, ignored)
    }

    private val STRUCTURE = setOf("FLOOR", "CEILING", "WALL")
    private val RANK = listOf("CURTAIN", "BED", "DOOR", "WINDOW")

    private fun area(p: Plane): Float = when (p.normal) {
        Axis.X -> 4f * p.halfY * p.halfZ
        Axis.Y -> 4f * p.halfX * p.halfZ
        Axis.Z -> 4f * p.halfX * p.halfY
    }

    /** The rectangle a plane covers on the face of the box it lies against, or null when it lies against none. */
    private fun onFace(room: Room, origin: Point, plane: Plane, material: Material): Patch? {
        val x = plane.centre.x - origin.x
        val y = plane.centre.y - origin.y
        val z = plane.centre.z - origin.z
        val face = when (plane.normal) {
            Axis.X -> if (abs(x) <= NEAR) Face.WALL_X0 else if (abs(x - room.length) <= NEAR) Face.WALL_X1 else null
            Axis.Z -> if (abs(z) <= NEAR) Face.WALL_Z0 else if (abs(z - room.width) <= NEAR) Face.WALL_Z1 else null
            // A bed stands a little above the floor; it still takes that patch of floor out of play.
            Axis.Y -> if (y <= 1.2f) Face.FLOOR else if (abs(y - room.height) <= NEAR) Face.CEILING else null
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
