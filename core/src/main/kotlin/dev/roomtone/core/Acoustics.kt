package dev.roomtone.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max

/** One sound path from the speaker to the listener. */
data class Arrival(val via: Face?, val distance: Float, val delaySeconds: Float, val energy: FloatArray)

/** One copy of the sound reaching the listener: how long after the direct sound, how strong per band, after how many bounces. */
class Tap(
    val delaySeconds: Float, val energy: FloatArray, val bounces: Int,
    /** The direction this copy arrives from, as a unit vector pointing away from the listener, in the room's axes. */
    val fromX: Float = 0f, val fromY: Float = 0f, val fromZ: Float = 0f,
)

/**
 * What the room returns for one short sound: every reflection traced within [window] seconds of the direct
 * sound, then, per band, the energy of everything later ([tail]) and the rate it fades at ([rt60]).
 */
class Response(val taps: List<Tap>, val window: Float, val tail: FloatArray, val rt60: FloatArray)

/** What the model predicts for one speaker and listener position. */
data class Verdict(
    /** Reverberation time per band, seconds (Arau-Puchades). */
    val rt60: FloatArray,
    /** Speech clarity C50 per band, decibels: early energy (first 50 ms) against everything later. */
    val c50: FloatArray,
    /** 0 to 1: how strongly two facing bare walls trade sound back and forth past the listener. */
    val flutter: Float,
) {
    val speechRt: Float get() = Bands.SPEECH.map { rt60[it] }.average().toFloat()
    val speechClarity: Float get() = Bands.SPEECH.map { c50[it] }.average().toFloat()
}

/**
 * Room acoustics for a box-shaped room, in energy terms. Where a panel sits matters in three ways:
 *
 * - Reverberation time uses the Arau-Puchades formula, which treats the three pairs of facing surfaces
 *   separately. Absorption crowded onto one pair shortens the decay less than the same area spread over all three.
 * - Clarity traces every reflection that arrives within 60 ms of the direct sound (image sources, any number of
 *   bounces), taking the material at each point a path actually touches. Only what comes later is treated as an
 *   even, fading field (Barron's revised theory).
 * - Flutter looks at the facing surfaces around the listener.
 *
 * This is an engineering model. It has been checked against textbook cases, not against measured rooms.
 */
object Acoustics {
    const val SPEED_OF_SOUND = 343f
    private const val SABINE = 0.161f
    private const val EARLY_SECONDS = 0.050f
    /** How long after the direct sound reflections are traced one by one. Must exceed [EARLY_SECONDS]. */
    const val TRACED_SECONDS = 0.060f
    /** ln(10^6): a 60 dB drop in energy. */
    private const val DECAY_60 = 13.8155f

    fun sabine(room: Room, band: Int): Float = SABINE * room.volume / room.absorptionArea(band)

    fun eyring(room: Room, band: Int): Float {
        val mean = room.meanAbsorption(band).coerceIn(1e-4f, 0.999f)
        return SABINE * room.volume / (-room.surface * ln(1f - mean))
    }

    /** The mirror image of [p] in a face of the room. */
    /**
     * Reverberation time by Arau-Puchades (1988): the Eyring decay of each pair of facing surfaces, combined as a
     * geometric mean weighted by the pair's share of the surface. With even absorption it equals [eyring].
     * Furniture, which sits on no surface, is shared between the pairs by area.
     */
    fun arau(room: Room, band: Int): Float {
        val loose = room.furnishings.sumOf { (it.area * it.material.absorption(band)).toDouble() }.toFloat()
        var logRt = 0f
        for (pair in PAIRS) {
            val area = room.faceArea(pair[0]) + room.faceArea(pair[1])
            val share = area / room.surface
            val mean = ((room.faceAbsorption(pair[0], band) + room.faceAbsorption(pair[1], band) + loose * share) / area).coerceIn(1e-4f, 0.999f)
            logRt += share * ln(SABINE * room.volume / (-room.surface * ln(1f - mean)))
        }
        return exp(logRt)
    }

    private val PAIRS = listOf(listOf(Face.WALL_X0, Face.WALL_X1), listOf(Face.FLOOR, Face.CEILING), listOf(Face.WALL_Z0, Face.WALL_Z1))

    /** A coordinate of an unfolded (mirrored) room brought back inside the real one. */
    private fun fold(q: Float, size: Float): Float {
        var m = q % (2f * size)
        if (m < 0f) m += 2f * size
        return if (m <= size) m else 2f * size - m
    }

    /**
     * Every path from [source] to [listener] that arrives within [window] seconds of the direct sound, by the
     * image-source method. Each image is a mirrored copy of the speaker; the straight line from it to the listener
     * crosses one mirrored wall per bounce, and at each crossing the path loses what the material there absorbs.
     * [maxBounces] cuts the tracing short; the default traces everything inside the window.
     */
    fun response(room: Room, source: Point, listener: Point, window: Float = TRACED_SECONDS, maxBounces: Int = Int.MAX_VALUE): Response {
        require(room.contains(source) && room.contains(listener)) { "speaker and listener must be inside the room" }
        val direct = max(source.distanceTo(listener), 0.1f)
        val reach = direct + window * SPEED_OF_SOUND
        val byFace = Face.entries.map { f -> room.patches.filter { it.face == f } }
        val size = floatArrayOf(room.length, room.height, room.width)
        val from = floatArrayOf(source.x, source.y, source.z)
        val to = floatArrayOf(listener.x, listener.y, listener.z)
        val low = arrayOf(Face.WALL_X0, Face.FLOOR, Face.WALL_Z0)
        val high = arrayOf(Face.WALL_X1, Face.CEILING, Face.WALL_Z1)
        val span = IntArray(3) { minOf(kotlin.math.ceil(reach / size[it]).toInt() + 1, maxBounces) }
        val taps = ArrayList<Tap>()
        val img = FloatArray(3)
        val index = IntArray(3)
        for (i in -span[0]..span[0]) for (j in -span[1]..span[1]) for (k in -span[2]..span[2]) {
            if (kotlin.math.abs(i) + kotlin.math.abs(j) + kotlin.math.abs(k) > maxBounces) continue
            index[0] = i; index[1] = j; index[2] = k
            for (a in 0..2) img[a] = index[a] * size[a] + (if (index[a] % 2 == 0) from[a] else size[a] - from[a])
            val dx = to[0] - img[0]; val dy = to[1] - img[1]; val dz = to[2] - img[2]
            val d = max(kotlin.math.sqrt(dx * dx + dy * dy + dz * dz), 0.1f)
            if (d > reach) continue
            val energy = FloatArray(Bands.COUNT) { spread(d) }
            for (a in 0..2) {
                val step = to[a] - img[a]
                // The planes of axis a lying between the image and the listener, one per bounce off that pair of surfaces.
                val first = if (index[a] > 0) 1 else index[a] + 1
                val last = if (index[a] > 0) index[a] else 0
                for (plane in first..last) {
                    val t = (plane * size[a] - img[a]) / step
                    val qx = fold(img[0] + dx * t, size[0]); val qy = fold(img[1] + dy * t, size[1]); val qz = fold(img[2] + dz * t, size[2])
                    val face = if (Math.floorMod(plane, 2) == 0) low[a] else high[a]
                    val (u, v) = when (a) { 0 -> qz to qy; 1 -> qx to qz; else -> qx to qy }
                    val material = byFace[face.ordinal].lastOrNull { it.covers(u, v) }?.material ?: room.base.getValue(face)
                    for (band in 0 until Bands.COUNT) energy[band] *= 1f - material.absorption(band)
                }
            }
            // Sound from an image arrives along the line to that image, wherever its last bounce was.
            taps += Tap((d - direct) / SPEED_OF_SOUND, energy, kotlin.math.abs(i) + kotlin.math.abs(j) + kotlin.math.abs(k), -dx / d, -dy / d, -dz / d)
        }
        taps.sortBy { it.delaySeconds }
        val rt = FloatArray(Bands.COUNT) { arau(room, it) }
        // Barron: of the reflected sound, what arrives later than a time t after the speaker sounds is (4 / A) e^(-13.8 t / RT).
        val tail = FloatArray(Bands.COUNT) { 4f / room.absorptionArea(it) * exp(-DECAY_60 * (direct / SPEED_OF_SOUND + window) / rt[it]) }
        return Response(taps, window, tail, rt)
    }

    fun image(room: Room, face: Face, p: Point): Point = when (face) {
        Face.FLOOR -> p.copy(y = -p.y)
        Face.CEILING -> p.copy(y = 2 * room.height - p.y)
        Face.WALL_X0 -> p.copy(x = -p.x)
        Face.WALL_X1 -> p.copy(x = 2 * room.length - p.x)
        Face.WALL_Z0 -> p.copy(z = -p.z)
        Face.WALL_Z1 -> p.copy(z = 2 * room.width - p.z)
    }

    /** Where the single-bounce path from [source] to [listener] touches [face]. */
    fun bouncePoint(room: Room, face: Face, source: Point, listener: Point): Point {
        val img = image(room, face, source)
        // The bounce point is where the straight line from the image to the listener crosses the face.
        val t = when (face) {
            Face.FLOOR -> (0f - img.y) / (listener.y - img.y)
            Face.CEILING -> (room.height - img.y) / (listener.y - img.y)
            Face.WALL_X0 -> (0f - img.x) / (listener.x - img.x)
            Face.WALL_X1 -> (room.length - img.x) / (listener.x - img.x)
            Face.WALL_Z0 -> (0f - img.z) / (listener.z - img.z)
            Face.WALL_Z1 -> (room.width - img.z) / (listener.z - img.z)
        }
        return Point(img.x + (listener.x - img.x) * t, img.y + (listener.y - img.y) * t, img.z + (listener.z - img.z) * t)
    }

    /** The direct sound and the six single-bounce paths, earliest first. Energy is per band, for a unit source. */
    fun arrivals(room: Room, source: Point, listener: Point): List<Arrival> {
        require(room.contains(source) && room.contains(listener)) { "speaker and listener must be inside the room" }
        val direct = max(source.distanceTo(listener), 0.1f)
        val out = ArrayList<Arrival>(7)
        out += Arrival(null, direct, 0f, FloatArray(Bands.COUNT) { spread(direct) })
        for (face in Face.entries) {
            val d = image(room, face, source).distanceTo(listener)
            val (u, v) = room.onFace(face, bouncePoint(room, face, source, listener))
            val material = room.materialAt(face, u, v)
            out += Arrival(face, d, (d - direct) / SPEED_OF_SOUND, FloatArray(Bands.COUNT) { (1f - material.absorption(it)) * spread(d) })
        }
        return out.sortedBy { it.delaySeconds }
    }

    private fun spread(distance: Float): Float = 1f / (4f * PI.toFloat() * distance * distance)

    fun verdict(room: Room, source: Point, listener: Point): Verdict {
        val r = response(room, source, listener)
        val c50 = FloatArray(Bands.COUNT) { band ->
            var early = 0f
            var late = r.tail[band]
            for (tap in r.taps) if (tap.delaySeconds <= EARLY_SECONDS) early += tap.energy[band] else late += tap.energy[band]
            10f * log10(early / max(late, 1e-12f))
        }
        return Verdict(r.rt60, c50, flutter(room, listener))
    }

    /**
     * Flutter echo: two facing surfaces that are both hard pass a clap back and forth between them.
     *
     * For each facing pair, the area around the listener is sampled on a grid: the band of wall at ear height
     * within [FLUTTER_REACH] of the listener, or the floor and ceiling within that distance. Each sample scores
     * the product of the two reflectances in the speech bands, so covering part of either surface lowers the
     * figure in proportion. The worst pair is reported, 0 (none) to 1 (two mirrors).
     */
    fun flutter(room: Room, listener: Point): Float {
        fun pair(a: Face, b: Face, centreU: Float, centreV: Float, walls: Boolean): Float {
            val (w, h) = room.faceSize(a)
            var sum = 0f
            var n = 0
            var u = (centreU - FLUTTER_REACH).coerceAtLeast(0f) + FLUTTER_STEP / 2
            while (u < (centreU + FLUTTER_REACH).coerceAtMost(w)) {
                var v = if (walls) EAR_LOW else (centreV - FLUTTER_REACH).coerceAtLeast(0f) + FLUTTER_STEP / 2
                val top = if (walls) EAR_HIGH.coerceAtMost(h) else (centreV + FLUTTER_REACH).coerceAtMost(h)
                while (v < top) {
                    val ma = room.materialAt(a, u, v)
                    val mb = room.materialAt(b, u, v)
                    for (band in Bands.SPEECH) { sum += (1f - ma.absorption(band)) * (1f - mb.absorption(band)); n++ }
                    v += FLUTTER_STEP
                }
                u += FLUTTER_STEP
            }
            return if (n == 0) 0f else sum / n
        }
        return maxOf(
            pair(Face.WALL_X0, Face.WALL_X1, listener.z, listener.y, walls = true),
            pair(Face.WALL_Z0, Face.WALL_Z1, listener.x, listener.y, walls = true),
            pair(Face.FLOOR, Face.CEILING, listener.x, listener.z, walls = false),
        )
    }

    private const val FLUTTER_REACH = 1.5f
    private const val FLUTTER_STEP = 0.15f
    private const val EAR_LOW = 0.9f
    private const val EAR_HIGH = 1.8f
}
