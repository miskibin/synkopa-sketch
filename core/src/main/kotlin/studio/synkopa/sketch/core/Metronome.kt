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
 * Ticks, every one the same to the sample, so that what the microphone picks up of them can be learned
 * and taken out again ([Bleed]). They play [note] (0 = C) softly, for the voice to keep to, or without
 * one are bare ticks at 6 kHz, above every note the app looks for.
 */
class Metronome(bpm: Int, val note: Int? = null, val rate: Int = RATE) {
    /** Frames from beat to beat: a whole number. */
    val beat = (60.0 * rate / bpm).roundToInt()
    /** One tick, and the same a quarter of a wave later, to find it whatever the phase. */
    internal val tick: FloatArray
    internal val quarter: FloatArray
    /** Frames before the first tick, and before the first beat after the count-in. */
    val lead = rate / 4
    val downbeat = lead + COUNT_IN * beat

    init {
        val n = if (note == null) (0.02 * rate).toInt() else min((0.4 * rate).toInt(), beat * 9 / 10)
        fun make(turn: Double) = FloatArray(n) { i ->
            val t = i.toDouble() / rate
            (if (note == null) sin(2 * PI * HZ * t + turn) * (0.5 - 0.5 * cos(2 * PI * i / n)) else {
                // a soft mallet: the note, its octave, and two octaves up for speakers that have no low end
                val w = 2 * PI * hz(note)
                val body = sin(w * t + turn) * exp(-t / 0.11) + 0.35 * sin(2 * w * t + turn) * exp(-t / 0.07) + 0.2 * sin(4 * w * t + turn) * exp(-t / 0.03)
                0.35 * body * min(1.0, t / 0.004) * min(1.0, (n - i) / (0.03 * rate))
            }).toFloat()
        }
        tick = make(0.0); quarter = make(PI / 2)
    }

    /** Beats since the count-in ended, below 0 while it runs. */
    fun beats(frame: Long) = (frame - downbeat).toDouble() / beat

    fun fill(out: FloatArray, from: Long) {
        for (i in out.indices) { val at = from + i - lead; val k = (at % beat).toInt(); out[i] = if (at < 0 || k >= tick.size) 0f else tick[k] * gain((at / beat).toInt()) }
    }

    companion object {
        const val RATE = 48000
        const val COUNT_IN = 4
        private const val HZ = 6000
        /** The first beat of a bar is louder. */
        internal fun gain(beat: Int) = if (beat < 0) 0f else if (beat % 4 == 0) 0.9f else 0.5f
        /** From middle C up. */
        fun hz(note: Int) = 440 * 2.0.pow((note - 9) / 12.0)
        /** The note once, to hear what was chosen. */
        fun sample(note: Int) = Metronome(60, note).let { m -> Audio(FloatArray(m.tick.size) { m.tick[it] * gain(0) }, m.rate) }
        /** Kept before the first beat, for whoever comes in early. */
        private const val BEFORE = 0.12

        /**
         * A recording made to the metronome, cut to where the count-in ends. [downbeat] is where that
         * should be, in seconds; when the ticks can be heard in the recording they say it exactly, and go.
         */
        fun cut(audio: Audio, metronome: Metronome, bpm: Int, downbeat: Double): Pair<Audio, Beat> {
            val bleed = Bleed(metronome); val heard = bleed.learn(audio.samples, downbeat)
            val at = if (heard) bleed.downbeat else downbeat; val from = max(0.0, at - BEFORE)
            return Audio(if (heard) bleed.clean(audio.samples, 0).also { if (metronome.note == null) quiet(it, metronome.rate) } else audio.samples, audio.rate).slice(from, audio.seconds) to Beat(bpm.toDouble(), at - from)
        }

        /** A narrow gap where the bare tick is, for the last of it. */
        private fun quiet(x: FloatArray, rate: Int) {
            for (hz in listOf(HZ - 130, HZ, HZ + 130)) {
                val w = 2 * PI * hz / rate; val a = sin(w) / (2 * 12); val c = -2 * cos(w); val n = 1 / (1 + a)
                var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
                for (i in x.indices) { val v = x[i].toDouble(); val y = (v + c * x1 + x2 - c * y1 - (1 - a) * y2) * n; x2 = x1; x1 = v; y2 = y1; y1 = y; x[i] = y.toFloat() }
            }
        }
    }
}

/**
 * What a phone hears of its own metronome. It is the same on every beat, and during the count-in it is
 * all there is to hear: so it is learned there, as it comes through speaker, case and room, and
 * subtracted. Where the singer rests later, it is learned on.
 */
class Bleed(private val m: Metronome) {
    private val b = m.beat
    /** Where the first tick is expected to begin in the recording, less a little. */
    private var origin = 0
    /** The answer to one tick, over two beats. */
    private var answer: Array<FloatArray>? = null
    /** How loud each beat came in: a small speaker flattens the loud first beat of a bar, and a hand moves. */
    private var gains = DoubleArray(0)
    private fun gain(n: Int) = if (n < 0) 0.0 else gains[min(n, gains.size - 1 - (gains.size - 1 - n % 4 + 4) % 4)]
    /** Where the first beat after the count-in is heard, in seconds. */
    var downbeat = 0.0; private set

    /** False when the metronome is not in the recording: it played on headphones. [guess] is about where the count-in ends. */
    fun learn(x: FloatArray, guess: Double): Boolean {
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
        gains = DoubleArray(beats) { Metronome.gain(it).toDouble() }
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
            // first beats against the others, then each beat with its neighbours; without evidence nothing changes
            fun fit(of: Iterable<Int>, near: (Int) -> Double = { 1.0 }): Double { var g = PRIOR; var c = PRIOR; for (n in of) { g += near(n) * got[n]; c += near(n) * sure[n] }; return g / c }
            val flat = fit(gains.indices step 4) / fit(gains.indices.filter { it % 4 != 0 })
            for (n in gains.indices step 4) { gains[n] *= flat; got[n] /= flat }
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
        val reach = min(0.3 * m.rate, b * 0.45).toInt(); val step = m.rate / 4000; val t = m.tick.copyOf(min(m.tick.size, m.rate / 5)); val q = m.quarter
        var own = 0.0; for (v in t) own += v * v
        val lags = 2 * reach / step + 1
        // how strong, and how alike, the sound is at every place: its echoes are as alike, but weaker
        val strong = Array(Metronome.COUNT_IN) { DoubleArray(lags) }; val alike = Array(Metronome.COUNT_IN) { DoubleArray(lags) }
        for (n in strong.indices) for (j in 0 until lags) {
            val s = guess - reach + j * step + n * b
            if (s < 0 || s + t.size > x.size) continue
            var c = 0.0; var d = 0.0; var e = 1e-9
            for (i in t.indices) { val v = x[s + i]; c += v * t[i]; d += v * q[i]; e += v * v }
            strong[n][j] = sqrt(c * c + d * d) / Metronome.gain(n); alike[n][j] = strong[n][j] * Metronome.gain(n) / sqrt(own * e)
        }
        fun agreed(all: Array<DoubleArray>, j: Int) = median(DoubleArray(all.size) { all[it][j] })
        val best = (0 until lags).maxBy { agreed(strong, it) }
        return if (agreed(alike, best) > 0.3) guess - reach + best * step else null
    }

    private companion object {
        const val ROUNDS = 6
        /** How firmly a beat is expected to be as loud as the others: within a tenth. */
        const val PRIOR = 100.0
        const val CAP = 20000.0
    }
}
