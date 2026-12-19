package dev.roomtone.tools

import dev.roomtone.core.*
import kotlin.random.Random

/**
 * The three-agent design against the plain physics search, on rooms neither has seen.
 * Both are judged by the full simulator's score of their final plan, with every panel left in place: the Critic's
 * removal of surplus panels is switched off, since the plain search has no such step. Run with: ./gradlew :core:harness
 */
object Harness {
    @JvmStatic fun main(args: Array<String>) {
        Surrogate.shipped // load before timing
        val cases = ArrayList<Triple<String, Room, Brief>>()
        val bedroom = RoomFit.fit(EmulatorBedroom.planes)
        cases += Triple("emulator bedroom", bedroom.room, Brief(Point(2.49f, 1.2f, 1.17f), Point(4.69f, 1.2f, 2.57f), panels = 16, keepClear = bedroom.keepClear))
        for (seed in 0 until 20) {
            val r = Random(700000L + seed)
            val room = Dataset.room(r)
            var s = Dataset.point(room, r); var l = Dataset.point(room, r)
            while (s.distanceTo(l) < 1f) { s = Dataset.point(room, r); l = Dataset.point(room, r) }
            cases += Triple("random room $seed", room, Brief(s, l, panels = 8 + 4 * (seed % 4)))
        }
        var wins = 0; var ties = 0; var tA = 0L; var tB = 0L; var gain = 0.0; var simA = 0; var err = 0.0
        for ((name, room, brief) in cases) {
            var t = System.nanoTime(); val a = Studio.design(room, brief, trim = false); val msA = (System.nanoTime() - t) / 1_000_000
            t = System.nanoTime(); val b = Designer.search(room, brief); val msB = (System.nanoTime() - t) / 1_000_000
            val sa = a.best.score; val sb = b.plans.first().score
            if (sa > sb + 0.02f) wins++ else if (sa >= sb - 0.02f) ties++
            tA += msA; tB += msB; gain += sa - sb; simA += 1 + a.checked + a.refined; err += a.modelError
            println("HARNESS %-18s agents %.2f in %4d ms | physics search %.2f in %4d ms | untreated %.2f".format(name, sa, msA, sb, msB, a.untreated.score))
        }
        val n = cases.size
        println("HARNESS summary: %d rooms; agents better in %d, level in %d, worse in %d; mean score difference %+.2f".format(n, wins, ties, n - wins - ties, gain / n))
        println("HARNESS summary: mean time agents %d ms, physics search %d ms; simulator runs per design: agents %d, physics search 941; learned model error %.2f dB".format(tA / n, tB / n, simA / n, err / n))
    }
}
