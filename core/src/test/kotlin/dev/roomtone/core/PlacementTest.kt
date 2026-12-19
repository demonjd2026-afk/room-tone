package dev.roomtone.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The model must respond to where absorption is, not only to how much there is. */
class PlacementTest {
    private val plaster = Face.entries.associateWith { Material.PLASTER }
    private val bare = Room(5f, 3f, 4f, plaster)
    private val source = Point(1.2f, 1.2f, 1.5f)
    private val listener = Point(3.6f, 1.2f, 2.4f)

    @Test fun `with even absorption Arau-Puchades equals Eyring`() {
        for (band in 0 until Bands.COUNT) assertEquals(Acoustics.eyring(bare, band), Acoustics.arau(bare, band), 2e-3f)
    }

    @Test fun `absorption crowded on one pair of surfaces shortens the decay less than the same area spread out`() {
        fun panel(face: Face, u: Float) = Patch(face, u, 0.5f, 1f, 2f, Material.PANEL)
        val crowded = bare.with(listOf(panel(Face.WALL_Z0, 0.2f), panel(Face.WALL_Z0, 1.4f), panel(Face.WALL_Z1, 0.2f), panel(Face.WALL_Z1, 1.4f)))
        val spread = bare.with(listOf(panel(Face.WALL_Z0, 0.2f), panel(Face.WALL_X0, 0.2f), Patch(Face.CEILING, 0.5f, 0.5f, 2f, 1f, Material.PANEL), panel(Face.WALL_X1, 0.2f)))
        assertEquals(Acoustics.sabine(crowded, 3), Acoustics.sabine(spread, 3), 1e-3f) // the same total absorption
        assertTrue(Acoustics.arau(spread, 3) < Acoustics.arau(crowded, 3))
    }

    @Test fun `the traced response starts with the direct sound and holds the six single bounces`() {
        val r = Acoustics.response(bare, source, listener)
        assertEquals(0, r.taps.first().bounces)
        assertEquals(0f, r.taps.first().delaySeconds, 1e-6f)
        val once = r.taps.filter { it.bounces == 1 }
        val known = Acoustics.arrivals(bare, source, listener).filter { it.via != null }
        assertEquals(6, once.size)
        for (k in known) assertTrue(once.any { abs(it.delaySeconds - k.delaySeconds) < 1e-4f && abs(it.energy[3] - k.energy[3]) < 1e-6f }, "missing ${k.via}")
        assertTrue(r.taps.all { it.delaySeconds <= r.window + 1e-5f })
        assertTrue(r.taps.any { it.bounces >= 3 })
    }

    @Test fun `a path loses energy only where it touches a panel`() {
        // The double bounce off both X walls at source height: cover its landing point on one wall, then elsewhere.
        val r0 = Acoustics.response(bare, source, listener)
        val wholeWall = bare.with(listOf(Patch(Face.WALL_X0, 0f, 0f, 4f, 3f, Material.PANEL)))
        val r1 = Acoustics.response(wholeWall, source, listener)
        for ((a, b) in r0.taps.zip(r1.taps)) {
            assertEquals(a.delaySeconds, b.delaySeconds, 1e-6f)
            assertTrue(b.energy[3] <= a.energy[3] + 1e-9f)
        }
        assertEquals(r0.taps.first().energy[3], r1.taps.first().energy[3], 1e-9f) // the direct sound touches nothing
        assertTrue(r1.taps.count { it.energy[3] < 0.5f * r0.taps[r1.taps.indexOf(it)].energy[3] } > 3)
    }

    @Test fun `equal panel area placed differently gives different clarity and echo time`() {
        val f = RoomFit.fit(EmulatorBedroom.planes)
        val s = Point(2.49f, 1.2f, 1.17f); val l = Point(4.69f, 1.2f, 2.57f)
        val ceiling = List(8) { Patch(Face.CEILING, 0.5f + it * 0.8f, 2f, 0.6f, 1.2f, Material.PANEL) }
        val oneWall = List(8) { Patch(Face.WALL_Z1, 0.3f + it * 0.8f, 1.7f, 0.6f, 1.2f, Material.PANEL) }
        val a = Acoustics.verdict(f.room.with(f.room.patches + ceiling), s, l)
        val b = Acoustics.verdict(f.room.with(f.room.patches + oneWall), s, l)
        println("REPORT placement: ceiling rt=%.3f c=%.2f | one wall rt=%.3f c=%.2f".format(a.speechRt, a.speechClarity, b.speechRt, b.speechClarity))
        assertTrue(abs(a.speechRt - b.speechRt) > 0.01f)
        assertTrue(abs(a.speechClarity - b.speechClarity) > 0.05f)
    }

    @Test fun `the search beats spreading the same panels at random`() {
        val f = RoomFit.fit(EmulatorBedroom.planes)
        val brief = Brief(Point(2.49f, 1.2f, 1.17f), Point(4.69f, 1.2f, 2.57f), panels = 16, keepClear = f.keepClear)
        val t0 = System.currentTimeMillis()
        val found = Designer.search(f.room, brief)
        val ms = System.currentTimeMillis() - t0
        val u = found.untreated.verdict; val b = found.plans.first().verdict
        println("REPORT search16: untreated rt=%.2f c=%.1f fl=%.2f -> rt=%.2f c=%.1f fl=%.2f; first generation best %.2f, final %.2f; %d ms".format(
            u.speechRt, u.speechClarity, u.flutter, b.speechRt, b.speechClarity, b.flutter, found.bestByGeneration.first(), found.bestByGeneration.last(), ms))
        assertTrue(found.bestByGeneration.last() > found.bestByGeneration.first())
    }
}
