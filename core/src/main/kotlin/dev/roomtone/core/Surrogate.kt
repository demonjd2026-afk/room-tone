package dev.roomtone.core

import kotlin.math.sqrt

/** What the networks say about one layout: their average, and how far apart they are. */
class Guess(val clarity: Float, val spread: Float)

/**
 * A learned stand-in for the slow part of the simulator.
 *
 * Five small networks (two hidden layers of 48 units), each trained on its own resample of rooms the simulator
 * scored, estimate speech clarity from [Features]. They predict the correction to the classical estimate, so an
 * untrained network would still give the textbook answer. Where the five disagree, the estimate is less
 * trustworthy; that disagreement is reported as [Guess.spread] and decides what gets checked by the simulator.
 *
 * Reverberation time and flutter are not learned: the formulas for them are already fast.
 * The weights are plain text, read once, and run as ordinary arithmetic on any processor.
 */
class Surrogate private constructor(
    private val mean: FloatArray, private val std: FloatArray,
    /** Per network, per layer: weights (one row per output unit, flattened) and biases. */
    private val weights: List<List<FloatArray>>, private val biases: List<List<FloatArray>>,
) {
    val members: Int get() = weights.size

    fun clarity(room: Room, source: Point, listener: Point): Guess = guess(Features.of(room, source, listener))

    fun guess(features: FloatArray): Guess {
        val x = FloatArray(features.size) { (features[it] - mean[it]) / std[it] }
        val base = features[features.size - 1] * 10f // the classical estimate, stored as the last feature
        var sum = 0f
        var squares = 0f
        for (m in weights.indices) {
            var a = x
            for (layer in weights[m].indices) {
                val w = weights[m][layer]; val b = biases[m][layer]
                val out = FloatArray(b.size)
                val last = layer == weights[m].size - 1
                for (o in b.indices) {
                    var v = b[o]
                    val row = o * a.size
                    for (i in a.indices) v += w[row + i] * a[i]
                    out[o] = if (last || v > 0f) v else 0f
                }
                a = out
            }
            sum += a[0]; squares += a[0] * a[0]
        }
        val n = weights.size
        val avg = sum / n
        return Guess(base + avg, sqrt(((squares / n) - avg * avg).coerceAtLeast(0f)))
    }

    companion object {
        /** The ensemble shipped with the app. */
        val shipped: Surrogate by lazy {
            val text = Surrogate::class.java.getResourceAsStream("/dev/roomtone/core/clarity.txt")
                ?: error("the clarity network's weights are missing from the build")
            parse(text.bufferedReader().use { it.readText() })
        }

        fun parse(text: String): Surrogate {
            val lines = text.lineSequence().filter { it.isNotBlank() }.iterator()
            fun floats() = lines.next().trim().split(' ').map { it.toFloat() }.toFloatArray()
            val (members, inputs, layers) = lines.next().trim().split(' ').map { it.toInt() }
            val mean = floats(); val std = floats()
            require(mean.size == inputs && inputs == Features.COUNT) { "weights were trained on $inputs features, the app computes ${Features.COUNT}" }
            val weights = ArrayList<List<FloatArray>>(); val biases = ArrayList<List<FloatArray>>()
            repeat(members) {
                val w = ArrayList<FloatArray>(); val b = ArrayList<FloatArray>()
                repeat(layers) {
                    val (ins, outs) = lines.next().trim().split(' ').map { it.toInt() }
                    val wl = floats(); val bl = floats()
                    require(wl.size == ins * outs && bl.size == outs)
                    w += wl; b += bl
                }
                weights += w; biases += b
            }
            return Surrogate(mean, std, weights, biases)
        }
    }
}
