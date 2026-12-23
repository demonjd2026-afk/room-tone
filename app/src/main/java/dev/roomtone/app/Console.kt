package dev.roomtone.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One visual system for every panel: a near-black sheet, one accent, three text weights. */
object Look {
    val sheet = Color(0xFF0B0F1A)
    val card = Color(0xFF151B2B)
    val raised = Color(0xFF2A3550)
    val ink = Color(0xFFF2F5FA)
    val soft = Color(0xFF8E9BB5)
    val accent = Color(0xFF3CE6FF)
    val good = Color(0xFF5BE49B)
    val warn = Color(0xFFFFC857)
    val bad = Color(0xFFFF5C7A)
}

/** One sound path, ready to show: where it bounced, how late it arrives, how loud it is against the direct sound. */
data class PathRow(val name: String, val colour: Color, val delayMs: Float, val levelDb: Float)

/** The control panel: read the room, then the three numbers that describe how it sounds, and the paths behind them. */
@Composable
fun Console() {
    val nav = LocalSpatialNavigator.current
    val ui = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    // Resizing keeps the panel's proportions, so it can be made smaller or larger but never squeezed into a shape
    // its contents were not laid out for.
    val window = com.pico.spatial.ui.platform.containers.LocalWindowContainerParamsUpdater.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val result = runCatching { window.setResizeRestriction(com.pico.spatial.ui.platform.resize.ContainerResizeRestriction.UniformResizable) }
        Log.i("RoomTone", "window: keep proportions when resized: ${result.getOrNull()?.javaClass?.simpleName ?: result.exceptionOrNull()}")
    }
    // The panel is designed at one size and scaled as a whole to whatever size the window is given, so resizing the
    // window makes everything smaller or larger and never cuts anything off.
    BoxWithConstraints(Modifier.fillMaxSize().background(Look.sheet)) {
    val fit = minOf(maxWidth / DESIGN_WIDTH, maxHeight / DESIGN_HEIGHT)
    Column(
        Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(DESIGN_WIDTH, DESIGN_HEIGHT)
            .graphicsLayer(scaleX = fit, scaleY = fit, transformOrigin = TransformOrigin(0f, 0f))
            .padding(horizontal = 28.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(Look.accent))
            Text("Room Tone", fontSize = 30.sp, fontWeight = FontWeight(700), color = Look.ink)
            Text(Scan.headline, modifier = Modifier.padding(start = 12.dp), fontSize = 17.sp, color = Look.soft)
            if (Scan.metrics != null) Button(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)),
                colors = ButtonDefaults.buttonColors(containerColor = Look.card, contentColor = Look.ink),
                onClick = {
                    if (Scan.searching) return@Button
                    Sfx.play(Sfx.Kind.PRESS)
                    Scan.proposal = null; Scan.vetoes = emptyList(); Scan.banned = emptySet()
                    Scan.headline = "Reading the room again"
                    Scan.round++
                },
            ) { Text("Read again", fontSize = 14.sp, fontWeight = FontWeight(600), color = Look.ink) }
            if (Scan.metrics != null) Button(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).semantics { contentDescription = "Room settings: wall and floor materials, and what the room is used for" },
                colors = ButtonDefaults.buttonColors(containerColor = if (Scan.page == Page.SETTINGS) Look.accent else Look.card, contentColor = Look.ink),
                onClick = { Sfx.play(Sfx.Kind.PRESS); Scan.page = if (Scan.page == Page.SETTINGS) Page.DETAIL else Page.SETTINGS },
            ) {
                Text("${Scan.walls.short()} walls · ${Scan.ground.short()} floor · ${Scan.use.label}" + (if (Scan.calibrated != null) " · Corrected" else ""), fontSize = 14.sp, fontWeight = FontWeight(600),
                    color = if (Scan.page == Page.SETTINGS) Look.sheet else Look.ink)
            }
            if (Scan.metrics != null) Button(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).semantics { contentDescription = "Check the model against a real clap, using the microphone" },
                colors = ButtonDefaults.buttonColors(containerColor = if (Scan.page == Page.CHECK) Look.accent else Look.card, contentColor = Look.ink),
                onClick = { Sfx.play(Sfx.Kind.PRESS); Scan.page = if (Scan.page == Page.CHECK) Page.DETAIL else Page.CHECK },
            ) { Text("Check with a clap", fontSize = 14.sp, fontWeight = FontWeight(600), color = if (Scan.page == Page.CHECK) Look.sheet else Look.ink) }
        }

        if (Scan.metrics == null) {
            Text("Hear your room, then fix it.", fontSize = 34.sp, fontWeight = FontWeight(700), color = Look.ink)
            Text("Room Tone reads the walls, floor and furniture around you, works out how they treat sound, and designs a panel layout you can see and hear before buying anything.",
                modifier = Modifier.width(820.dp), fontSize = 18.sp, color = Look.soft)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Step("1", "Read", "The headset maps the room's surfaces.")
                Step("2", "Listen", "Hear how the room answers a clap.")
                Step("3", "Design", "Panels are placed and checked for you.")
            }
            Button(
                modifier = Modifier.clip(RoundedCornerShape(28.dp)),
                colors = ButtonDefaults.buttonColors(containerColor = Look.accent, contentColor = Look.sheet),
                onClick = {
                    // A second press while the first is still being answered would ask twice and cancel the first prompt.
                    if (Opening.busy) return@Button
                    Opening.busy = true
                    Sfx.play(Sfx.Kind.PRESS)
                    ui.launch { try {
                        if (!LaunchActivity.granted(context)) {
                            if (!LaunchActivity.ask(context)) { Scan.headline = "Room Tone needs the spatial data permission. Reopen the app to allow it."; return@launch }
                            Scan.headline = "Allow access to read the shape of this room."
                            // The answer arrives in the system's own prompt; wait for it here, up to two minutes.
                            var waited = 0
                            while (!LaunchActivity.granted(context) && LaunchActivity.answer != false && waited++ < 400) delay(300)
                            if (!LaunchActivity.granted(context)) {
                                Scan.headline = "Room Tone cannot see the room without that permission. Press Read this room to be asked again."
                                return@launch
                            }
                        }
                        Scan.headline = "Reading the room"
                        runCatching { nav.openStage(ROOM_STAGE, style = StageStyle.Mixed) }
                            .onFailure { Scan.headline = "Could not open the room view: ${it.message}" }
                    } finally { Opening.busy = false } }
                },
            ) { Text("Read this room", fontSize = 18.sp, fontWeight = FontWeight(700), color = Look.sheet) }
        } else {
            Results(Scan.metrics!!)
        }
    }
    }
}

/** The size the control panel is laid out at; see [Console]. */
private val DESIGN_WIDTH = 1180.dp
private val DESIGN_HEIGHT = 600.dp

@Composable
private fun Step(number: String, title: String, text: String) {
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(Look.card).padding(horizontal = 18.dp, vertical = 14.dp).width(324.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(number, fontSize = 34.sp, fontWeight = FontWeight(700), color = Look.accent)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight(700), color = Look.ink)
            Text(text, fontSize = 15.sp, color = Look.soft)
        }
    }
}

/** True while one press of "Read this room" is still being dealt with. */
private object Opening { @Volatile var busy = false }

/** Everything shown once the room is read: a plain verdict, the three measures, what to do next, and the detail. */
@Composable
private fun Results(now: Metrics) {
    val p = Scan.proposal
    val shown = p?.after ?: now
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val cut = if (p == null) 0 else Math.round((1f - p.after.rt / now.rt) * 100f)
        Text(
            if (Scan.searching) "Designing a layout for ${Scan.panels} panels…"
            else if (p == null) verdict(now)
            else if (cut >= 15) "With ${p.panels} panels the echo is $cut% shorter" + (if (p.after.clarity > now.clarity + 0.5f) " and speech is clearer." else ".") +
                (if (p.trimmed > 0) " More would deaden the room." else "")
            else if (cut >= 5) "With ${p.panels} panels the echo is only $cut% shorter. A room this size needs more than that."
            else "With ${p.panels} panels little changes. Try more panels or free up a surface.",
            fontSize = 24.sp, fontWeight = FontWeight(700), color = if (Scan.searching) Look.accent else if (p == null) (if (rings(now)) Look.warn else rtColour(now.rt)) else if (cut >= 15) Look.good else Look.warn)
        // Once there is a plan the agents' record needs the room, and the buttons below speak for themselves.
        if (p == null) Text("Measured from where you are, for sound coming from the speaker. Drag the speaker to move it.", fontSize = 16.sp, color = Look.soft)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Measure("Echo time", "How long a sound hangs in the room. About %.1f s suits %s.".format(Scan.use.target, Scan.use.what),
            "%.2f s".format(now.rt), rtColour(now.rt), p?.let { "%.2f s".format(it.after.rt) }, p?.let { rtColour(it.after.rt) })
        Measure("Speech clarity", "Higher is clearer. Above +2 dB is easy to follow.",
            "%+.1f dB".format(now.clarity), clarityColour(now.clarity), p?.let { "%+.1f dB".format(it.after.clarity) }, p?.let { clarityColour(it.after.clarity) })
        Measure("Flutter", "Ringing between bare facing walls. Lower is better.",
            "%.0f%%".format(now.flutter * 100f), flutterColour(now.flutter), p?.let { "%.0f%%".format(it.after.flutter * 100f) }, p?.let { flutterColour(it.after.flutter) })
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (p != null) Listen("Compare the echo alone", null)
        Listen(if (p == null) "Hear this room" else "Now", false)
        if (p != null) Listen("With panels", true)
        // A room already at its target gets no design button: nothing should be hung in it.
        if (p == null && !settled(now)) Design()
        if (p != null || !settled(now)) PanelCount()
        if (p != null) Button(
            modifier = Modifier.clip(RoundedCornerShape(22.dp)).semantics { contentDescription = "Where to hang each panel, in metres" },
            colors = ButtonDefaults.buttonColors(containerColor = if (Scan.page == Page.POSITIONS) Look.accent else Look.card, contentColor = Look.ink),
            onClick = { Sfx.play(Sfx.Kind.PRESS); Scan.page = if (Scan.page == Page.POSITIONS) Page.DETAIL else Page.POSITIONS },
        ) { Text("Where to hang them", fontSize = 15.sp, fontWeight = FontWeight(600), color = if (Scan.page == Page.POSITIONS) Look.sheet else Look.ink) }
    }

    if (Scan.page == Page.SETTINGS) { Settings(); return }
    if (Scan.page == Page.CHECK) { Check(now); return }
    if (Scan.page == Page.POSITIONS && p != null) { Positions(p); return }

    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("How sound reaches you", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
            // Seven paths in two columns: the direct sound and each surface it bounces off, with how late that copy arrives.
            val half = (Scan.paths.size + 1) / 2
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (part in listOf(Scan.paths.take(half), Scan.paths.drop(half))) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (path in part) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(path.colour))
                        Text(path.name, modifier = Modifier.width(96.dp), fontSize = 16.sp, color = Look.ink)
                        Text(if (path.delayMs < 0.05f) "first" else "+%.0f ms".format(path.delayMs), modifier = Modifier.width(66.dp), fontSize = 16.sp, color = Look.soft)
                    }
                }
            }
        }
        Column(Modifier.width(676.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (p == null) {
                Text(if (settled(now) && !Scan.searching) "Nothing to hang" else "Next step", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
                Text(
                    if (Scan.searching) "A learned model proposes layouts, the physics simulator checks them, a critic rejects what does not hold up."
                    else if (settled(now)) "The echo time already suits ${Scan.use.what}, so absorbing panels would only deaden the room." +
                        (if (rings(now)) " The flutter comes from bare walls facing each other: shelves, pictures or furniture against one of them break it up without shortening the echo." else "")
                    else "Three agents place ${Scan.panels} absorbing panels (0.6 m by 1.2 m) where they help ${Scan.use.what} most. Windows and doors stay clear. Wall materials are assumed, so treat the numbers as a guide.",
                    fontSize = 16.sp, color = Look.ink,
                )
            } else {
                if (Scan.vetoes.isEmpty()) Text("Tap a surface here, or a single panel in the room, to keep it clear. The agents design again.", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
                else Refused()
                Surfaces(p)
                if (p.panels < p.asked && p.trimmed == 0 && !Scan.searching) Text("Only ${p.panels} of ${p.asked} panels fit on the surfaces left.", fontSize = 14.sp, color = Look.warn)
                // The record of how the plan was reached: which agent did what, with its own numbers.
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (step in p.steps) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(step.agent, modifier = Modifier.width(84.dp), fontSize = 15.sp, fontWeight = FontWeight(700), color = Look.accent)
                        Text(step.text, modifier = Modifier.width(584.dp), fontSize = 15.sp, color = Look.ink)
                    }
                }
            }
        }
    }
}

/** True when the echo time is already at the target for the room's purpose, so panels would only take it below. */
private fun settled(m: Metrics) = m.rt <= Scan.use.target + 0.03f

/** True when the echo time is fine but bare facing walls still ring. */
private fun rings(m: Metrics) = settled(m) && m.rt >= Scan.use.target - 0.2f && m.flutter > 0.6f

private fun verdict(m: Metrics): String {
    val use = Scan.use
    val rt = m.rt
    return when {
        rings(m) -> "The echo time suits ${use.what}, but bare facing walls ring."
        rt < use.target - 0.2f -> "This room is drier than ${use.what} needs."
        rt <= use.target + 0.1f -> "This room is well controlled for ${use.what}."
        rt <= use.target + 0.5f -> "This room is a little echoey for ${use.what}."
        else -> "This room is echoey: ${use.what} will sound washed out."
    }
}

private fun dev.roomtone.core.Material.short() = when (this) {
    dev.roomtone.core.Material.PLASTER -> "Plaster"; dev.roomtone.core.Material.BRICK -> "Brick"
    dev.roomtone.core.Material.GLASS -> "Glass"; dev.roomtone.core.Material.WOOD_PANEL -> "Wood"
    dev.roomtone.core.Material.WOOD_FLOOR -> "Wood"; dev.roomtone.core.Material.TILE -> "Tile"
    dev.roomtone.core.Material.RUG -> "Carpet"; else -> label
}

/** Where each panel hangs, in three columns. */
@Composable
private fun Positions(p: Proposal) {
    Text("Where to hang each panel. Distances are to the panel's nearest edges; each panel is 0.6 m wide and 1.2 m tall.", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
    val rows = (p.positions.size + 2) / 3
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        for (column in p.positions.chunked(rows.coerceAtLeast(1))) Column(Modifier.width(362.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (line in column) Text(line, fontSize = 13.sp, color = Look.ink)
        }
    }
}

/** What the headset cannot see: what the walls and floor are made of, and what the room is for. */
@Composable
private fun Settings() {
    Text("The headset sees shapes, not materials. Tell Room Tone what this room is made of and used for; it reads the room again.", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
    val walls = listOf(dev.roomtone.core.Material.PLASTER, dev.roomtone.core.Material.BRICK, dev.roomtone.core.Material.GLASS, dev.roomtone.core.Material.WOOD_PANEL)
    val floors = listOf(dev.roomtone.core.Material.WOOD_FLOOR, dev.roomtone.core.Material.TILE, dev.roomtone.core.Material.RUG)
    Choice("Walls", walls.map { it.label }, walls.indexOf(Scan.walls)) { Scan.walls = walls[it]; reread() }
    Choice("Floor", floors.map { it.label }, floors.indexOf(Scan.ground)) { Scan.ground = floors[it]; reread() }
    Choice("Used for", Use.entries.map { "${it.label} (about %.1f s)".format(it.target) }, Scan.use.ordinal) {
        // The purpose changes the target, not the room: the readings stand, and any plan is made again for it.
        Scan.use = Use.entries[it]; Scan.proposal = null; Scan.page = Page.DETAIL
        Scan.scene?.show(emptyList())
    }
}

/** The model is an estimate; one clap through the microphone measures what the real room does. */
@Composable
private fun Check(now: Metrics) {
    val ui = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    Text("The numbers above are worked out from the room's shape. Clap once and Room Tone measures the real echo, to check them.", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Button(
            modifier = Modifier.clip(RoundedCornerShape(26.dp)).semantics { contentDescription = "Listen for one clap for four seconds" },
            colors = ButtonDefaults.buttonColors(containerColor = if (Scan.listening) Look.card else Look.accent, contentColor = Look.sheet),
            onClick = {
                if (Scan.listening || Scan.playing || Scan.searching) return@Button
                Scan.listening = true
                ui.launch { try {
                    if (!LaunchActivity.micGranted(context)) {
                        if (!LaunchActivity.askMic(context)) { Scan.clapNote = "Room Tone could not ask for the microphone. Reopen the app."; return@launch }
                        Scan.clapNote = "Allow the microphone to listen for a clap."
                        var waited = 0
                        while (!LaunchActivity.micGranted(context) && LaunchActivity.micAnswer != false && waited++ < 400) delay(300)
                        if (!LaunchActivity.micGranted(context)) { Scan.clapNote = "Room Tone cannot listen without the microphone. Press the button to be asked again."; return@launch }
                        delay(600)
                    }
                    Scan.clapNote = "Listening for ${Clap.SECONDS} seconds. Clap once, sharply."
                    val heard = withContext(Dispatchers.Default) { Clap.listen() }
                    if (heard.measured != null) { Scan.measured = heard.measured; Scan.clapNote = "" } else Scan.clapNote = heard.problem ?: "No reading."
                } finally { Scan.listening = false; if (Scan.measured != null && Scan.clapNote.isEmpty()) Sfx.play(Sfx.Kind.DONE) } }
            },
        ) { Text(if (Scan.listening) "Listening…" else if (Scan.measured == null) "Listen for a clap" else "Listen again", fontSize = 17.sp, fontWeight = FontWeight(700), color = if (Scan.listening) Look.ink else Look.sheet) }
        val m0 = Scan.measured
        if (m0 != null && !Scan.listening) Button(
            modifier = Modifier.clip(RoundedCornerShape(26.dp)).semantics { contentDescription = if (Scan.calibrated == null) "Correct the model to this measurement" else "Go back to the model from shape and materials alone" },
            colors = ButtonDefaults.buttonColors(containerColor = Look.card, contentColor = Look.ink),
            onClick = {
                if (Scan.searching) return@Button
                Sfx.play(Sfx.Kind.PRESS)
                Scan.calibrated = if (Scan.calibrated == null) m0 else null
                reread(); Scan.page = Page.CHECK
            },
        ) { Text(if (Scan.calibrated == null) "Use this measurement" else "Stop using it", fontSize = 16.sp, fontWeight = FontWeight(600), color = Look.ink) }
        val note = Scan.clapNote.ifEmpty { if (Scan.measured?.clipped == true) "The clap overloaded the microphone, so this reading is approximate. Clap from further away." else "" }
        if (note.isNotEmpty()) Text(note, fontSize = 16.sp, color = if (Scan.listening) Look.accent else Look.warn)
    }
    val m = Scan.measured ?: return
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column {
            Text("Measured from the clap", fontSize = 14.sp, color = Look.soft)
            Text("%.2f s".format(m.speechRt), fontSize = 30.sp, fontWeight = FontWeight(700), color = Look.ink)
        }
        Column {
            Text("Worked out from the shape", fontSize = 14.sp, color = Look.soft)
            Text("%.2f s".format(if (Scan.calibrated == null) now.rt else Scan.uncorrected), fontSize = 30.sp, fontWeight = FontWeight(700), color = Look.soft)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("By pitch, low to high", fontSize = 14.sp, color = Look.soft)
            Text(dev.roomtone.core.Decay.CENTRES.indices.joinToString("   ") { b ->
                val hz = dev.roomtone.core.Decay.CENTRES[b]
                (if (hz >= 1000) "${hz / 1000} kHz " else "$hz Hz ") + (if (m.rt[b].isNaN()) "too quiet" else "%.2f s".format(m.rt[b]))
            }, fontSize = 15.sp, color = Look.ink)
        }
    }
    val off = Math.round(kotlin.math.abs(now.rt - m.speechRt) / m.speechRt * 100f)
    Text(
        if (Scan.calibrated != null) "The model now starts from the measured echo; the difference is taken as absorption the headset cannot see." +
            (if (Clap.emulated) " In the emulator that echo is your own room's." else "")
        else if (Clap.emulated) "In the emulator the microphone hears the room your computer is in, not the room on screen: two different rooms. On a headset they are one room."
        else if (off <= 15) "The model is within $off% of the measurement."
        else "The model is $off% away from the measurement. Press Use this measurement to correct it.",
        fontSize = 15.sp, color = if (Scan.calibrated != null) Look.good else if (Clap.emulated) Look.soft else if (off <= 15) Look.good else Look.warn)
}

private fun reread() {
    Scan.proposal = null; Scan.vetoes = emptyList()
    Scan.headline = "Reading the room again"
    Scan.page = Page.DETAIL
    Scan.round++
}

/** One row of the settings: a name and the options, with the chosen one lit. */
@Composable
private fun Choice(name: String, options: List<String>, chosen: Int, pick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, modifier = Modifier.width(84.dp), fontSize = 16.sp, color = Look.soft)
        options.forEachIndexed { i, option ->
            val on = i == chosen
            Button(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).semantics { contentDescription = "$name: $option" + if (on) ", selected" else "" },
                colors = ButtonDefaults.buttonColors(containerColor = if (on) Look.accent else Look.card, contentColor = if (on) Look.sheet else Look.ink),
                onClick = { if (!Scan.searching && !on) { Sfx.play(Sfx.Kind.PRESS); pick(i) } },
            ) { Text(option, fontSize = 15.sp, fontWeight = FontWeight(600), color = if (on) Look.sheet else Look.ink) }
        }
    }
}

/** Says how many single spots were turned down in the room, and takes them back on a tap. */
@Composable
private fun Refused() {
    val ui = rememberCoroutineScope()
    val n = Scan.vetoes.size
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("You refused $n spot${if (n == 1) "" else "s"}, marked in red in the room. The agents planned around ${if (n == 1) "it" else "them"}.", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.bad)
        Button(
            modifier = Modifier.clip(RoundedCornerShape(22.dp)),
            colors = ButtonDefaults.buttonColors(containerColor = Look.card, contentColor = Look.ink),
            onClick = { if (!Scan.searching) { Scan.vetoes = emptyList(); design(ui) } },
        ) { Text("Undo", fontSize = 14.sp, fontWeight = FontWeight(600), color = Look.ink) }
    }
}

/** One chip per surface with its panel count. Tapping one bans or allows that surface and designs again. */
@Composable
private fun Surfaces(p: Proposal) {
    val ui = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (face in RoomScene.SURFACES) {
            val off = face in Scan.banned
            Button(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).semantics {
                    contentDescription = (RoomScene.NAMES[face] ?: "Surface") + (if (off) ": kept clear. Press to allow panels here" else ": ${p.placed[face] ?: 0} panels. Press to keep it clear")
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (off) Look.sheet else Look.raised, contentColor = if (off) Look.soft else Look.ink),
                onClick = {
                    if (Scan.searching) return@Button
                    val next = if (off) Scan.banned - face else Scan.banned + face
                    // At least one surface has to stay available.
                    if (next.size < RoomScene.SURFACES.size) { Scan.banned = next; design(ui) }
                },
            ) {
                Text("${RoomScene.SHORT[face]}  " + (if (off) "off" else "${p.placed[face] ?: 0}"), fontSize = 15.sp, fontWeight = FontWeight(600), color = if (off) Look.soft else Look.ink)
            }
        }
    }
}

/** One measure as a card: what it is in plain words, the value now, and the value with panels once there is a plan. */
@Composable
private fun Measure(label: String, meaning: String, now: String, nowColour: Color, after: String?, afterColour: Color?) {
    Column(Modifier.clip(RoundedCornerShape(20.dp)).background(Look.card).padding(horizontal = 18.dp, vertical = 14.dp).width(324.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 17.sp, fontWeight = FontWeight(600), color = Look.ink)
        if (after == null || afterColour == null) {
            Text(now, fontSize = 40.sp, fontWeight = FontWeight(700), color = nowColour)
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(now, fontSize = 24.sp, fontWeight = FontWeight(600), color = Look.soft)
            Text("to", fontSize = 16.sp, color = Look.soft)
            Text(after, fontSize = 40.sp, fontWeight = FontWeight(700), color = afterColour)
        }
        Text(meaning, fontSize = 14.sp, color = Look.soft)
    }
}

/** Plays claps as the room returns them: now, with the panels, or (null) one after the other. */
@Composable
private fun Listen(label: String, treated: Boolean?) {
    val ui = rememberCoroutineScope()
    Button(
        modifier = Modifier.clip(RoundedCornerShape(28.dp)),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (Scan.playing) Look.card else if (treated == null) Look.accent else Look.raised,
            contentColor = if (treated == null && !Scan.playing) Look.sheet else Look.ink),
        onClick = {
            val scene = Scan.scene ?: return@Button
            if (Scan.playing) return@Button
            ui.launch {
                val pcm = runCatching { withContext(Dispatchers.Default) { if (treated == null) scene.compare() else scene.clap(treated) } }
                    .onFailure { Log.w("RoomTone", "tone: could not render", it) }.getOrNull()
                if (pcm != null && !Scan.playing) {
                    Log.i("RoomTone", "tone: clap, treated=$treated")
                    Scan.playing = true
                    Tone.play(pcm)
                    delay(Tone.millis(pcm))
                    Scan.playing = false
                }
            }
        },
    ) { Text(label, fontSize = 18.sp, fontWeight = FontWeight(600), color = if (Scan.playing) Look.soft else if (treated == null) Look.sheet else Look.ink) }
}

/** Searches for the best layout with the chosen number of panels and shows it in the room. */
internal fun design(ui: kotlinx.coroutines.CoroutineScope) {
    val scene = Scan.scene ?: return
    if (Scan.searching) return
    // A room already at its target needs nothing hung in it, and saying so is the honest design.
    val now = Scan.metrics
    if (now != null && now.rt <= Scan.use.target + 0.03f) {
        Scan.headline = "No panels needed for ${Scan.use.what} here."
        Sfx.play(Sfx.Kind.DONE)
        return
    }
    Scan.searching = true
    Scan.page = Page.DETAIL
    Sfx.play(Sfx.Kind.PRESS)
    val count = Scan.panels
    val banned = Scan.banned
    ui.launch {
        val found = runCatching { withContext(Dispatchers.Default) { scene.design(count, banned) } }
            .onFailure { Log.w("RoomTone", "plan: search failed", it) }.getOrNull()
        val best = found?.best
        if (found != null && best != null) {
            scene.show(best.patches)
            val v = best.verdict
            Scan.proposal = Proposal(
                Metrics(v.speechRt, v.speechClarity, v.flutter),
                best.patches.groupingBy { it.face }.eachCount(), best.patches.size, found.steps,
                best.patches.sortedWith(compareBy({ it.face.ordinal }, { it.u }, { it.v })).map { dev.roomtone.core.Placement.describe(it) }, found.trimmed, count)
            Log.i("RoomTone", "plan: kept clear ${banned.map { RoomScene.SHORT[it] }}")
            Log.i("RoomTone", "plan: %d panels, after rt=%.2f clarity=%.1f flutter=%.2f tried=%d".format(best.patches.size, v.speechRt, v.speechClarity, v.flutter, found.screened))
            for (step in found.steps) Log.i("RoomTone", "plan: ${step.agent}: ${step.text}")
            Sfx.play(Sfx.Kind.DONE)
        } else Scan.headline = "The search did not finish. See the log."
        Scan.searching = false
    }
}

/** The main action before there is a plan. */
@Composable
private fun Design() {
    val ui = rememberCoroutineScope()
    if (Scan.searching) { Text("Designing…", fontSize = 18.sp, fontWeight = FontWeight(600), color = Look.accent); return }
    Button(
        modifier = Modifier.clip(RoundedCornerShape(28.dp)),
        colors = ButtonDefaults.buttonColors(containerColor = Look.accent, contentColor = Look.sheet),
        onClick = { design(ui) },
    ) { Text("Design a treatment", fontSize = 18.sp, fontWeight = FontWeight(700), color = Look.sheet) }
}

/** How many panels to use. Changing it once a plan is shown designs again with the new number. */
@Composable
private fun PanelCount() {
    val ui = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Panels", fontSize = 16.sp, color = Look.soft)
        for (n in listOf(8, 16, 24)) {
            val on = Scan.panels == n
            Button(
                modifier = Modifier.clip(RoundedCornerShape(22.dp)).semantics { contentDescription = "Use up to $n panels" + if (on) ", selected" else "" },
                colors = ButtonDefaults.buttonColors(containerColor = if (on) Look.accent else Look.card, contentColor = if (on) Look.sheet else Look.ink),
                onClick = { if (!Scan.searching) { Scan.panels = n; if (Scan.proposal != null) design(ui) } },
            ) { Text("$n", fontSize = 16.sp, fontWeight = FontWeight(700), color = if (on) Look.sheet else Look.ink) }
        }
    }
}

private fun rtColour(v: Float) = Scan.use.target.let { t -> if (v < t - 0.2f) Look.warn else if (v <= t + 0.1f) Look.good else if (v <= t + 0.5f) Look.warn else Look.bad }
private fun clarityColour(v: Float) = if (v >= 2f) Look.good else if (v >= -2f) Look.warn else Look.bad
private fun flutterColour(v: Float) = if (v <= 0.4f) Look.good else if (v <= 0.7f) Look.warn else Look.bad
