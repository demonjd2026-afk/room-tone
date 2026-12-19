package dev.roomtone.app

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.math.*
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.plane.PlaneAnchor
import com.pico.spatial.sense.plane.PlaneTrackingManager
import com.pico.spatial.ui.design.*
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val ROOM_STAGE = "room-stage"
private const val TAG = "RoomTone"

/** What the room scan has found so far. Shared so the launcher window, which is always in view, can show it. */
object Scan {
    val planes = mutableStateMapOf<String, String>()
    var status by mutableStateOf("Not started")
    var updates by mutableIntStateOf(0)
    var verdict by mutableStateOf("")
    var headline by mutableStateOf("See how this room treats sound, then improve it.")
    var metrics by mutableStateOf<Metrics?>(null)
    var paths by mutableStateOf<List<PathRow>>(emptyList())
    var scene: RoomScene? = null
    var searching by mutableStateOf(false)
    /** How many panels the user is willing to hang. */
    var panels by mutableStateOf(16)
    /** Surfaces the user has said to keep clear of panels. */
    var banned by mutableStateOf<Set<dev.roomtone.core.Face>>(emptySet())
    var proposal by mutableStateOf<Proposal?>(null)
    /** The reported planes in the form the acoustics core reads. */
    val found = ArrayList<dev.roomtone.core.Plane>()
}

/** The three numbers the panel leads with. */
data class Metrics(val rt: Float, val clarity: Float, val flutter: Float)

/** A layout the search settled on: the numbers after it, where the panels went, and how many layouts were tried. */
data class Proposal(val after: Metrics, val placed: Map<dev.roomtone.core.Face, Int>, val tried: Int, val panels: Int)

/** Any value as short text: arrays and lists by size and first items, so an unknown type still prints usefully. */
private fun brief(v: Any?): String = when (v) {
    null -> "null"
    is FloatArray -> "float[${v.size}] ${v.take(12)}"
    is IntArray -> "int[${v.size}] ${v.take(12)}"
    is ShortArray -> "short[${v.size}] ${v.take(12)}"
    is Array<*> -> "array[${v.size}] ${v.take(4)}"
    is Collection<*> -> "list[${v.size}] ${v.take(4)}"
    else -> v.toString()
}

/** Feasibility spike: which planes, with which labels, does the system report for this room? Can the app play sound? */
fun mainApp(scope: SpatialAppScope) = with(scope) {
    DefaultWindowContainer {
        PicoTheme { Console() }
    }
    Stage(id = ROOM_STAGE, immersion = Immersion(default = 0)) {
        PicoTheme { RoomStage() }
    }
}

@Composable
private fun RoomStage() {
    val nav = LocalSpatialNavigator.current
    val ui = rememberCoroutineScope()
    val planes = Scan.planes
    val scene = remember { RoomScene() }
    var described by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        Log.i(TAG, "stage: composed, tracking state ${runCatching { PlaneTrackingManager.state }.getOrNull()}")
        val subscription = PlaneTrackingManager.subscribeAnchorUpdate { update ->
            if (update.event == AnchorUpdate.Event.REMOVED) return@subscribeAnchorUpdate
            val anchor: PlaneAnchor = update.anchor
            Scan.updates += 1
            val p = anchor.transform.position
            val key = "${anchor.semantics} @ ${"%.1f".format(p.x)}, ${"%.1f".format(p.y)}, ${"%.1f".format(p.z)}"
            if (planes.put(key, anchor.semantics.toString()) == null) {
                // Each plane is a rectangle given as four corners around its centre; the axis with no extent is the one it faces.
                val hx = anchor.vertices.maxOf { kotlin.math.abs(it.x) }
                val hy = anchor.vertices.maxOf { kotlin.math.abs(it.y) }
                val hz = anchor.vertices.maxOf { kotlin.math.abs(it.z) }
                val facing = if (hx <= hy && hx <= hz) dev.roomtone.core.Axis.X else if (hy <= hz) dev.roomtone.core.Axis.Y else dev.roomtone.core.Axis.Z
                Scan.found += dev.roomtone.core.Plane(anchor.semantics.toString(), dev.roomtone.core.Point(p.x, p.y, p.z), facing, hx, hy, hz)
                Log.i(TAG, "plane: $key :: $anchor")
                Log.i(TAG, "geom: ${anchor.semantics} id=${anchor.anchorUUID} pos=${p.x},${p.y},${p.z} box=${brief(anchor.boundingBoxSize)} " +
                    "orientation=${brief(anchor.planeOrientation)} vertices=${brief(anchor.vertices)} indices=${brief(anchor.indices)}")
            }
            if (!described) {
                described = true
                // What else does a plane carry (size, outline, id)? Listed once so the next step can use it.
                Log.i(TAG, "PlaneAnchor members: " + anchor.javaClass.methods.map { it.name }.distinct().sorted().joinToString())
            }
            Scan.status = "Tracking: ${PlaneTrackingManager.state}"
        }
        runCatching { PlaneTrackingManager.start() }
            .onSuccess { Log.i(TAG, "plane tracking started") }
            .onFailure { Scan.status = "Plane tracking failed: ${it.message}"; Log.w(TAG, "plane tracking failed", it) }
        onDispose {
            subscription.cancel()
            runCatching { PlaneTrackingManager.stop() }
        }
    }

    // Once planes have stopped arriving for a moment, fit the room and draw it.
    LaunchedEffect(Unit) {
        var last = -1
        while (true) {
            delay(1500)
            val n = Scan.found.size
            if (n > 0 && n == last) {
                runCatching { scene.draw(dev.roomtone.core.RoomFit.fit(Scan.found.toList())) }
                    .onFailure { Log.w(TAG, "scene: could not draw the room", it); Scan.verdict = "Could not fit the room: ${it.message}" }
                break
            }
            last = n
        }
    }

    // Every two seconds, say where tracking stands, so a silent failure shows up in the log.
    LaunchedEffect(Unit) {
        repeat(15) {
            delay(2000)
            Log.i(TAG, "stage: state=${runCatching { PlaneTrackingManager.state }.getOrNull()} updates=${Scan.updates} planes=${planes.size}")
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        attachments = {
            AttachmentPanel("hud") {
                PicoTheme {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Room planes")
                        Text(Scan.status)
                        Text("Updates: ${Scan.updates}   Distinct planes: ${planes.size}")
                        val byLabel = planes.values.groupingBy { it }.eachCount().toSortedMap()
                        byLabel.forEach { (label, count) -> Text("$label: $count") }
                        Button(onClick = { ui.launch { nav.closeStage() } }) { Text("Exit") }
                    }
                }
            }
        },
        initial = { content, attachments ->
            content.addEntity(scene.root)
            attachments.entity("hud")?.let { panel ->
                content.addEntity(panel)
                // To the right of the launcher window and nearer, so the window cannot hide it.
                panel.components[TransformComponent::class.java]?.setPosition(Vector3(0.9f, 1.3f, -1.0f))
                Log.i(TAG, "stage: results panel placed")
            }
        },
    )
}
