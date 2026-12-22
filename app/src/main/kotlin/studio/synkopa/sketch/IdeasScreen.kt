package studio.synkopa.sketch

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.synkopa.sketch.core.Idea

private const val CREDITS = "Your recordings stay on this phone. The app cannot use the internet.\n\n" +
    "The instruments are Synkopa's, played by its engine and shortened. Piano: Salamander Grand Piano V3 by Alexander Holm. E-piano: Greg Sullivan's E-Pianos, mapped by kinwie. Both CC BY 3.0 (creativecommons.org/licenses/by/3.0).\n\n" +
    "Guitar: Black And Green Guitars by Karoryfer Samples. Strings: VSCO 2 Community Edition by Versilian Studios. Both CC0.\n\n" +
    "Note finding for instruments: Basic Pitch, Copyright 2022 Spotify AB. Sound recognition: YAMNet by Google. Both Apache License 2.0 (apache.org/licenses/LICENSE-2.0), as are AndroidX and Kotlin.\n\n" +
    "ONNX Runtime by Microsoft, MIT License. Concentus, a port of the Opus decoder, BSD License (opus-codec.org/license). Geist font by The Geist Project Authors, SIL Open Font License 1.1.\n\n" +
    "Trained with FSD50K, GuitarSet and Vocadito (CC BY 4.0)."

private enum class Show(val label: String) { ALL("All"), VOICE("Voice"), INSTRUMENTS("Instruments") }

@Composable
fun IdeasScreen(ideas: List<Idea>, now: Long, open: (String) -> Unit, back: () -> Unit) {
    var find by remember { mutableStateOf("") }; var show by remember { mutableStateOf(Show.ALL) }; var about by remember { mutableStateOf(false) }
    val shown = ideas.filter { i -> (show == Show.ALL || i.take.source.voice == (show == Show.VOICE)) && (i.name.contains(find.trim(), true) || i.take.key?.contains(find.trim(), true) == true) }
    if (about) AlertDialog({ about = false }, { TextButton({ about = false }) { Label("Close", weight = 600, color = C.yellow) } },
        title = { Label("Synkopa Sketch ${BuildConfig.VERSION_NAME}", size = 20, weight = 600) }, text = { Label(CREDITS, Modifier.verticalScroll(rememberScrollState()), 14, color = C.soft) })
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Press("", back, Modifier.offset(x = (-8).dp), bg = C.bg, describe = "Back", icon = Icons.back); Label("Ideas", Modifier.weight(1f), 24, 600)
            Press("About", { about = true }, bg = C.bg, fg = C.soft)
        }
        if (ideas.isEmpty()) { Label("Nothing here yet. Go back and hum something.", Modifier.padding(top = 24.dp), color = C.soft); return@Column }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.well).padding(14.dp)) {
            if (find.isEmpty()) Label("Find by name or key", color = C.dim)
            BasicTextField(find, { find = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Find by name or key" }, singleLine = true, textStyle = TextStyle(C.text, 16.sp, fontFamily = Geist), cursorBrush = SolidColor(C.yellow))
        }
        Choice(Show.entries, show, { it.label }, Modifier.padding(vertical = 10.dp)) { show = it }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (shown.isEmpty()) item { Label("No ideas match.", Modifier.padding(vertical = 24.dp), color = C.soft) }
            items(shown, { it.id }) { i ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.panel).clickable(role = Role.Button) { open(i.id) }.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(84.dp, 48.dp).clip(RoundedCornerShape(8.dp)).background(C.well).padding(6.dp)) { MiniLoop(i.take, Modifier.fillMaxSize()) }
                    Column(Modifier.weight(1f)) {
                        Label(i.name, weight = 600, lines = 1)
                        Label(listOfNotNull(i.take.key, "${bpmText(i.take.bpm)} BPM", if (i.takes.size > 1) "${i.takes.size} takes" else null).joinToString(" · "), size = 14, color = C.soft, lines = 1)
                        Label(DateUtils.getRelativeTimeSpanString(i.created, now, DateUtils.MINUTE_IN_MILLIS).toString(), size = 13, color = C.dim, lines = 1)
                    }
                }
            }
        }
    }
}
