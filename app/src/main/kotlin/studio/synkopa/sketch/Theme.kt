@file:OptIn(ExperimentalTextApi::class)

package studio.synkopa.sketch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

object C {
    val bg = Color(0xFF17191D); val panel = Color(0xFF202329); val raised = Color(0xFF30343C); val well = Color(0xFF0F1115); val lit = Color(0xFF4A505B)
    val text = Color(0xFFF4F6F9); val soft = Color(0xFFC0C6CF); val dim = Color(0xFFA8B0BB); val ink = Color(0xFF12151A)
    val yellow = Color(0xFFFDB400); val blue = Color(0xFF4F8EF7); val blueSoft = Color(0xFFCFE0FF); val blueDeep = Color(0xFF2C3A52)
    val red = Color(0xFFE05263); val orange = Color(0xFFE8A33D)
}

private fun geist(res: Int, vararg weights: Int) = FontFamily(weights.map { Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })
val Geist = geist(R.font.geist, 400, 500, 600)
val GeistMono = geist(R.font.geist_mono, 400, 500)

@Composable
fun SketchTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(primary = C.yellow, onPrimary = C.ink, background = C.bg, surface = C.panel, surfaceContainerLow = C.panel, surfaceContainerHigh = C.panel, onSurface = C.text, onSurfaceVariant = C.soft),
) { CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = Geist, color = C.text, fontSize = 16.sp), content = content) }

@Composable
fun Label(text: String, modifier: Modifier = Modifier, size: Int = 16, weight: Int = 400, color: Color = C.text, mono: Boolean = false, align: TextAlign? = null, lines: Int = Int.MAX_VALUE) =
    Text(text, modifier, color, fontSize = size.sp, lineHeight = (size * 1.25f).sp, fontWeight = FontWeight(weight), fontFamily = if (mono) GeistMono else Geist, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
fun Press(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, bg: Color = C.panel, fg: Color = C.text, enabled: Boolean = true, on: Boolean? = null, height: Dp = 48.dp, size: Int = 15, weight: Int = 500, describe: String? = null, repeat: Boolean = false, icon: (DrawScope.(Color) -> Unit)? = null) {
    val touch = remember { MutableInteractionSource() }
    if (repeat) { val held by touch.collectIsPressedAsState(); val act by rememberUpdatedState(onClick); LaunchedEffect(held) { if (held) { delay(450); while (true) { act(); delay(80) } } } }
    val ink = if (enabled) fg else C.dim.copy(alpha = .5f)
    Row(
        modifier.heightIn(min = height).clip(RoundedCornerShape(12.dp)).background(if (enabled) bg else C.panel)
            .clickable(touch, ripple(), enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { on?.let { selected = it }; describe?.let { contentDescription = it } }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        icon?.let { Glyph(it, ink) }
        if (text.isNotEmpty()) Label(text, size = size, weight = weight, color = ink, align = TextAlign.Center, lines = 2)
    }
}

/** A row of choices, one of them on. */
@Composable
fun <T> Choice(items: List<T>, on: T, label: (T) -> String, modifier: Modifier = Modifier, pick: (T) -> Unit) =
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.well).padding(4.dp), Arrangement.spacedBy(4.dp)) {
        items.forEach { Press(label(it), { pick(it) }, Modifier.weight(1f), if (it == on) C.raised else C.well, if (it == on) C.text else C.dim, on = it == on, size = 14, height = 44.dp) }
    }

@Composable
fun Glyph(draw: DrawScope.(Color) -> Unit, color: Color, size: Dp = 20.dp) = androidx.compose.foundation.Canvas(Modifier.size(size)) { draw(color) }

object Icons {
    private fun shape(vararg p: Float): DrawScope.(Color) -> Unit = { c ->
        drawPath(Path().apply { moveTo(p[0] * size.width, p[1] * size.height); for (i in 2 until p.size step 2) lineTo(p[i] * size.width, p[i + 1] * size.height); close() }, c)
    }
    private fun lines(vararg p: Float): DrawScope.(Color) -> Unit = { c ->
        for (i in p.indices step 4) drawLine(c, androidx.compose.ui.geometry.Offset(p[i] * size.width, p[i + 1] * size.height), androidx.compose.ui.geometry.Offset(p[i + 2] * size.width, p[i + 3] * size.height), size.width * .1f, androidx.compose.ui.graphics.StrokeCap.Round)
    }
    val play = shape(.2f, .08f, .92f, .5f, .2f, .92f)
    val stop = shape(.16f, .16f, .84f, .16f, .84f, .84f, .16f, .84f)
    val back = lines(.62f, .16f, .28f, .5f, .28f, .5f, .62f, .84f)
    val send = lines(.5f, .08f, .5f, .62f, .5f, .08f, .28f, .3f, .5f, .08f, .72f, .3f, .16f, .6f, .16f, .92f, .16f, .92f, .84f, .92f, .84f, .92f, .84f, .6f)
    val bin = lines(.12f, .24f, .88f, .24f, .4f, .1f, .6f, .1f, .24f, .26f, .3f, .92f, .3f, .92f, .7f, .92f, .7f, .92f, .76f, .26f)
    val mic: DrawScope.(Color) -> Unit = { c ->
        val w = size.width
        drawRoundRect(c, androidx.compose.ui.geometry.Offset(w * .34f, w * .04f), androidx.compose.ui.geometry.Size(w * .32f, w * .54f), androidx.compose.ui.geometry.CornerRadius(w * .16f))
        drawArc(c, 0f, 180f, false, androidx.compose.ui.geometry.Offset(w * .18f, w * .16f), androidx.compose.ui.geometry.Size(w * .64f, w * .58f), style = androidx.compose.ui.graphics.drawscope.Stroke(w * .08f))
        drawLine(c, androidx.compose.ui.geometry.Offset(w * .5f, w * .74f), androidx.compose.ui.geometry.Offset(w * .5f, w * .94f), w * .08f)
    }
    val logo: DrawScope.(Color) -> Unit = { _ ->
        val u = size.width / 658
        for ((x, y, w, grey) in listOf(listOf(204, 0, 454, 0), listOf(0, 140, 578, 0), listOf(0, 280, 329, 1), listOf(300, 420, 358, 1), listOf(80, 560, 578, 0), listOf(0, 700, 436, 0)))
            drawRect(if (grey == 1) Color(0xFFD0D0D0) else C.yellow, androidx.compose.ui.geometry.Offset(x * u, y * u), androidx.compose.ui.geometry.Size(w * u, 96 * u))
    }
}
