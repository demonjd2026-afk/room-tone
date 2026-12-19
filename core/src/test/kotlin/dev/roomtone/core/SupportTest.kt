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

class OddRoomTest {
    @Test fun `planes reported from head height are raised back to the floor`() {
        // What the emulator sent on one run: everything 1.65 m too low, the head itself at 1.65 m.
        val low = EmulatorBedroom.planes.map { it.copy(centre = it.centre.copy(y = it.centre.y - 1.65f)) }
        val a = RoomFit.fit(EmulatorBedroom.planes)
        val b = RoomFit.fit(RoomFit.level(low, 1.65f))
        assertTrue(kotlin.math.abs(a.origin.y - b.origin.y) < 1e-3f, "floor at ${a.origin.y} and ${b.origin.y}")
        // Planes already at the right height are left alone, and so is everything when the head is not reported.
        assertTrue(RoomFit.level(EmulatorBedroom.planes, 1.65f) === EmulatorBedroom.planes)
        assertTrue(RoomFit.level(low, null) === low)
    }

    @Test fun `a room with no ceiling is open above, and nothing is hung there`() {
        val f = RoomFit.fit(EmulatorBedroom.planes.filter { it.label != "CEILING" })
        assertTrue(f.room.base.getValue(Face.CEILING) == Material.OPEN_SKY)
        assertTrue(f.support.getValue(Face.CEILING).isEmpty())
        assertTrue(f.room.height in 2.2f..8f)
        val brief = Brief(Point(3.5f, 1.25f, 4.3f), Point(5.2f, 1.2f, 2f), panels = 8, keepClear = f.keepClear, support = f.support)
        val d = Studio.design(f.room, brief)
        assertTrue(d.best.patches.none { it.face == Face.CEILING })
        println("REPORT open room: %.2f m tall, echo %.2f s -> %.2f s with %d panels".format(f.room.height, d.untreated.verdict.speechRt, d.best.verdict.speechRt, d.best.patches.size))
    }
}

/** The emulator's other two scenes, from planes the app logged, with the wearer at the scene's starting point. */
class OtherRoomsTest {
    private val start = Point(0f, 1.65f, 0f)

    @Test fun `the living room is the space the wearer is in, under the ceiling over them`() {
        val f = RoomFit.fit(EmulatorLivingRoom.planes, start)
        println("REPORT living room: %.2f x %.2f, %.2f high; %d openings, %d kept clear".format(f.room.length, f.room.width, f.room.height,
            f.room.patches.count { it.material == Material.OPENING }, f.keepClear.size))
        // The ceiling over the starting point is at 3.18 m and the floor at 0.15 m; a lower ceiling covers the next space.
        assertTrue(kotlin.math.abs(f.room.height - 3.03f) < 0.05f, "height ${f.room.height}")
        assertTrue(f.room.contains(Point(start.x - f.origin.x, 1.5f, start.z - f.origin.z)))
        assertTrue(f.room.patches.none { it.material == Material.OPEN_SKY })
        val ear = Point(start.x - f.origin.x, 1.5f, start.z - f.origin.z)
        val source = Point((ear.x + 1.6f).coerceAtMost(f.room.length - 0.4f), 1.2f, (ear.z - 2.5f).coerceAtLeast(0.4f))
        val d = Studio.design(f.room, Brief(source, ear, panels = 16, keepClear = f.keepClear, support = f.support))
        val u = d.untreated.verdict; val v = d.best.verdict
        println("REPORT living room: %.2f s, %.1f dB, %.2f -> %.2f s, %.1f dB, %.2f with %d panels on %s".format(u.speechRt, u.speechClarity, u.flutter,
            v.speechRt, v.speechClarity, v.flutter, d.best.patches.size, d.best.patches.groupingBy { it.face }.eachCount()))
        assertTrue(v.speechRt < u.speechRt)
        assertTrue(d.best.patches.any { it.face != Face.CEILING }, "no wall in a room with walls took a panel")
    }

    @Test fun `the hall is open to the sky down its middle`() {
        val f = RoomFit.fit(EmulatorHall.planes, start)
        val sky = f.room.patches.filter { it.material == Material.OPEN_SKY }
        println("REPORT hall: %.2f x %.2f, %.2f high; open sky %.0f m2 of %.0f m2 in %d strips".format(f.room.length, f.room.width, f.room.height,
            sky.sumOf { it.area.toDouble() }, f.room.faceArea(Face.CEILING), sky.size))
        assertTrue(sky.isNotEmpty())
        // The wearer stands under the opening.
        assertTrue(sky.any { it.covers(start.x - f.origin.x, start.z - f.origin.z) })
        val ear = Point(start.x - f.origin.x, 0.95f, start.z - f.origin.z)
        val v = Acoustics.verdict(f.room, Point(ear.x + 1.6f, 1.2f, ear.z - 2.5f), ear)
        println("REPORT hall: echo %.2f s, clarity %.1f dB".format(v.speechRt, v.speechClarity))
        for (i in f.room.patches.indices) for (j in 0 until i) assertTrue(!f.room.patches[i].overlaps(f.room.patches[j]))
    }
}
