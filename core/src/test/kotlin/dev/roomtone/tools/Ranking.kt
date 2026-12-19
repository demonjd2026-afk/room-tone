package dev.roomtone.tools

import dev.roomtone.core.*
import kotlin.random.Random

/** Within one room, does the network order layouts the way the simulator does? Run with: ./gradlew :core:ranking */
object Ranking {
    fun spearman(a: FloatArray, b: FloatArray): Double {
        fun ranks(x: FloatArray): DoubleArray { val idx = x.indices.sortedBy { x[it] }; val r = DoubleArray(x.size); idx.forEachIndexed { k, i -> r[i] = k.toDouble() }; return r }
        val ra = ranks(a); val rb = ranks(b); val n = a.size
        val ma = ra.average(); val mb = rb.average()
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in 0 until n) { num += (ra[i] - ma) * (rb[i] - mb); da += (ra[i] - ma) * (ra[i] - ma); db += (rb[i] - mb) * (rb[i] - mb) }
        return num / Math.sqrt(da * db)
    }

    @JvmStatic fun main(args: Array<String>) {
        val net = Surrogate.shipped
        var sNet = 0.0; var sBarron = 0.0; var mae = 0.0; var rooms = 0
        var tNet = 0L; var tSim = 0L
        for (seed in 0 until 30) {
            val r = Random(900000L + seed)
            val room = Dataset.room(r)
            var s = Dataset.point(room, r); var l = Dataset.point(room, r)
            while (s.distanceTo(l) < 1f) { s = Dataset.point(room, r); l = Dataset.point(room, r) }
            val brief = Brief(s, l, panels = 16)
            val layouts = List(120) { Designer.randomLayout(room, brief, r) }.filter { it.size == 16 }
            if (layouts.size < 60) continue
            val treated = layouts.map { room.with(room.patches + it) }
            var t = System.nanoTime(); val truth = FloatArray(treated.size) { Acoustics.verdict(treated[it], s, l).speechClarity }; tSim += System.nanoTime() - t
            t = System.nanoTime(); val guess = FloatArray(treated.size) { net.clarity(treated[it], s, l).clarity }; tNet += System.nanoTime() - t
            val barron = FloatArray(treated.size) { Features.barron(treated[it], s, l) }
            sNet += spearman(truth, guess); sBarron += spearman(truth, barron); rooms++
            mae += truth.indices.sumOf { Math.abs(truth[it] - guess[it]).toDouble() } / truth.size
        }
        println("RANKING rooms=%d  same 16 panels moved around: rank agreement with the simulator, network %.2f, classical formula %.2f; network error %.2f dB".format(rooms, sNet / rooms, sBarron / rooms, mae / rooms))
        println("RANKING time per layout: simulator %.2f ms, network %.3f ms (%.0f times faster)".format(tSim / 1e6 / (rooms * 120), tNet / 1e6 / (rooms * 120), tSim.toDouble() / tNet))
    }
}
