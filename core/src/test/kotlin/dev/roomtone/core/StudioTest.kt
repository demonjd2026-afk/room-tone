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
