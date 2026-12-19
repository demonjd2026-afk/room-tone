package dev.roomtone.core

import kotlin.test.Test

/** Prints one worked example, so the numbers quoted in the README can be regenerated. */
class ReportTest {
    @Test fun `worked example`() {
        val room = Room(5f, 3f, 4f, mapOf(
            Face.FLOOR to Material.WOOD_FLOOR, Face.CEILING to Material.PLASTER, Face.WALL_X0 to Material.GYPSUM,
            Face.WALL_X1 to Material.GYPSUM, Face.WALL_Z0 to Material.GYPSUM, Face.WALL_Z1 to Material.GYPSUM))
        val brief = Brief(Point(1f, 1.2f, 2f), Point(4f, 1.2f, 2f), panels = 6,
            keepClear = listOf(Patch(Face.WALL_Z1, 1.5f, 0.9f, 2f, 1.3f, Material.GLASS)))
        val r = Designer.search(room, brief, seed = 7)
        fun line(tag: String, p: Plan) = println("REPORT $tag rt=%.2f s clarity=%.1f dB flutter=%.2f score=%.2f".format(p.verdict.speechRt, p.verdict.speechClarity, p.verdict.flutter, p.score))
        line("untreated", r.untreated); r.plans.forEachIndexed { i, p -> line("plan${i + 1}", p) }
        println("REPORT evaluations=${r.evaluations} first=%.2f last=%.2f".format(r.bestByGeneration.first(), r.bestByGeneration.last()))
        r.plans.first().patches.forEach { println("REPORT panel ${it.face} u=%.1f v=%.1f".format(it.u, it.v)) }
    }
}
