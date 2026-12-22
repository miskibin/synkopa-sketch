package studio.synkopa.sketch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import studio.synkopa.sketch.core.Idea

@Composable
fun CaptureScreen(mic: Mic, live: Live, message: String?, ideas: List<Idea>, target: Idea?, micBlocked: Boolean, down: () -> Boolean, stop: () -> Unit, openIdeas: () -> Unit, openSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.logo, C.yellow, 28.dp)
            target?.let { Label("New take of ${it.name}", Modifier.padding(start = 14.dp), color = C.soft, lines = 1) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.well).then(if (mic == Mic.RECORDING) Modifier.border(2.dp, C.red, RoundedCornerShape(18.dp)) else Modifier)) {
            if (mic == Mic.RECORDING) Trace(live, Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 110.dp, bottom = 70.dp))
            Column(Modifier.padding(20.dp)) {
                when (mic) {
                    Mic.IDLE -> {
                        Label("Hum it.\nPlay it.", size = 46, weight = 600)
                        Label("Voice, guitar or piano. The app hears which one it is, then finds the tempo, key and notes.", Modifier.padding(top = 12.dp).widthIn(max = 290.dp), color = C.soft)
                    }
                    Mic.RECORDING -> {
                        Label("%d:%04.1f".format(java.util.Locale.ROOT, (live.seconds / 60).toInt(), live.seconds % 60), size = 34, weight = 500, mono = true)
                        Label(live.heard?.let { "Sounds like: ${it.lowercase()}" } ?: "Listening…", Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, 18, 600, if (live.heard == null) C.dim else C.yellow)
                    }
                    Mic.LISTENING -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), C.yellow, 3.dp)
                        Label("Finding the notes…", Modifier.padding(start = 14.dp), 20, 600)
                    }
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp), Arrangement.spacedBy(10.dp)) {
                if (mic == Mic.RECORDING) Label(if (live.seconds > Recorder.MAX_SECONDS - 20) "Stops at ${Recorder.MAX_SECONDS / 60} minutes" else "Let go, or tap again, to stop", size = 15, color = C.soft)
                else message?.let { Label(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, 15, color = C.orange) }
                if (micBlocked && mic == Mic.IDLE) Press("Open settings", openSettings, bg = C.blueDeep, fg = C.blueSoft)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp, horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.width(80.dp).clip(RoundedCornerShape(12.dp)).clickable(mic == Mic.IDLE, role = Role.Button, onClick = openIdeas).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(10.dp)).background(C.panel).padding(8.dp)) { ideas.firstOrNull()?.let { MiniLoop(it.take, Modifier.fillMaxSize()) } }
                Label(if (ideas.isEmpty()) "Ideas" else "Ideas · ${ideas.size}", Modifier.padding(top = 5.dp), 13, 500, C.soft, lines = 1)
            }
            Shutter(mic, down, stop)
            Spacer(Modifier.width(80.dp))
        }
    }
}

/** Hold it to record while held, or tap to start and tap to stop. */
@Composable
private fun Shutter(mic: Mic, down: () -> Boolean, stop: () -> Unit) {
    val now by rememberUpdatedState(mic); val start by rememberUpdatedState(down); val end by rememberUpdatedState(stop)
    Box(Modifier.size(104.dp).border(4.dp, C.text, CircleShape).pointerInput(Unit) {
        awaitEachGesture {
            val at = awaitFirstDown().uptimeMillis
            if (now == Mic.RECORDING) { end(); waitForUpOrCancellation(); return@awaitEachGesture }
            if (now != Mic.IDLE || !start()) return@awaitEachGesture
            var time = at
            do { val e = awaitPointerEvent(); time = e.changes.first().uptimeMillis } while (e.changes.any { it.pressed })
            if (time - at > HOLD_MS) end()
        }
    }.semantics {
        role = Role.Button; contentDescription = if (mic == Mic.RECORDING) "Stop recording" else "Record"
        onClick { if (mic == Mic.RECORDING) stop() else down(); true }
    }, Alignment.Center) {
        when (mic) {
            Mic.RECORDING -> Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(C.red))
            Mic.LISTENING -> Box(Modifier.size(84.dp).clip(CircleShape).background(C.raised))
            Mic.IDLE -> Box(Modifier.size(84.dp).clip(CircleShape).background(C.yellow), Alignment.Center) { Glyph(Icons.mic, C.ink, 34.dp) }
        }
    }
}
private const val HOLD_MS = 450

/** The last eight seconds of pitch, drawn as it is sung; loudness as a bar where there is no pitch. */
@Composable
private fun Trace(live: Live, modifier: Modifier) = Canvas(modifier) {
    val shown = (8 / Live.STEP).toInt()
    val points = live.trace.takeLast(shown)
    val sung = live.trace.filter { !it.isNaN() }
    val mid = if (sung.isEmpty()) 57f else (sung.min() + sung.max()) / 2
    val half = if (sung.isEmpty()) 8f else maxOf(8f, (sung.max() - sung.min()) / 2 + 2)
    fun y(midi: Float) = size.height * (0.5f - (midi - mid) / half / 2)
    for (k in -3..3) drawLine(C.panel, Offset(0f, size.height * (.5f + k / 7f)), Offset(size.width, size.height * (.5f + k / 7f)), 1.dp.toPx())
    val path = Path(); var pen = false
    points.forEachIndexed { i, m ->
        val x = size.width * i / (shown - 1)
        if (m.isNaN()) pen = false else { if (pen) path.lineTo(x, y(m)) else { path.moveTo(x, y(m)); path.lineTo(x + 1, y(m)) }; pen = true }
    }
    drawPath(path, C.yellow, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    val loud = (live.level * 6).coerceIn(0f, 1f)
    drawLine(C.raised, Offset(0f, size.height), Offset(size.width, size.height), 6.dp.toPx(), StrokeCap.Round)
    if (loud > .01f) drawLine(C.text, Offset(0f, size.height), Offset(size.width * loud, size.height), 6.dp.toPx(), StrokeCap.Round)
}
