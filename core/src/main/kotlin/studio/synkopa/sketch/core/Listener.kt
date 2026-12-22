package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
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

    /** [source] forces what was recorded, when the user corrects it; [beat] is the tempo and [root] the base note it was played to. */
    fun hear(audio: Audio, file: String, source: Source? = null, beat: Beat? = null, root: Int? = null): Take {
        val curve = PitchTracker().track(audio)
        val guess = source?.let { SourceGuess(it, 1.0) } ?: sources.find(yamnet.describe(audio) ?: throw Silence(), curve)
        if (guess.source.voice) {
            val heard = NoteFinder().find(curve)
            if (heard.isEmpty()) throw Silence()
            return sung(audio, file, guess, heard, beat, root)
        }
        val keys = basic.listen(audio)
        if (polyphony(keys) < CHORDS_FROM) {
            val heard = line(keys)
            if (heard.isNotEmpty()) return melody(audio, file, guess, heard, beat, root)
        }
        val struck = onsets(keys)
        val chords = ChordFinder().find(keys)
        if (struck.isEmpty() || chords.isEmpty()) throw Silence()
        val end = keys.notes.indices.last { f -> keys.notes[f].any { it > 0.3 } } * keys.hop
        val grid = Grid.fit(struck, end, beat)
        val blocks = grid.chords(chords.filter { it.end > struck.first().first })
        return take(audio, file, guess, grid, Key.ofChords(chords), beat, root).copy(chords = blocks)
    }

    /** A voice: tidied, pulled to its key and, when it is low, played an octave up, where a piano sings. */
    private fun sung(audio: Audio, file: String, guess: SourceGuess, raw: List<HeardNote>, beat: Beat?, root: Int?): Take {
        val keys = Key.sung(raw).sortedByDescending { it.first.root == root }; val (key, off) = keys[0]
        val heard = tidy(raw.map { it.copy(pitch = it.pitch - off) }, key)
        val grid = Grid.fit(heard.map { it.start to (it.end - it.start).coerceAtMost(1.0) }, heard.last().end, beat)
        val middle = median(heard.map { it.pitch }.toDoubleArray())
        return take(audio, file, guess, grid, keys.map { it.first }, beat, root).copy(notes = grid.sung(heard), octave = Renderer.octaveFor(middle)).tuned(true)
    }

    private fun melody(audio: Audio, file: String, guess: SourceGuess, heard: List<HeardNote>, beat: Beat?, root: Int?): Take {
        val grid = Grid.fit(heard.map { it.start to (it.end - it.start).coerceAtMost(1.0) }, heard.last().end, beat)
        return take(audio, file, guess, grid, Key.ofNotes(heard), beat, root).copy(notes = grid.notes(heard))
    }

    private fun take(audio: Audio, file: String, guess: SourceGuess, grid: Grid, keys: List<Key>, beat: Beat?, root: Int?) = keys.sortedByDescending { it.root == root }.let { all ->
        Take(file, audio.seconds, guess.source, guess.sure, grid.bpm, grid.start, grid.bars, all.firstOrNull()?.name, beat = beat, keys = all.take(3).map { it.name }, root = root)
    }

    private fun model(name: String) = Listener::class.java.getResourceAsStream("/models/$name.onnx")!!.use { it.readBytes() }

    override fun close() { yamnet.close(); basic.close() }

    companion object {
        /** From what the voice did to what it meant: slides into a note, wobbles off it and drop-outs are not notes. */
        fun tidy(heard: List<HeardNote>, key: Key): List<HeardNote> {
            val out = ArrayList<HeardNote>()
            for ((i, n) in heard.withIndex()) {
                val last = out.lastOrNull(); val next = heard.getOrNull(i + 1)
                val touches = last != null && n.start - last.end < 0.05
                val leads = next != null && next.start - n.end < 0.05
                val brief = n.end - n.start < 0.14
                if (last != null && (n.start - last.end < 0.09 && key.nearest(last.pitch) == key.nearest(n.pitch) && (last.key != n.key || n.start - last.end > 0.015))) {
                    val a = last.end - last.start; val b = n.end - n.start
                    out[out.size - 1] = HeardNote(last.start, n.end, (last.pitch * a + n.pitch * b) / (a + b), max(last.sure, n.sure), max(last.loud, n.loud))
                } else if (brief && leads && abs(next!!.pitch - n.pitch) < 4) {
                    // a scoop into the next note belongs to it; it is counted from where the scoop is halfway
                    out += n.copy(sure = -1.0)
                } else if (brief && touches) out[out.size - 1] = last!!.copy(end = n.end)
                else {
                    val scoop = last?.takeIf { it.sure < 0 }
                    if (scoop != null) { out.removeAt(out.size - 1); out += n.copy(start = (scoop.start + scoop.end) / 2) } else out += n
                }
            }
            return out.map { if (it.sure < 0) it.copy(sure = 0.2) else it }
        }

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

    /**
     * Sung notes start on eighths, or on a sixteenth when the eighth is taken: finer steps would
     * write down the hesitation, not the tune. A short breath between notes is closed.
     */
    fun sung(heard: List<HeardNote>): List<Note> {
        val at = java.util.TreeMap<Int, HeardNote>()
        for (h in heard.sortedByDescending { it.end - it.start }) {
            val exact = (h.start - start) / step
            val eighth = (exact / 2).roundToInt() * 2
            val s = listOf(eighth, exact.roundToInt(), eighth + if (exact > eighth) 1 else -1).firstOrNull { it in 0 until steps && it !in at } ?: continue
            at[s] = h
        }
        val starts = at.keys.toList()
        return at.entries.mapIndexed { i, (s, h) ->
            val next = starts.getOrNull(i + 1) ?: steps
            val end = max(s + 1, at(h.end))
            Note(s, (if (next - end <= 2) next else min(end, next)) - s, h.key, h.sure < Listener.UNSURE, h.pitch, h.loud)
        }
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
        fun fit(onsets: List<Pair<Double, Double>>, end: Double, beat: Beat? = null): Grid {
            if (beat != null) return given(onsets, end, beat)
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
            val bars = max(1, ceil((end - start) / bar - 0.2).toInt())
            return Grid(bpm, start, even(bars))
        }

        /** The grid of the metronome, moved by as much as the playing was behind or ahead of it, from the bar the playing begins in. */
        private fun given(onsets: List<Pair<Double, Double>>, end: Double, beat: Beat): Grid {
            val step = 60 / beat.bpm / 4; val bar = step * STEPS_PER_BAR
            var re = 0.0; var im = 0.0
            for ((t, w) in onsets) { val a = Math.PI * (t - beat.at) / step; re += w * cos(a); im += w * sin(a) }
            val late = (atan2(im, re) / Math.PI * step).coerceIn(-LATE, LATE)
            val zero = beat.at + late
            val start = max(0.0, zero + max(0.0, floor((onsets.first().first - zero) / bar + 1.0 / STEPS_PER_BAR)) * bar)
            return Grid(beat.bpm, start, even(max(1, ceil((end - start) / bar - 0.2).toInt())))
        }

        /** Nobody sings further than this from a beat they hear, on average. */
        private const val LATE = 0.1

        /** 3 and 7 bars trip when they come round; 4 and 8 do not. */
        private fun even(bars: Int) = if (bars == 3 || bars == 7) bars + 1 else bars
    }
}
