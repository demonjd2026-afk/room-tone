package dev.roomtone.app

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import dev.roomtone.core.Acoustics
import dev.roomtone.core.Brief
import dev.roomtone.core.Designer
import dev.roomtone.core.Patch
import dev.roomtone.core.SearchResult
import dev.roomtone.core.Face
import dev.roomtone.core.Fitted
import dev.roomtone.core.Point
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the fitted room inside the real one: its outline, a speaker, a listener, and the path sound takes
 * from one to the other directly and off each of the six surfaces.
 */
class RoomScene {
    val root = Entity().apply { setName("RoomScene") }
    private val rod = MeshResource.createCylinder(1f, 1f) // unit cylinder along y, sized per line by scale
    private var drawn = false
    private var fitted: Fitted? = null
    private var layout: List<Patch> = emptyList()
    private var panels = Entity().apply { setName("Panels") }

    /**
     * Positions used until the user can place these. The view opens at the world origin looking along -z, so both
     * are set out in front of it: the listener a little to the right, the speaker further away to the left.
     * That the view opens at the origin is an assumption taken from the first capture, not from documentation.
     */
    fun speaker(f: Fitted) = inRoom(f, -1.3f, -3.4f)
    fun listener(f: Fitted) = inRoom(f, 0.9f, -2.0f)

    private fun inRoom(f: Fitted, worldX: Float, worldZ: Float) = Point(
        (worldX - f.origin.x).coerceIn(0.4f, f.room.length - 0.4f), 1.2f, (worldZ - f.origin.z).coerceIn(0.4f, f.room.width - 0.4f))

    fun draw(f: Fitted) {
        if (drawn) return
        drawn = true
        fitted = f
        root.addChild(panels)
        val r = f.room
        fun world(p: Point) = Vector3(f.origin.x + p.x, f.origin.y + p.y, f.origin.z + p.z)

        // The twelve edges of the fitted box.
        val xs = floatArrayOf(0f, r.length); val ys = floatArrayOf(0f, r.height); val zs = floatArrayOf(0f, r.width)
        for (y in ys) for (z in zs) line(world(Point(0f, y, z)), world(Point(r.length, y, z)), OUTLINE, 0.006f)
        for (x in xs) for (z in zs) line(world(Point(x, 0f, z)), world(Point(x, r.height, z)), OUTLINE, 0.006f)
        for (x in xs) for (y in ys) line(world(Point(x, y, 0f)), world(Point(x, y, r.width)), OUTLINE, 0.006f)

        val source = speaker(f)
        val ear = listener(f)
        ball(world(source), 0.09f, SPEAKER)
        ball(world(ear), 0.07f, LISTENER)
        line(world(source), world(ear), DIRECT, 0.006f)
        for (face in Face.entries) {
            val bounce = Acoustics.bouncePoint(r, face, source, ear)
            val colour = PATHS[face.ordinal % PATHS.size]
            line(world(source), world(bounce), colour, 0.004f)
            line(world(bounce), world(ear), colour, 0.004f)
            ball(world(bounce), 0.035f, colour)
        }
        val v = Acoustics.verdict(r, source, ear)
        Log.i("RoomTone", "scene: room %.2f x %.2f x %.2f m at %.2f,%.2f,%.2f; rt=%.2f s clarity=%.1f dB flutter=%.2f".format(
            r.length, r.width, r.height, f.origin.x, f.origin.y, f.origin.z, v.speechRt, v.speechClarity, v.flutter))
        Scan.metrics = Metrics(v.speechRt, v.speechClarity, v.flutter)
        val k1 = 3 // the 1 kHz band
        val paths = Acoustics.arrivals(r, source, ear)
        val direct = paths.first().energy[k1]
        Scan.paths = paths.map { p ->
            val c = p.via?.let { RGB[it.ordinal % RGB.size] } ?: floatArrayOf(1f, 1f, 1f)
            PathRow(NAMES[p.via] ?: "Direct", androidx.compose.ui.graphics.Color(c[0], c[1], c[2], 1f), p.delaySeconds * 1000f,
                10f * kotlin.math.log10(p.energy[k1] / direct))
        }
        Scan.scene = this
        Scan.headline = "%.1f m by %.1f m, %.1f m high".format(r.length, r.width, r.height)
    }

    /**
     * Has the three agents design a layout for this room. Pure arithmetic, safe to run off the main thread.
     * Windows and doors found in the scan are kept clear.
     */
    fun design(panels: Int, banned: Set<Face>): dev.roomtone.core.Design? {
        val f = fitted ?: return null
        val faces = SURFACES.filter { it !in banned }
        if (faces.isEmpty()) return null
        val brief = Brief(source = speaker(f), listener = listener(f), panels = panels, keepClear = f.keepClear, faces = faces)
        return dev.roomtone.core.Studio.design(f.room, brief)
    }

    /** A clap as the model says this room returns it, as it is or with the shown layout added. Off the main thread. */
    fun clap(treated: Boolean): ShortArray? {
        val f = fitted ?: return null
        val room = if (treated) f.room.with(f.room.patches + layout) else f.room
        return Tone.render(room, speaker(f), listener(f))
    }

    /** The room as it is, a pause, then the room with the shown layout. Off the main thread. */
    fun compare(): ShortArray? {
        val before = clap(false) ?: return null
        val after = clap(true) ?: return null
        return Tone.sequence(before, after)
    }

    /** Draws a layout on the walls and ceiling as thin slabs, replacing any layout shown before. Main thread only. */
    fun show(layout: List<Patch>) {
        val f = fitted ?: return
        this.layout = layout
        panels.removeFromParent()
        panels = Entity().apply { setName("Panels") }
        root.addChild(panels)
        val r = f.room
        val t = 0.05f // slab thickness, metres
        for (p in layout) {
            val cu = p.u + p.width / 2f; val cv = p.v + p.height / 2f
            val (centre, size) = when (p.face) {
                Face.FLOOR -> Point(cu, t / 2f, cv) to Vector3(p.width, t, p.height)
                Face.CEILING -> Point(cu, r.height - t / 2f, cv) to Vector3(p.width, t, p.height)
                Face.WALL_X0 -> Point(t / 2f, cv, cu) to Vector3(t, p.height, p.width)
                Face.WALL_X1 -> Point(r.length - t / 2f, cv, cu) to Vector3(t, p.height, p.width)
                Face.WALL_Z0 -> Point(cu, cv, t / 2f) to Vector3(p.width, p.height, t)
                Face.WALL_Z1 -> Point(cu, cv, r.width - t / 2f) to Vector3(p.width, p.height, t)
            }
            val at = Vector3(f.origin.x + centre.x, f.origin.y + centre.y, f.origin.z + centre.z)
            val e = ModelEntity(MeshResource.createBox(size, 0.01f), material(PANEL))
            e.transform().setPosition(at)
            panels.addChild(e)
            // A thin frame, so each panel reads as an object and not as a patch of colour.
            val hx = size.x / 2f; val hy = size.y / 2f; val hz = size.z / 2f
            val corners = when {
                size.x <= size.y && size.x <= size.z -> listOf(Vector3(at.x, at.y - hy, at.z - hz), Vector3(at.x, at.y + hy, at.z - hz), Vector3(at.x, at.y + hy, at.z + hz), Vector3(at.x, at.y - hy, at.z + hz))
                size.y <= size.z -> listOf(Vector3(at.x - hx, at.y, at.z - hz), Vector3(at.x + hx, at.y, at.z - hz), Vector3(at.x + hx, at.y, at.z + hz), Vector3(at.x - hx, at.y, at.z + hz))
                else -> listOf(Vector3(at.x - hx, at.y - hy, at.z), Vector3(at.x + hx, at.y - hy, at.z), Vector3(at.x + hx, at.y + hy, at.z), Vector3(at.x - hx, at.y + hy, at.z))
            }
            for (i in 0 until 4) line(corners[i], corners[(i + 1) % 4], FRAME, 0.005f, panels)
        }
        Log.i("RoomTone", "plan: drew ${layout.size} panels: " + layout.joinToString { "%s %.1f,%.1f".format(it.face, it.u, it.v) })
    }

    private fun material(c: Color4) = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(c) }

    private fun Entity.transform(): TransformComponent =
        components[TransformComponent::class.java] ?: TransformComponent().also { components.set(it) }

    private fun ball(at: Vector3, radius: Float, c: Color4) {
        val e = ModelEntity(MeshResource.createSphere(radius), material(c))
        e.transform().setPosition(at)
        root.addChild(e)
    }

    /** A thin rod from one point to another: the unit cylinder, turned from straight up to the line's direction. */
    private fun line(a: Vector3, b: Vector3, c: Color4, radius: Float, parent: Entity = root) {
        val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
        val length = sqrt(dx * dx + dy * dy + dz * dz)
        if (length < 1e-4f) return
        val ux = dx / length; val uy = dy / length; val uz = dz / length
        // Rotation taking the y axis to (ux, uy, uz): about the axis y x u = (uz, 0, -ux), by the angle acos(uy).
        val axis = sqrt(ux * ux + uz * uz)
        val q = if (axis < 1e-5f) {
            if (uy > 0f) Quat(0f, 0f, 0f, 1f) else Quat(1f, 0f, 0f, 0f)
        } else {
            val half = acos(uy.coerceIn(-1f, 1f)) / 2f
            val s = sin(half) / axis
            Quat(uz * s, 0f, -ux * s, cos(half))
        }
        val e = ModelEntity(rod, material(c))
        e.transform().apply {
            setPosition(Vector3((a.x + b.x) / 2f, (a.y + b.y) / 2f, (a.z + b.z) / 2f))
            setQuaternion(q)
            setScaleVector(Vector3(radius, length, radius))
        }
        parent.addChild(e)
    }

    companion object {
        val PANEL = Color4(0.24f, 0.90f, 1.00f, 0.30f)
        val FRAME = Color4(0.70f, 0.97f, 1.00f, 0.95f)
        /** Where panels may go, in the order the control panel lists them. */
        val SURFACES = listOf(Face.CEILING, Face.WALL_X0, Face.WALL_X1, Face.WALL_Z0, Face.WALL_Z1)
        val SHORT = mapOf(Face.CEILING to "Ceiling", Face.WALL_X0 to "Left", Face.WALL_X1 to "Right", Face.WALL_Z0 to "Far", Face.WALL_Z1 to "Near")
        val NAMES = mapOf(
            Face.FLOOR to "Floor", Face.CEILING to "Ceiling", Face.WALL_X0 to "Left wall",
            Face.WALL_X1 to "Right wall", Face.WALL_Z0 to "Far wall", Face.WALL_Z1 to "Near wall")
        val OUTLINE = Color4(0.24f, 0.90f, 1.00f, 0.9f)
        val SPEAKER = Color4(1.00f, 0.82f, 0.30f, 1f)
        val LISTENER = Color4(1.00f, 1.00f, 1.00f, 1f)
        val DIRECT = Color4(1.00f, 1.00f, 1.00f, 0.95f)
        /** One colour per surface, as red, green, blue. The panel and the rods in the room use the same ones. */
        val RGB = listOf(
            floatArrayOf(0.55f, 0.48f, 1.00f), floatArrayOf(1.00f, 0.36f, 0.66f), floatArrayOf(0.35f, 0.90f, 0.60f),
            floatArrayOf(1.00f, 0.62f, 0.25f), floatArrayOf(0.40f, 0.70f, 1.00f), floatArrayOf(0.95f, 0.90f, 0.40f),
        )
        val PATHS = RGB.map { Color4(it[0], it[1], it[2], 0.9f) }
    }
}
