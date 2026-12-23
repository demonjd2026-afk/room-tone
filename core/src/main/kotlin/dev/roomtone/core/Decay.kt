package dev.roomtone.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * What one recorded clap says about the room it was made in.
 * [rt] is the echo time per band of [Decay.CENTRES], NaN where the clap did not rise far enough above the room's
 * noise to tell; [range] is how far it rose, in decibels; [speechRt] averages the bands the model scores speech on;
 * [clipped] says the clap overloaded the microphone, which flattens its start and makes the reading approximate.
 */
class Measured(val rt: FloatArray, val range: FloatArray, val speechRt: Float, val onset: Int, val clipped: Boolean = false) {
    /** How many of the five bands gave a usable reading. */
    val bands get() = rt.count { !it.isNaN() }
}

/**
 * Echo time from a recording of a single clap, by the integrated impulse response method (Schroeder's backward
 * integration, as ISO 3382 uses for impulsive sources): filter into octave bands, integrate the squared signal
 * backwards from where it meets the noise floor, and fit a line to the decay.
 */
object Decay {
    val CENTRES = intArrayOf(250, 500, 1000, 2000, 4000)
    /** The bands of [CENTRES] that the model's speech figures average over (500 Hz, 1 kHz, 2 kHz). */
    private val SPEECH = intArrayOf(1, 2, 3)
    /** A clap must stand this far above the room's noise, in decibels, to be taken for one. */
    private const val CLAP_DB = 25f
    /** Range needed to fit the decay from -5 to -25 dB, and the lesser range that still allows -5 to -15 dB. */
    private const val FULL_DB = 35f
    private const val SHORT_DB = 24f
    /** A clap quieter than this, on a scale where 1 is the loudest the microphone can report, is not trusted. */
    private const val FAINT = 0.03f
    /** No microphone is quieter than this per sample; a recording that claims to be is digital silence, not a quiet room. */
    private const val SILENCE = 1e-9
    /** The first quarter second is left out: a microphone often clicks or reports silence as it opens. */
    private const val SETTLE = 4

    /** Null when the recording holds no clear clap, or the clap gave no usable band. */
    fun measure(recording: FloatArray, rate: Int): Measured? {
        val hop = rate / 200
        if (recording.size < rate) return null
        val samples = recording.copyOfRange(rate / SETTLE, recording.size)
        val broad = highpass(samples, rate, 180.0)
        val energy = windows(broad, hop)
        val peak = energy.indices.maxByOrNull { energy[it] } ?: return null
        val quiet = quietest(energy, peak, hop)
        if (db(energy[peak] / quiet) < CLAP_DB) return null
        var onset = peak * hop
        for (i in peak * hop until minOf(samples.size, (peak + 1) * hop)) if (abs(broad[i]) > abs(broad[onset])) onset = i
        if (abs(samples[onset]) < FAINT && abs(broad[onset]) < FAINT) return null
        val clipped = samples.count { abs(it) >= 0.985f } > 3

        val rt = FloatArray(CENTRES.size) { Float.NaN }
        val range = FloatArray(CENTRES.size)
        for (b in CENTRES.indices) {
            val band = bandpass(bandpass(samples, rate, CENTRES[b].toDouble()), rate, CENTRES[b].toDouble())
            val power = DoubleArray(band.size) { band[it].toDouble() * band[it] }
            val smooth = windows(band, hop)
            val noise = quietest(smooth, peak, hop) / hop
            val first = onset / hop
            val top = (first until minOf(smooth.size, first + 4)).maxOf { smooth[it] } / hop
            range[b] = db(top / noise)
            // Integrate only up to where the decay meets the noise; beyond that the recording is all noise.
            var end = first + 1
            while (end < smooth.size && smooth[end] / hop > 2.0 * noise) end++
            val last = minOf(power.size, end * hop)
            val curve = DoubleArray(last - onset)
            var sum = 0.0
            for (i in last - 1 downTo onset) { sum += power[i] - noise; curve[i - onset] = sum }
            if (curve.isEmpty() || curve[0] <= 0.0) continue
            val (from, to) = when {
                range[b] >= FULL_DB -> -5f to -25f
                range[b] >= SHORT_DB -> -5f to -15f
                else -> continue
            }
            val slope = slope(curve, rate, from, to) ?: continue
            val seconds = (-60.0 / slope).toFloat()
            if (seconds in 0.03f..10f) rt[b] = seconds
        }
        val speech = SPEECH.map { rt[it] }.filter { !it.isNaN() }
        if (speech.isEmpty()) return null
        return Measured(rt, range, speech.average().toFloat(), onset + rate / SETTLE, clipped)
    }

    /** Decibels per second of the decay curve between two levels below its start, by least squares. */
    private fun slope(curve: DoubleArray, rate: Int, from: Float, to: Float): Double? {
        var n = 0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        val step = maxOf(1, rate / 2000)
        var i = 0
        while (i < curve.size) {
            if (curve[i] <= 0.0) break
            val level = 10.0 * log10(curve[i] / curve[0])
            if (level < to) break
            if (level <= from) { val t = i.toDouble() / rate; n++; sx += t; sy += level; sxx += t * t; sxy += t * level }
            i += step
        }
        if (n < 8) return null
        val d = n * sxx - sx * sx
        if (d == 0.0) return null
        val s = (n * sxy - sx * sy) / d
        return if (s < 0.0) s else null
    }

    private fun db(ratio: Double) = (10.0 * log10(ratio)).toFloat()

    /** Summed squares of each [hop] samples. */
    private fun windows(x: FloatArray, hop: Int) = DoubleArray(x.size / hop) { w ->
        var s = 0.0
        for (i in w * hop until (w + 1) * hop) s += x[i].toDouble() * x[i]
        s
    }

    /** The room's own noise: the median window before the clap when there is half a second of it, else the quietest tenth. */
    private fun quietest(energy: DoubleArray, peak: Int, hop: Int): Double {
        val before = energy.take(maxOf(0, peak - 10))
        val pool = if (before.size >= 100) before.sorted().let { listOf(it[it.size / 2]) } else energy.sorted().take(maxOf(1, energy.size / 10))
        return maxOf(pool.average(), SILENCE * hop)
    }

    private fun bandpass(x: FloatArray, rate: Int, centre: Double): FloatArray {
        val w = 2.0 * PI * centre / rate
        val alpha = sin(w) / (2.0 * 1.414)
        return biquad(x, alpha, 0.0, -alpha, 1.0 + alpha, -2.0 * cos(w), 1.0 - alpha)
    }

    private fun highpass(x: FloatArray, rate: Int, corner: Double): FloatArray {
        val w = 2.0 * PI * corner / rate
        val alpha = sin(w) / (2.0 * 0.707)
        val c = cos(w)
        return biquad(x, (1.0 + c) / 2.0, -(1.0 + c), (1.0 + c) / 2.0, 1.0 + alpha, -2.0 * c, 1.0 - alpha)
    }

    private fun biquad(x: FloatArray, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double): FloatArray {
        val y = FloatArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val v = (b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = x[i].toDouble(); y2 = y1; y1 = v
            y[i] = v.toFloat()
        }
        return y
    }
}
