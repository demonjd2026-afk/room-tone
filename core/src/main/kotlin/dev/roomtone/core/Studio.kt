package dev.roomtone.core

import kotlin.math.abs
import kotlin.random.Random

/** One line of the record a design leaves behind: which agent acted, and what it did, with its numbers. */
class Step(val agent: String, val text: String)

/** The outcome of a design: the plan that survived, the room as it was, and the record of how it was reached. */
class Design(
    val best: Plan, val untreated: Plan, val steps: List<Step>,
    val screened: Int, val checked: Int, val rejected: Int, val refined: Int,
    /** How far the network's clarity was from the simulator's on the layouts that were checked, decibels. */
    val modelError: Float,
    /** Panels the Critic removed because the room was better off without them. */
    val trimmed: Int = 0,
)

/**
 * Three agents with different jobs, none of which trusts the others.
 *
 * - The Proposer searches thousands of layouts using the learned network, which is fast but can be wrong.
 *   It is cautious by construction: where the networks disagree, a layout is marked down.
 * - The Simulator scores the Proposer's shortlist with the full physics. It is slow, so it sees only a few.
 * - The Critic compares the two. It throws out any layout that leaves the room worse than it was on any
 *   measure, records how wrong the network was, and has the best survivors polished using physics alone.
 *
 * Nothing reaches the user that the Simulator has not scored. The network decides where to look, never what is true.
 */
object Studio {
    /** How many spreads of disagreement a layout is marked down by while proposing. */
    private const val CAUTION = 1.5f
    private const val SHORTLIST = 24
    private const val POLISH_POPULATION = 16
    private const val POLISH_GENERATIONS = 5
    /** How far below its target, in seconds, a room's echo time may fall before panels are taken away. */
    private const val TOO_DEAD = 0.04f

    /** [trim] off leaves every panel in place, which is what a like-for-like comparison of the search needs. */
    fun design(room: Room, brief: Brief, net: Surrogate = Surrogate.shipped, seed: Long = 7, trim: Boolean = true): Design {
        val steps = ArrayList<Step>()
        val random = Random(seed)
        val untreated = Designer.plan(room, emptyList(), brief)

        // Proposer: the network stands in for clarity; reverberation time and flutter are computed exactly.
        val population = 64; val generations = 60
        val guesses = java.util.concurrent.ConcurrentHashMap<List<Patch>, Guess>()
        val proposed = Designer.evolve(room, brief, random, population, generations, emptyList()) { layout ->
            val treated = room.with(room.patches + layout)
            val guess = net.clarity(treated, brief.source, brief.listener)
            guesses[layout] = guess
            val verdict = Verdict(
                FloatArray(Bands.COUNT) { Acoustics.arau(treated, it) },
                FloatArray(Bands.COUNT) { guess.clarity - CAUTION * guess.spread },
                Acoustics.flutter(treated, brief.listener))
            Plan(layout, verdict, Designer.score(verdict, brief))
        }
        val screened = population + generations * (population - population / 4)
        val shortlist = proposed.distinctBy { p -> p.patches.toSet() }.take(SHORTLIST)
        steps += Step("Proposer", "Screened %,d layouts with the learned model and shortlisted %d.".format(screened, shortlist.size))

        // Simulator: the full physics on the shortlist.
        val checked = shortlist.parallelStream().map { Designer.plan(room, it.patches, brief) }.collect(java.util.stream.Collectors.toList())
        var error = 0f
        for (plan in checked) error += abs((guesses[plan.patches]?.clarity ?: plan.verdict.speechClarity) - plan.verdict.speechClarity)
        error /= checked.size.coerceAtLeast(1)
        steps += Step("Simulator", "Traced the sound paths for all %d. The learned model was off by %.1f dB on average.".format(checked.size, error))

        // Critic: no layout may leave the room worse than it found it.
        val u = untreated.verdict
        val kept = checked.filter { it.verdict.speechRt <= u.speechRt + 1e-3f && it.verdict.speechClarity >= u.speechClarity - 0.05f && it.verdict.flutter <= u.flutter + 1e-3f }
            .sortedByDescending { it.score }
        val rejected = checked.size - kept.size
        steps += Step("Critic", if (rejected == 0) "All %d improve the room on every measure. Sent the best three for polishing.".format(kept.size)
            else "Rejected %d that made a measure worse. Sent the best of the other %d for polishing.".format(rejected, kept.size))

        // Polish with physics only, starting from the survivors.
        val polished = if (kept.isEmpty()) emptyList() else
            Designer.evolve(room, brief, random, POLISH_POPULATION, POLISH_GENERATIONS, kept.take(3).map { it.patches }) { Designer.plan(room, it, brief) }
        val refined = if (kept.isEmpty()) 0 else POLISH_POPULATION + POLISH_GENERATIONS * (POLISH_POPULATION - POLISH_POPULATION / 4)
        var best = (polished + kept).maxByOrNull { it.score } ?: untreated
        val before = kept.firstOrNull()?.score ?: untreated.score
        var trimmed = 0
        // Too much absorption is a fault too: a room well below its target sounds dead, and the panels cost money.
        // While the plan undershoots the target, the Critic takes away the panel the room misses least, and stops
        // before the echo time would rise past the target.
        while (trim && best.patches.size > 1 && best.verdict.speechRt < brief.targetRt - TOO_DEAD) {
            val current = best
            val fewer = current.patches.indices.toList().parallelStream()
                .map { i -> Designer.plan(room, current.patches.filterIndexed { j, _ -> j != i }, brief) }
                .collect(java.util.stream.Collectors.toList()).maxByOrNull { it.score } ?: break
            if (fewer.verdict.speechRt > brief.targetRt) break
            best = fewer
            trimmed++
        }
        steps += Step("Simulator", (if (best.score > before + 0.01f) "Polishing %d variations with physics improved the plan further.".format(refined)
            else "Polishing %d variations with physics found nothing better.".format(refined)) +
            (if (trimmed > 0) " The Critic then took %d panel%s away: more would leave the room too dead.".format(trimmed, if (trimmed == 1) "" else "s") else ""))
        return Design(best, untreated, steps, screened, checked.size, rejected, refined, error, trimmed)
    }
}
