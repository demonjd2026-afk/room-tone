package dev.roomtone.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
    Column(Modifier.fillMaxSize().background(Look.sheet).padding(horizontal = 28.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(Look.accent))
            Text("Room Tone", fontSize = 30.sp, fontWeight = FontWeight(700), color = Look.ink)
        }
        Text(Scan.headline, fontSize = 17.sp, color = Look.soft)

        if (Scan.metrics == null) {
            Button(
                modifier = Modifier.clip(RoundedCornerShape(28.dp)),
                colors = ButtonDefaults.buttonColors(containerColor = Look.accent, contentColor = Look.sheet),
                onClick = {
                    ui.launch {
                        if (!LaunchActivity.granted(context)) {
                            if (!LaunchActivity.ask(context)) { Scan.headline = "Room Tone needs the spatial data permission. Reopen the app to allow it."; return@launch }
                            Scan.headline = "Allow access to read the shape of this room."
                            // The answer arrives in the system's own prompt; wait for it here, up to two minutes.
                            var waited = 0
                            while (!LaunchActivity.granted(context) && waited++ < 400) delay(300)
                            if (!LaunchActivity.granted(context)) { Scan.headline = "Without that permission the room cannot be read."; return@launch }
                        }
                        Scan.headline = "Reading the room"
                        runCatching { nav.openStage(ROOM_STAGE, style = StageStyle.Mixed) }
                            .onFailure { Scan.headline = "Could not open the room view: ${it.message}" }
                    }
                },
            ) { Text("Read this room", fontSize = 18.sp, fontWeight = FontWeight(700), color = Look.sheet) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { Reading(Scan.metrics!!) }
                Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { Treatment(Scan.metrics!!) }
            }
        }
    }
}

/** Left column: how the room sounds now, and the paths behind the numbers. */
@Composable
private fun Reading(m: Metrics) {
    Heading("This room now", "Hear a clap", treated = false)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Tile("Reverberation", "%.2f s".format(m.rt), rtColour(m.rt), "0.4 to 0.6 s suits speech")
        Tile("Speech clarity", "%+.1f dB".format(m.clarity), clarityColour(m.clarity), "above +2 dB is clear")
        Tile("Flutter echo", "%.0f%%".format(m.flutter * 100f), flutterColour(m.flutter), "hard facing surfaces")
    }
    Text("Sound paths from the speaker to the listener", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in Scan.paths) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(p.colour))
            Text(p.name, modifier = Modifier.width(150.dp), fontSize = 16.sp, color = Look.ink)
            Text(if (p.delayMs < 0.05f) "arrives first" else "+%.1f ms".format(p.delayMs), modifier = Modifier.width(120.dp), fontSize = 16.sp, color = Look.soft)
            Text("%+.1f dB".format(p.levelDb), fontSize = 16.sp, color = Look.soft)
        }
    }
}

/** Right column: ask for a panel layout, then see what it changes and where the panels went. */
@Composable
private fun Treatment(before: Metrics) {
    val ui = rememberCoroutineScope()
    val p = Scan.proposal
    Text("Proposed treatment", fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
    if (p == null) {
        Text(
            if (Scan.searching) "Trying panel layouts against the acoustic model."
            else "Search for where ${RoomScene.PANELS} absorbing panels, 0.6 m by 1.2 m each, do the most for speech in this room. Windows and doors stay clear.",
            fontSize = 16.sp, color = Look.ink,
        )
        if (!Scan.searching) Button(
            modifier = Modifier.clip(RoundedCornerShape(28.dp)),
            colors = ButtonDefaults.buttonColors(containerColor = Look.accent, contentColor = Look.sheet),
            onClick = {
                val scene = Scan.scene ?: return@Button
                Scan.searching = true
                ui.launch {
                    val found = runCatching { withContext(Dispatchers.Default) { scene.design() } }
                        .onFailure { Log.w("RoomTone", "plan: search failed", it) }.getOrNull()
                    val best = found?.plans?.firstOrNull()
                    if (found != null && best != null) {
                        scene.show(best.patches)
                        val v = best.verdict
                        Scan.proposal = Proposal(
                            Metrics(v.speechRt, v.speechClarity, v.flutter),
                            best.patches.groupingBy { RoomScene.NAMES[it.face] ?: "Surface" }.eachCount().toList().sortedByDescending { it.second },
                            found.evaluations, best.patches.size)
                        Log.i("RoomTone", "plan: after rt=%.2f clarity=%.1f flutter=%.2f tried=%d".format(v.speechRt, v.speechClarity, v.flutter, found.evaluations))
                    } else Scan.headline = "The search did not finish. See the log."
                    Scan.searching = false
                }
            },
        ) { Text("Design a treatment", fontSize = 18.sp, fontWeight = FontWeight(700), color = Look.sheet) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("Reverberation", "%.2f s".format(p.after.rt), rtColour(p.after.rt), "was %.2f s".format(before.rt))
            Tile("Speech clarity", "%+.1f dB".format(p.after.clarity), clarityColour(p.after.clarity), "was %+.1f dB".format(before.clarity))
            Tile("Flutter echo", "%.0f%%".format(p.after.flutter * 100f), flutterColour(p.after.flutter), "was %.0f%%".format(before.flutter * 100f))
        }
        Heading("${p.panels} panels, shown in the room", "Hear it treated", treated = true)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, count) in p.placed) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(Look.accent))
                Text(name, modifier = Modifier.width(150.dp), fontSize = 16.sp, color = Look.ink)
                Text(if (count == 1) "1 panel" else "$count panels", fontSize = 16.sp, color = Look.soft)
            }
        }
        Text("%d layouts tried. Numbers come from the acoustic model with assumed wall materials, so treat them as a guide.".format(p.tried), fontSize = 13.sp, color = Look.soft)
    }
}

private fun rtColour(v: Float) = if (v <= 0.6f) Look.good else if (v <= 1.0f) Look.warn else Look.bad
private fun clarityColour(v: Float) = if (v >= 2f) Look.good else if (v >= -2f) Look.warn else Look.bad
private fun flutterColour(v: Float) = if (v <= 0.4f) Look.good else if (v <= 0.7f) Look.warn else Look.bad

/** A section label with a small button beside it that plays the clap for that state of the room. */
@Composable
private fun Heading(label: String, action: String, treated: Boolean) {
    val ui = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight(600), color = Look.soft)
        Button(
            modifier = Modifier.clip(RoundedCornerShape(22.dp)),
            colors = ButtonDefaults.buttonColors(containerColor = Look.card, contentColor = Look.ink),
            onClick = {
                val scene = Scan.scene ?: return@Button
                ui.launch {
                    val pcm = runCatching { withContext(Dispatchers.Default) { scene.clap(treated) } }
                        .onFailure { Log.w("RoomTone", "tone: could not render", it) }.getOrNull()
                    if (pcm != null) Tone.play(pcm)
                }
            },
        ) { Text(action, fontSize = 14.sp, fontWeight = FontWeight(600), color = Look.ink) }
    }
}

@Composable
private fun Tile(label: String, value: String, colour: Color, hint: String) {
    Column(Modifier.clip(RoundedCornerShape(18.dp)).background(Look.card).padding(14.dp).width(138.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 14.sp, color = Look.soft)
        Text(value, fontSize = 30.sp, fontWeight = FontWeight(700), color = colour)
        Text(hint, fontSize = 12.sp, color = Look.soft)
    }
}
