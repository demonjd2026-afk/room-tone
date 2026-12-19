package dev.roomtone.app

import android.util.Log
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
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
    /** Name tags made by the view; placed beside the speaker and the listener once the room is drawn. */
    var speakerTag: Entity? = null
    var listenerTag: Entity? = null

    /** Takes the tags into the scene and keeps them out of sight until there is something to name. */
    fun adoptTags() {
        for (tag in listOfNotNull(speakerTag, listenerTag)) {
            tag.transform().setPosition(Vector3(0f, -50f, 0f))
            root.addChild(tag)
        }
    }
    private var panels = Entity().apply { setName("Panels") }

    /** Where the wearer's head is in the world and the level direction it faces. */
    class Viewer(val x: Float, val y: Float, val z: Float, val forwardX: Float, val forwardZ: Float)

    /** Set before [draw] when the headset reports its pose; null when it does not. */
    var viewer: Viewer? = null

    /** Where the user has dragged the speaker to, in room coordinates; null while it is where the app first put it. */
    private var moved: Point? = null
    private var grabbedAt: Point? = null
    private var speakerBall: Entity? = null
    /** The speaker's ball and the paths from it: redrawn whenever the speaker moves. */
    private var sound = Entity().apply { setName("Sound") }

    /**
     * The listener is the wearer: the room is judged from where they stand. The speaker is set three metres
     * away, thirty-two degrees to the right of where they face, so it is seen beside the control panel, not through it.
     * Without a reported pose, the view is assumed to open at the origin facing -z, which is how the emulator starts.
     */
    fun listener(f: Fitted): Point {
        val v = viewer ?: return inRoom(f, 0f, 0f, f.origin.y + 1.2f)
        return inRoom(f, v.x, v.z, v.y)
    }

    fun speaker(f: Fitted): Point {
        moved?.let { return it }
        val v = viewer
        val px = v?.x ?: 0f; val pz = v?.z ?: 0f
        var fx = v?.forwardX ?: 0f; var fz = v?.forwardZ ?: -1f
        val n = sqrt(fx * fx + fz * fz)
        if (n < 1e-3f) { fx = 0f; fz = -1f } else { fx /= n; fz /= n }
        // Forward turned 32 degrees to the right (with -z ahead, +x is to the right).
        val c = cos(Math.toRadians(32.0)).toFloat(); val s = sin(Math.toRadians(32.0)).toFloat()
        val dx = fx * c - fz * s; val dz = fx * s + fz * c
        return inRoom(f, px + dx * 3f, pz + dz * 3f, f.origin.y + 1.2f)
    }

    /** A world position brought inside the room, clear of the walls, as a point in the room's own coordinates. */
    private fun inRoom(f: Fitted, worldX: Float, worldZ: Float, worldY: Float) = Point(
        (worldX - f.origin.x).coerceIn(0.4f, f.room.length - 0.4f),
        (worldY - f.origin.y).coerceIn(0.5f, f.room.height - 0.3f),
        (worldZ - f.origin.z).coerceIn(0.4f, f.room.width - 0.4f))

    /** The room's outline. */
    private var frame = Entity().apply { setName("Outline") }

    /** Clears everything drawn, ready for the room to be read again. */
    fun reset() {
        for (group in listOf(frame, sound, panels)) runCatching { group.removeFromParent() }
        frame = Entity().apply { setName("Outline") }
        panels = Entity().apply { setName("Panels") }
        drawn = false; fitted = null; layout = emptyList(); moved = null; grabbedAt = null; speakerBall = null
        speakerTag?.transform()?.setPosition(Vector3(0f, -50f, 0f))
    }

    /** True once a room is drawn. */
    val ready: Boolean get() = fitted != null

    /**
     * The wearer has moved or turned: the room is judged again from where they are now. The speaker stays put.
     */
    fun follow(v: Viewer) {
        if (fitted == null) return
        viewer = v
        refresh()
    }

    fun draw(f: Fitted) {
        if (drawn) return
        drawn = true
        fitted = f
        root.addChild(frame)
        root.addChild(panels)
        val r = f.room
        fun world(p: Point) = Vector3(f.origin.x + p.x, f.origin.y + p.y, f.origin.z + p.z)

        // The twelve edges of the fitted box.
        val xs = floatArrayOf(0f, r.length); val ys = floatArrayOf(0f, r.height); val zs = floatArrayOf(0f, r.width)
        for (y in ys) for (z in zs) line(world(Point(0f, y, z)), world(Point(r.length, y, z)), OUTLINE, 0.006f, frame)
        for (x in xs) for (z in zs) line(world(Point(x, 0f, z)), world(Point(x, r.height, z)), OUTLINE, 0.006f, frame)
        for (x in xs) for (y in ys) line(world(Point(x, y, 0f)), world(Point(x, y, r.width)), OUTLINE, 0.006f, frame)
        // The speaker is set down once, beside the control panel as first seen. After that it stays where it is
        // unless the user carries it, even when they walk about.
        moved = speaker(f)

        refresh()
    }

    /**
     * The user has taken hold of the speaker. Returns how far it is from them along the floor, in metres, and the
     * cosine of the angle between that direction and straight ahead.
     */
    fun grabSpeaker(): Pair<Float, Float> {
        val f = fitted ?: return 3f to 1f
        val at = speaker(f)
        grabbedAt = at
        val ear = listener(f)
        val dx = at.x - ear.x; val dz = at.z - ear.z
        val range = sqrt(dx * dx + dz * dz).coerceAtLeast(0.5f)
        var fx = viewer?.forwardX ?: 0f; var fz = viewer?.forwardZ ?: -1f
        val n = sqrt(fx * fx + fz * fz)
        if (n < 1e-3f) { fx = 0f; fz = -1f } else { fx /= n; fz /= n }
        return range to ((dx * fx + dz * fz) / range)
    }

    /**
     * Moves the held speaker by [right] metres to the wearer's right and [away] metres further from them, at the
     * height it had. It stays inside the room and at least a metre from the listener. Only the ball and its tag
     * follow the hand; the paths and the readings are worked out again on [dropSpeaker].
     */
    fun moveSpeaker(right: Float, away: Float) {
        val f = fitted ?: return
        val start = grabbedAt ?: return
        var fx = viewer?.forwardX ?: 0f; var fz = viewer?.forwardZ ?: -1f
        val n = sqrt(fx * fx + fz * fz)
        if (n < 1e-3f) { fx = 0f; fz = -1f } else { fx /= n; fz /= n }
        val to = Point(
            (start.x + (-fz) * right + fx * away).coerceIn(0.4f, f.room.length - 0.4f), start.y,
            (start.z + fx * right + fz * away).coerceIn(0.4f, f.room.width - 0.4f))
        if (to.distanceTo(listener(f)) < 1f) return
        moved = to
        val at = Vector3(f.origin.x + to.x, f.origin.y + to.y, f.origin.z + to.z)
        speakerBall?.transform()?.setPosition(at)
        speakerTag?.transform()?.setPosition(Vector3(at.x, at.y + 0.34f, at.z))
    }

    /** The user let go: true when the speaker ended up somewhere new, and everything was worked out again. */
    fun dropSpeaker(): Boolean {
        val start = grabbedAt ?: return false
        grabbedAt = null
        val f = fitted ?: return false
        if (speaker(f).distanceTo(start) < 0.05f) return false
        refresh()
        return true
    }

    /** Draws the speaker and its paths for where it stands now, and publishes the readings. */
    private fun refresh() {
        val f = fitted ?: return
        val r = f.room
        fun world(p: Point) = Vector3(f.origin.x + p.x, f.origin.y + p.y, f.origin.z + p.z)
        sound.removeFromParent()
        sound = Entity().apply { setName("Sound") }
        root.addChild(sound)
        val source = speaker(f)
        val ear = listener(f)
        speakerBall = ball(world(source), 0.09f, SPEAKER).also {
            // The speaker can be taken hold of: a generous sphere around it catches the hand.
            it.setName(SPEAKER_NAME)
            it.components.set(InteractableComponent())
            it.components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createSphere(0.2f)), physicsMaterial = PhysicsMaterialResource()))
            it.components.set(HoverEffectComponent())
        }
        speakerTag?.transform()?.apply {
            setPosition(world(Point(source.x, source.y + 0.34f, source.z)))
            setScaleVector(Vector3(TAG_SCALE, TAG_SCALE, TAG_SCALE)) // a panel's natural size is too small to read across a room
        }
        // Paths end short of the listener. The listener is the wearer, and a rod running into the eye fills the view.
        fun short(from: Point): Point {
            val d = from.distanceTo(ear)
            val keep = (STOP_SHORT / d).coerceAtMost(0.5f)
            return Point(ear.x + (from.x - ear.x) * keep, ear.y + (from.y - ear.y) * keep, ear.z + (from.z - ear.z) * keep)
        }
        line(world(source), world(short(source)), DIRECT, 0.006f, sound)
        for (face in Face.entries) {
            val bounce = Acoustics.bouncePoint(r, face, source, ear)
            val colour = PATHS[face.ordinal % PATHS.size]
            line(world(source), world(bounce), colour, 0.004f, sound)
            line(world(bounce), world(short(bounce)), colour, 0.004f, sound)
            ball(world(bounce), 0.035f, colour)
        }
        val v = Acoustics.verdict(r, source, ear)
        Log.i("RoomTone", "scene: room %.2f x %.2f x %.2f m at %.2f,%.2f,%.2f; rt=%.2f s clarity=%.1f dB flutter=%.2f".format(
            r.length, r.width, r.height, f.origin.x, f.origin.y, f.origin.z, v.speechRt, v.speechClarity, v.flutter))
        Scan.metrics = Metrics(v.speechRt, v.speechClarity, v.flutter)
        // A plan already on the walls is judged again from here too, without being redesigned.
        if (layout.isNotEmpty()) Scan.proposal?.let { p ->
            val t = Acoustics.verdict(r.with(r.patches + layout), source, ear)
            Scan.proposal = p.copy(after = Metrics(t.speechRt, t.speechClarity, t.flutter))
        }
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
        val brief = Brief(source = speaker(f), listener = listener(f), targetRt = Scan.use.target, panels = panels,
            keepClear = f.keepClear + Scan.vetoes, faces = faces, support = f.support)
        return dev.roomtone.core.Studio.design(f.room, brief)
    }

    /** A clap as the model says this room returns it, as it is or with the shown layout added. Off the main thread. */
    fun clap(treated: Boolean, echoOnly: Boolean = false): ShortArray? {
        val f = fitted ?: return null
        val room = if (treated) f.room.with(f.room.patches + layout) else f.room
        var fx = viewer?.forwardX ?: 0f; var fz = viewer?.forwardZ ?: -1f
        val n = sqrt(fx * fx + fz * fz)
        if (n < 1e-3f) { fx = 0f; fz = -1f } else { fx /= n; fz /= n }
        return Tone.render(room, speaker(f), listener(f), -fz, fx, echoOnly) // the wearer's right, with -z ahead

    }

    /**
     * The echo alone (see [Tone]) for the room as it is, a pause, then for the room with the shown layout.
     * Off the main thread.
     */
    fun compare(): ShortArray? {
        val before = clap(false, echoOnly = true) ?: return null
        val after = clap(true, echoOnly = true) ?: return null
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
            // Each panel can be pointed at and tapped; its name says which one it is.
            e.setName(PANEL_PREFIX + layout.indexOf(p))
            e.components.set(InteractableComponent())
            e.components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(size)), physicsMaterial = PhysicsMaterialResource()))
            e.components.set(HoverEffectComponent())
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
        // Spots the user has turned down stay marked, so it is plain why nothing goes there.
        for (p in Scan.vetoes) {
            val c = rectangle(r, p).map { Vector3(f.origin.x + it.x, f.origin.y + it.y, f.origin.z + it.z) }
            for (i in 0 until 4) line(c[i], c[(i + 1) % 4], REFUSED, 0.006f, panels)
            line(c[0], c[2], REFUSED, 0.004f, panels)
        }
        Log.i("RoomTone", "plan: drew ${layout.size} panels: " + layout.joinToString { "%s %.1f,%.1f".format(it.face, it.u, it.v) })
    }

    /** The panel the user tapped, by the name its entity carries, or null. */
    fun panelNamed(name: String?): Patch? =
        name?.takeIf { it.startsWith(PANEL_PREFIX) }?.removePrefix(PANEL_PREFIX)?.toIntOrNull()?.let { layout.getOrNull(it) }

    /** The four corners of a patch, a finger's width off its surface, in room coordinates. */
    private fun rectangle(r: dev.roomtone.core.Room, p: Patch): List<Point> {
        val off = 0.03f
        fun at(u: Float, v: Float) = when (p.face) {
            Face.FLOOR -> Point(u, off, v)
            Face.CEILING -> Point(u, r.height - off, v)
            Face.WALL_X0 -> Point(off, v, u)
            Face.WALL_X1 -> Point(r.length - off, v, u)
            Face.WALL_Z0 -> Point(u, v, off)
            Face.WALL_Z1 -> Point(u, v, r.width - off)
        }
        return listOf(at(p.u, p.v), at(p.u + p.width, p.v), at(p.u + p.width, p.v + p.height), at(p.u, p.v + p.height))
    }

    private fun material(c: Color4) = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(c) }

    private fun Entity.transform(): TransformComponent =
        components[TransformComponent::class.java] ?: TransformComponent().also { components.set(it) }

    private fun ball(at: Vector3, radius: Float, c: Color4): Entity {
        val e = ModelEntity(MeshResource.createSphere(radius), material(c))
        e.transform().setPosition(at)
        sound.addChild(e)
        return e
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
        /** How far from the listener the drawn paths stop, metres. */
        const val STOP_SHORT = 1.2f
        const val PANEL_PREFIX = "panel:"
        const val SPEAKER_NAME = "speaker"
        val REFUSED = Color4(1.00f, 0.36f, 0.48f, 0.9f)
        const val TAG_SCALE = 3f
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
