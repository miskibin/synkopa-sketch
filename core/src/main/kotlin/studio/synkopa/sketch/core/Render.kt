package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Turns a take into a loop of samples, exactly [Take.loopSeconds] long: stereo, or the mono recording. */
class Renderer(private val instruments: Instruments = Instruments()) {
    fun loop(take: Take, recording: Audio?, sound: Sound, rate: Int = Opus.RATE): Audio {
        val channels = if (sound == Sound.ORIGINAL) 1 else 2
        val out = FloatArray(max(1, (take.loopSeconds * rate).toInt()) * channels)
        if (sound == Sound.ORIGINAL) recording?.let { original(take, it.resampled(rate), out) }
        else {
            for (v in voices(take, sound)) instruments.play(out, rate, sound, v.key, v.step * take.stepSeconds, v.len * take.stepSeconds, v.loud)
            instruments.room(out, sound)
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
        /** The notes, or the chords as a bass note and a close triad. A violin has no bass notes. */
        fun voices(take: Take, sound: Sound): List<Voice> {
            val violin = sound == Sound.VIOLIN || sound == Sound.VIOLIN_PIZZ
            val chords = take.chords.flatMap { c ->
                val bass = 36 + c.root
                (if (violin) emptyList() else listOf(Voice(if (sound == Sound.GUITAR && bass < 40) bass + 12 else bass, c.step, c.len, 0.8))) +
                    c.chord.tones.map { Voice(if (it < 7) 60 + it else 48 + it, c.step, c.len, 0.7) }
            }
            val up = 12 * (take.octave + when { take.notes.isEmpty() -> 0; violin -> home(take, 72, 55); sound == Sound.CELLO_PIZZ -> home(take, 50, 36); else -> 0 })
            return chords + take.notes.map { Voice((it.key + up).coerceIn(0, 127), it.step, it.len, 0.5 + it.loud / 2) }
        }

        /** Octaves that bring the tune, whole, nearest to where an instrument sings ([middle]), and not below its [lowest] note. */
        private fun home(take: Take, middle: Int, lowest: Int): Int {
            val sung = median(take.notes.map { it.key.toDouble() }.toDoubleArray())
            var up = ((middle - sung) / 12).roundToInt()
            while (take.notes.minOf { it.key } + 12 * up < lowest) up++
            return up - octaveFor(sung)
        }

        /** A tune this low is played an octave up, where a piano sings. */
        fun octaveFor(middle: Double) = if (middle < 55) 1 else 0
    }
}
