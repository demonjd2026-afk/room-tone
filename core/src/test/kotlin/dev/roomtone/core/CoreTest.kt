package dev.roomtone.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoreTest {
    /** A 5 m by 4 m room, 3 m high, bare plaster everywhere: volume 60, surface 94. */
    private val bare = Room(5f, 3f, 4f, Face.entries.associateWith { Material.PLASTER })
    private val source = Point(1f, 1.2f, 2f)
    private val listener = Point(4f, 1.2f, 2f)
    private val k1 = 3 // the 1 kHz band

    private fun near(expected: Float, actual: Float, tolerance: Float) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected, got $actual")

    @Test fun `volume and surface of the textbook room`() {
        near(60f, bare.volume, 1e-3f); near(94f, bare.surface, 1e-3f)
    }

    @Test fun `Sabine and Eyring match the hand calculation`() {
        // A = 94 * 0.02 = 1.88 sabins; Sabine = 0.161 * 60 / 1.88; Eyring = 0.161 * 60 / (-94 ln 0.98).
        near(5.1383f, Acoustics.sabine(bare, k1), 2e-3f)
        near(5.0867f, Acoustics.eyring(bare, k1), 2e-3f)
    }

    @Test fun `Eyring never exceeds Sabine`() {
        for (band in 0 until Bands.COUNT) assertTrue(Acoustics.eyring(bare, band) <= Acoustics.sabine(bare, band))
    }

    @Test fun `a panel adds exactly its area times the gain in absorption`() {
        val panel = Patch(Face.WALL_Z0, 1f, 0.5f, 0.6f, 1.2f, Material.PANEL)
        val gain = panel.area * (Material.PANEL.absorption(k1) - Material.PLASTER.absorption(k1))
        near(bare.absorptionArea(k1) + gain, bare.with(listOf(panel)).absorptionArea(k1), 1e-4f)
        assertTrue(Acoustics.eyring(bare.with(listOf(panel)), k1) < Acoustics.eyring(bare, k1))
    }

    @Test fun `the floor bounce lands midway and its path has the mirrored length`() {
        val p = Acoustics.bouncePoint(bare, Face.FLOOR, source, listener)
        near(2.5f, p.x, 1e-3f); near(0f, p.y, 1e-3f); near(2f, p.z, 1e-3f)
        val floor = Acoustics.arrivals(bare, source, listener).first { it.via == Face.FLOOR }
        near(sqrt(3f * 3f + 2.4f * 2.4f), floor.distance, 1e-3f)
    }

    @Test fun `the direct sound arrives first and carries the most energy`() {
        val paths = Acoustics.arrivals(bare, source, listener)
        assertEquals(7, paths.size)
        assertEquals(null, paths.first().via)
        assertTrue(paths.all { it.energy[k1] <= paths.first().energy[k1] })
    }

    @Test fun `where a panel sits changes clarity even when the reverberation time is identical`() {
        val onBounce = Patch(Face.WALL_Z0, 2.2f, 0.6f, 0.6f, 1.2f, Material.PANEL)
        val away = onBounce.copy(u = 0f)
        val a = Acoustics.verdict(bare.with(listOf(onBounce)), source, listener)
        val b = Acoustics.verdict(bare.with(listOf(away)), source, listener)
        near(a.rt60[k1], b.rt60[k1], 1e-4f) // same area, same reverberation time
        // In a room this small the side-wall bounce arrives about 6 ms after the direct sound, inside the 50 ms
        // window that counts as useful for speech. Absorbing it removes helpful energy, so clarity is a little
        // lower with the panel on the bounce point than with the same panel elsewhere.
        val wall = Acoustics.arrivals(bare, source, listener).first { it.via == Face.WALL_Z0 }
        assertTrue(wall.delaySeconds < 0.050f)
        assertTrue(a.c50[k1] < b.c50[k1], "on the bounce ${a.c50[k1]} dB, away ${b.c50[k1]} dB")
    }

    @Test fun `more absorption means a shorter decay and clearer speech`() {
        val rug = Patch(Face.FLOOR, 1f, 1f, 3f, 2f, Material.RUG)
        val before = Acoustics.verdict(bare, source, listener)
        val after = Acoustics.verdict(bare.with(listOf(rug)), source, listener)
        assertTrue(after.speechRt < before.speechRt)
        assertTrue(after.speechClarity > before.speechClarity)
    }

    @Test fun `flutter is high between bare facing walls and falls in proportion to what is covered`() {
        val before = Acoustics.flutter(bare, listener)
        assertTrue(before > 0.9f)
        // The worst pair sets the figure, so one treated pair changes nothing while another is still bare.
        val oneWall = bare.with(listOf(Patch(Face.WALL_X1, 0.5f, 0.6f, 3f, 1.4f, Material.PANEL)))
        near(before, Acoustics.flutter(oneWall, listener), 1e-4f)
        // Treat one surface of each pair near the listener and it falls a long way.
        val all = bare.with(listOf(
            Patch(Face.WALL_X1, 0.5f, 0.6f, 3f, 1.4f, Material.PANEL),
            Patch(Face.WALL_Z0, 2.5f, 0.6f, 2.5f, 1.4f, Material.PANEL),
            Patch(Face.CEILING, 2.5f, 0.5f, 2.5f, 3f, Material.PANEL),
        ))
        val after = Acoustics.flutter(all, listener)
        assertTrue(after < 0.35f, "after $after")
        // Half the cover gives roughly half the gain: the figure is continuous, which the search can climb.
        val half = bare.with(listOf(
            Patch(Face.WALL_X1, 0.5f, 0.6f, 1.5f, 1.4f, Material.PANEL),
            Patch(Face.WALL_Z0, 2.5f, 0.6f, 1.25f, 1.4f, Material.PANEL),
            Patch(Face.CEILING, 2.5f, 0.5f, 1.25f, 3f, Material.PANEL),
        ))
        val mid = Acoustics.flutter(half, listener)
        assertTrue(mid < before && mid > after, "before $before, half $mid, all $after")
    }

    private val brief = Brief(source, listener, keepClear = listOf(Patch(Face.WALL_Z1, 1.5f, 0.9f, 2f, 1.3f, Material.GLASS)))

    @Test fun `the search is repeatable and every plan obeys the brief`() {
        val a = Designer.search(bare, brief, seed = 11, population = 24, generations = 12)
        val b = Designer.search(bare, brief, seed = 11, population = 24, generations = 12)
        assertEquals(a.plans.map { it.patches }, b.plans.map { it.patches })
        for (plan in a.plans) {
            assertEquals(brief.panels, plan.patches.size)
            assertTrue(Designer.valid(bare, plan.patches, brief))
        }
    }

    @Test fun `the search beats the untreated room and never gets worse between generations`() {
        val r = Designer.search(bare, brief, seed = 3, population = 24, generations = 12)
        assertTrue(r.plans.first().score > r.untreated.score)
        assertTrue(r.bestByGeneration.zipWithNext().all { (x, y) -> y >= x })
        assertTrue(r.bestByGeneration.last() > r.bestByGeneration.first() - 1e-6f)
    }

    @Test fun `nothing is placed over an area the user asked to keep clear`() {
        val r = Designer.search(bare, brief, seed = 5, population = 24, generations = 8)
        assertTrue(r.plans.all { plan -> plan.patches.none { p -> brief.keepClear.any { it.overlaps(p) } } })
    }
}
