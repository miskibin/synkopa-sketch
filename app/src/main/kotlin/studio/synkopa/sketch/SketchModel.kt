package studio.synkopa.sketch

import android.app.Application
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.synkopa.sketch.core.*
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

sealed interface Screen {
    data class Capture(val forIdea: String? = null) : Screen
    data class Open(val id: String) : Screen
    data class FixNotes(val id: String) : Screen
    data object Ideas : Screen
}

data class Finding(val seconds: Int = 0, val heard: KeyEar.Heard = KeyEar.Heard())

enum class Mic { IDLE, RECORDING, LISTENING }

data class UiState(
    val screen: Screen = Screen.Capture(),
    val ideas: List<Idea> = emptyList(),
    val mic: Mic = Mic.IDLE,
    val playing: Boolean = false,
    /** Working on the open idea: hearing it again. */
    val busy: Boolean = false,
    val message: String? = null,
    /** Tapped by the user: recordings are made to a metronome. */
    val tempo: Int? = null,
    /** What is sung next is in this key; null leaves it to the app. */
    val key: Key? = null,
    /** The keys the phone heard, the likeliest first. */
    val keys: List<Key> = emptyList(),
    /** Listening for the key. */
    val finding: Finding? = null,
) {
    fun idea(id: String?) = ideas.find { it.id == id }
}

/** What the recording screen shows while recording: the pitch every [STEP] seconds, NaN where there is none. */
data class Live(val seconds: Double = 0.0, val trace: List<Float> = emptyList(), val level: Float = 0f, val heard: String? = null) {
    companion object { const val STEP = 0.1 }
}

enum class Send(val label: String, val about: String) {
    VOCAL("Tuned vocal", "WAV, all of it, tuned as you hear it"),
    RECORDING("Recording", "WAV, all of it, as it was sung"),
    MIDI("MIDI file", "The notes, for any DAW"),
    PROJECT("Synkopa project", "Zip: the recording with its tuning, and the notes. Unzip it and open the .synkopa file"),
    LOOP("Audio loop", "WAV, as it plays now"),
}

class SketchModel @JvmOverloads constructor(app: Application, warmUp: Boolean = true) : AndroidViewModel(app) {
    private val store = Store(File(app.filesDir, "ideas"))
    private val recorder = Recorder()
    private val clicker = Clicker()
    private val player = Player(app) { stopPlaying() }
    private val renderer = Renderer()
    private val listener by lazy { Listener() }
    // the networks are not thread-safe: one job at a time
    private val hearing = Dispatchers.Default.limitedParallelism(1)

    private val state = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = state
    private val liveState = MutableStateFlow(Live())
    val live: StateFlow<Live> = liveState
    private var liveJob: Job? = null
    private var renderJob: Job? = null
    /** The loop is to start as soon as it is ready, also when a change makes it anew before that. */
    private var starting = false

    init {
        viewModelScope.launch { val all = withContext(Dispatchers.IO) { store.all() }; state.update { it.copy(ideas = all) } }
        // the networks take a moment to load: do it before the first recording needs them
        if (warmUp) viewModelScope.launch(hearing) { listener }
    }

    fun go(screen: Screen) {
        stopFinding()
        val from = state.value.screen
        state.update { it.copy(screen = screen, message = null) }
        when (screen) {
            is Screen.Open -> if (from !is Screen.FixNotes) { render(screen.id, play = true) } else render(screen.id)
            is Screen.FixNotes -> render(screen.id)
            else -> stopPlaying()
        }
    }

    /** What the back button does here; false on the first screen. */
    fun back(): Boolean {
        when (val s = state.value.screen) {
            is Screen.FixNotes -> go(Screen.Open(s.id))
            is Screen.Open, Screen.Ideas -> go(Screen.Capture())
            is Screen.Capture -> { if (state.value.finding != null) stopFinding() else if (state.value.mic == Mic.RECORDING) finish() else go(Screen.Open(s.forIdea ?: return false)) }
        }
        return true
    }

    fun say(message: String?) = state.update { it.copy(message = message) }

    // recording

    /** Turns the metronome on at [bpm], or off. */
    fun tempo(bpm: Int?) = state.update { it.copy(tempo = bpm, message = null) }
    /** Listens for the key of a hum or a song, for as long as it takes; a second call gives up. The count-in plays its first note. */
    fun findKey() {
        if (state.value.finding != null) return stopFinding()
        if (state.value.mic != Mic.IDLE) return
        if (!recorder.start()) return say("The microphone is busy or switched off. Close other apps that record and try again.")
        state.update { it.copy(finding = Finding(), message = null) }
        findJob = viewModelScope.launch(hearing) {
            val ear = KeyEar(Recorder.RATE); var done = 0
            while (isActive && !recorder.ended) {
                delay(250)
                val (x, from) = recorder.recent(recorder.seconds - done.toDouble() / Recorder.RATE + 0.1)
                if (from + x.samples.size > done) { ear.add(x.samples.copyOfRange((done - from).coerceAtLeast(0), x.samples.size)); done = from + x.samples.size }
                ensureActive()
                state.update { s -> if (s.finding == null) s else s.copy(finding = Finding(done / Recorder.RATE, ear.heard)) }
            }
            // three minutes are enough for anything
            if (recorder.ended) withContext(Dispatchers.Main) { takeKey() }
        }
    }
    private var findJob: Job? = null
    private fun stopFinding() { if (state.value.finding == null) return; findJob?.cancel(); recorder.stop(); state.update { it.copy(finding = null) } }
    /** Stops listening with what was heard best. */
    private fun takeKey() { val key = state.value.finding?.heard?.keys?.firstOrNull(); if (key != null) key(key) else { stopFinding(); say("No key was heard. Hold the phone closer to the music, or hum louder.") } }
    /** Chooses the key and plays its first note, or leaves it to the app. */
    fun key(key: Key?) {
        val heard = state.value.finding?.heard?.keys; stopFinding()
        state.update { it.copy(key = key, keys = heard ?: it.keys, message = null) }
        key?.let { clicker.sample(it.root) }
    }
    fun beats() = clicker.beats().toFloat()

    fun record() {
        if (state.value.mic != Mic.IDLE) return
        stopPlaying()
        // singing before it was sure: a wrong key would spoil the tuning, the take itself tells more
        state.value.finding?.heard?.let { heard -> stopFinding(); state.update { it.copy(key = if (heard.sure) heard.keys.first() else it.key, keys = heard.keys) } }
        if (!recorder.start()) return say("The microphone is busy or switched off. Close other apps that record and try again.")
        val tempo = state.value.tempo; val metronome = tempo?.let { Metronome(it, state.value.key?.root) }
        if (metronome != null && !clicker.start(metronome)) { recorder.stop(); return say("The metronome could not play. Turn it off, or try again.") }
        liveState.value = Live()
        state.update { it.copy(mic = Mic.RECORDING, message = null) }
        liveJob = viewModelScope.launch(hearing) {
            val tracker = PitchTracker(); var bleed: Bleed? = null; var guessed = 0.0; var counted = Double.NaN
            while (isActive) {
                delay((Live.STEP * 1000).toLong())
                if (metronome != null && clicker.beats() < 0.3) continue
                if (metronome != null && counted.isNaN()) {
                    counted = recorder.seconds - 0.3 * metronome.beat / metronome.rate
                    clicker.downbeat()?.let { d -> bleed = Bleed(metronome).takeIf { it.learn(recorder.recent(counted + 1).first.samples, (d - recorder.began()) / 1e9) } }
                }
                fun recent(seconds: Double) = recorder.recent(seconds).let { (x, from) -> bleed?.let { Audio(it.clean(x.samples, from), x.rate) } ?: x }
                val t = recorder.seconds - (if (tempo == null) 0.0 else counted)
                val window = recent(0.25)
                val level = rms(window.samples, 0, window.samples.size).toFloat()
                val sung = if (window.seconds < 0.2) emptyList() else tracker.track(window).midi.filter { !it.isNaN() }
                val pitch = if (sung.size < 5) Float.NaN else median(sung.toDoubleArray()).toFloat()
                // the trace keeps its pace when a slow phone skips a step
                val steps = (t / Live.STEP).toInt()
                liveState.update { l -> l.copy(seconds = t, level = level, trace = l.trace + List((steps - l.trace.size).coerceAtLeast(0)) { pitch }) }
                if (t - guessed > 1.2) {
                    guessed = t
                    val guess = runCatching { listener.guess(recent(min(4.0, t))) }.getOrNull()
                    liveState.update { it.copy(heard = guess?.takeIf { g -> g.sure >= SURE }?.source?.label) }
                }
                if (recorder.ended) withContext(Dispatchers.Main) { finish() }
            }
        }
    }

    /** Stops recording and listens to what came in. */
    fun finish() {
        if (state.value.mic != Mic.RECORDING) return
        liveJob?.cancel()
        val target = (state.value.screen as? Screen.Capture)?.forIdea
        state.update { it.copy(mic = Mic.LISTENING) }
        viewModelScope.launch {
            val tempo = state.value.tempo; val key = state.value.key; val early = tempo != null && clicker.beats() < 0
            val downbeat = clicker.downbeat()?.let { (it - recorder.began()) / 1e9 }
            clicker.stop()
            val whole = withContext(Dispatchers.IO) { recorder.stop() }
            // stopped while still being counted in: a change of mind
            if (early) { state.update { it.copy(mic = Mic.IDLE) }; return@launch }
            val (audio, beat) = if (tempo == null || downbeat == null) whole to null else withContext(Dispatchers.Default) { Metronome.cut(whole, Metronome(tempo, key?.root), tempo, downbeat) }
            val quiet = audio.samples.none { abs(it) > 0.003f }
            if (audio.seconds < 0.5 || quiet) {
                state.update { it.copy(mic = Mic.IDLE, message = if (quiet && audio.seconds >= 0.5) "Nothing came through the microphone. Check that it is not covered or muted." else "That was too short. Hold the button while you hum, or tap it to start and again to stop.") }
                return@launch
            }
            keep(audio, target, beat, key)
        }
    }

    private suspend fun keep(audio: Audio, target: String?, beat: Beat?, key: Key?) {
        val old = state.value.idea(target)
        val id = old?.id ?: java.util.UUID.randomUUID().toString()
        val file = "take-${(old?.takes?.size ?: 0) + 1}.wav"
        try {
            withContext(Dispatchers.IO) { store.saveAudio(id, file, audio) }
            val take = hear(audio, file, null, beat, key)
            if (take.source.voice && take.notes.isNotEmpty()) withContext(Dispatchers.Default) { synchronized(this@SketchModel) { val at = store.audio(id, file); tuner = at to Tuner(Wav.read(at)) } }
            val idea = old?.copy(takes = old.takes + take, current = old.takes.size) ?: Idea(id, name(take), System.currentTimeMillis(), listOf(take))
            put(idea)
            state.update { it.copy(mic = Mic.IDLE) }
            go(Screen.Open(id))
            if (take.notes.isEmpty() && take.chords.isEmpty()) say(NOTHING)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            state.update { it.copy(mic = Mic.IDLE, message = "Could not save the recording: ${e.message}") }
        }
    }

    /** The take, or, when nothing could be made out, the bare recording: it is never thrown away. */
    private suspend fun hear(audio: Audio, file: String, source: Source?, beat: Beat?, key: Key?): Take = withContext(hearing) {
        try { listener.hear(audio, file, source, beat, key) } catch (_: Listener.Silence) {
            Take(file, audio.seconds, source ?: Source.LOW, if (source == null) 0.0 else 1.0, beat?.bpm ?: 120.0, beat?.at ?: 0.0, ceil(audio.seconds * (beat?.bpm ?: 120.0) / 240).toInt().coerceAtLeast(1), beat = beat, set = key?.name)
        }
    }

    private fun name(take: Take): String {
        val kind = if (take.source.voice) "Voice" else take.source.label
        val used = state.value.ideas.mapNotNull { it.name.removePrefix("$kind ").toIntOrNull() }
        return "$kind ${(used.maxOrNull() ?: 0) + 1}"
    }

    // the open idea

    private fun put(idea: Idea) {
        state.update { s -> s.copy(ideas = (s.ideas.filter { it.id != idea.id } + idea).sortedByDescending { it.created }) }
        viewModelScope.launch(saving) { runCatching { store.save(idea) }.onFailure { say("Could not save: ${it.message}") } }
    }
    private val saving = Dispatchers.IO.limitedParallelism(1)

    /** Changes an idea, saves it and lets the loop play on with the change. */
    fun change(idea: Idea) { put(idea); render(idea.id) }

    fun source(idea: Idea, source: Source) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                val old = idea.take
                val audio = withContext(Dispatchers.IO) { Wav.read(store.audio(idea.id, old.file)) }
                val take = hear(audio, old.file, source, old.beat, old.set?.let(Key::parse))
                change(idea.withTake(take))
                if (take.notes.isEmpty() && take.chords.isEmpty()) say(NOTHING)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { say("Could not read the recording: ${e.message}") }
            finally { state.update { it.copy(busy = false) } }
        }
    }

    fun delete(id: String) {
        go(Screen.Ideas)
        state.update { s -> s.copy(ideas = s.ideas.filter { it.id != id }) }
        viewModelScope.launch(saving) { store.delete(id) }
    }

    /** On Fix notes the notes must be heard, so the recording gives way to a piano there. */
    private fun sound(idea: Idea) = if (state.value.screen is Screen.FixNotes && idea.sound == Sound.ORIGINAL) Sound.PIANO else idea.sound

    private fun render(id: String, play: Boolean = false) {
        renderJob?.cancel()
        if (play) starting = true
        renderJob = viewModelScope.launch {
            val idea = state.value.idea(id) ?: return@launch
            try { player.set(loop(idea, sound(idea))) } catch (e: CancellationException) { throw e } catch (e: Exception) { stopPlaying(); return@launch say("Could not read the recording: ${e.message}") }
            if (starting) play()
        }
    }

    private suspend fun loop(idea: Idea, sound: Sound) = withContext(Dispatchers.Default) {
        renderer.loop(idea.take, if (sound == Sound.ORIGINAL) voice(idea) else null, sound, Player.RATE)
    }

    private var tuner: Pair<File, Tuner>? = null
    private var tuned: Triple<Tuner, Pair<Key, Tuning>, Audio>? = null
    /** The recording, a voice tuned to its key. Finding its pitch takes longest, so that is kept, and so is the last result. */
    @Synchronized private fun voice(idea: Idea): Audio {
        val take = idea.take; val file = store.audio(idea.id, take.file); val key = take.key?.let(Key::parse)
        if (!idea.tunes || key == null) return Wav.read(file)
        val t = tuner?.takeIf { it.first == file }?.second ?: Tuner(Wav.read(file)).also { tuner = file to it }
        val how = key to idea.tuning
        return tuned?.takeIf { it.first === t && it.second == how }?.third ?: t.tune(key, idea.tuning).also { tuned = Triple(t, how, it) }
    }

    fun play() { starting = false; player.play(); state.update { it.copy(playing = true) } }
    fun stopPlaying() { starting = false; renderJob?.cancel(); player.stop(); state.update { it.copy(playing = false) } }
    fun position() = player.position()

    /** Leaving the app: a recording is finished and kept, playback stops. */
    fun leave() { stopFinding(); if (state.value.mic == Mic.RECORDING) finish(); stopPlaying() }

    // sending

    fun send(idea: Idea, what: Send, open: (Intent) -> Unit) {
        viewModelScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    val dir = File(app.cacheDir, "send").apply { deleteRecursively(); mkdirs() }
                    val name = SynkopaProject.fileName(idea.name); val take = idea.take
                    val recording = { Wav.read(store.audio(idea.id, take.file)) }
                    val file = File(dir, name + when (what) { Send.VOCAL -> " tuned.wav"; Send.MIDI -> ".mid"; Send.PROJECT -> ".zip"; Send.LOOP -> " loop.wav"; Send.RECORDING -> ".wav" })
                    when (what) {
                        Send.MIDI -> file.writeBytes(Midi.write(idea.name, take))
                        Send.PROJECT -> SynkopaProject.zip(idea.name, take, recording(), idea.sound, file.outputStream(), if (idea.tunes) idea.tuning else Tuning.OFF)
                        Send.VOCAL -> { val a = voice(idea); file.outputStream().buffered().use { Wav.write(a, it) } }
                        Send.LOOP -> { val a = loop(idea, idea.sound); file.outputStream().buffered().use { Wav.write(a, it) } }
                        Send.RECORDING -> store.audio(idea.id, take.file).copyTo(file)
                    }
                    FileProvider.getUriForFile(app, "${app.packageName}.files", file)
                }
                val type = when (what) { Send.MIDI -> "audio/midi"; Send.PROJECT -> "application/zip"; else -> "audio/wav" }
                open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).apply { clipData = android.content.ClipData.newRawUri(null, uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), idea.name))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { say("Could not make the file: ${e.message}") }
        }
    }

    override fun onCleared() { if (state.value.mic == Mic.RECORDING || state.value.finding != null) recorder.stop(); clicker.stop(); player.stop() }

    companion object {
        /** Below this the app says it is not sure what it heard. */
        const val SURE = 0.6
        private const val NOTHING = "No tune was found in it, but the recording is saved. If it is not what is named above, change it."
    }
}
