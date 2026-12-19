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

    /** Positions used until the user can place these: the speaker 30% and the listener 60% along the room. */
    fun speaker(f: Fitted) = Point(f.room.length * 0.3f, 1.2f, f.room.width * 0.5f)
    fun listener(f: Fitted) = Point(f.room.length * 0.6f, 1.2f, f.room.width * 0.5f)

    fun draw(f: Fitted) {
        if (drawn) return
        drawn = true
        val r = f.room
        fun world(p: Point) = Vector3(f.origin.x + p.x, f.origin.y + p.y, f.origin.z + p.z)

        // The twelve edges of the fitted box.
        val xs = floatArrayOf(0f, r.length); val ys = floatArrayOf(0f, r.height); val zs = floatArrayOf(0f, r.width)
        for (y in ys) for (z in zs) line(world(Point(0f, y, z)), world(Point(r.length, y, z)), OUTLINE, 0.012f)
        for (x in xs) for (z in zs) line(world(Point(x, 0f, z)), world(Point(x, r.height, z)), OUTLINE, 0.012f)
        for (x in xs) for (y in ys) line(world(Point(x, y, 0f)), world(Point(x, y, r.width)), OUTLINE, 0.012f)

        val source = speaker(f)
        val ear = listener(f)
        ball(world(source), 0.09f, SPEAKER)
        ball(world(ear), 0.07f, LISTENER)
        line(world(source), world(ear), DIRECT, 0.014f)
        for (face in Face.entries) {
            val bounce = Acoustics.bouncePoint(r, face, source, ear)
            val colour = PATHS[face.ordinal % PATHS.size]
            line(world(source), world(bounce), colour, 0.008f)
            line(world(bounce), world(ear), colour, 0.008f)
            ball(world(bounce), 0.04f, colour)
        }
        val v = Acoustics.verdict(r, source, ear)
        Log.i("RoomTone", "scene: room %.2f x %.2f x %.2f m at %.2f,%.2f,%.2f; rt=%.2f s clarity=%.1f dB flutter=%.2f".format(
            r.length, r.width, r.height, f.origin.x, f.origin.y, f.origin.z, v.speechRt, v.speechClarity, v.flutter))
        Scan.verdict = "Reverberation %.2f s   Speech clarity %.1f dB   Flutter %.2f".format(v.speechRt, v.speechClarity, v.flutter)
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
    private fun line(a: Vector3, b: Vector3, c: Color4, radius: Float) {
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
        root.addChild(e)
    }

    private companion object {
        val OUTLINE = Color4(0.24f, 0.90f, 1.00f, 0.9f)
        val SPEAKER = Color4(1.00f, 0.82f, 0.30f, 1f)
        val LISTENER = Color4(1.00f, 1.00f, 1.00f, 1f)
        val DIRECT = Color4(1.00f, 1.00f, 1.00f, 0.95f)
        val PATHS = listOf(
            Color4(0.55f, 0.48f, 1.00f, 0.9f), Color4(1.00f, 0.36f, 0.66f, 0.9f), Color4(0.35f, 0.90f, 0.60f, 0.9f),
            Color4(1.00f, 0.62f, 0.25f, 0.9f), Color4(0.40f, 0.70f, 1.00f, 0.9f), Color4(0.95f, 0.90f, 0.40f, 0.9f),
        )
    }
}
