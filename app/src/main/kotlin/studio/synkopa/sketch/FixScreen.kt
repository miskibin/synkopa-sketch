package studio.synkopa.sketch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import studio.synkopa.sketch.core.*

@Composable
fun FixScreen(idea: Idea, playing: Boolean, position: () -> Float, change: (Idea) -> Unit, play: () -> Unit, stop: () -> Unit, back: () -> Unit) {
    val take = idea.take; val notes = take.notes
    val key = take.key?.let(Key::parse)
    var at by remember { mutableIntStateOf(notes.indexOfFirst { it.unsure }.coerceAtLeast(0)) }
    var inKey by remember { mutableStateOf(key != null) }
    val undo = remember { mutableStateListOf<List<Note>>() }
    val i = at.coerceIn(0, (notes.size - 1).coerceAtLeast(0)); val n = notes.getOrNull(i)
    fun put(new: List<Note>) { if (new === notes || new == notes) return; undo += notes; change(idea.withTake(take.copy(notes = new))) }

    BoxWithConstraints(Modifier.fillMaxSize()) { val tall = maxHeight; Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Press("", back, bg = C.bg, describe = "Back", icon = Icons.back)
            Label("Fix notes", Modifier.weight(1f).padding(8.dp), 20, 600)
            Press("Undo", { change(idea.withTake(take.copy(notes = undo.removeAt(undo.lastIndex)))) }, enabled = undo.isNotEmpty())
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(18.dp)).background(C.well).padding(12.dp)) {
            if (n == null) Label("No notes left. Undo brings them back.", Modifier.align(Alignment.Center), color = C.dim)
            else Roll(take, i, playing, position, Modifier.fillMaxSize().semantics { contentDescription = "Notes. Tap near one to choose it" }) { at = it }
        }
        Column(Modifier.heightIn(max = tall * .6f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Press("", { at = i - 1 }, Modifier.width(48.dp), enabled = i > 0, describe = "Previous note", icon = Icons.back)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(n?.let { pitchName(it.key + 12 * take.octave) } ?: "–", size = 22, weight = 600)
                    Label(if (n == null) "" else if (n.unsure) "Not sure about this one" else "Note ${i + 1} of ${notes.size}", size = 14, color = if (n?.unsure == true) C.orange else C.dim)
                }
                Press("›", { at = i + 1 }, Modifier.width(48.dp), enabled = i < notes.size - 1, size = 24, describe = "Next note")
            }
            if (n?.unsure == true) Press("Sounds right", { val new = Fix.accept(notes, i); put(new); new.indexOfFirst { it.unsure }.takeIf { it >= 0 }?.let { at = it } }, Modifier.fillMaxWidth(), C.blueDeep, C.blueSoft, weight = 600)
            val on = n != null; val scale = key.takeIf { inKey }
            Duo { Press("Lower", { put(Fix.move(notes, i, -1, scale)) }, Modifier.weight(1f), enabled = on); Press("Higher", { put(Fix.move(notes, i, 1, scale)) }, Modifier.weight(1f), enabled = on) }
            Duo { Press("Earlier", { put(Fix.shift(notes, i, -1, take.steps)) }, Modifier.weight(1f), enabled = on); Press("Later", { put(Fix.shift(notes, i, 1, take.steps)) }, Modifier.weight(1f), enabled = on) }
            Duo { Press("Shorter", { put(Fix.stretch(notes, i, -1, take.steps)) }, Modifier.weight(1f), enabled = on); Press("Longer", { put(Fix.stretch(notes, i, 1, take.steps)) }, Modifier.weight(1f), enabled = on) }
            Duo {
                Press(if (key == null) "No key found" else if (inKey) "In ${key.name}" else "Any note", { inKey = !inKey }, Modifier.weight(1f), if (inKey) C.raised else C.panel, enabled = key != null, on = inKey, describe = "Move only within the key")
                Press("Remove note", { put(Fix.remove(notes, i)) }, Modifier.weight(1f), fg = C.red, enabled = on)
            }
            Press(if (playing) "Stop" else "Play", if (playing) stop else play, Modifier.fillMaxWidth(), C.yellow, C.ink, height = 56.dp, size = 18, weight = 600, enabled = on, icon = if (playing) Icons.stop else Icons.play)
        }
    } }
}

@Composable
private fun Duo(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), content = content)
