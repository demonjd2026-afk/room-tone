package dev.roomtone.core

import kotlin.math.abs
import kotlin.random.Random

/** What the listener wants, and how much treatment they will accept. */
data class Brief(
    val source: Point,
    val listener: Point,
    /** Reverberation time to aim for in the speech bands, seconds. About 0.4 to 0.6 suits speech in a small room. */
    val targetRt: Float = 0.5f,
    val panels: Int = 4,
    val panelWidth: Float = 0.6f,
    val panelHeight: Float = 1.2f,
    /** Places nothing may cover: windows, doors, a shelf. The user's vetoes end up here. */
    val keepClear: List<Patch> = emptyList(),
    val faces: List<Face> = listOf(Face.WALL_X0, Face.WALL_X1, Face.WALL_Z0, Face.WALL_Z1, Face.CEILING),
)

/** A layout the search found, with the evidence for it. */
data class Plan(val patches: List<Patch>, val verdict: Verdict, val score: Float)

/** The outcome of a search: the best plans found, and how the best score moved generation by generation. */
data class SearchResult(val plans: List<Plan>, val untreated: Plan, val bestByGeneration: List<Float>, val evaluations: Int)

/**
 * Scores a treated room against a brief, and searches panel layouts for the best score.
 *
 * The score is a weighted sum; the weights are choices, not physics. Higher is better.
 */
object Designer {
    private const val RT_WEIGHT = 12f
    private const val FLUTTER_WEIGHT = 4f
    private const val GRID = 0.1f

    fun score(v: Verdict, brief: Brief): Float =
        v.speechClarity - RT_WEIGHT * abs(v.speechRt - brief.targetRt) - FLUTTER_WEIGHT * v.flutter

    fun plan(room: Room, patches: List<Patch>, brief: Brief): Plan {
        // Panels go on top of what the room already has (curtains, bedding, windows), never in place of it.
        val verdict = Acoustics.verdict(room.with(room.patches + patches), brief.source, brief.listener)
        return Plan(patches, verdict, score(verdict, brief))
    }

    /** A layout is valid when every patch is on its face, clear of the kept areas, of what is already there, and of the others. */
    fun valid(room: Room, patches: List<Patch>, brief: Brief): Boolean {
        for ((i, p) in patches.withIndex()) {
            val (w, h) = room.faceSize(p.face)
            if (p.u < 0f || p.v < 0f || p.u + p.width > w + 1e-4f || p.v + p.height > h + 1e-4f) return false
            if (brief.keepClear.any { it.overlaps(p) } || room.patches.any { it.overlaps(p) }) return false
            for (j in 0 until i) if (patches[j].overlaps(p)) return false
        }
        return true
    }

    /**
     * An evolutionary search: keep the best layouts, breed and nudge them, repeat. The same [seed] always gives
     * the same result, so a plan shown to the user can be reproduced.
     */
    fun search(room: Room, brief: Brief, seed: Long = 7, population: Int = 40, generations: Int = 30, keep: Int = 3): SearchResult {
        val random = Random(seed)
        var evaluations = 0
        // Layouts are drawn one after another, so the seed fixes them; scoring them is independent work and is shared between cores.
        fun evaluate(layouts: List<List<Patch>>): List<Plan> {
            evaluations += layouts.size
            return layouts.parallelStream().map { plan(room, it, brief) }.collect(java.util.stream.Collectors.toList())
        }

        val untreated = evaluate(listOf(emptyList())).first()
        var pool = evaluate(List(population) { randomLayout(room, brief, random) }).sortedByDescending { it.score }
        val best = mutableListOf(pool.first().score)
        repeat(generations) {
            val parents = pool.take(population / 4)
            val children = evaluate(List(population - parents.size) {
                val a = parents[random.nextInt(parents.size)].patches
                val b = parents[random.nextInt(parents.size)].patches
                mutate(room, brief, cross(room, brief, a, b, random), random)
            })
            pool = (parents + children).sortedByDescending { it.score }
            best += pool.first().score
        }
        val distinct = pool.distinctBy { p -> p.patches.sortedBy { it.hashCode() } }.take(keep)
        return SearchResult(distinct, untreated, best, evaluations)
    }

    private fun randomPatch(room: Room, brief: Brief, random: Random): Patch {
        val face = brief.faces[random.nextInt(brief.faces.size)]
        val (w, h) = room.faceSize(face)
        val u = snap(random.nextFloat() * (w - brief.panelWidth))
        val v = snap(random.nextFloat() * (h - brief.panelHeight))
        return Patch(face, u, v, brief.panelWidth, brief.panelHeight, Material.PANEL)
    }

    private fun randomLayout(room: Room, brief: Brief, random: Random): List<Patch> {
        val out = ArrayList<Patch>()
        var tries = 0
        while (out.size < brief.panels && tries++ < 2000) {
            val p = randomPatch(room, brief, random)
            if (valid(room, out + p, brief)) out += p
        }
        return out
    }

    /** A child takes each panel from one parent or the other; a panel that would clash is placed afresh. */
    private fun cross(room: Room, brief: Brief, a: List<Patch>, b: List<Patch>, random: Random): List<Patch> {
        val out = ArrayList<Patch>()
        for (i in 0 until brief.panels) {
            val pick = (if (random.nextBoolean()) a else b).getOrNull(i)
            if (pick != null && valid(room, out + pick, brief)) out += pick else place(room, brief, out, random)
        }
        return out
    }

    /** Nudges one panel a little, or now and then moves it somewhere new. */
    private fun mutate(room: Room, brief: Brief, layout: List<Patch>, random: Random): List<Patch> {
        if (layout.isEmpty()) return layout
        val i = random.nextInt(layout.size)
        val rest = layout.filterIndexed { j, _ -> j != i }
        repeat(20) {
            val old = layout[i]
            val moved = if (random.nextInt(4) == 0) randomPatch(room, brief, random)
            else old.copy(u = snap(old.u + (random.nextFloat() - 0.5f)), v = snap(old.v + (random.nextFloat() - 0.5f)))
            if (valid(room, rest + moved, brief)) return rest + moved
        }
        return layout
    }

    private fun place(room: Room, brief: Brief, out: MutableList<Patch>, random: Random) {
        repeat(200) {
            val p = randomPatch(room, brief, random)
            if (valid(room, out + p, brief)) { out += p; return }
        }
    }

    private fun snap(x: Float): Float = Math.round(x / GRID) * GRID
}
