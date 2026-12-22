package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/** Plays notes from the bundled samples: the nearest recorded key, resampled to the wanted one. */
class Instruments {
    private class Sample(val key: Int, val audio: Audio)
    private val sounds = HashMap<Sound, List<Sample>>()

    private fun samples(s: Sound) = synchronized(sounds) { sounds.getOrPut(s) {
        when (s) {
            Sound.BASS -> listOf("bass808-C1" to 24)
            Sound.EPIANO -> listOf("epiano-C3" to 48)
            else -> listOf("C2" to 36, "Fs2" to 42, "C3" to 48, "Fs3" to 54, "C4" to 60, "Fs4" to 66, "C5" to 72, "Fs5" to 78, "C6" to 84).map { (n, k) -> "piano-$n" to k }
        }.map { (n, k) -> Sample(k, Wav.read(Instruments::class.java.getResourceAsStream("/sounds/$n.wav")!!)) }
    } }

    /** Adds a note to [out] (at [rate]); what rings past the end wraps to the start, as in a loop. */
    fun play(out: FloatArray, rate: Int, sound: Sound, key: Int, start: Double, length: Double, gain: Float) {
        val s = samples(sound).minBy { abs(it.key - key) }
        val x = s.audio.samples
        val ratio = 2.0.pow((key - s.key) / 12.0) * s.audio.rate / rate
        val hold = (length * rate).toInt(); val release = ((if (sound == Sound.BASS) 0.12 else 0.35) * rate).toInt()
        val n = min(hold + release, ((x.size - 2) / ratio).toInt())
        val from = (start * rate).toInt()
        for (i in 0 until n) {
            val p = i * ratio; val k = p.toInt(); val f = (p - k).toFloat()
            val env = if (i < hold) 1f else (1 - (i - hold).toFloat() / release).let { it * it }
            out[(from + i) % out.size] += (x[k] + (x[k + 1] - x[k]) * f) * env * gain
        }
    }
}

/** Turns a take into a loop of samples, exactly [Take.loopSeconds] long. */
class Renderer(private val instruments: Instruments = Instruments()) {
    fun loop(take: Take, recording: Audio?, sound: Sound, rate: Int = 44100): Audio {
        val out = FloatArray(max(1, (take.loopSeconds * rate).toInt()))
        if (sound == Sound.ORIGINAL) recording?.let { original(take, it.resampled(rate), out) }
        else for (v in voices(take, sound)) instruments.play(out, rate, sound, v.key, v.step * take.stepSeconds, v.len * take.stepSeconds, GAIN.getValue(sound) * v.loud.toFloat())
        if (sound == Sound.PIANO || sound == Sound.EPIANO) room(out, rate)
        // a pure 808 is below what a phone speaker can play: overdrive adds the overtones that carry it
        if (sound == Sound.BASS) for (i in out.indices) out[i] = tanh(4 * out[i])
        val peak = out.maxOf { abs(it) }
        // a quiet hum is brought up, a loud chord down, to the same peak
        if (peak > 1e-4f) { val g = min(0.89f / peak, if (sound == Sound.ORIGINAL) 12f else 4f); for (i in out.indices) out[i] *= g }
        return Audio(out, rate)
    }

    private fun original(take: Take, x: Audio, out: FloatArray) {
        val from = (take.offset * x.rate).toInt()
        val n = min(out.size, x.samples.size - from)
        val fade = x.rate / 200 // 5 ms, so the loop point does not click
        for (i in 0 until n) out[i] = x.samples[from + i] * min(1f, min((i + 1f) / fade, (n - i).toFloat() / fade))
    }

    /** A small room around a dry instrument: four combs and two all-passes, run twice so the tail wraps with the loop. */
    private fun room(out: FloatArray, rate: Int) {
        val wet = FloatArray(out.size)
        for ((ms, feed) in listOf(29.7 to 0.76f, 37.1 to 0.73f, 41.1 to 0.71f, 43.7 to 0.70f)) {
            val line = FloatArray((ms * rate / 1000).toInt()); var at = 0; var dull = 0f
            for (pass in 0..1) for (i in out.indices) {
                val y = line[at]; dull = y * 0.65f + dull * 0.35f
                line[at] = out[i] + dull * feed; at = (at + 1) % line.size
                if (pass == 1) wet[i] += y * 0.25f
            }
        }
        for (ms in listOf(5.0, 1.7)) {
            val line = FloatArray((ms * rate / 1000).toInt()); var at = 0
            for (i in wet.indices) { val y = line[at]; val x = wet[i]; line[at] = x + y * 0.7f; wet[i] = y - 0.7f * line[at]; at = (at + 1) % line.size }
        }
        for (i in out.indices) out[i] += wet[i] * 0.3f
    }

    /** One key held from [step] for [len] sixteenths. */
    data class Voice(val key: Int, val step: Int, val len: Int, val loud: Double)

    companion object {
        private val GAIN = mapOf(Sound.PIANO to 2.2f, Sound.EPIANO to 0.5f, Sound.BASS to 0.8f)

        /** The notes, or the chords as a bass note and a close triad. An 808 plays only low, one at a time. */
        fun voices(take: Take, sound: Sound): List<Voice> {
            val chords = take.chords.flatMap { c ->
                val bass = 36 + c.root
                if (sound == Sound.BASS) listOf(Voice(low(bass), c.step, c.len, 0.8))
                else listOf(Voice(bass, c.step, c.len, 0.8)) + c.chord.tones.map { Voice(if (it < 7) 60 + it else 48 + it, c.step, c.len, 0.7) }
            }
            return chords + take.notes.map { Voice(if (sound == Sound.BASS) low(it.key) else (it.key + 12 * take.octave).coerceIn(0, 127), it.step, it.len, it.loud) }
        }

        private fun low(key: Int): Int = 24 + Math.floorMod(key - 24, 12)
    }
}
