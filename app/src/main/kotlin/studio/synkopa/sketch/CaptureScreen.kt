package studio.synkopa.sketch

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import studio.synkopa.sketch.core.Idea
import studio.synkopa.sketch.core.Metronome
import studio.synkopa.sketch.core.PITCH_NAMES
import studio.synkopa.sketch.core.Taps
import kotlin.math.floor

@Composable
fun CaptureScreen(mic: Mic, live: Live, message: String?, ideas: List<Idea>, target: Idea?, micBlocked: Boolean, down: () -> Boolean, stop: () -> Unit, openIdeas: () -> Unit, openSettings: () -> Unit, tempo: Int? = null, beats: () -> Float = { 0f }, setTempo: (Int?) -> Unit = {}, note: Int? = null, setNote: (Int?) -> Unit = {}) {
    val give = rememberUpdatedState(setTempo); val tapping = remember { Tapping(give) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        if (target == null) Spacer(Modifier.height(12.dp)) else Label("New take of ${target.name}", Modifier.padding(start = 8.dp, top = 14.dp, bottom = 14.dp), color = C.soft, lines = 1)
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.well).then(if (mic == Mic.RECORDING) Modifier.border(2.dp, C.red, RoundedCornerShape(18.dp)) else Modifier)) {
            val beat = if (mic != Mic.RECORDING || tempo == null) 0 else { var b by remember { mutableIntStateOf(-Metronome.COUNT_IN) }; LaunchedEffect(Unit) { while (true) withFrameNanos { b = floor(beats()).toInt() } }; b }
            if (mic == Mic.RECORDING && beat < 0) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Label("${beat + Metronome.COUNT_IN + 1}", size = 160, weight = 600, color = C.yellow)
                Label("Come in after 4", size = 18, weight = 600, color = C.soft)
            }
            if (mic == Mic.RECORDING && beat >= 0) Trace(live, Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 110.dp, bottom = 70.dp))
            if (mic == Mic.IDLE) BoxWithConstraints { val tight = maxHeight < 330.dp * LocalDensity.current.fontScale /* a small phone, or large text */; Column(Modifier.fillMaxSize().padding(20.dp)) {
                if (ideas.isEmpty()) {
                    Label(if (tight) "Hum it. Play it." else "Hum it.\nPlay it.", size = if (tight) 26 else 40, weight = 600)
                    if (!tight) Label("Voice, guitar or piano. The app finds the tempo, key and notes.", Modifier.padding(top = 10.dp).widthIn(max = 290.dp), color = C.soft)
                }
                TapTempo(tempo, tight, tapping, { setTempo(null) }, Modifier.weight(1f).fillMaxWidth())
                BaseNote(note, tight, setNote)
                message?.let { Label(it, Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }, 15, color = C.orange) }
                if (micBlocked) Press("Open settings", openSettings, Modifier.padding(top = 10.dp), bg = C.blueDeep, fg = C.blueSoft)
            } }
            Column(Modifier.padding(20.dp)) {
                when (mic) {
                    Mic.IDLE -> Unit
                    Mic.RECORDING -> if (beat >= 0) {
                        if (tempo != null) Row(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            for (i in 0..3) Box(Modifier.size(12.dp).clip(CircleShape).background(if (i == beat % 4) C.yellow else C.raised))
                            Label("$tempo BPM" + if (note == null) "" else " · ${PITCH_NAMES[note]}", Modifier.padding(start = 4.dp), 15, color = C.soft)
                        }
                        Label("%d:%04.1f".format(java.util.Locale.ROOT, (live.seconds / 60).toInt(), live.seconds % 60), size = 34, weight = 500, mono = true)
                        Label(live.heard?.let { "Sounds like: ${it.lowercase()}" } ?: "Listening…", Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, 18, 600, if (live.heard == null) C.dim else C.yellow)
                    }
                    Mic.LISTENING -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), C.yellow, 3.dp)
                        Label("Finding the notes…", Modifier.padding(start = 14.dp), 20, 600)
                    }
                }
            }
            if (mic == Mic.RECORDING) Label(if (live.seconds > Recorder.MAX_SECONDS - 20) "Stops at ${Recorder.MAX_SECONDS / 60} minutes" else "Let go, or tap again, to stop", Modifier.align(Alignment.BottomStart).padding(20.dp), 15, color = C.soft)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp, horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.width(80.dp).clip(RoundedCornerShape(12.dp)).clickable(mic == Mic.IDLE, role = Role.Button, onClick = { tapping.settle(); openIdeas() }).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(10.dp)).background(C.panel).padding(8.dp)) { ideas.firstOrNull()?.let { MiniLoop(it.take, Modifier.fillMaxSize()) } }
                Label(if (ideas.isEmpty()) "Ideas" else "Ideas · ${ideas.size}", Modifier.padding(top = 5.dp), 13, 500, C.soft, lines = 1)
            }
            Shutter(mic, { tapping.settle(); down() }, stop)
            Spacer(Modifier.width(80.dp))
        }
    }
}

/** Tapping in progress: the tempo changes with every tap and is taken [Taps.DONE] after the last, or when recording starts. */
private class Tapping(private val take: State<(Int?) -> Unit>) {
    private val taps = Taps()
    /** When the last tap was; the metronome swings on from it. */
    var last by mutableLongStateOf(0L); private set
    var side by mutableStateOf(false); private set
    var on by mutableStateOf(false); private set
    var bpm by mutableStateOf<Int?>(null); private set

    fun tap(at: Long) { taps.tap(at)?.let { bpm = it }; last = at; side = !side; on = true }
    fun settle() { if (on) { bpm?.let(take.value); bpm = null; on = false } }
}

/** A metronome to tap on for as long as you like. It starts once the tapping has stopped. Left alone, nothing changes. */
@Composable
private fun TapTempo(tempo: Int?, tight: Boolean, tapping: Tapping, turnOff: () -> Unit, modifier: Modifier) {
    val left = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(tapping.last) {
        if (!tapping.on) return@LaunchedEffect
        val start = withFrameNanos { left.floatValue = 1f; it }
        while (left.floatValue > 0) withFrameNanos { left.floatValue = (1 - (it - start) / 1e6f / Taps.DONE).coerceAtLeast(0f) }
        tapping.settle()
    }
    val on = tempo != null && !tapping.on
    // it swings on in the tapped tempo, unless the phone is set to show no animations
    val still = remember { !android.animation.ValueAnimator.areAnimatorsEnabled() }
    val phase by produceState(0f, tempo, on, still) { value = 0f; if (on && !still) while (true) withInfiniteAnimationFrameNanos { value = ((android.os.SystemClock.uptimeMillis() - tapping.last) * tempo!! / 60_000.0 % 2).toFloat() } }
    val shown = if (tapping.on) tapping.bpm else tempo
    Column(modifier, Arrangement.Center, Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f, false).clip(RoundedCornerShape(24.dp)).pointerInput(tapping) { awaitEachGesture { val d = awaitFirstDown(); tapping.tap(d.uptimeMillis); waitForUpOrCancellation() } }
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = if (shown == null) "Tap tempo" else "Tap tempo, now $shown BPM"; onClick { tapping.tap(android.os.SystemClock.uptimeMillis()); true } }
            .padding(horizontal = 28.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.weight(1f, false).heightIn(max = 170.dp).aspectRatio(.8f)) {
                val side = if (tapping.side) 1f else -1f
                metronome(if (tapping.on) side else if (tempo == null) .55f else side * kotlin.math.cos(phase * Math.PI).toFloat(), if (shown != null || tapping.on) C.yellow else C.dim)
            }
            Box(Modifier.padding(top = 10.dp).heightIn(min = 34.dp), Alignment.Center) {
                Label(if (shown != null) "$shown BPM" else if (tapping.on) "Keep tapping" else "Tap a tempo", size = if (shown != null) 26 else 18, weight = 600, color = if (shown != null || tapping.on) C.text else C.soft, lines = 1)
            }
        }
        // always there, so that the metronome does not move under the finger
        Column(Modifier.heightIn(min = if (tight) 58.dp else 84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (tapping.on) {
                Canvas(Modifier.padding(top = 8.dp, bottom = 10.dp).size(170.dp, 6.dp).semantics { contentDescription = "Time left to tap" }) {
                    drawLine(C.raised, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height, StrokeCap.Round)
                    if (left.floatValue > 0) drawLine(C.yellow, Offset(0f, size.height / 2), Offset(size.width * left.floatValue, size.height / 2), size.height, StrokeCap.Round)
                }
                if (tapping.bpm != null) Label("Stop tapping to start the metronome", size = 15, color = C.soft, align = androidx.compose.ui.text.style.TextAlign.Center, lines = if (tight) 1 else 2)
            } else if (tempo != null) {
                if (!tight) Label("Counts to 4, then you come in", size = 15, color = C.soft)
                Press("Turn off", turnOff, Modifier.padding(top = 10.dp), bg = C.raised, describe = "Turn the metronome off")
            }
        }
    }
}

/** An octave of keys to choose the note that the metronome plays and the key is built on. The chosen one, tapped again, lets go. */
@Composable
private fun BaseNote(note: Int?, tight: Boolean, set: (Int?) -> Unit) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Label(if (note == null) "Base note" else "Base note ${PITCH_NAMES[note]}", Modifier.padding(bottom = 8.dp), 15, if (note == null) 400 else 600, if (note == null) C.soft else C.text, lines = 1)
    BoxWithConstraints(Modifier.widthIn(max = 340.dp).fillMaxWidth().height(if (tight) 60.dp else 76.dp)) {
        val white = maxWidth / 7
        @Composable fun key(n: Int, modifier: Modifier, colour: Color) = Box(modifier.padding(horizontal = 1.5.dp).clip(RoundedCornerShape(bottomStart = 7.dp, bottomEnd = 7.dp, topStart = 3.dp, topEnd = 3.dp)).background(if (n == note) C.yellow else colour)
            .clickable(role = Role.RadioButton) { set(if (n == note) null else n) }.semantics { selected = n == note; contentDescription = "Base note ${PITCH_NAMES[n]}" }.padding(bottom = 4.dp), Alignment.BottomCenter) {
            if (PITCH_NAMES[n].length == 1) Label(PITCH_NAMES[n], size = 13, weight = 500, color = if (n == note) C.ink else C.dim, lines = 1)
        }
        listOf(0, 2, 4, 5, 7, 9, 11).forEachIndexed { i, n -> key(n, Modifier.offset(x = white * i).size(white, maxHeight), C.raised) }
        // a rim of the panel around the short keys sets them off
        for ((n, i) in listOf(1 to 1, 3 to 2, 6 to 4, 8 to 5, 10 to 6)) Box(Modifier.offset(x = white * i - white * .36f).size(white * .72f, maxHeight * .6f).clip(RoundedCornerShape(bottomStart = 9.dp, bottomEnd = 9.dp)).background(C.well).padding(horizontal = 1.dp).padding(bottom = 2.5.dp)) { key(n, Modifier.fillMaxSize(), C.black) }
    }
}

/** [swing] -1..1 is where the arm is. */
private fun DrawScope.metronome(swing: Float, ink: Color) {
    val w = size.width; val h = size.height; val line = w * .035f
    val body = Path().apply { moveTo(w * .36f, h * .06f); lineTo(w * .64f, h * .06f); lineTo(w * .88f, h * .95f); lineTo(w * .12f, h * .95f); close() }
    drawPath(body, C.panel); drawPath(body, C.lit, style = Stroke(line, join = StrokeJoin.Round))
    drawLine(C.lit, Offset(w * .185f, h * .72f), Offset(w * .815f, h * .72f), line)
    rotate(swing * 24, Offset(w / 2, h * .72f)) {
        drawLine(ink, Offset(w / 2, h * .72f), Offset(w / 2, h * .1f), line * 1.3f, StrokeCap.Round)
        drawRoundRect(ink, Offset(w * .42f, h * .27f), Size(w * .16f, h * .1f), CornerRadius(w * .03f))
    }
    drawCircle(ink, w * .045f, Offset(w / 2, h * .72f))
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
