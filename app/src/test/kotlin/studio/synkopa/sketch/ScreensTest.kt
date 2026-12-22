package studio.synkopa.sketch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import studio.synkopa.sketch.core.*
import java.io.File
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val tune = listOf(57, 60, 64, 62, 60, 57, 55, 57, 60, 62, 64, 67, 64, 62, 60, 57)
    private val take = Take("take-1.wav", 9.8, Source.LOW, .93, 98.0, .3, 4, "A minor", tune.mapIndexed { i, k -> Note(i * 4, 3, k, i == 5 || i == 11, k + .3) }, inKey = true, octave = 1, keys = listOf("A minor", "C major", "D minor"))
    private val riff = take.copy(source = Source.GUITAR, sure = .5, notes = emptyList(), chords = listOf(9 to true, 5 to false, 0 to false, 7 to false).mapIndexed { i, (r, m) -> ChordBlock(i * 16, 16, r, m, i == 2) })
    private val hum = Idea("a", "Voice 3", 0, listOf(take, take), 1)
    private val guitar = Idea("b", "Guitar 1", 0, listOf(riff), sound = Sound.PIANO)

    private fun show(content: @Composable () -> Unit) = rule.setContent { SketchTheme { Box(Modifier.fillMaxSize().background(C.bg)) { content() } } }
    private fun shot(name: String) = rule.onAllNodes(isRoot()).onLast().captureRoboImage("build/screens/$name.png")

    @Composable private fun Open(start: Idea, playing: Boolean = false, message: String? = null, sent: (Send) -> Unit = {}, seen: (Idea) -> Unit = {}) {
        var idea by remember { mutableStateOf(start) }
        IdeaScreen(idea, playing, false, message, { .4f }, { idea = it; seen(it) }, {}, {}, {}, {}, {}, {}, sent, {})
    }

    @Test fun captureIdle() { show { CaptureScreen(Mic.IDLE, Live(), null, listOf(hum, guitar), null, false, { true }, {}, {}, {}) }; shot("capture") }
    @Test @Config(qualifiers = "w320dp-h568dp-320dpi", fontScale = 1.3f) fun smallPhoneFirstStart() {
        show { CaptureScreen(Mic.IDLE, Live(), null, emptyList(), null, false, { true }, {}, {}, {}) }; shot("small-first"); rule.onNodeWithText("Tap a tempo", useUnmergedTree = true).assertIsDisplayed()
    }
    @Test @Config(qualifiers = "w320dp-h568dp-320dpi", fontScale = 1.3f) fun smallPhoneMetronomeAndMessage() {
        show { CaptureScreen(Mic.IDLE, Live(), "Nothing was heard. Try again, closer to the phone.", listOf(hum), null, false, { true }, {}, {}, {}, 96) }; shot("small-tempo"); rule.onNodeWithText("Turn off").assertIsDisplayed()
    }

    @Test fun captureRecording() {
        val trace = List(62) { if (it % 11 == 10) Float.NaN else 57f + tune[it / 11] % 7 + .3f * sin(it.toFloat()) }
        show { CaptureScreen(Mic.RECORDING, Live(6.2, trace, .1f, "Low voice"), null, listOf(hum), hum, false, { true }, {}, {}, {}) }; shot("recording")
        rule.onNodeWithText("Sounds like: low voice").assertExists()
    }

    @Test fun metronomeStartsOnceTheTappingHasStopped() {
        var tempo by mutableStateOf<Int?>(null); val order = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        show { CaptureScreen(Mic.IDLE, Live(), null, listOf(hum), null, false, { order += "record at $tempo"; true }, {}, {}, {}, tempo, setTempo = { tempo = it }) }
        val pad = rule.onNodeWithContentDescription("Tap tempo", substring = true)
        fun wait(ms: Long) = rule.mainClock.advanceTimeBy(ms)
        fun tap(gap: Long) { pad.performTouchInput { down(center); advanceEventTime(80); up() }; wait(gap - 80) }
        fun bpm() = pad.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription][0].filter { it.isDigit() }.toIntOrNull()
        tap(600); tap(600); assertNull(bpm()); rule.onNodeWithText("Keep tapping", useUnmergedTree = true).assertExists()
        // it can be tapped on, and shows the tempo it hears, but nothing is switched on
        repeat(8) { tap(600) }; assertEquals(100.0, bpm()!!.toDouble(), 4.0); shot("tapping")
        repeat(5) { tap(450) }; assertEquals(133.0, bpm()!!.toDouble(), 8.0); assertNull(tempo); rule.onNodeWithText("Turn off").assertDoesNotExist()
        val heard = bpm(); wait(2300); assertNull(tempo); wait(500); assertEquals(heard, tempo); wait(100); shot("tempo")
        // too few taps change nothing; recording does not wait for the bar to run out
        tap(600); wait(3200); assertEquals(heard, tempo)
        repeat(5) { tap(750) }; val next = bpm()!!; assertEquals(80.0, next.toDouble(), 4.0); assertEquals(heard, tempo)
        rule.onNodeWithContentDescription("Record").performTouchInput { down(center); advanceEventTime(80); up() }; wait(50); assertEquals(listOf("record at $next"), order)
        rule.onNodeWithText("Turn off").performClick(); wait(50); assertNull(tempo)
    }

    @Test fun baseNoteIsHummed() {
        var note by mutableStateOf<Int?>(null); var tuning by mutableStateOf(false)
        show { CaptureScreen(Mic.IDLE, Live(), null, listOf(hum), null, false, { true }, {}, {}, {}, 96, note = note, tuning = tuning, tune = { tuning = !tuning }, forgetNote = { note = null }) }
        rule.onNodeWithText("Hum a base note").performClick(); rule.onNodeWithText("Hum one note…").assertExists(); shot("humming")
        rule.runOnIdle { tuning = false; note = 9 }; rule.onNodeWithText("Base note  A").assertExists(); shot("note")
        rule.onNodeWithContentDescription("No base note").performClick(); rule.onNodeWithText("Hum a base note").assertExists()
    }

    @Test fun metronomeCountsInThenShowsTheBeat() {
        var beat by mutableStateOf(-2f)
        rule.mainClock.autoAdvance = false
        show { CaptureScreen(Mic.RECORDING, Live(2.4, List(24) { 60f }, .1f), null, listOf(hum), null, false, { true }, {}, {}, {}, 96, { beat }, note = 9) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("3").assertExists(); rule.onNodeWithText("Listening…").assertDoesNotExist(); shot("countin")
        beat = 5.2f; rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Listening…").assertExists(); rule.onNodeWithText("96 BPM · A").assertExists(); shot("beat")
    }

    @Test fun shutterHoldsAndTaps() {
        var mic by mutableStateOf(Mic.IDLE); var stops = 0
        show { CaptureScreen(mic, Live(), null, emptyList(), null, false, { mic = Mic.RECORDING; true }, { stops++; mic = Mic.IDLE }, {}, {}) }
        fun button() = rule.onNodeWithContentDescription(if (mic == Mic.IDLE) "Record" else "Stop recording")
        button().performTouchInput { down(center); advanceEventTime(900); up() }
        rule.runOnIdle { assertEquals(1, stops); assertEquals(Mic.IDLE, mic) }
        button().performTouchInput { down(center); advanceEventTime(120); up() }
        rule.runOnIdle { assertEquals(1, stops); assertEquals(Mic.RECORDING, mic) }
        button().performTouchInput { down(center); advanceEventTime(120); up() }
        rule.runOnIdle { assertEquals(2, stops); assertEquals(Mic.IDLE, mic) }
    }

    @Test fun ideaWithNotes() {
        var last = hum; show { Open(hum) { last = it } }; shot("idea")
        rule.onNodeWithContentDescription("Play it on piano").performScrollTo().performClick(); assertEquals(Sound.PIANO, last.sound)
        rule.onNodeWithContentDescription("Faster").performScrollTo().performClick(); assertEquals(99.0, last.take.bpm, 0.0)
        // held down it runs, and there and back leaves every note where it was
        rule.onNodeWithContentDescription("Faster").performTouchInput { down(center); advanceEventTime(4000); up() }; val far = last.take.bpm; assertTrue("$far", far > 120)
        while (last.take.bpm > 98) rule.onNodeWithContentDescription("Slower").performClick()
        assertEquals(take.notes, last.take.notes)
        rule.onNodeWithContentDescription("Take 1").performScrollTo().performClick(); assertEquals(0, last.current)
    }

    @Test fun ideasWithASoundThatIsGoneStillOpen() {
        val root = java.nio.file.Files.createTempDirectory("ideas").toFile(); val store = Store(root)
        store.save(hum.copy(sound = Sound.PIANO)); val f = java.io.File(root, "${hum.id}/idea.json"); f.writeText(f.readText().replace("\"PIANO\"", "\"BASS\""))
        assertEquals(listOf(hum.copy(sound = Sound.ORIGINAL)), store.all())
    }

    @Test fun sendingSaysWhichInstrumentSynkopaMustDownload() {
        show { Open(hum.copy(sound = Sound.VIOLIN)) {} }
        rule.onNodeWithText("Send").performClick(); rule.onNodeWithText("download the violin once (135 MB)", substring = true).assertExists()
    }

    @Test fun keyPullsTheNotes() {
        var last = hum; show { Open(hum) { last = it } }
        rule.onNodeWithContentDescription("Key: A minor. Change").performScrollTo().performClick(); shot("key")
        rule.onNodeWithText("C major").performClick(); assertEquals("C major", last.take.key); rule.onNodeWithContentDescription("Key: C major. Change").performClick()
        rule.onNodeWithContentDescription("F# major").performClick()
        assertEquals("F# major", last.take.key); assertTrue(last.take.notes.all { Math.floorMod(it.key, 12) in Key(6, false).scale })
        rule.onNodeWithContentDescription("Key: F# major. Change").performClick()
        rule.onNodeWithText("As sung").performScrollTo().performClick(); assertEquals(tune, last.take.notes.map { it.key })
        rule.onNodeWithContentDescription("Octave down").performScrollTo().performClick(); assertEquals(0, last.take.octave)
    }

    @Test fun chordsCanBeChanged() {
        var last = guitar; show { Open(guitar) { last = it } }; shot("chords")
        rule.onNodeWithText("Not sure. Change it if it is something else").assertExists()
        rule.onNodeWithText("C?").performClick(); shot("chord-sheet")
        rule.onNodeWithText("Dm").performClick()
        assertEquals("Dm", last.take.chords[2].chord.name); assertEquals(0, last.take.unsure)
    }

    @Test fun nothingFoundKeepsTheRecordingAndOffersNoMidi() {
        show { Open(hum.copy(takes = listOf(take.copy(notes = emptyList())), current = 0), message = "No tune was found in it, but the recording is saved.") }; shot("nothing")
        rule.onNodeWithText("Send").performClick(); rule.onNodeWithText("Recording").assertExists(); rule.onNodeWithText("MIDI file").assertDoesNotExist()
    }

    @Test fun sendSheet() {
        var sent: Send? = null; show { Open(hum, sent = { sent = it }) }
        rule.onNodeWithText("Send").performClick(); shot("send"); rule.onNodeWithText("Synkopa project").performClick(); assertEquals(Send.PROJECT, sent)
    }

    @Test fun fixNotes() {
        var idea by mutableStateOf(hum); show { FixScreen(idea, false, { 0f }, { idea = it }, {}, {}, {}) }; shot("fix")
        rule.onNodeWithText("Not sure about this one").assertExists()
        rule.onNodeWithText("Sounds right").performClick(); assertEquals(1, idea.take.unsure)
        rule.onNodeWithText("Higher").performScrollTo().performClick(); assertEquals(69, idea.take.notes[11].key)
        rule.onNodeWithText("Undo").performClick(); assertEquals(67, idea.take.notes[11].key)
    }

    @Test @Config(qualifiers = "w320dp-h568dp-320dpi", fontScale = 1.3f) fun smallPhoneLargeText() {
        rule.mainClock.autoAdvance = false // the playhead moves for as long as it plays
        show { Open(hum, true) }; shot("small-idea")
    }
    @Test @Config(qualifiers = "w320dp-h568dp-320dpi", fontScale = 1.3f) fun smallPhoneFix() { show { FixScreen(hum, false, { 0f }, {}, {}, {}, {}) }; shot("small-fix") }

    @Test fun ideasListFilters() {
        val long = guitar.copy(id = "c", name = "The one from the train with a very long name that will not fit", created = System.currentTimeMillis() - 7_200_000)
        show { IdeasScreen(listOf(hum, guitar, long).map { if (it.created == 0L) it.copy(created = System.currentTimeMillis() - 86_400_000) else it }, System.currentTimeMillis(), {}, {}) }; shot("ideas")
        rule.onNodeWithText("Voice").performClick(); rule.onNodeWithText("Guitar 1").assertDoesNotExist(); rule.onNodeWithText("Voice 3").assertExists()
        rule.onNodeWithText("About").performClick(); shot("about")
    }

    @Test fun aQuickChangeDoesNotKeepTheLoopFromPlaying() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        Store(File(app.filesDir, "ideas")).save(hum.copy(sound = Sound.VIOLIN))
        val m = SketchModel(app, warmUp = false); val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        fun until(ms: Long = 20_000, ok: () -> Boolean): Boolean { val end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end) { looper.idle(); if (ok()) return true; Thread.sleep(5) }; return false }
        assertTrue(until { m.ui.value.ideas.isNotEmpty() })
        m.go(Screen.Open("a")); m.change(m.ui.value.ideas[0].copy(sound = Sound.PIANO))
        assertTrue(until { m.ui.value.playing })
        // stopped, it stays stopped when something is changed
        m.stopPlaying(); m.change(m.ui.value.ideas[0].copy(sound = Sound.GUITAR)); assertFalse(until(1500) { m.ui.value.playing })
    }

    @Test fun cannotUseTheInternet() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val asked = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toList()
        assertTrue("$asked", "android.permission.RECORD_AUDIO" in asked && "android.permission.INTERNET" !in asked)
    }

    @Test fun storeKeepsIdeasAndSkipsBrokenOnes() {
        val dir = File.createTempFile("ideas", "").apply { delete() }; val s = Store(dir)
        s.save(hum.copy(created = 1)); s.save(guitar.copy(created = 2)); s.saveAudio("a", "take-1.wav", Audio(FloatArray(4410) { .1f }, 44100))
        File(dir, "x").mkdirs(); File(dir, "x/idea.json").writeText("{ half")
        assertEquals(listOf("b", "a"), s.all().map { it.id }); assertEquals(.1, Wav.read(s.audio("a", "take-1.wav")).seconds, .001)
        s.delete("a"); assertEquals(1, s.all().size); assertTrue(File(dir, "x/idea.json").exists())
    }
}
