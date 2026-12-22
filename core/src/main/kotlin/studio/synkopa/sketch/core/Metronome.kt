package studio.synkopa.sketch.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A tempo that was given, not guessed: [bpm], with a bar beginning [at] seconds into the recording. */
@Serializable
data class Beat(val bpm: Double, val at: Double)

/** Tapping a tempo. Times are in milliseconds; a pause starts over. */
class Taps {
    private val times = ArrayList<Long>()
    val count get() = times.size

    /** The tempo so far, from the third tap on. */
    fun tap(at: Long): Int? {
        if (times.isNotEmpty() && at - times.last() !in 1..PAUSE) times.clear()
        times += at
        if (times.size > 9) times.removeAt(0)
        // two gaps that agree with each other but not with those before: the tapping moved to another tempo
        if (times.size > 4) {
            val gaps = times.zipWithNext { a, b -> (b - a).toDouble() }; val before = median(gaps.dropLast(2).toDoubleArray())
            val (a, b) = gaps.takeLast(2)
            if (abs(a - b) < before * 0.08 && abs(a - before) > before * 0.1 && abs(b - before) > before * 0.1) times.subList(0, times.size - 3).clear()
        }
        if (times.size < 3) return null
        // one late tap moves the middle of the gaps little; their average settles the rest
        val gaps = times.zipWithNext { a, b -> (b - a).toDouble() }; val middle = median(gaps.toDoubleArray())
        val even = gaps.filter { abs(it - middle) < middle * 0.25 }
        return (60000 / (if (even.isEmpty()) middle else even.average())).roundToInt().coerceIn(Take.MIN_BPM.toInt(), Take.MAX_BPM.toInt())
    }

    companion object {
        const val PAUSE = 1600L
        /** So long after the last tap the tempo is taken. */
        const val DONE = 3000L
    }
}

/**
 * Ticks at 6 kHz, every one the same to the sample, so that what the microphone picks up of them can be
 * learned and taken out again ([Bleed]). No louder first beat: a small speaker distorts it in its own way,
 * and 8 dB more of the metronome stayed in. With a [note] (0 = C) the count-in also plays it, for the voice
 * to find, after the tick, not over it; it is silent once the singing begins, as it would not fit every chord.
 */
class Metronome(bpm: Int, val note: Int? = null, val rate: Int = RATE) {
    /** Frames from beat to beat: a whole number. */
    val beat = (60.0 * rate / bpm).roundToInt()
    /** One tick, and the same a quarter of a wave later, to find it whatever the phase. */
    internal val tick = tick(0.0)
    internal val quarter = tick(PI / 2)
    // over well before the next beat, where the recording may already begin
    private val tone = note?.let { tone(it, min(0.5, beat.toDouble() / rate - 0.15).coerceAtLeast(0.1)) } ?: FloatArray(0)
    /** Frames before the first tick, and before the first beat after the count-in. */
    val lead = rate / 4
    val downbeat = lead + COUNT_IN * beat

    private fun tick(turn: Double) = (0.02 * rate).toInt().let { n -> FloatArray(n) { i -> (0.5 * sin(2 * PI * HZ * i / rate + turn) * (0.5 - 0.5 * cos(2 * PI * i / n))).toFloat() } }

    /** A soft mallet: the note, its octave, and two octaves up for speakers that have no low end. */
    private fun tone(note: Int, seconds: Double) = (seconds * rate).toInt().let { n -> FloatArray(n) { i ->
        val t = i.toDouble() / rate; val w = 2 * PI * hz(note) * t
        (0.4 * (sin(w) * exp(-t / 0.16) + 0.35 * sin(2 * w) * exp(-t / 0.09) + 0.2 * sin(4 * w) * exp(-t / 0.03)) * min(1.0, t / 0.004) * min(1.0, (n - i) / (0.06 * rate))).toFloat()
    } }

    /** Beats since the count-in ended, below 0 while it runs. */
    fun beats(frame: Long) = (frame - downbeat).toDouble() / beat

    fun fill(out: FloatArray, from: Long) {
        for (i in out.indices) {
            val at = from + i - lead; val k = (at % beat).toInt()
            out[i] = if (at < 0) 0f else (if (k < tick.size) tick[k] else 0f) + (if (k - tick.size in tone.indices && at < COUNT_IN * beat) tone[k - tick.size] else 0f)
        }
    }

    companion object {
        const val RATE = 48000
        const val COUNT_IN = 4
        private const val HZ = 6000
        /** From middle C up. */
        fun hz(note: Int) = 440 * 2.0.pow((note - 9) / 12.0)
        /** The note once, to hear what was chosen. */
        fun sample(note: Int) = Metronome(60, note).let { Audio(it.tone, it.rate) }
        /** Kept before the first beat, for whoever comes in early. */
        private const val BEFORE = 0.12

        /**
         * A recording made to the metronome, cut to where the count-in ends. [downbeat] is where that
         * should be, in seconds; when the ticks can be heard in the recording they say it exactly, and go.
         */
        fun cut(audio: Audio, metronome: Metronome, bpm: Int, downbeat: Double): Pair<Audio, Beat> {
            val bleed = Bleed(metronome); val heard = bleed.learn(audio.samples, downbeat)
            val at = if (heard) bleed.downbeat else downbeat; val from = max(0.0, at - BEFORE)
            return Audio(if (heard) bleed.clean(audio.samples, 0) else audio.samples, audio.rate).slice(from, audio.seconds) to Beat(bpm.toDouble(), at - from)
        }
    }
}

/**
 * What a phone hears of its own metronome. It is the same on every beat, and during the count-in nobody
 * sings: so it is learned there, as it comes through speaker, case and room, and subtracted. Where the
 * singer rests later, it is learned on. Only what is above [ABOVE] counts, where the ticks are and the note is not.
 */
class Bleed(private val m: Metronome) {
    private val b = m.beat
    /** Where the first tick is expected to begin in the recording, less a little. */
    private var origin = 0
    /** The answer to one tick, over two beats. */
    private var answer: Array<FloatArray>? = null
    /** How loud each beat came in: a hand moves. */
    private var gains = DoubleArray(0)
    private fun gain(n: Int) = if (n < 0) 0.0 else gains[min(n, gains.size - 1)]
    /** Where the first beat after the count-in is heard, in seconds. */
    var downbeat = 0.0; private set

    /** False when the metronome is not in the recording: it played on headphones. [guess] is about where the count-in ends. */
    fun learn(heard: FloatArray, guess: Double): Boolean {
        val x = high(heard)
        val first = find(x, (guess * m.rate).roundToInt() - Metronome.COUNT_IN * b) ?: return false
        downbeat = (first + Metronome.COUNT_IN * b).toDouble() / m.rate
        origin = first - m.rate / 60
        val beats = (x.size - origin) / b
        if (beats < Metronome.COUNT_IN) return false
        fun at(n: Int, k: Int) = x.getOrElse(origin + n * b + k) { 0f }.toDouble()
        // each stretch of each beat counts for as much as it is quiet; at first only the count-in counts
        val stretch = m.rate / 50; val stretches = (b + stretch - 1) / stretch
        val weight = Array(beats) { n -> DoubleArray(stretches) { if (n < Metronome.COUNT_IN) 1.0 else 0.0 } }
        val a = Array(2) { FloatArray(b) }
        gains = DoubleArray(beats) { 1.0 }
        // how far off each may be, from the noise it was learned in
        val doubt = Array(2) { FloatArray(b) }
        repeat(ROUNDS) {
            for (k in 0 until b) {
                var aa = 1e-9; var ab = 0.0; var bb = 1e-9; var ax = 0.0; var bx = 0.0
                for (n in 0 until beats) { val w = weight[n][k / stretch]; if (w == 0.0) continue; val g = gains[n]; val h = if (n > 0) gains[n - 1] else 0.0; val v = at(n, k); aa += w * g * g; ab += w * g * h; bb += w * h * h; ax += w * g * v; bx += w * h * v }
                val det = aa * bb - ab * ab
                a[0][k] = ((ax * bb - bx * ab) / det).toFloat(); a[1][k] = ((bx * aa - ax * ab) / det).toFloat(); doubt[0][k] = (bb / det).toFloat(); doubt[1][k] = (aa / det).toFloat()
            }
            val left = DoubleArray(stretches); val got = DoubleArray(beats); val sure = DoubleArray(beats)
            for (n in 0 until beats) {
                left.fill(0.0); val before = if (n > 0) gains[n - 1] else 0.0
                for (k in 0 until b) { val r = at(n, k) - gains[n] * a[0][k] - before * a[1][k]; left[k / stretch] += r * r / stretch }
                for (j in left.indices) weight[n][j] = 1 / (left[j] + 1e-9)
                for (k in 0 until b) { val w = weight[n][k / stretch]; val h = a[0][k] * gains[n]; got[n] += w * h * (at(n, k) - before * a[1][k]); sure[n] += w * h * h }
            }
            // each beat with its neighbours; without evidence nothing changes
            fun fit(of: Iterable<Int>, near: (Int) -> Double = { 1.0 }): Double { var g = PRIOR; var c = PRIOR; for (n in of) { g += near(n) * got[n]; c += near(n) * sure[n] }; return g / c }
            // no beat, not even one in silence, says more than CAP about how loud the ones after it are
            for (n in gains.indices) if (sure[n] > CAP) { got[n] *= CAP / sure[n]; sure[n] = CAP }
            val moved = DoubleArray(beats) { n -> fit(max(0, n - 12)..min(beats - 1, n + 12)) { exp(-abs(it - n) / 3.0) } }
            for (n in gains.indices) gains[n] *= moved[n]
        }
        // where the answer is no more than its doubt it is noise, and would be played back into every beat
        for (i in 0..1) for (from in 0 until b step stretch) {
            var p = 1e-12; var d = 0.0
            for (k in from until min(b, from + stretch)) { p += a[i][k] * a[i][k]; d += doubt[i][k] }
            val keep = max(0.0, 1 - d / p).toFloat()
            for (k in from until min(b, from + stretch)) a[i][k] *= keep
        }
        answer = a
        return true
    }

    /** Samples from frame [from] of the recording on, without the metronome. */
    fun clean(x: FloatArray, from: Int): FloatArray {
        val a = answer ?: return x
        return FloatArray(x.size) { i -> val at = from + i - origin; if (at < 0) x[i] else { val n = at / b; val k = at % b; (x[i] - gain(n) * a[0][k] - gain(n - 1) * a[1][k]).toFloat() } }
    }

    /** Where the first tick begins near [guess]: what the four of the count-in agree on. */
    private fun find(x: FloatArray, guess: Int): Int? {
        val reach = min(0.3 * m.rate, b * 0.45).toInt(); val step = m.rate / 4000; val t = m.tick; val q = m.quarter
        var own = 0.0; for (v in t) own += v * v
        val lags = 2 * reach / step + 1
        // how strong, and how alike, the sound is at every place: its echoes are as alike, but weaker
        val strong = Array(Metronome.COUNT_IN) { DoubleArray(lags) }; val alike = Array(Metronome.COUNT_IN) { DoubleArray(lags) }
        for (n in strong.indices) for (j in 0 until lags) {
            val s = guess - reach + j * step + n * b
            if (s < 0 || s + t.size > x.size) continue
            var c = 0.0; var d = 0.0; var e = 1e-9
            for (i in t.indices) { val v = x[s + i]; c += v * t[i]; d += v * q[i]; e += v * v }
            strong[n][j] = sqrt(c * c + d * d); alike[n][j] = strong[n][j] / sqrt(own * e)
        }
        fun agreed(all: Array<DoubleArray>, j: Int) = median(DoubleArray(all.size) { all[it][j] })
        val best = (0 until lags).maxBy { agreed(strong, it) }
        return if (agreed(alike, best) > 0.3) guess - reach + best * step else null
    }

    /** The part above [ABOVE], in place: a symmetric filter shifts nothing. */
    private fun high(x: FloatArray): FloatArray {
        val w = 2 * PI * ABOVE / m.rate; val half = 48
        val low = DoubleArray(half + 1) { (if (it == 0) w / PI else sin(w * it) / (PI * it)) * (0.5 + 0.5 * cos(PI * it / (half + 1))) }
        return FloatArray(x.size) { i -> var y = x[i] * (1 - low[0]); for (k in 1..half) y -= low[k] * ((if (i >= k) x[i - k] else 0f) + (if (i + k < x.size) x[i + k] else 0f)); y.toFloat() }
    }

    private companion object {
        const val ABOVE = 3000
        const val ROUNDS = 6
        /** How firmly a beat is expected to be as loud as the others: within a tenth. */
        const val PRIOR = 100.0
        const val CAP = 20000.0
    }
}

/** One note hummed for a moment, to choose the base note with. */
object BaseNote {
    /** So much humming it takes. */
    const val SECONDS = 0.8

    /** The note [audio] holds from its beginning to its end, 0 = C; null while it moves, or is not a note. */
    fun of(audio: Audio): Int? {
        val all = PitchTracker().track(audio).midi; val sung = all.filter { !it.isNaN() }
        if (audio.seconds < SECONDS * 0.95 || sung.size < all.size * 0.8) return null
        val s = sung.sorted(); if (s[s.size * 9 / 10] - s[s.size / 10] > 0.9) return null
        return Math.floorMod(median(sung.toDoubleArray()).roundToInt(), 12)
    }
}
