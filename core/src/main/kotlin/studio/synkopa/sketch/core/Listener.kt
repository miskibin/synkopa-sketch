package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Everything the app hears in a recording. Loads the two networks once; not thread-safe. */
class Listener : AutoCloseable {
    private val yamnet = Yamnet(model("yamnet"))
    private val basic = BasicPitch(model("nmp"))
    private val sources = SourceFinder()

    class Silence : Exception("Nothing was heard in the recording")

    /** What it sounds like so far, for the recording screen; null while there is nothing to go by. */
    fun guess(audio: Audio): SourceGuess? {
        val scores = yamnet.describe(audio) ?: return null
        return sources.find(scores, PitchTracker().track(audio))
    }

    /** [source] forces what was recorded, when the user corrects it. */
    fun hear(audio: Audio, file: String, source: Source? = null): Take {
        val curve = PitchTracker().track(audio)
        val scores = yamnet.describe(audio) ?: throw Silence()
        val guess = source?.let { SourceGuess(it, 1.0) } ?: sources.find(scores, curve)
        if (guess.source.voice) {
            val heard = NoteFinder().find(curve)
            if (heard.isEmpty()) throw Silence()
            return melody(audio, file, guess, heard)
        }
        val keys = basic.listen(audio)
        if (polyphony(keys) < CHORDS_FROM) {
            val heard = line(keys)
            if (heard.isNotEmpty()) return melody(audio, file, guess, heard)
        }
        val struck = onsets(keys)
        val chords = ChordFinder().find(keys)
        if (struck.isEmpty() || chords.isEmpty()) throw Silence()
        val end = keys.notes.indices.last { f -> keys.notes[f].any { it > 0.3 } } * keys.hop
        val grid = Grid.fit(struck, end)
        val blocks = grid.chords(chords.filter { it.end > struck.first().first })
        return take(audio, file, guess, grid, Key.ofChords(chords)).copy(chords = blocks)
    }

    private fun melody(audio: Audio, file: String, guess: SourceGuess, heard: List<HeardNote>): Take {
        val grid = Grid.fit(heard.map { it.start to (it.end - it.start).coerceAtMost(1.0) }, heard.last().end)
        return take(audio, file, guess, grid, Key.ofNotes(heard)).copy(notes = grid.notes(heard))
    }

    private fun take(audio: Audio, file: String, guess: SourceGuess, grid: Grid, key: Key?) =
        Take(file, audio.seconds, guess.source, guess.sure, grid.bpm, grid.start, grid.bars, key?.name)

    private fun model(name: String) = Listener::class.java.getResourceAsStream("/models/$name.onnx")!!.use { it.readBytes() }

    override fun close() { yamnet.close(); basic.close() }

    companion object {
        /** Share of time with several keys down from which it is chords (bench guitar: strumming 0.6+, solos mostly below 0.3). */
        const val CHORDS_FROM = 0.4
        /** Below this a heard note or chord is offered for checking. */
        const val UNSURE = 0.35
    }
}

/** A tempo laid over a recording: step 0 is at [start] seconds. */
class Grid(val bpm: Double, val start: Double, val bars: Int) {
    private val step get() = 60 / bpm / 4
    private val steps get() = bars * STEPS_PER_BAR
    private fun at(t: Double) = ((t - start) / step).roundToInt()

    fun notes(heard: List<HeardNote>): List<Note> {
        val byStep = LinkedHashMap<Int, Pair<HeardNote, Note>>()
        for (h in heard) {
            val s = at(h.start)
            if (s !in 0 until steps) continue
            val n = Note(s, max(1, min(at(h.end), steps) - s), h.key, h.sure < Listener.UNSURE)
            val old = byStep[s]
            if (old == null || h.end - h.start > old.first.end - old.first.start) byStep[s] = h to n
        }
        return byStep.values.map { it.second }.single()
    }

    /** Chords change on beats; the first one begins the loop and the last one fills it. */
    fun chords(heard: List<HeardChord>): List<ChordBlock> {
        val beats = steps / 4
        val out = ArrayList<ChordBlock>()
        for (b in 0 until beats) {
            val a = start + b * 4 * step; val z = a + 4 * step
            val best = heard.maxByOrNull { min(it.end, z) - max(it.start, a) } ?: continue
            val c = if (min(best.end, z) > max(best.start, a)) best else heard.last()
            val last = out.lastOrNull()
            if (last != null && last.chord == c.chord) out[out.size - 1] = last.copy(len = last.len + 4, unsure = last.unsure && c.sure < Listener.UNSURE)
            else out += ChordBlock(b * 4, 4, c.chord.root, c.chord.minor, c.sure < Listener.UNSURE)
        }
        return out
    }

    companion object {
        /** Finds tempo and downbeat from (seconds, strength) onsets and rounds the loop to whole bars. */
        fun fit(onsets: List<Pair<Double, Double>>, end: Double): Grid {
            // a whole number, unless that would drift away from the playing before it ends
            val exact = Tempo.of(onsets)
            val whole = exact.roundToInt().toDouble()
            val bpm = if (end * abs(1 - whole / exact) < 60 / exact / 16) whole else exact
            val step = 60 / bpm / 4
            // where the sixteenths fall: the average position of the onsets within one
            var re = 0.0; var im = 0.0
            for ((t, w) in onsets) { val a = 2 * Math.PI * t / step; re += w * cos(a); im += w * sin(a) }
            val phase = atan2(im, re) / (2 * Math.PI) * step
            val first = onsets.first().first
            var start = phase + ((first - phase) / step).roundToInt() * step
            if (start < 0) start = if (abs(start) < step / 2) 0.0 else start + step
            val bar = step * STEPS_PER_BAR
            return Grid(bpm, start, max(1, ceil((end - start) / bar - 0.2).toInt()))
        }
    }
}
