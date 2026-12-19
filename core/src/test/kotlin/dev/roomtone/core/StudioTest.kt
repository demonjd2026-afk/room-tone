package dev.roomtone.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StudioTest {
    private val fitted = RoomFit.fit(EmulatorBedroom.planes)
    private val source = Point(2.49f, 1.2f, 1.17f)
    private val listener = Point(4.69f, 1.2f, 2.57f)

    @Test fun `the shipped network loads and stays close to the simulator on a room it never saw`() {
        val net = Surrogate.shipped
        assertEquals(5, net.members)
        val guess = net.clarity(fitted.room, source, listener)
        val truth = Acoustics.verdict(fitted.room, source, listener).speechClarity
        assertTrue(abs(guess.clarity - truth) < 1f, "network ${guess.clarity} dB, simulator $truth dB")
        assertTrue(guess.spread >= 0f)
    }

    @Test fun `the features are the count the network was trained on`() {
        assertEquals(Features.COUNT, Features.of(fitted.room, source, listener).size)
    }

    @Test fun `a design is repeatable, verified, and never leaves the room worse`() {
        val brief = Brief(source, listener, panels = 16, keepClear = fitted.keepClear, faces = listOf(Face.WALL_X0, Face.WALL_Z1, Face.CEILING))
        val a = Studio.design(fitted.room, brief)
        val b = Studio.design(fitted.room, brief)
        assertEquals(a.best.patches, b.best.patches)
        // The plan handed back carries the simulator's own numbers, not the network's.
        val again = Designer.plan(fitted.room, a.best.patches, brief)
        assertEquals(again.verdict.speechClarity, a.best.verdict.speechClarity, 1e-4f)
        val u = a.untreated.verdict; val v = a.best.verdict
        assertTrue(v.speechRt < u.speechRt && v.speechClarity > u.speechClarity && v.flutter <= u.flutter)
        assertTrue(Designer.valid(fitted.room, a.best.patches, brief))
        assertTrue(a.best.patches.all { it.face in brief.faces })
        assertEquals(4, a.steps.size)
        assertTrue(a.screened > 20 * (a.checked + a.refined) / 10)
        println("REPORT studio: " + a.steps.joinToString(" | ") { it.agent + ": " + it.text })
    }
}

class PurposeTest {
    private val f = RoomFit.fit(EmulatorBedroom.planes)
    private val source = Point(2.49f, 1.2f, 1.17f)
    private val listener = Point(4.69f, 1.2f, 2.57f)

    @Test fun `what the walls and floor are made of changes the reading`() {
        fun rt(walls: Material, ground: Material) = Acoustics.verdict(RoomFit.fit(EmulatorBedroom.planes, null, walls, ground).room, source, listener).speechRt
        val plain = rt(Material.PLASTER, Material.WOOD_FLOOR)
        println("REPORT materials: plaster and wood %.2f s, brick and tile %.2f s, wood panelling and carpet %.2f s".format(
            plain, rt(Material.BRICK, Material.TILE), rt(Material.WOOD_PANEL, Material.RUG)))
        assertTrue(rt(Material.BRICK, Material.TILE) > plain * 0.98f)
        assertTrue(rt(Material.WOOD_PANEL, Material.RUG) < plain)
    }

    @Test fun `a room for music keeps more of its echo, and the Critic takes surplus panels away`() {
        val speech = Studio.design(f.room, Brief(source, listener, targetRt = 0.5f, panels = 24, keepClear = f.keepClear, support = f.support))
        val music = Studio.design(f.room, Brief(source, listener, targetRt = 0.7f, panels = 24, keepClear = f.keepClear, support = f.support))
        println("REPORT purpose: speech %d panels, %.2f s; music %d panels, %.2f s (took %d away)".format(
            speech.best.patches.size, speech.best.verdict.speechRt, music.best.patches.size, music.best.verdict.speechRt, music.trimmed))
        assertTrue(music.best.patches.size < speech.best.patches.size)
        assertTrue(music.best.verdict.speechRt > speech.best.verdict.speechRt)
        assertTrue(abs(music.best.verdict.speechRt - 0.7f) < 0.12f, "music plan lands at ${music.best.verdict.speechRt} s")
        assertTrue(music.trimmed > 0 && music.steps.last().text.contains("took"))
    }

    @Test fun `a panel's place is given from the corner and the floor`() {
        assertEquals("Far wall: 1.2 m from its left corner, 0.9 m up", Placement.describe(Patch(Face.WALL_Z0, 1.2f, 0.9f, 0.6f, 1.2f, Material.PANEL)))
        assertEquals("Ceiling: 2.0 m from the left wall, 3.5 m from the far wall", Placement.describe(Patch(Face.CEILING, 2f, 3.5f, 0.6f, 1.2f, Material.PANEL)))
    }
}
