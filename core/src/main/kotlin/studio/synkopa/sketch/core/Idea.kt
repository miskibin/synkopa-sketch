package studio.synkopa.sketch.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val STEPS_PER_BAR = 16

/** A note on the grid; [step] and [len] in sixteenths from the start of the loop. */
@Serializable
data class Note(
    val step: Int, val len: Int, val key: Int, val unsure: Boolean = false,
    /** The pitch as it was sung, with cents; null once the note was moved by hand, which key changes then leave alone. */
    val sung: Double? = null,
    val loud: Double = 0.8,
)

/** A chord on the grid. */
@Serializable
data class ChordBlock(val step: Int, val len: Int, val root: Int, val minor: Boolean, val unsure: Boolean = false) {
    val chord get() = Chord(root, minor)
}

/** What the loop plays the notes with; [ORIGINAL] is the recording itself. */
@Serializable
enum class Sound(val label: String) { ORIGINAL("Original"), PIANO("Piano") }

/**
 * One recording and what was heard in it. The loop is [bars] long at [bpm] and starts [offset]
 * seconds into the recording, so the recording and the notes always line up.
 */
@Serializable
data class Take(
    val file: String,
    val seconds: Double,
    val source: Source,
    val sure: Double,
    val bpm: Double,
    val offset: Double,
    val bars: Int,
    val key: String? = null,
    val notes: List<Note> = emptyList(),
    val chords: List<ChordBlock> = emptyList(),
    /** Sung notes are pulled to the notes of [key]. */
    val inKey: Boolean = false,
    /** Octaves the notes are played above where they were sung. */
    val octave: Int = 0,
    /** The tempo tapped before recording; hearing the recording again keeps to it. */
    val beat: Beat? = null,
    /** The keys it may be in, the likeliest first. */
    val keys: List<String> = emptyList(),
    /** The key chosen before recording: hearing the recording again keeps to it. */
    val set: String? = null,
) {
    val steps get() = bars * STEPS_PER_BAR
    val stepSeconds get() = 60 / bpm / 4
    val loopSeconds get() = steps * stepSeconds
    val unsure get() = notes.count { it.unsure } + chords.count { it.unsure }

    /** The same tune pulled to [key], or left as it was sung. */
    fun tuned(inKey: Boolean, key: String? = this.key): Take {
        val k = key?.let(Key::parse)
        return copy(inKey = inKey && k != null, key = key, notes = notes.map { n ->
            val p = n.sung ?: return@map n
            n.copy(key = if (inKey && k != null) k.nearest(p) else p.roundToInt())
        })
    }
    /** Whether there is anything to pull: notes of a voice that were not moved by hand. */
    val tunable get() = notes.any { it.sung != null }

    /** The same take read at another tempo: everything stays where it sounds in the recording. */
    fun atTempo(new: Double): Take {
        val to = new.coerceIn(MIN_BPM, MAX_BPM)
        val r = to / bpm
        val bars = max(1, ((bars * r) - 0.1).let { kotlin.math.ceil(it).toInt() })
        val end = bars * STEPS_PER_BAR
        fun <T> grid(items: List<T>, step: (T) -> Int, len: (T) -> Int, make: (T, Int, Int) -> T) = items.mapNotNull {
            val a = (step(it) * r).roundToInt(); val b = max(a + 1, ((step(it) + len(it)) * r).roundToInt())
            if (a >= end) null else make(it, a, min(b, end) - a)
        }.distinctBy { step(it) }
        return copy(bpm = to, bars = bars,
            notes = grid(notes, { it.step }, { it.len }) { n, a, l -> n.copy(step = a, len = l) }.single(),
            chords = grid(chords, { it.step }, { it.len }) { c, a, l -> c.copy(step = a, len = l) })
    }

    companion object { const val MIN_BPM = 40.0; const val MAX_BPM = 240.0 }
}

/** One voice: a note ends where the next one begins. */
fun List<Note>.single(): List<Note> {
    val s = sortedBy { it.step }
    return s.mapIndexed { i, n -> s.getOrNull(i + 1)?.let { n.copy(len = min(n.len, max(1, it.step - n.step))) } ?: n }
}

@Serializable
data class Idea(val id: String, val name: String, val created: Long, val takes: List<Take>, val current: Int = 0, val sound: Sound = Sound.ORIGINAL, val tuning: Tuning = Tuning.NATURAL) {
    val take get() = takes[current.coerceIn(takes.indices)]
    /** A voice, and it is to be tuned. */
    val tunes get() = take.source.voice && take.key != null && tuning != Tuning.OFF
    fun withTake(t: Take) = copy(takes = takes.mapIndexed { i, old -> if (i == current) t else old })
}

/** Changes of single notes on the Fix notes screen. Each returns the new list, or the same one if it cannot be done. */
object Fix {
    fun move(notes: List<Note>, i: Int, semitones: Int, key: Key?): List<Note> {
        val n = notes[i]
        var to = n.key + semitones
        if (key != null && kotlin.math.abs(semitones) == 1) while (Math.floorMod(to, 12) !in key.scale) to += semitones
        return if (to !in 21..108) notes else notes.with(i, n.copy(key = to, unsure = false, sung = null))
    }

    fun shift(notes: List<Note>, i: Int, by: Int, steps: Int): List<Note> {
        val n = notes[i]
        val from = notes.getOrNull(i - 1)?.let { it.step + 1 } ?: 0
        val to = (notes.getOrNull(i + 1)?.step ?: steps) - 1
        val step = n.step + by
        if (step !in from..to) return notes
        val before = notes.getOrNull(i - 1)
        val moved = notes.with(i, n.copy(step = step, len = min(n.len, (notes.getOrNull(i + 1)?.step ?: steps) - step), unsure = false))
        return if (before != null && before.step + before.len > step) moved.with(i - 1, before.copy(len = step - before.step)) else moved
    }

    fun stretch(notes: List<Note>, i: Int, by: Int, steps: Int): List<Note> {
        val n = notes[i]
        val room = (notes.getOrNull(i + 1)?.step ?: steps) - n.step
        val len = n.len + by
        return if (len !in 1..room) notes else notes.with(i, n.copy(len = len, unsure = false))
    }

    fun accept(notes: List<Note>, i: Int) = notes.with(i, notes[i].copy(unsure = false))
    fun remove(notes: List<Note>, i: Int) = notes.filterIndexed { k, _ -> k != i }
    private fun List<Note>.with(i: Int, n: Note) = mapIndexed { k, old -> if (k == i) n else old }
}
