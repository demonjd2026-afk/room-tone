package dev.roomtone.tools

import dev.roomtone.core.*
import java.io.File
import kotlin.random.Random

/**
 * Writes training data for the clarity network: random rooms, random and deliberately lopsided panel layouts,
 * each with its features and the clarity the full simulator gives. Run with: ./gradlew :core:dataset
 */
object Dataset {
    private val WALLS = listOf(Material.PLASTER, Material.GYPSUM, Material.PLASTER, Material.GLASS)
    private val FLOORS = listOf(Material.WOOD_FLOOR, Material.WOOD_FLOOR, Material.RUG)
    private val SOFT = listOf(Material.CURTAIN, Material.BEDDING, Material.RUG, Material.UPHOLSTERY)

    fun room(r: Random): Room {
        val length = 3f + r.nextFloat() * 9f
        val width = 2.5f + r.nextFloat() * 5.5f
        val height = 2.3f + r.nextFloat() * 1.7f
        val base = Face.entries.associateWith { if (it == Face.FLOOR) FLOORS[r.nextInt(FLOORS.size)] else WALLS[r.nextInt(WALLS.size)] }
        val bare = Room(length, height, width, base)
        val patches = ArrayList<Patch>()
        repeat(r.nextInt(5)) {
            val face = Face.entries[r.nextInt(6)]
            val (w, h) = bare.faceSize(face)
            val pw = (0.6f + r.nextFloat() * 2.4f).coerceAtMost(w); val ph = (0.6f + r.nextFloat() * 1.8f).coerceAtMost(h)
            val p = Patch(face, r.nextFloat() * (w - pw), r.nextFloat() * (h - ph), pw, ph, SOFT[r.nextInt(SOFT.size)])
            if (patches.none { it.overlaps(p) }) patches += p
        }
        val furnishings = List(r.nextInt(8)) { Furnishing(0.3f + r.nextFloat() * 3f, if (r.nextInt(3) == 0) Material.UPHOLSTERY else Material.WOOD_FURNITURE) }
        return bare.copy(patches = patches, furnishings = furnishings)
    }

    fun point(room: Room, r: Random) = Point(
        0.5f + r.nextFloat() * (room.length - 1f), 0.9f + r.nextFloat() * 0.8f, 0.5f + r.nextFloat() * (room.width - 1f))

    /** Panels the way a search might leave them: scattered, or crowded onto a few surfaces, or packed in rows. */
    fun layout(room: Room, source: Point, listener: Point, r: Random): List<Patch> {
        val all = listOf(Face.WALL_X0, Face.WALL_X1, Face.WALL_Z0, Face.WALL_Z1, Face.CEILING)
        val faces = when (r.nextInt(3)) { 0 -> all; 1 -> all.shuffled(r).take(1 + r.nextInt(2)); else -> all.shuffled(r).take(3) }
        val brief = Brief(source, listener, panels = r.nextInt(31), faces = faces)
        if (r.nextInt(4) != 0) return Designer.randomLayout(room, brief, r)
        // Rows: panels side by side from a random start, the shape an optimiser tends towards.
        val out = ArrayList<Patch>()
        var left = brief.panels
        for (face in faces) {
            val (w, h) = room.faceSize(face)
            if (h < 1.2f || w < 0.6f) continue
            var u = r.nextFloat() * (w - 0.6f); val v = r.nextFloat() * (h - 1.2f)
            while (left > 0 && u + 0.6f <= w) {
                val p = Patch(face, u, v, 0.6f, 1.2f, Material.PANEL)
                if (Designer.valid(room, out + p, brief)) { out += p; left-- }
                u += 0.6f
            }
        }
        return out
    }

    @JvmStatic fun main(args: Array<String>) {
        val rows = args.getOrNull(0)?.toInt() ?: 60000
        val out = File(args.getOrNull(1) ?: "build/clarity-dataset.csv")
        out.parentFile.mkdirs()
        // Six layouts per room, so the network sees what moving panels does while everything else stays put.
        val lines = (0 until rows / 6).toList().parallelStream().map { i ->
            val r = Random(1000L + i)
            val room = room(r)
            var s = point(room, r); var l = point(room, r)
            while (s.distanceTo(l) < 1f) { s = point(room, r); l = point(room, r) }
            (0 until 6).joinToString("\n") {
                val treated = room.with(room.patches + layout(room, s, l, r))
                Features.of(treated, s, l).joinToString(",") + "," + Acoustics.verdict(treated, s, l).speechClarity
            }
        }.collect(java.util.stream.Collectors.toList())
        out.writeText(lines.joinToString("\n"))
        println("wrote ${lines.size} rows to $out")
    }
}
