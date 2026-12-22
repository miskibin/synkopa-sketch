package studio.synkopa.sketch.core

import io.github.jaredmdobson.concentus.OpusDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Synkopa's instruments, as single notes rendered by its engine (scripts/sounds.py): every second or
 * third key at one to three velocities, in stereo. The room is the engine's own reverb, as its answer to a click.
 */
class Instruments {
    /** Which notes were rendered, how long one rings after its key is let go, and its share of the room. */
    private class Kit(val keys: Iterable<Int>, val hits: List<Int>, val release: Double, val space: Double)
    private val kits = mapOf(
        Sound.PIANO to Kit(24..96 step 3, listOf(65, 80, 95), 0.5, 13.0),
        Sound.GUITAR to Kit(40..85 step 3, listOf(65, 90), 0.25, 13.0),
        Sound.VIOLIN to Kit(55..97 step 2, listOf(85), 0.6, 24.0),
        Sound.VIOLIN_PIZZ to Kit((55..93 step 2) - setOf(71, 73), listOf(85), 0.4, 24.0),
        Sound.CELLO_PIZZ to Kit(36..76 step 2, listOf(85), 0.6, 25.0),
    )
    /** Decoded notes, the last used last: a note is about a megabyte, so only a loop's worth is kept. */
    private val notes = object : LinkedHashMap<String, Pcm>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Pcm>) = size > 40
    }
    private val room by lazy { Room(Wav.stereo(open("room.wav"))) }

    private fun open(name: String) = Instruments::class.java.getResourceAsStream("/sounds/$name")!!.use { it.readBytes() }
    private fun note(s: Sound, key: Int, hit: Int): Pcm {
        val name = "${s.name.lowercase()}/$key-$hit.opus"
        return synchronized(notes) { notes.getOrPut(name) { Opus.decode(open(name)) } }
    }

    /** The Synkopa channel that sounds the same. */
    fun channel(s: Sound): JsonObject = Json.parseToJsonElement(String(open("${s.name.lowercase()}.json"))).jsonObject

    /** Adds a note to [out] (stereo, at [rate]); what rings past the end wraps to the start, as in a loop. */
    fun play(out: FloatArray, rate: Int, sound: Sound, key: Int, start: Double, length: Double, loud: Double) {
        val kit = kits.getValue(sound)
        val near = kit.keys.minBy { abs(it - key) }; val hit = kit.hits.minBy { abs(it - loud * 100) }
        val pcm = note(sound, near, hit); val x = pcm.samples
        val gain = (loud * 100 / hit).pow(1.5).toFloat() / 32768
        val ratio = 2.0.pow((key - near) / 12.0) * Opus.RATE / rate
        val hold = (length * rate).toInt(); val release = (kit.release * rate).toInt()
        val frames = out.size / 2; val last = ((x.size / 2 - 3) / ratio).toInt(); val n = min(hold + release, last)
        val fade = min(rate / 20, n) // a note held longer than it was rendered
        val from = (start * rate).toInt()
        // 60 dB down when the release is over, and nothing there to click
        val fall = 10.0.pow(-3.0 / release).toFloat(); var level = 1f
        for (i in 0 until n) {
            if (i >= hold) level *= fall
            val p = i * ratio; val k = p.toInt(); val f = (p - k).toFloat()
            val g = level * gain * min(1f, (n - i).toFloat() / fade)
            val at = (from + i) % frames * 2
            for (c in 0..1) {
                val a = x[max(k - 1, 0) * 2 + c].toFloat(); val b = x[k * 2 + c].toFloat(); val d = x[(k + 1) * 2 + c].toFloat(); val e = x[(k + 2) * 2 + c].toFloat()
                // Catmull-Rom
                out[at + c] += g * (b + 0.5f * f * (d - a + f * (2 * a - 5 * b + 4 * d - e + f * (3 * (b - d) + e - a))))
            }
        }
    }

    fun room(out: FloatArray, sound: Sound) { room.add(out, kits.getValue(sound).space.toFloat()) }
}

/** Interleaved stereo at 48 kHz. */
class Pcm(val samples: ShortArray)

/** Reads an Ogg Opus file of one mono or stereo stream. */
object Opus {
    const val RATE = 48000

    fun decode(file: ByteArray): Pcm {
        val packets = ArrayList<ByteArray>(); var open = ByteArray(0); var at = 0; var end = 0L
        val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        while (at + 27 <= file.size) {
            require(String(file, at, 4, Charsets.US_ASCII) == "OggS") { "not an Ogg page" }
            end = b.getLong(at + 6)
            val count = file[at + 26].toInt() and 255; var body = at + 27 + count
            for (i in 0 until count) {
                val size = file[at + 27 + i].toInt() and 255
                open += file.copyOfRange(body, body + size); body += size
                if (size < 255) { packets += open; open = ByteArray(0) }
            }
            at = body
        }
        val channels = packets[0][9].toInt(); val skip = ByteBuffer.wrap(packets[0]).order(ByteOrder.LITTLE_ENDIAN).getShort(10).toInt()
        val decoder = OpusDecoder(RATE, channels)
        val frames = (end - skip).toInt(); val out = ShortArray(frames * 2); val part = ShortArray(5760 * channels); var pos = -skip
        for (p in packets.drop(2)) {
            val n = decoder.decode(p, 0, p.size, part, 0, 5760, false)
            for (i in 0 until n) { val f = pos + i; if (f in 0 until frames) { out[f * 2] = part[i * channels]; out[f * 2 + 1] = part[i * channels + channels - 1] } }
            pos += n
        }
        return Pcm(out)
    }
}

/** A reverb by convolution. The tail runs over the end of the loop into its start. */
private class Room(answer: FloatArray) {
    private val fft = Fft(1 shl 16)
    private val length = answer.size / 2
    private val block = fft.size - length
    // left in the real part, right in the imaginary one: one mono block gives both sides at once
    private val hr = DoubleArray(fft.size) { if (it < length) answer[it * 2].toDouble() else 0.0 }
    private val hi = DoubleArray(fft.size) { if (it < length) answer[it * 2 + 1].toDouble() else 0.0 }
    init { fft.forward(hr, hi) }

    fun add(out: FloatArray, space: Float) {
        val frames = out.size / 2; val dry = FloatArray(frames) { (out[it * 2] + out[it * 2 + 1]) / 2 }
        val gain = space / 13 / 40 / fft.size // stored 40 times louder than at the 13 % it was taken at
        for (from in 0 until frames step block) {
            val re = DoubleArray(fft.size); val im = DoubleArray(fft.size)
            for (i in 0 until min(block, frames - from)) re[i] = dry[from + i].toDouble()
            fft.forward(re, im)
            // the conjugate, forward again, conjugated: the inverse transform
            for (i in re.indices) { val r = re[i] * hr[i] - im[i] * hi[i]; im[i] = -(re[i] * hi[i] + im[i] * hr[i]); re[i] = r }
            fft.forward(re, im)
            for (i in 0 until min(fft.size, frames - from + length)) { val at = (from + i) % frames * 2; out[at] += (re[i] * gain).toFloat(); out[at + 1] -= (im[i] * gain).toFloat() }
        }
    }
}
