package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

fun hzToMidi(hz: Double) = 69 + 12 * ln(hz / 440.0) / ln(2.0)

/**
 * A pitch curve: one value per [hop] seconds. [midi] is NaN where nothing is sung.
 * [strength] is how periodic the frame is (0..1), [level] its loudness in dB.
 */
class PitchCurve(val hop: Double, val midi: DoubleArray, val strength: DoubleArray, val level: DoubleArray) {
    val size get() = midi.size
}

/**
 * Pitch of one voice. YIN's difference function gives several candidates per frame and a Viterbi
 * path picks between them, the idea of pYIN (Mauch & Dixon 2014): octave slips cost more than
 * they gain, so a breathy or creaky frame does not jump.
 */
class PitchTracker(
    val lo: Double = 65.0,
    val hi: Double = 1000.0,
    private val jumpCost: Double = 0.035,
    val voicing: Double = 0.5,
    private val top: Double = 1200.0,
    private val bottom: Double = 60.0,
) {
    private val rate = 16000
    private val hop = 160
    private val window = 1024
    private val maxLag = (rate / lo).toInt() + 2
    private val minLag = (rate / hi).toInt()
    private val fft = Fft(4096)

    fun track(audio: Audio): PitchCurve {
        val x = band(audio.resampled(rate).samples)
        val frames = max(0, x.size / hop)
        val maxCand = 6
        val candMidi = Array(frames) { DoubleArray(maxCand) }
        val candCost = Array(frames) { DoubleArray(maxCand) }
        val count = IntArray(frames)
        val level = DoubleArray(frames)
        val d = DoubleArray(maxLag + 2)
        for (f in 0 until frames) {
            val centre = f * hop + hop / 2
            val start = centre - (window + maxLag) / 2
            level[f] = db(rms(x, centre - 320, centre + 320))
            difference(x, start, d)
            count[f] = candidates(d, candMidi[f], candCost[f])
        }
        val loud = percentile(level, 0.95)
        val floor = max(loud - 38, -62.0)

        // Viterbi over candidates; the last state of each frame is "not sung".
        val n = maxCand + 1
        val cost = Array(frames) { DoubleArray(n) { Double.POSITIVE_INFINITY } }
        val from = Array(frames) { IntArray(n) }
        for (f in 0 until frames) {
            val silent = level[f] < floor
            for (s in 0 until n) {
                val own = when {
                    s == maxCand -> if (silent) 0.0 else voicing
                    s >= count[f] || silent -> continue
                    else -> candCost[f][s]
                }
                if (f == 0) { cost[f][s] = own; continue }
                var best = Double.POSITIVE_INFINITY; var at = maxCand
                for (p in 0 until n) {
                    val c = cost[f - 1][p]
                    if (c == Double.POSITIVE_INFINITY) continue
                    val move = when {
                        p == maxCand && s == maxCand -> 0.0
                        p == maxCand || s == maxCand -> 0.12
                        else -> min(1.2, jumpCost * abs(candMidi[f][s] - candMidi[f - 1][p]))
                    }
                    if (c + move < best) { best = c + move; at = p }
                }
                cost[f][s] = best + own; from[f][s] = at
            }
        }
        val midi = DoubleArray(frames) { Double.NaN }
        val strength = DoubleArray(frames)
        if (frames > 0) {
            var s = cost[frames - 1].indices.minBy { cost[frames - 1][it] }
            for (f in frames - 1 downTo 0) {
                if (s < maxCand) { midi[f] = candMidi[f][s]; strength[f] = (1 - candCost[f][s]).coerceIn(0.0, 1.0) }
                s = from[f][s]
            }
        }
        return PitchCurve(hop.toDouble() / rate, midi, strength, level)
    }

    /** Keeps the range where a voice's pitch shows: breath and hiss are above it, rumble below. */
    private fun band(x: FloatArray): FloatArray {
        var y = x
        if (top > 0) y = biquad(y, top, false)
        if (bottom > 0) y = biquad(y, bottom, true)
        return y
    }

    private fun biquad(x: FloatArray, hz: Double, high: Boolean): FloatArray {
        val w = 2 * Math.PI * hz / rate; val c = kotlin.math.cos(w); val alpha = kotlin.math.sin(w) / (2 * 0.7071)
        val a0 = 1 + alpha; val a1 = -2 * c / a0; val a2 = (1 - alpha) / a0
        val b0 = (if (high) 1 + c else 1 - c) / 2 / a0; val b1 = (if (high) -2 else 2) * b0
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        return FloatArray(x.size) { i ->
            val v = x[i].toDouble(); val y = b0 * v + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = v; y2 = y1; y1 = y; y.toFloat()
        }
    }

    /** Cumulative-mean-normalized difference (YIN steps 1–3), through an FFT cross-correlation. */
    private val ar = DoubleArray(4096); private val ai = DoubleArray(4096)
    private fun difference(x: FloatArray, start: Int, out: DoubleArray) {
        // z = window (real) + i * longer window: one FFT for both spectra
        ar.fill(0.0); ai.fill(0.0)
        val long = window + maxLag + 1
        for (i in 0 until long) {
            val v = x.getOrElse(start + i) { 0f }.toDouble()
            if (i < window) ar[i] = v
            ai[i] = v
        }
        var energy = 0.0
        for (i in 0 until window) energy += ai[i] * ai[i]
        val e0 = energy
        val first = DoubleArray(maxLag + 1)
        var e = energy
        for (t in 0..maxLag) {
            first[t] = e
            val a = x.getOrElse(start + t) { 0f }.toDouble(); val b = x.getOrElse(start + t + window) { 0f }.toDouble()
            e += b * b - a * a
        }
        val n = fft.size
        fft.forward(ar, ai)
        val pr = DoubleArray(n); val pi = DoubleArray(n)
        for (k in 0 until n) {
            val m = (n - k) and (n - 1)
            val wr = (ar[k] + ar[m]) / 2; val wi = (ai[k] - ai[m]) / 2      // spectrum of the window
            val lr = (ai[k] + ai[m]) / 2; val li = (ar[m] - ar[k]) / 2      // spectrum of the long window
            // conj(W) * L, and its conjugate goes in so a forward FFT inverts it
            pr[k] = wr * lr + wi * li
            pi[k] = -(wr * li - wi * lr)
        }
        fft.forward(pr, pi)
        out[0] = 1.0
        var sum = 0.0
        for (t in 1..maxLag) {
            val diff = max(0.0, e0 + first[t] - 2 * pr[t] / n)
            sum += diff
            out[t] = if (sum <= 1e-12) 1.0 else diff * t / sum
        }
    }

    private fun candidates(d: DoubleArray, midi: DoubleArray, cost: DoubleArray): Int {
        var n = 0
        var t = max(2, minLag)
        while (t < maxLag) {
            if (d[t] < d[t - 1] && d[t] <= d[t + 1] && d[t] < 0.6) {
                val a = d[t - 1]; val b = d[t]; val c = d[t + 1]
                val den = a - 2 * b + c
                val shift = if (den > 1e-12) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
                // A longer lag that is just as good is the same pitch an octave down: charge for it.
                val c2 = d[t].coerceAtLeast(0.0) + 0.06 * ln(t.toDouble() / minLag) / ln(2.0) * 0.5
                val m = hzToMidi(rate / (t + shift))
                if (n < midi.size) { midi[n] = m; cost[n] = c2; n++ }
                else { val w = cost.indices.maxBy { cost[it] }; if (cost[w] > c2) { midi[w] = m; cost[w] = c2 } }
            }
            t++
        }
        return n
    }
}

fun percentile(x: DoubleArray, p: Double): Double {
    if (x.isEmpty()) return -120.0
    val s = x.sortedArray()
    return s[((s.size - 1) * p).toInt()]
}
