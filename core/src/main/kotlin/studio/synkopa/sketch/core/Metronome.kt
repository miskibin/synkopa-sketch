package studio.synkopa.sketch.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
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
 * Ticks at 6 kHz only: above every note the app looks for, easily played by a phone, and so narrow
 * that what the microphone picks up of them can be cut out of the recording again.
 */
class Metronome(bpm: Int, private val rate: Int) {
    private val beat = 60.0 / bpm * rate
    private val tick = FloatArray((TICK * rate).toInt()) { (sin(2 * PI * HZ * it / rate) * (0.5 - 0.5 * cos(2 * PI * it / (TICK * rate)))).toFloat() }
    /** Frames before the first tick, and before the first beat after the count-in. */
    private val lead = rate / 4
    val downbeat = (lead + COUNT_IN * beat).toLong()

    /** Beats since the count-in ended, below 0 while it runs. */
    fun beats(frame: Long) = (frame - downbeat) / beat

    fun fill(out: FloatArray, from: Long) {
        for (i in out.indices) {
            val at = from + i - lead
            out[i] = if (at < 0) 0f else { val n = (at / beat).toLong(); val k = (at - n * beat).toInt(); if (k < tick.size) tick[k] * (if (n % 4 == 0L) 0.9f else 0.45f) else 0f }
        }
    }

    companion object {
        const val COUNT_IN = 4
        const val HZ = 6000.0
        private const val TICK = 0.02
        /** Kept before the first beat, for whoever comes in early. */
        private const val BEFORE = 0.12

        /**
         * A recording made to the metronome, cut to where the count-in ends. [downbeat] is where that
         * should be, in seconds; when the ticks can be heard in the recording they say it exactly, and go.
         */
        fun cut(audio: Audio, bpm: Int, downbeat: Double): Pair<Audio, Beat> {
            val heard = find(audio, bpm, downbeat)
            val at = heard ?: downbeat; val from = max(0.0, at - BEFORE)
            val x = audio.slice(from, audio.seconds)
            return (if (heard != null) quiet(x) else x) to Beat(bpm.toDouble(), at - from)
        }

        /** The recording without the ticks: a narrow gap at their frequency. */
        fun quiet(audio: Audio): Audio {
            val out = audio.samples.copyOf()
            if (audio.rate < HZ * 2.2) return Audio(out, audio.rate)
            for (hz in listOf(HZ - 130, HZ, HZ + 130, HZ)) {
                val w = 2 * PI * hz / audio.rate; val a = sin(w) / (2 * 12); val c = -2 * cos(w); val n = 1 / (1 + a)
                var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
                for (i in out.indices) { val x = out[i].toDouble(); val y = (x + c * x1 + x2 - c * y1 - (1 - a) * y2) * n; x2 = x1; x1 = x; y2 = y1; y1 = y; out[i] = y.toFloat() }
            }
            return Audio(out, audio.rate)
        }

        /** Where the first beat after the count-in is heard near [guess]; null when the ticks are not in the recording. */
        private fun find(audio: Audio, bpm: Int, guess: Double): Double? {
            val hop = audio.rate / 1000; val x = audio.samples; val w = 2 * PI * HZ / audio.rate
            // how much 6 kHz there is each millisecond, over the length of a tick
            val re = DoubleArray(x.size / hop); val im = DoubleArray(re.size)
            for (k in re.indices) for (i in k * hop until (k + 1) * hop) { re[k] += x[i] * cos(w * i); im[k] += x[i] * sin(w * i) }
            val span = (TICK * 1000).toInt()
            val level = DoubleArray(max(0, re.size - span)) { k -> var r = 0.0; var m = 0.0; for (j in k until k + span) { r += re[j]; m += im[j] }; sqrt(r * r + m * m) }
            if (level.isEmpty()) return null
            val ms = 1000.0 * hop / audio.rate // a hop is not exactly a millisecond at 44.1 kHz
            val beat = 60000.0 / bpm / ms; val reach = min(300.0, beat * 0.45).toInt(); val middle = guess * 1000 / ms
            val scores = DoubleArray(2 * reach + 1) { s ->
                var n = -COUNT_IN; val all = ArrayList<Double>()
                while (true) { val at = (middle + s - reach + n * beat).roundToInt(); if (at >= level.size) break; if (at >= 0) all += level[at]; n++ }
                // the middle one of them: a sung s is loud here too, but not on every beat
                if (all.size < 3) 0.0 else median(all.toDoubleArray())
            }
            val best = scores.indices.maxBy { scores[it] }
            return if (scores[best] > 1e-3 && scores[best] > 5 * median(scores)) (middle + best - reach) * ms / 1000 else null
        }
    }
}
