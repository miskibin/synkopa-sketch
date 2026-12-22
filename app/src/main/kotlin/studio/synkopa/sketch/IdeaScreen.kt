@file:OptIn(ExperimentalMaterial3Api::class)

package studio.synkopa.sketch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.synkopa.sketch.core.*
import kotlin.math.abs

fun bpmText(bpm: Double) = if (abs(bpm - Math.round(bpm)) < .05) "${Math.round(bpm)}" else "%.1f".format(java.util.Locale.ROOT, bpm)
/** Synkopa ships only the piano; the others it downloads when asked to. */
private fun kit(s: Sound) = when (s) { Sound.GUITAR -> "guitar" to 211; Sound.VIOLIN -> "violin" to 135; else -> null }?.let { (n, mb) -> ". In Synkopa, download the $n once ($mb MB)" } ?: ""
fun pitchName(key: Int) = PITCH_NAMES[Math.floorMod(key, 12)] + (key / 12 - 1)

private enum class Sheet { KEY, SOURCE, SEND, RENAME, DELETE }

@Composable
fun IdeaScreen(idea: Idea, playing: Boolean, busy: Boolean, message: String?, position: () -> Float, change: (Idea) -> Unit, source: (Source) -> Unit, play: () -> Unit, stop: () -> Unit, back: () -> Unit, newTake: () -> Unit, fix: () -> Unit, send: (Send) -> Unit, delete: () -> Unit) {
    val take = idea.take
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var chord by remember(idea.id, idea.current) { mutableStateOf<Int?>(null) }
    val found = take.notes.isNotEmpty() || take.chords.isNotEmpty()
    // every new tempo is worked out from the take as it was before the first one, so rounding does not add up
    val tempo = remember(idea.id, idea.current) { Retimed() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Press("", back, bg = C.bg, describe = "Back", icon = Icons.back)
            Label(idea.name, Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Rename", role = Role.Button) { sheet = Sheet.RENAME }.padding(8.dp), 20, 600, lines = 1)
            Press("", { sheet = Sheet.DELETE }, bg = C.bg, fg = C.soft, describe = "Delete idea", icon = Icons.bin)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp)) {
            Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(18.dp)).background(C.well).padding(12.dp)) {
                if (take.chords.isNotEmpty()) ChordTiles(take, playing, position) { chord = it }
                else if (found) Roll(take, -1, playing, position, Modifier.fillMaxSize().semantics { contentDescription = "The loop: ${take.notes.size} notes" })
                else Label("No notes found", Modifier.align(Alignment.Center), color = C.dim)
                if (busy) Box(Modifier.matchParentSize().background(C.well.copy(alpha = .8f)), Alignment.Center) { CircularProgressIndicator(Modifier.semantics { contentDescription = "Finding the notes" }, color = C.yellow) }
            }
            message?.let { Label(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, 15, color = C.orange) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val sure = take.sure >= SketchModel.SURE
                    Press(take.source.label + if (sure) "" else "?", { sheet = Sheet.SOURCE }, Modifier.weight(1f), enabled = !busy, fg = if (sure) C.text else C.orange, describe = "Heard: ${take.source.label.lowercase()}. Change")
                    if (found) Press(take.key ?: "Key", { sheet = Sheet.KEY }, Modifier.weight(1f), describe = "Key: ${take.key ?: "none"}. Change")
                }
                if (take.sure < SketchModel.SURE) Label("Not sure. Change it if it is something else", size = 14, color = C.orange)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel), verticalAlignment = Alignment.CenterVertically) {
                    val now by rememberUpdatedState(take); val give by rememberUpdatedState { t: Take -> change(idea.withTake(t)) }
                    Press("−", { give(tempo.to(now, Math.ceil(now.bpm) - 1)) }, Modifier.width(72.dp), size = 22, describe = "Slower", repeat = true)
                    Label("${bpmText(take.bpm)} BPM", Modifier.weight(1f), 18, 500, mono = true, align = androidx.compose.ui.text.style.TextAlign.Center, lines = 1)
                    Press("+", { give(tempo.to(now, Math.floor(now.bpm) + 1)) }, Modifier.width(72.dp), size = 22, describe = "Faster", repeat = true)
                }
            }
            if (found) Sounds(idea.sound) { change(idea.copy(sound = it)) }
            if (idea.takes.size > 1) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Take", size = 14, color = C.dim)
                Row(Modifier.horizontalScrollRow(), Arrangement.spacedBy(8.dp)) {
                    idea.takes.indices.forEach { i -> Press("${i + 1}", { change(idea.copy(current = i)) }, Modifier.width(52.dp), if (i == idea.current) C.raised else C.panel, if (i == idea.current) C.text else C.dim, on = i == idea.current, describe = "Take ${i + 1}") }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Press("New take", newTake, Modifier.weight(1f), icon = Icons.mic)
                if (take.chords.isEmpty()) Press(if (take.unsure > 0) "Fix notes (${take.unsure})" else "Fix notes", fix, Modifier.weight(1f), enabled = found)
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Press(if (playing) "Stop" else "Play", if (playing) stop else play, Modifier.weight(1f), C.yellow, C.ink, height = 60.dp, size = 18, weight = 600, icon = if (playing) Icons.stop else Icons.play)
            Press("Send", { sheet = Sheet.SEND }, Modifier.weight(1f), C.raised, height = 60.dp, size = 18, weight = 600, icon = Icons.send)
        }
    }
    val close = { sheet = null }
    when (sheet) {
        Sheet.SOURCE -> Pick("What is it?", close) { Source.entries.forEach { s -> Option(s.label, s.does, s == take.source) { close(); source(s) } } }
        Sheet.KEY -> Pick("Key", close) {
            val pick = { k: Key -> close(); change(idea.withTake(take.tuned(true, k.name))) }
            val first = take.keys.ifEmpty { listOfNotNull(take.key) }.mapNotNull(Key::parse)
            if (first.isNotEmpty()) { Label("Suggested", size = 14, color = C.dim); KeyRow(first, take.key, true, pick) }
            if (take.tunable) { Label("Notes", Modifier.padding(top = 8.dp), 14, color = C.dim); Choice(listOf(true, false), take.inKey, { if (it) "Pulled to the key" else "As sung" }) { change(idea.withTake(take.tuned(it))) } }
            if (take.notes.isNotEmpty()) Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Label(if (take.octave == 0) "Octave as recorded" else "Played ${abs(take.octave)} octave${if (abs(take.octave) > 1) "s" else ""} ${if (take.octave > 0) "up" else "down"}", Modifier.weight(1f))
                Press("−", { change(idea.withTake(take.copy(octave = take.octave - 1))) }, Modifier.width(56.dp), C.raised, enabled = take.octave > -2, size = 20, describe = "Octave down")
                Press("+", { change(idea.withTake(take.copy(octave = take.octave + 1))) }, Modifier.width(56.dp), C.raised, enabled = take.octave < 3, size = 20, describe = "Octave up")
            }
            for (minor in listOf(false, true)) {
                Label(if (minor) "All minor keys" else "All major keys", Modifier.padding(top = 8.dp), 14, color = C.dim)
                (0..11).chunked(6).forEach { row -> KeyRow(row.map { Key(it, minor) }, take.key, false, pick) }
            }
        }
        Sheet.SEND -> Pick("Send", close) { Send.entries.forEach { s -> if (found || s != Send.MIDI) Option(s.label, s.about + if (s == Send.PROJECT) kit(idea.sound) else "", false) { close(); send(s) } } }
        Sheet.RENAME -> {
            var name by remember { mutableStateOf(idea.name) }
            AlertDialog(close, { TextButton({ close(); if (name.isNotBlank()) change(idea.copy(name = name.trim())) }) { Label("Save", weight = 600, color = C.yellow) } }, dismissButton = { TextButton(close) { Label("Cancel") } },
                title = { Label("Name", size = 20, weight = 600) }, text = {
                    BasicTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.well).padding(14.dp), singleLine = true, textStyle = TextStyle(C.text, 17.sp, fontFamily = Geist), cursorBrush = SolidColor(C.yellow))
                })
        }
        Sheet.DELETE -> AlertDialog(close, { TextButton({ close(); delete() }) { Label("Delete", weight = 600, color = C.red) } }, dismissButton = { TextButton(close) { Label("Keep") } },
            title = { Label("Delete ${idea.name}?", size = 20, weight = 600) }, text = { Label(if (idea.takes.size == 1) "Its recording goes too. This cannot be undone." else "Its ${idea.takes.size} recordings go too. This cannot be undone.", color = C.soft) })
        null -> Unit
    }
    chord?.let { i ->
        val c = take.chords.getOrNull(i) ?: return@let
        val home = take.key?.let(Key::parse)?.chords.orEmpty()
        Pick("Chord ${i + 1}", { chord = null }) {
            val put = { x: Chord -> chord = null; change(idea.withTake(take.copy(chords = take.chords.mapIndexed { k, old -> if (k == i) old.copy(root = x.root, minor = x.minor, unsure = false) else old }))) }
            if (home.isNotEmpty()) { Label("In ${take.key}", size = 14, color = C.dim); ChordGrid(home, c.chord, put) }
            Label(if (home.isEmpty()) "All" else "Others", size = 14, color = C.dim); ChordGrid(Chord.all.filter { it !in home }, c.chord, put)
        }
    }
}

/** A take before and after the last change of tempo. */
private class Retimed {
    private var from: Take? = null; private var made: Take? = null
    fun to(take: Take, bpm: Double): Take = (if (take == made) from!! else take).let { from = it; it.atTempo(bpm) }.also { made = it }
}

@Composable
private fun KeyRow(keys: List<Key>, on: String?, full: Boolean, pick: (Key) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    keys.forEach { k ->
        val at = k.name == on
        Press(if (full) k.name else PITCH_NAMES[k.root] + if (k.minor) "m" else "", { pick(k) }, Modifier.weight(1f), if (at) C.yellow else C.raised, if (at) C.ink else C.text, on = at, weight = 600, describe = k.name)
    }
}

/** What plays the loop: the recording, or one of three instruments. Pictures only; their names are for screen readers. */
@Composable
private fun Sounds(on: Sound, pick: (Sound) -> Unit) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.panel).padding(5.dp), Arrangement.spacedBy(5.dp)) {
    Sound.entries.forEach { s ->
        Box(Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(14.dp)).background(if (s == on) C.lit else C.panel).then(if (s == on) Modifier.border(2.dp, C.yellow, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(role = Role.RadioButton) { pick(s) }.semantics { selected = s == on; contentDescription = if (s == Sound.ORIGINAL) "Play the recording" else "Play it on ${s.label.lowercase()}" }.padding(8.dp), Alignment.Center) {
            val art = when (s) { Sound.ORIGINAL -> null; Sound.PIANO -> R.drawable.piano; Sound.GUITAR -> R.drawable.guitar; Sound.VIOLIN -> R.drawable.violin }
            if (art == null) Glyph(Icons.mic, if (s == on) C.text else C.soft, 34.dp) else Image(painterResource(art), null, Modifier.fillMaxSize(), alpha = if (s == on) 1f else .8f)
        }
    }
}

@Composable
private fun Modifier.horizontalScrollRow() = this.then(Modifier.horizontalScroll(rememberScrollState()))

@Composable
private fun ChordGrid(chords: List<Chord>, on: Chord, pick: (Chord) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    chords.chunked(6).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        row.forEach { Press(it.name, { pick(it) }, Modifier.weight(1f), if (it == on) C.yellow else C.raised, if (it == on) C.ink else C.text, on = it == on, weight = 600) }
        repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
    } }
}

@Composable
private fun Pick(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.panel) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(8.dp)) { Label(title, Modifier.padding(bottom = 4.dp), 20, 600); content() }
}

@Composable
private fun Option(label: String, about: String, on: Boolean, pick: () -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) C.blueDeep else C.raised).clickable(role = Role.Button, onClick = pick).padding(horizontal = 14.dp, vertical = 11.dp)) {
    Label(label, weight = 600); Label(about, size = 14, color = C.soft)
}

/** 0..1 while playing, redrawn every frame; reads nothing while stopped. */
@Composable
fun rememberHead(playing: Boolean, position: () -> Float): State<Float> = produceState(0f, playing) { if (playing) while (true) withFrameNanos { value = position() } else value = 0f }

@Composable
private fun ChordTiles(take: Take, playing: Boolean, position: () -> Float, pick: (Int) -> Unit) {
    val head = rememberHead(playing, position)
    // four bars a row, as musicians read them; a tile is as wide as its chord is long
    val rows = take.chords.withIndex().groupBy { it.value.step / (STEPS_PER_BAR * 4) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        rows.values.forEach { row ->
            val used = row.sumOf { it.value.len }
            Row(Modifier.fillMaxWidth().height(if (rows.size == 1) 196.dp else 95.dp), Arrangement.spacedBy(4.dp)) {
                row.forEach { (i, c) ->
                    Box(Modifier.weight(c.len.toFloat()).fillMaxHeight().clip(RoundedCornerShape(10.dp)).drawBehind {
                        val at = head.value * take.steps
                        drawRect(if (c.unsure) C.orange.copy(alpha = .3f) else if (playing && at >= c.step && at < c.step + c.len) C.yellow else C.yellow.copy(alpha = .62f))
                    }.clickable(onClickLabel = "Change chord", role = Role.Button) { pick(i) }, Alignment.Center) {
                        Label(c.chord.name + if (c.unsure) "?" else "", size = if (row.size > 6) 15 else if (row.size > 4) 18 else 24, weight = 600, color = if (c.unsure) C.orange else C.ink, lines = 1)
                    }
                }
                val full = STEPS_PER_BAR * 4
                if (rows.size > 1 && used < full) Spacer(Modifier.weight((full - used).toFloat()))
            }
        }
    }
}

private class Lay(val low: Int, val high: Int, val steps: Int, val size: Size) {
    val row = size.height / (high - low + 1)
    fun x(step: Int) = size.width * step / steps
    fun y(key: Int) = (high - key) * row
}
private fun lay(take: Take, size: Size): Lay {
    val lo = take.notes.minOf { it.key }; val hi = take.notes.maxOf { it.key }
    val pad = ((11 - (hi - lo)) / 2).coerceAtLeast(1)
    return Lay(lo - pad, hi + pad, take.steps, size)
}

/** The notes of a loop over its bars. [pick] gets the note nearest to a tap. */
@Composable
fun Roll(take: Take, selected: Int, playing: Boolean, position: () -> Float, modifier: Modifier, pick: ((Int) -> Unit)? = null) {
    val head = rememberHead(playing, position)
    val now by rememberUpdatedState(take); val picked by rememberUpdatedState(pick)
    Canvas(modifier.then(if (pick == null) Modifier else Modifier.pointerInput(Unit) {
        detectTapGestures { p ->
            if (now.notes.isEmpty()) return@detectTapGestures
            val l = lay(now, Size(size.width.toFloat(), size.height.toFloat()))
            picked?.invoke(now.notes.indices.minBy { i ->
                val n = now.notes[i]
                val dx = (l.x(n.step) - p.x).coerceAtLeast(p.x - l.x(n.step + n.len)).coerceAtLeast(0f)
                dx + abs(l.y(n.key) + l.row / 2 - p.y) * .5f
            })
        }
    })) {
        if (take.notes.isEmpty()) return@Canvas
        val l = lay(take, size)
        for (b in 0..take.bars * 4) drawLine(if (b % 4 == 0) C.raised else C.panel, Offset(l.x(b * 4), 0f), Offset(l.x(b * 4), size.height), 1.dp.toPx())
        take.notes.forEachIndexed { i, n -> note(l, n, i == selected) }
        if (playing) drawLine(C.text, Offset(head.value * size.width, 0f), Offset(head.value * size.width, size.height), 2.dp.toPx())
    }
}

private fun DrawScope.note(l: Lay, n: Note, on: Boolean) {
    val h = l.row.coerceIn(4.dp.toPx(), 22.dp.toPx())
    val at = Offset(l.x(n.step) + 1, l.y(n.key) + (l.row - h) / 2)
    val s = Size((l.x(n.step + n.len) - l.x(n.step) - 2).coerceAtLeast(3f), h)
    val round = CornerRadius(4.dp.toPx())
    if (n.unsure) {
        // hollow, not only another shade
        drawRoundRect(C.orange.copy(alpha = .25f), at, s, round)
        drawRoundRect(C.orange, at + Offset(2f, 2f), Size((s.width - 4).coerceAtLeast(1f), s.height - 4), round, style = androidx.compose.ui.graphics.drawscope.Stroke(4f))
    } else drawRoundRect(C.yellow, at, s, round)
    if (on) drawRoundRect(Color.White, at - Offset(3f, 3f), Size(s.width + 6, s.height + 6), CornerRadius(5.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx()))
}

/** A loop in miniature, for lists. */
@Composable
fun MiniLoop(take: Take, modifier: Modifier) = Canvas(modifier) {
    if (take.chords.isNotEmpty()) take.chords.forEach { c ->
        drawRoundRect(C.yellow, Offset(size.width * c.step / take.steps, size.height * .25f), Size((size.width * c.len / take.steps - 2).coerceAtLeast(2f), size.height * .5f), CornerRadius(3f))
    } else if (take.notes.isNotEmpty()) {
        val l = lay(take, size)
        take.notes.forEach { n -> drawRect(C.yellow, Offset(l.x(n.step), l.y(n.key)), Size((l.x(n.step + n.len) - l.x(n.step) - 1).coerceAtLeast(2f), l.row.coerceAtLeast(3f))) }
    } else drawLine(C.raised, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3f)
}
