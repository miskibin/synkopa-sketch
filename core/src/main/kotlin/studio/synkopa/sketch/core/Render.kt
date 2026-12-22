package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Turns a take into a loop of samples, exactly [Take.loopSeconds] long: stereo, or the mono recording. */
class Renderer(private val piano: Piano = Piano()) {
    fun loop(take: Take, recording: Audio?, sound: Sound, rate: Int = Opus.RATE): Audio {
        val channels = if (sound == Sound.ORIGINAL) 1 else 2
        val out = FloatArray(max(1, (take.loopSeconds * rate).toInt()) * channels)
        if (sound == Sound.ORIGINAL) recording?.let { original(take, it.resampled(rate), out) }
        else {
            for (v in voices(take)) piano.play(out, rate, v.key, v.step * take.stepSeconds, v.len * take.stepSeconds, v.loud)
            piano.room(out)
        }
        val peak = out.maxOf { abs(it) }
        // a quiet hum is brought up, a loud chord down, to the same peak
        if (peak > 1e-4f) { val g = min(0.89f / peak, 12f); for (i in out.indices) out[i] *= g }
        return Audio(out, rate, channels)
    }

    private fun original(take: Take, x: Audio, out: FloatArray) {
        val from = (take.offset * x.rate).toInt()
        val n = min(out.size, x.samples.size - from)
        val fade = x.rate / 200 // 5 ms, so the loop point does not click
        for (i in 0 until n) out[i] = x.samples[from + i] * min(1f, min((i + 1f) / fade, (n - i).toFloat() / fade))
    }

    /** One key held from [step] for [len] sixteenths. */
    data class Voice(val key: Int, val step: Int, val len: Int, val loud: Double)

    companion object {
        /** The notes, or the chords as a bass note and a close triad. */
        fun voices(take: Take): List<Voice> {
            val chords = take.chords.flatMap { c -> listOf(Voice(36 + c.root, c.step, c.len, 0.8)) + c.chord.tones.map { Voice(if (it < 7) 60 + it else 48 + it, c.step, c.len, 0.7) } }
            return chords + take.notes.map { Voice((it.key + 12 * take.octave).coerceIn(0, 127), it.step, it.len, 0.5 + it.loud / 2) }
        }

        /** A tune this low is played an octave up, where a piano sings. */
        fun octaveFor(middle: Double) = if (middle < 55) 1 else 0
    }
}
