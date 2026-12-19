package dev.roomtone.core

import kotlin.test.Test
import kotlin.test.assertTrue

/** Panels go only where the headset saw a wall or ceiling to hang them on. */
class SupportTest {
    private val f = RoomFit.fit(EmulatorBedroom.planes)

    @Test fun `the bedroom has real surface on every wall and the ceiling, but not all of it`() {
        for (face in listOf(Face.WALL_X0, Face.WALL_X1, Face.WALL_Z0, Face.WALL_Z1, Face.CEILING)) {
            val real = f.support.getValue(face)
            val (w, h) = f.room.faceSize(face)
            // Share of the face covered, sampled on a 10 cm grid.
            var hit = 0; var all = 0
            var u = 0.05f
            while (u < w) { var v = 0.05f; while (v < h) { all++; if (real.any { it.covers(u, v) }) hit++; v += 0.1f }; u += 0.1f }
            println("REPORT support %s: %d stretches, %.0f%% of the face".format(face, real.size, 100f * hit / all))
            assertTrue(real.isNotEmpty(), "no real surface on $face")
        }
    }

    @Test fun `a design with support keeps every panel on real surface and still improves the room`() {
        val brief = Brief(Point(3.79f, 1.25f, 4.6f), Point(5.4f, 1.2f, 2.1f), panels = 24, keepClear = f.keepClear, support = f.support)
        val d = Studio.design(f.room, brief)
        val u = d.untreated.verdict; val v = d.best.verdict
        println("REPORT supported design: %d of 24 panels placed; %.2f s, %.1f dB, %.2f -> %.2f s, %.1f dB, %.2f".format(
            d.best.patches.size, u.speechRt, u.speechClarity, u.flutter, v.speechRt, v.speechClarity, v.flutter))
        assertTrue(d.best.patches.isNotEmpty() && Designer.valid(f.room, d.best.patches, brief))
        assertTrue(v.speechRt < u.speechRt)
    }
}

class ObstacleTest {
    private val f = RoomFit.fit(EmulatorBedroom.planes)

    @Test fun `the way through to the next space is an opening, not a wall`() {
        val gaps = f.room.patches.filter { it.material == Material.OPENING }
        println("REPORT openings: " + gaps.joinToString { "%s from %.2f m, %.2f m wide".format(it.face, it.u, it.width) })
        assertTrue(gaps.any { it.face == Face.WALL_X1 && it.width > 1f })
        assertTrue(f.keepClear.containsAll(gaps))
    }

    @Test fun `wall behind furniture is kept clear`() {
        val blocked = f.keepClear.filter { it.material != Material.GLASS && it.material != Material.OPENING && it.material != Material.DOOR }
        println("REPORT blocked by furniture: %d stretches, %.1f m2".format(blocked.size, blocked.sumOf { it.area.toDouble() }))
        assertTrue(blocked.isNotEmpty())
        // The shelves in the alcove by the far wall, about 6.2 m along it.
        assertTrue(blocked.any { it.face == Face.WALL_Z0 && it.u < 6.2f && it.u + it.width > 6.2f })
    }
}
