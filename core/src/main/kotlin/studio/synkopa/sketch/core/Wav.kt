package studio.synkopa.sketch.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads PCM and float WAV files (mixed down to mono) and writes 16-bit ones. */
object Wav {
    class Unsupported(message: String) : Exception(message)

    fun read(file: File): Audio = file.inputStream().use { read(it) }

    fun read(input: InputStream): Audio {
        val b = ByteBuffer.wrap(input.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        if (b.capacity() < 12 || tag(b, 0) != "RIFF" || tag(b, 8) != "WAVE") throw Unsupported("Not a WAV file")
        var at = 12
        var format = 0; var channels = 0; var rate = 0; var bits = 0
        while (at + 8 <= b.capacity()) {
            val id = tag(b, at)
            val size = b.getInt(at + 4).toLong() and 0xffffffffL
            val body = at + 8
            if (id == "fmt ") {
                format = b.getShort(body).toInt() and 0xffff
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
                if (format == 0xfffe && size >= 26) format = b.getShort(body + 24).toInt()
            } else if (id == "data") {
                if (channels < 1 || rate < 1) throw Unsupported("Broken WAV header")
                val bytes = bits / 8
                // a recording that was cut short has a data size of 0 or too large
                val avail = (b.capacity() - body).toLong()
                val n = ((if (size == 0L) avail else minOf(size, avail)) / (bytes * channels)).toInt()
                val out = FloatArray(n)
                for (i in 0 until n) {
                    var sum = 0f
                    for (c in 0 until channels) {
                        val p = body + (i * channels + c) * bytes
                        sum += when {
                            format == 3 && bits == 32 -> b.getFloat(p)
                            format == 1 && bits == 16 -> b.getShort(p) / 32768f
                            format == 1 && bits == 24 -> ((b.get(p + 2).toInt() shl 16) or ((b.get(p + 1).toInt() and 255) shl 8) or (b.get(p).toInt() and 255)) / 8388608f
                            format == 1 && bits == 32 -> b.getInt(p) / 2147483648f
                            format == 1 && bits == 8 -> ((b.get(p).toInt() and 255) - 128) / 128f
                            else -> throw Unsupported("WAV format $format, $bits bit")
                        }
                    }
                    out[i] = sum / channels
                }
                return Audio(out, rate)
            }
            at = (body + size + (size and 1)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        throw Unsupported("WAV file has no sound in it")
    }

    fun header(rate: Int, dataBytes: Int, channels: Int = 1): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate); putInt(rate * 2 * channels); putShort((2 * channels).toShort()); putShort(16)
        put("data".toByteArray()); putInt(dataBytes)
    }.array()

    fun write(audio: Audio, out: OutputStream) {
        val b = ByteBuffer.allocate(audio.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in audio.samples) b.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        out.write(header(audio.rate, b.capacity(), audio.channels)); out.write(b.array())
    }

    /** The samples of a 16-bit stereo file this app ships, as they are. */
    internal fun stereo(file: ByteArray): FloatArray { val b = ByteBuffer.wrap(file, 44, file.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); return FloatArray(b.remaining()) { b.get(it) / 32768f } }

    private fun tag(b: ByteBuffer, at: Int) = String(ByteArray(4) { b.get(at + it) }, Charsets.US_ASCII)
}
