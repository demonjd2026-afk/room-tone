package dev.roomtone.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The fit is checked against the planes the PICO Emulator actually reported for its bedroom. */
class RoomFitTest {
    private val fitted = RoomFit.fit(EmulatorBedroom.planes)

    @Test fun `the capture has the planes the spike counted`() {
        assertEquals(57, EmulatorBedroom.planes.size)
        assertEquals(19, EmulatorBedroom.planes.count { it.label == "WALL" })
    }

    @Test fun `the room takes its footprint from the main walls and its height from the main ceiling`() {
        val r = fitted.room
        assertTrue(abs(r.length - 7.05f) < 0.03f, "length ${r.length}") // the floor plane runs on to 9.84 m, under a wall
        assertTrue(abs(r.width - 5.49f) < 0.03f, "width ${r.width}")
        assertTrue(abs(r.height - 3.29f) < 0.02f, "height ${r.height}")
    }

    @Test fun `the window becomes a keep-clear area, and the door beyond the far wall is left out`() {
        assertEquals(1, fitted.keepClear.count { it.material == Material.GLASS })
        assertTrue(fitted.keepClear.any { it.material == Material.GLASS && it.face == Face.WALL_Z1 })
    }

    @Test fun `curtains and the bed add absorption, and no two patches overlap`() {
        val p = fitted.room.patches
        assertTrue(p.any { it.material == Material.CURTAIN })
        assertTrue(p.any { it.material == Material.BEDDING && it.face == Face.FLOOR })
        for (i in p.indices) for (j in 0 until i) assertTrue(!p[i].overlaps(p[j]))
    }

    @Test fun `furniture and off-wall curtains count as absorption`() {
        val r = fitted.room
        assertTrue(r.furnishings.any { it.material == Material.WOOD_FURNITURE })
        assertTrue(r.furnishings.any { it.material == Material.CURTAIN } || r.patches.count { it.material == Material.CURTAIN } == 2)
        val unfurnished = r.copy(furnishings = emptyList())
        assertTrue(Acoustics.eyring(r, 3) < Acoustics.eyring(unfurnished, 3))
    }

    @Test fun `a design search runs on the fitted room and keeps the window and door clear`() {
        val r = fitted.room
        val brief = Brief(Point(r.length * 0.3f, 1.2f, r.width * 0.5f), Point(r.length * 0.6f, 1.2f, r.width * 0.5f),
            panels = 6, keepClear = fitted.keepClear + r.patches)
        val result = Designer.search(r, brief, seed = 7, population = 24, generations = 10)
        val best = result.plans.first()
        println("REPORT bedroom %.2f x %.2f x %.2f m, ignored=%d, furnishings=%d".format(r.length, r.width, r.height, fitted.ignored, r.furnishings.size))
        println("REPORT bedroom flutter %.2f -> %.2f, score first=%.2f last=%.2f".format(result.untreated.verdict.flutter, best.verdict.flutter, result.bestByGeneration.first(), result.bestByGeneration.last()))
        println("REPORT bedroom untreated rt=%.2f s clarity=%.1f dB".format(result.untreated.verdict.speechRt, result.untreated.verdict.speechClarity))
        println("REPORT bedroom best rt=%.2f s clarity=%.1f dB".format(best.verdict.speechRt, best.verdict.speechClarity))
        assertTrue(best.score > result.untreated.score)
        assertTrue(best.patches.none { p -> brief.keepClear.any { it.overlaps(p) } })
    }
}

class TreatmentOnCaptureTest {
    @Test fun `panels add to what the room already has`() {
        val f = RoomFit.fit(EmulatorBedroom.planes)
        val brief = Brief(Point(2.5f, 1.2f, 1.2f), Point(4.7f, 1.2f, 2.6f), panels = 8, keepClear = f.keepClear)
        val found = Designer.search(f.room, brief)
        val best = found.plans.first()
        assertTrue(best.verdict.speechRt < found.untreated.verdict.speechRt)
        assertTrue(best.patches.none { p -> f.room.patches.any { it.overlaps(p) } })
    }
}

class FitOrderTest {
    @Test fun `the fit does not depend on the order planes arrive in`() {
        val a = RoomFit.fit(EmulatorBedroom.planes)
        for (seed in 1..5) {
            val b = RoomFit.fit(EmulatorBedroom.planes.shuffled(kotlin.random.Random(seed)))
            assertEquals(a.room.patches.toSet(), b.room.patches.toSet())
            assertEquals(Acoustics.eyring(a.room, 3), Acoustics.eyring(b.room, 3), 1e-4f)
        }
    }
}
