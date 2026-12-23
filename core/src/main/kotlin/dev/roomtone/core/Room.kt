package dev.roomtone.core

/** A point in the room, in metres. x runs along the length, y is height, z runs along the width. */
data class Point(val x: Float, val y: Float, val z: Float) {
    fun distanceTo(o: Point): Float {
        val dx = x - o.x; val dy = y - o.y; val dz = z - o.z
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
    }
}

/** The six faces of a box-shaped room. */
enum class Face { FLOOR, CEILING, WALL_X0, WALL_X1, WALL_Z0, WALL_Z1 }

/** A rectangle of treatment on one face. u and v are metres from that face's origin corner, see [Room.onFace]. */
data class Patch(val face: Face, val u: Float, val v: Float, val width: Float, val height: Float, val material: Material) {
    val area: Float get() = width * height
    fun covers(pu: Float, pv: Float): Boolean = pu >= u && pu <= u + width && pv >= v && pv <= v + height
    fun overlaps(o: Patch): Boolean =
        face == o.face && u < o.u + o.width && o.u < u + width && v < o.v + o.height && o.v < v + height
}

/** Something standing in the room that soaks up sound but is not part of a wall: a cabinet side, a chair. */
data class Furnishing(val area: Float, val material: Material)

/**
 * A box-shaped room: [length] along x, [height] along y, [width] along z, one corner at the origin.
 * Each face has a base material; [patches] are what has been added to it (panels, a rug).
 */
data class Room(
    val length: Float,
    val height: Float,
    val width: Float,
    val base: Map<Face, Material>,
    val patches: List<Patch> = emptyList(),
    val furnishings: List<Furnishing> = emptyList(),
    /**
     * Absorption the headset cannot see, in sabins per band: clutter, soft things, leaks. Empty until a measured clap
     * shows how much there is, see [Calibration]. It can be negative when the room rings longer than its shape suggests.
     */
    val unseen: List<Float> = emptyList(),
) {
    init {
        require(length > 0f && height > 0f && width > 0f)
        require(Face.entries.all { it in base })
        patches.forEach { p -> val (w, h) = faceSize(p.face); require(p.u >= 0f && p.v >= 0f && p.u + p.width <= w + 1e-4f && p.v + p.height <= h + 1e-4f) { "patch off its face: $p" } }
    }

    val volume: Float get() = length * height * width
    val surface: Float get() = Face.entries.sumOf { faceArea(it).toDouble() }.toFloat()

    /** Width and height of a face in its own (u, v) axes. */
    fun faceSize(face: Face): Pair<Float, Float> = when (face) {
        Face.FLOOR, Face.CEILING -> length to width
        Face.WALL_X0, Face.WALL_X1 -> width to height
        Face.WALL_Z0, Face.WALL_Z1 -> length to height
    }

    fun faceArea(face: Face): Float = faceSize(face).let { it.first * it.second }

    /** Where a point lying on [face] sits in that face's (u, v) axes. */
    fun onFace(face: Face, p: Point): Pair<Float, Float> = when (face) {
        Face.FLOOR, Face.CEILING -> p.x to p.z
        Face.WALL_X0, Face.WALL_X1 -> p.z to p.y
        Face.WALL_Z0, Face.WALL_Z1 -> p.x to p.y
    }

    /** The material sound meets at a point on a face: the topmost patch there, else the face itself. */
    fun materialAt(face: Face, u: Float, v: Float): Material =
        patches.lastOrNull { it.face == face && it.covers(u, v) }?.material ?: base.getValue(face)

    /** Total absorption of the room in one band, in square metres of open window (sabins). Patches must not overlap. */
    fun absorptionArea(band: Int): Float {
        var a = 0f
        for (face in Face.entries) {
            val bare = base.getValue(face).absorption(band)
            a += faceArea(face) * bare
            for (p in patches) if (p.face == face) a += p.area * (p.material.absorption(band) - bare)
        }
        return a + loose(band)
    }

    /** Absorption in one band that sits on no surface: the furnishings, and whatever a measurement added. */
    fun loose(band: Int): Float {
        var a = unseen.getOrElse(band) { 0f }
        for (f in furnishings) a += f.area * f.material.absorption(band)
        return a
    }

    /** Absorption of one face in one band, in sabins, with the patches on it. */
    fun faceAbsorption(face: Face, band: Int): Float {
        val bare = base.getValue(face).absorption(band)
        var a = faceArea(face) * bare
        for (p in patches) if (p.face == face) a += p.area * (p.material.absorption(band) - bare)
        return a
    }

    fun meanAbsorption(band: Int): Float = absorptionArea(band) / surface

    fun contains(p: Point): Boolean = p.x > 0f && p.x < length && p.y > 0f && p.y < height && p.z > 0f && p.z < width

    fun with(patches: List<Patch>): Room = copy(patches = patches)
}
