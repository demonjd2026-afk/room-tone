package dev.roomtone.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max

/** One sound path from the speaker to the listener. */
data class Arrival(val via: Face?, val distance: Float, val delaySeconds: Float, val energy: FloatArray)

/** What the model predicts for one speaker and listener position. */
data class Verdict(
    /** Reverberation time per band, seconds (Eyring). */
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
 * Room acoustics for a box-shaped room, in energy terms.
 *
 * Reverberation time uses the Sabine and Eyring formulas. Clarity is a hybrid: the direct sound and the six
 * first-order reflections are traced exactly (image sources), so it matters where on a wall a panel sits;
 * everything after the second bounce is treated as a diffuse field decaying at the Eyring rate.
 * This is an engineering model. It has been checked against textbook cases, not against measured rooms.
 */
object Acoustics {
    const val SPEED_OF_SOUND = 343f
    private const val SABINE = 0.161f
    private const val EARLY_SECONDS = 0.050f
    /** ln(10^6): a 60 dB drop in energy. */
    private const val DECAY_60 = 13.8155f

    fun sabine(room: Room, band: Int): Float = SABINE * room.volume / room.absorptionArea(band)

    fun eyring(room: Room, band: Int): Float {
        val mean = room.meanAbsorption(band).coerceIn(1e-4f, 0.999f)
        return SABINE * room.volume / (-room.surface * ln(1f - mean))
    }

    /** The mirror image of [p] in a face of the room. */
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
        val paths = arrivals(room, source, listener)
        val direct = paths.first().distance
        val rt = FloatArray(Bands.COUNT) { eyring(room, it) }
        val c50 = FloatArray(Bands.COUNT) { band ->
            var early = 0f
            var late = 0f
            for (p in paths) if (p.delaySeconds <= EARLY_SECONDS) early += p.energy[band] else late += p.energy[band]
            // Sound that has bounced twice or more: a diffuse field holding (1 - a)^2 of the reverberant energy.
            val mean = room.meanAbsorption(band).coerceIn(1e-4f, 0.999f)
            val field = 4f * (1f - mean) * (1f - mean) / (room.surface * mean)
            // It starts arriving after about two average flights between surfaces.
            val meanFreePath = 4f * room.volume / room.surface
            val starts = max(0f, (2f * meanFreePath - direct) / SPEED_OF_SOUND)
            val earlyShare = if (starts >= EARLY_SECONDS) 0f else 1f - exp(-DECAY_60 * (EARLY_SECONDS - starts) / rt[band])
            early += field * earlyShare
            late += field * (1f - earlyShare)
            10f * log10(early / max(late, 1e-12f))
        }
        return Verdict(rt, c50, flutter(room, listener))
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
