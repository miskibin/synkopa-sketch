package studio.synkopa.sketch.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Samples in -1..1, those of the channels side by side. Everything that is listened to is mono; only rendered loops are stereo. */
class Audio(val samples: FloatArray, val rate: Int, val channels: Int = 1) {
    val frames get() = samples.size / channels
    val seconds: Double get() = frames.toDouble() / rate

    fun mono() = if (channels == 1) this else Audio(FloatArray(frames) { i -> var s = 0f; for (c in 0 until channels) s += samples[i * channels + c]; s / channels }, rate)

    /** Windowed-sinc resampling (band-limited below the lower of the two Nyquist rates). */
    fun resampled(to: Int): Audio {
        if (to == rate) return this
        val ratio = to.toDouble() / rate
        val cut = min(1.0, ratio) * 0.94
        val half = 16
        val reach = half / cut
        val n = floor(samples.size * ratio).toInt()
        // The fractional positions repeat, so the kernels are tabulated instead of computed per sample.
        val phases = 256
        val width = ceil(reach).toInt()
        val table = Array(phases + 1) { p ->
            val frac = p.toDouble() / phases
            val k = FloatArray(2 * width) { i ->
                val x = (i - width + 1) - frac
                if (abs(x) >= reach) 0f else {
                    val s = if (x == 0.0) 1.0 else sin(PI * x * cut) / (PI * x * cut)
                    (s * cut * (0.5 + 0.5 * cos(PI * x / reach))).toFloat()
                }
            }
            val sum = k.sum()
            FloatArray(k.size) { k[it] / sum }
        }
        val out = FloatArray(n) { i ->
            val pos = i / ratio
            val base = floor(pos).toInt()
            val k = table[((pos - base) * phases + 0.5).toInt()]
            var acc = 0f
            for (j in k.indices) {
                val at = base - width + 1 + j
                if (at in samples.indices) acc += samples[at] * k[j]
            }
            acc
        }
        return Audio(out, to)
    }

    fun slice(from: Double, to: Double): Audio {
        val a = (from * rate).toInt().coerceIn(0, samples.size)
        return Audio(samples.copyOfRange(a, (to * rate).toInt().coerceIn(a, samples.size)), rate)
    }
}

/** In-place radix-2 FFT of a fixed size. Not thread-safe across one instance's scratch buffers. */
class Fft(val size: Int) {
    private val cosT = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sinT = DoubleArray(size / 2) { sin(2 * PI * it / size) }

    init { require(size > 1 && size and (size - 1) == 0) { "FFT size must be a power of two" } }

    fun forward(re: DoubleArray, im: DoubleArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val m = im[i]; im[i] = im[j]; im[j] = m
            }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            var i = 0
            while (i < size) {
                var k = 0
                for (a in i until i + half) {
                    val b = a + half
                    val c = cosT[k]; val s = sinT[k]
                    val tr = re[b] * c + im[b] * s
                    val ti = im[b] * c - re[b] * s
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    k += step
                }
                i += len
            }
            len = len shl 1
        }
    }
}

fun hann(n: Int) = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / n) }

fun db(x: Double) = 20 * log10(max(x, 1e-7))

fun median(xs: DoubleArray): Double {
    if (xs.isEmpty()) return 0.0
    val s = xs.sortedArray()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

fun rms(x: FloatArray, from: Int, to: Int): Double {
    val a = from.coerceIn(0, x.size); val b = to.coerceIn(a, x.size)
    if (a == b) return 0.0
    var s = 0.0
    for (i in a until b) s += x[i] * x[i].toDouble()
    return sqrt(s / (b - a))
}
