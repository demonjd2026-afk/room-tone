package dev.roomtone.app

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
/**
 * Pointer and hand positions arrive in these units. Measured on the emulator: a press on the speaker, 2.544 m
 * ahead, reported a depth of 5335.5.
 */
private const val POINTER_UNITS_PER_METRE = 2100f
private const val TAG = "RoomTone"

/** What the room scan has found so far. Shared so the launcher window, which is always in view, can show it. */
object Scan {
    var status by mutableStateOf("Not started")
    var updates by mutableIntStateOf(0)
    var headline by mutableStateOf("")
    var metrics by mutableStateOf<Metrics?>(null)
    var paths by mutableStateOf<List<PathRow>>(emptyList())
    var scene: RoomScene? = null
    var searching by mutableStateOf(false)
    /** True while claps are sounding, so a second press does not pile another set on top. */
    var playing by mutableStateOf(false)
    /** How many panels the user is willing to hang. */
    var panels by mutableStateOf(16)
    /** Surfaces the user has said to keep clear of panels. */
    var banned by mutableStateOf<Set<dev.roomtone.core.Face>>(emptySet())
    /** Single spots the user tapped to turn down. Nothing is placed over them again. */
    var vetoes by mutableStateOf<List<dev.roomtone.core.Patch>>(emptyList())
    var proposal by mutableStateOf<Proposal?>(null)
    /** What the user says the walls and the floor are made of; the headset cannot tell. */
    var walls by mutableStateOf(dev.roomtone.core.Material.PLASTER)
    var ground by mutableStateOf(dev.roomtone.core.Material.WOOD_FLOOR)
    /** What the room is for, which sets how much echo it should keep. */
    var use by mutableStateOf(Use.SPEECH)
    /** Which detail the lower half of the control panel is showing. */
    var page by mutableStateOf(Page.DETAIL)
    /** Goes up each time the user asks for the room to be read again. */
    var round by mutableIntStateOf(0)
    /** True while the microphone is listening for a clap. */
    var listening by mutableStateOf(false)
    /** The last clap measured in the real room, and what went wrong if there is no reading. */
    var measured by mutableStateOf<dev.roomtone.core.Measured?>(null)
    var clapNote by mutableStateOf("")
    /** The clap the model has been corrected to, when the user chose to use one; null means shape and materials alone. */
    var calibrated by mutableStateOf<dev.roomtone.core.Measured?>(null)
    /** What the model said for speech before it was corrected, kept to show how far off it was. */
    var uncorrected by mutableStateOf(0f)
    /** True while the user is carrying the speaker. */
    var carrying = false

    /** Back to the welcome screen, with nothing remembered. */
    fun reset() {
        found.clear()
        metrics = null; proposal = null; paths = emptyList(); scene = null
        vetoes = emptyList(); banned = emptySet(); searching = false; headline = ""; page = Page.DETAIL
    }
    /**
     * The reported planes in the form the acoustics core reads, by the system's own id for each, so that when the
     * system corrects a plane the correction replaces it and is not counted as a second one.
     */
    val found = java.util.concurrent.ConcurrentHashMap<String, dev.roomtone.core.Plane>()
}

/** The three numbers the panel leads with. */
data class Metrics(val rt: Float, val clarity: Float, val flutter: Float)

/** A layout the search settled on: the numbers after it, where the panels went, and how many layouts were tried. */
data class Proposal(
    val after: Metrics, val placed: Map<dev.roomtone.core.Face, Int>, val panels: Int, val steps: List<dev.roomtone.core.Step>,
    /** Where each panel hangs, in words for someone with a tape measure. */
    val positions: List<String> = emptyList(),
    /** Panels the Critic took away because the room was better off without them. */
    val trimmed: Int = 0,
    /** How many panels were asked for when this plan was made. */
    val asked: Int = panels,
)

/** What a room is used for, and the echo time that suits it, in seconds. These are common guideline figures. */
enum class Use(val label: String, val target: Float, val what: String) {
    SPEECH("Speech", 0.5f, "speech"), MUSIC("Live music", 0.8f, "music"), CINEMA("Home cinema", 0.35f, "film sound")
}

enum class Page { DETAIL, POSITIONS, SETTINGS, CHECK }

/** The app: a control panel that is always in view, and a stage over the real room where the scene is drawn. */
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
    val scene = remember { RoomScene() }
    val head = remember { com.pico.spatial.tracking.hmd.HMDTrackingProvider() }
    val refitsMade = remember { IntArray(1) }

    DisposableEffect(Unit) {
        Log.i(TAG, "head: start ${runCatching { head.start() }}")
        Log.i(TAG, "stage: composed, tracking state ${runCatching { PlaneTrackingManager.state }.getOrNull()}")
        val subscription = PlaneTrackingManager.subscribeAnchorUpdate { update ->
            val anchor: PlaneAnchor = update.anchor
            if (update.event == AnchorUpdate.Event.REMOVED) { Scan.found.remove(anchor.anchorUUID.toString()); return@subscribeAnchorUpdate }
            Scan.updates += 1
            val p = anchor.transform.position
            // Each plane is a rectangle given as four corners around its centre; the axis with no extent is the one it faces.
            val hx = anchor.vertices.maxOf { kotlin.math.abs(it.x) }
            val hy = anchor.vertices.maxOf { kotlin.math.abs(it.y) }
            val hz = anchor.vertices.maxOf { kotlin.math.abs(it.z) }
            val facing = if (hx <= hy && hx <= hz) dev.roomtone.core.Axis.X else if (hy <= hz) dev.roomtone.core.Axis.Y else dev.roomtone.core.Axis.Z
            Scan.found[anchor.anchorUUID.toString()] = dev.roomtone.core.Plane(anchor.semantics.toString(), dev.roomtone.core.Point(p.x, p.y, p.z), facing, hx, hy, hz)
            Scan.status = "Tracking: ${PlaneTrackingManager.state}"
        }
        runCatching { PlaneTrackingManager.start() }
            .onSuccess { Log.i(TAG, "plane tracking started") }
            .onFailure { Scan.headline = "This headset would not start reading the room."; Log.w(TAG, "plane tracking failed", it) }
        onDispose {
            subscription.cancel()
            runCatching { PlaneTrackingManager.stop() }
            runCatching { head.stop() }
            // The room view has gone: the control panel returns to its first screen, from which it can be opened again.
            Scan.reset()
        }
    }

    /** Where the wearer's head is and which way it faces, kept level; null when the system does not say. */
    fun viewerNow(): RoomScene.Viewer? {
        val pose = runCatching { head.latestData?.hmdPose }.getOrNull() ?: return null
        val q = pose.rotation
        // The quaternion applied to "straight ahead" (0, 0, -1).
        val fx = -(2f * (q.x * q.z + q.w * q.y)); val fz = -(1f - 2f * (q.x * q.x + q.y * q.y))
        return RoomScene.Viewer(pose.position.x, pose.position.y, pose.position.z, fx, fz)
    }

    // Once planes have stopped arriving for a moment, fit the room and draw it. Runs again when the user asks for
    // the room to be read again. After that, keep the listener where the wearer is.
    LaunchedEffect(Scan.round) {
        scene.reset()
        var last = ""
        var waited = 0
        var fittedTo = ""
        // What the planes add up to: how many, and where the floor is. When this changes, the room has changed.
        fun signature() = "${Scan.found.size}:" + Scan.found.values.filter { it.label == "FLOOR" }.map { "%.1f".format(it.centre.y) }.sorted().joinToString()
        while (true) {
            delay(1500)
            val n = signature()
            // Nothing after fifteen seconds: say so, so the user is not left watching "Reading the room".
            if (Scan.found.isEmpty() && ++waited == 10) Scan.headline = "No walls or floor found yet. Look around the room slowly."
            if (Scan.found.isNotEmpty() && n == last) {
                scene.viewer = viewerNow()
                val reported = Scan.found.values.toList()
                val planes = dev.roomtone.core.RoomFit.level(reported, scene.viewer?.y)
                Log.i(TAG, "fit: %d planes, head at %s, floor reported at %s%s".format(
                    reported.size, scene.viewer?.let { "%.2f, %.2f, %.2f".format(it.x, it.y, it.z) } ?: "unknown",
                    reported.filter { it.label == "FLOOR" }.joinToString { "%.2f".format(it.centre.y) }.ifEmpty { "nowhere" },
                    if (planes !== reported) ", taken as measured from head height and raised" else ""))
                // What the fit was given, one plane a line: enough to rebuild this room in a test.
                for (p in reported.sortedBy { it.label }) Log.i(TAG, "plane: %s %s %.2f %.2f %.2f %.2f %.2f %.2f".format(
                    p.label, p.normal, p.centre.x, p.centre.y, p.centre.z, p.halfX, p.halfY, p.halfZ))
                val standing = scene.viewer?.let { dev.roomtone.core.Point(it.x, it.y, it.z) }
                runCatching {
                    val fitted = dev.roomtone.core.RoomFit.fit(planes, standing, Scan.walls, Scan.ground)
                    Scan.uncorrected = dev.roomtone.core.Bands.SPEECH.map { dev.roomtone.core.Acoustics.arau(fitted.room, it) }.average().toFloat()
                    val clap = Scan.calibrated
                    if (clap != null) Log.i(TAG, "fit: corrected to a clap of %.2f s; shape alone gave %.2f s".format(clap.speechRt, Scan.uncorrected))
                    scene.draw(if (clap == null) fitted else fitted.copy(room = dev.roomtone.core.Calibration.fit(fitted.room, clap)))
                }
                    .onFailure { Log.w(TAG, "scene: could not draw the room", it); Scan.headline = "This room could not be fitted: no floor was found." }
                fittedTo = n
                break
            }
            last = n
        }
        // Follow the wearer: when they have moved 40 cm or turned 30 degrees and then stood still, judge the room from there.
        var settled: RoomScene.Viewer? = null
        var pending = ""
        while (true) {
            delay(700)
            if (!scene.ready || Scan.searching || Scan.playing || Scan.carrying) continue
            // The system has seen more of the room, or corrected it, since the fit. Before any plan is made, fit again.
            if (Scan.proposal == null && refitsMade[0] < 3 && signature() != fittedTo) {
                if (signature() == pending) {
                    refitsMade[0]++
                    Log.i(TAG, "fit: the planes changed (${fittedTo} to ${pending}); reading again")
                    Scan.round++
                }
                pending = signature()
                continue
            }
            val now = viewerNow() ?: continue
            val was = scene.viewer ?: continue
            val moved = kotlin.math.hypot(now.x - was.x, now.z - was.z)
            val turned = now.forwardX * was.forwardX + now.forwardZ * was.forwardZ // cosine of the turn, both level and near unit length
            if (moved < 0.4f && turned > 0.866f) { settled = null; continue }
            val before = settled
            settled = now
            if (before == null || kotlin.math.hypot(now.x - before.x, now.z - before.z) > 0.08f) continue
            Log.i(TAG, "head: moved %.2f m, readings follow".format(moved))
            scene.follow(now)
            settled = null
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val pressedOn = remember { arrayOfNulls<String>(1) }
    val grabX = remember { FloatArray(4) } // the hand where it took hold (x, y, z), and the gain
    val held = remember { BooleanArray(1) }
    SpatialView(
        // A tap on a panel in the room turns that spot down: press and release on the same panel.
        // The speaker can be taken hold of and carried.
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            detectSpatialPointerEvent(context, TargetEntity.any()) { pointers ->
                val p = pointers.firstOrNull() ?: return@detectSpatialPointerEvent false
                val name = p.targetedEntity?.getName()
                if (p.isUpEvent()) {
                    if (pressedOn[0] == RoomScene.SPEAKER_NAME) {
                        // Let go of the speaker: the readings follow it, and so does any plan already made.
                        Log.i(TAG, "speaker: dropped (%s)".format(p.kind))
                        Scan.carrying = false
                        if (scene.dropSpeaker()) { Sfx.play(Sfx.Kind.DROP); if (Scan.proposal != null) design(ui) }
                    } else {
                        val patch = scene.panelNamed(name)
                        if (patch != null && name == pressedOn[0] && !Scan.searching) {
                            Log.i(TAG, "veto: ${patch.face} at %.1f, %.1f".format(patch.u, patch.v))
                            Scan.vetoes = Scan.vetoes + patch
                            Sfx.play(Sfx.Kind.REFUSE)
                            design(ui)
                        }
                    }
                    pressedOn[0] = null
                    held[0] = false
                } else if (p.pressed && pressedOn[0] == null) {
                    pressedOn[0] = name
                } else if (p.pressed && pressedOn[0] == RoomScene.SPEAKER_NAME && !Scan.searching) {
                    // The speaker follows the hand, not the point being looked at: that point sits on the speaker itself and
                    // would chase its own tail. The hand is close and the speaker far, so the hand's movement is scaled up by
                    // how much further away the speaker is, which keeps it under the hand as seen from the head.
                    val hand = runCatching { p.inputDevicePose.rawPosition }.getOrNull()
                    if (hand != null && hand.isValid()) {
                        if (!held[0]) {
                            // The first sample after the press is the reference; the press itself reports where the eyes are.
                            held[0] = true
                            Scan.carrying = true
                            grabX[0] = hand.x; grabX[1] = hand.y; grabX[2] = hand.z
                            val (range, cosine) = scene.grabSpeaker()
                            val reach = (kotlin.math.abs(hand.z) / POINTER_UNITS_PER_METRE / cosine.coerceAtLeast(0.3f)).coerceAtLeast(0.3f)
                            grabX[3] = range / reach
                            Log.i(TAG, "speaker: held, hand %.2f m out, speaker %.2f m out, gain %.1f".format(reach, range, grabX[3]))
                        } else {
                            scene.moveSpeaker(
                                (hand.x - grabX[0]) / POINTER_UNITS_PER_METRE * grabX[3],
                                -(hand.z - grabX[2]) / POINTER_UNITS_PER_METRE * grabX[3])
                        }
                    }
                }
                true
            }
        },
        attachments = {
            AttachmentPanel("speaker") { Tag("Speaker", Look.warn) }
            AttachmentPanel("listener") { Tag("You", Look.ink) }
        },
        initial = { content, attachments ->
            content.addEntity(scene.root)
            attachments.entity("speaker")?.let { scene.speakerTag = it }
            attachments.entity("listener")?.let { scene.listenerTag = it }
            scene.adoptTags()
        },
    )
}

/** A name floating beside something in the room. */
@Composable
private fun Tag(text: String, colour: androidx.compose.ui.graphics.Color) {
    PicoTheme {
        androidx.compose.foundation.layout.Box(
            Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(Look.sheet.copy(alpha = 0.85f)).padding(horizontal = 18.dp, vertical = 8.dp)) {
            Text(text, fontSize = 34.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(700), color = colour)
        }
    }
}
