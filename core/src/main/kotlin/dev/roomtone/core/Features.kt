package dev.roomtone.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max

/**
 * A room, a speaker and a listener described as a short list of numbers a small network can learn from.
 *
 * Everything here is cheap: sizes, how absorbent each surface is, where the six single bounces land and what
 * they meet, the energy of the single and double bounces, and what the classical formula (Barron) would say. What is left out, on purpose,
 * is the expensive part the network stands in for: tracing several hundred multi-bounce paths.
 */
object Features {
    const val COUNT = 43

    /** Speech clarity by Barron's revised theory alone: direct sound plus an even, fading reflected field. */
    fun barron(room: Room, source: Point, listener: Point): Float {
        val r = max(source.distanceTo(listener), 0.1f)
        var sum = 0f
        for (band in Bands.SPEECH) {
            val rt = Acoustics.arau(room, band)
            val field = 4f / room.absorptionArea(band)
            val arrive = r / Acoustics.SPEED_OF_SOUND
            val early = 1f / (4f * Math.PI.toFloat() * r * r) + field * (exp(-13.8155f * arrive / rt) - exp(-13.8155f * (arrive + 0.05f) / rt))
            val late = field * exp(-13.8155f * (arrive + 0.05f) / rt)
            sum += 10f * log10(early / max(late, 1e-12f))
        }
        return sum / Bands.SPEECH.size
    }

    fun of(room: Room, source: Point, listener: Point): FloatArray {
        val f = FloatArray(COUNT)
        var n = 0
        f[n++] = room.length / 10f; f[n++] = room.height / 4f; f[n++] = room.width / 10f
        f[n++] = ln(room.volume) / 5f; f[n++] = ln(room.surface) / 5f
        // How absorbent each surface is across the speech bands, with whatever is on it.
        for (face in Face.entries) {
            var a = 0f
            for (band in Bands.SPEECH) a += room.faceAbsorption(face, band)
            f[n++] = a / Bands.SPEECH.size / room.faceArea(face)
        }
        var loose = 0f
        for (band in Bands.SPEECH) for (x in room.furnishings) loose += x.area * x.material.absorption(band)
        f[n++] = loose / Bands.SPEECH.size / room.surface
        var rt = 0f
        for (band in Bands.SPEECH) rt += Acoustics.arau(room, band)
        f[n++] = ln(rt / Bands.SPEECH.size)
        f[n++] = source.x / room.length; f[n++] = source.y / room.height; f[n++] = source.z / room.width
        f[n++] = listener.x / room.length; f[n++] = listener.y / room.height; f[n++] = listener.z / room.width
        val direct = max(source.distanceTo(listener), 0.1f)
        f[n++] = direct / 5f
        // Each single bounce: how much later than the direct sound it lands, and how much of it the surface there returns.
        for (face in Face.entries) {
            val d = Acoustics.image(room, face, source).distanceTo(listener)
            val (u, v) = room.onFace(face, Acoustics.bouncePoint(room, face, source, listener))
            val material = room.materialAt(face, u, v)
            var back = 0f
            for (band in Bands.SPEECH) back += 1f - material.absorption(band)
            f[n++] = (d - direct) / Acoustics.SPEED_OF_SOUND * 20f // 50 ms becomes 1
            f[n++] = back / Bands.SPEECH.size
            f[n++] = (direct / d) * (direct / d) // its strength against the direct sound before absorption
        }
        // Single and double bounces only (25 paths, not several hundred): how much of their energy lands inside the
        // first 50 ms and how much after, against the direct sound.
        val few = Acoustics.response(room, source, listener, maxBounces = 2)
        val unit = few.taps.first().energy
        val sums = FloatArray(4)
        for (tap in few.taps) if (tap.bounces > 0) {
            var e = 0f
            for (band in Bands.SPEECH) e += tap.energy[band] / unit[band]
            sums[(tap.bounces - 1) * 2 + (if (tap.delaySeconds <= 0.05f) 0 else 1)] += e / Bands.SPEECH.size
        }
        for (v in sums) f[n++] = v
        f[n++] = barron(room, source, listener) / 10f
        check(n == COUNT)
        return f
    }
}
