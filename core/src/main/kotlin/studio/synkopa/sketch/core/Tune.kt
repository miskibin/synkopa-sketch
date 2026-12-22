package studio.synkopa.sketch.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

/** How firmly the voice is pulled to its key: presets of Synkopa's Pitch Correct. [retune] in ms, [vibrato] 0..1 of the singer's own that stays. */
@Serializable
enum class Tuning(val label: String, val retune: Float, val vibrato: Float) {
    OFF("As sung", 0f, 0f), NATURAL("Natural", 20f, 0.6f), STRONG("Strong", 10f, 0.2f), ROBOT("Robot", 0f, 0f)
}

/**
 * Synkopa's Pitch Correct (crates/engine: vocal.rs `Tune`, pitch.rs `Detector` and `Psola`), for a whole
 * recording at once: the same steps in the same order, so a take sounds the same here and in Synkopa.
 * The pitch is found once and kept, so that another key or [Tuning] only costs the shifting.
 */
class Tuner(private val audio: Audio) {
    private val sr = audio.rate.toFloat()
    private val hz: FloatArray; private val sure: FloatArray
    /** The sample each estimate comes in at. */
    private val at: IntArray
    private val behind: Int

    init {
        val d = Detector(sr); behind = d.latency - Psola(sr).half
        val h = ArrayList<Float>(); val s = ArrayList<Float>(); val a = ArrayList<Int>()
        var last = 0f; var jump = 0f
        for (i in 0 until audio.samples.size + behind + 2 * Psola(sr).half) {
            if (!d.push(audio.samples.getOrElse(i) { 0f })) continue
            // one estimate far from the line being sung is mostly a loud harmonic: hold until it has lasted 40 ms
            val heard = d.hz > 0 && d.confidence > 0.55f; var glitch = false
            if (heard && last > 0 && abs(midi(d.hz) - last) > 5) { jump += 0.004f; glitch = jump < 0.04f } else jump = 0f
            if (!glitch) { if (heard) { last = midi(d.hz); d.hint = d.hz } else { last = 0f; d.hint = 0f } }
            h += if (glitch) HOLD else if (heard) d.hz else 0f; s += d.confidence; a += i
        }
        hz = h.toFloatArray(); sure = s.toFloatArray(); at = a.toIntArray()
    }

    /** The recording tuned to [key], as long as it was. */
    fun tune(key: Key, how: Tuning): Audio {
        if (how == Tuning.OFF) return audio
        val p = Psola(sr); val late = behind + p.latency; val x = audio.samples; val out = FloatArray(x.size)
        val scale = BooleanArray(12) { it in key.scale }
        var period = 0f; var corr = 0f; var center = 0f; var held = 0f; var lastNote = 0f; var smooth = 0f; var speed = 0f; var periodic = 0f
        val recent = FloatArray(CENTER); var cn = 0; var cw = 0; var sum = 0f; var next = 0; var ratio = 1f
        val hard = how.retune < 5
        for (i in 0 until x.size + late) {
            if (next < at.size && at[next] == i) {
                val f = hz[next]; val c = sure[next]; next++
                if (f > 0) {
                    val m = midi(f); period = sr / f
                    // how fast the voice travels, vibrato left out
                    val prev = smooth
                    smooth = if (prev == 0f) m else prev + (m - prev) * (1 - exp(-HOP / 0.05f))
                    speed += ((if (prev == 0f) 0f else abs(smooth - prev) / HOP) - speed) * 0.3f
                    // the middle of the note: its mean over one cycle of vibrato
                    if (center == 0f || speed > 20 || abs(m - center) > 1) { cn = 0; cw = 0; sum = 0f }
                    if (cn == CENTER) sum -= recent[cw] else cn++
                    recent[cw] = m; cw = (cw + 1) % CENTER
                    if (cw == 0 && cn == CENTER) { sum = 0f; for (v in recent) sum += v } else sum += m
                    center = sum / cn
                    val follow = center * how.vibrato + m * (1 - how.vibrato)
                    // a voice between two notes stays with the one it was on
                    var note = snap(follow, scale)
                    if (lastNote != 0f && scale[Math.floorMod(round(lastNote).toInt(), 12)] && note != lastNote && abs(follow - lastNote) - abs(follow - note) < 0.3f) note = lastNote
                    if (note != lastNote) { lastNote = note; held = 0f } else held += HOP
                    val err = note - follow
                    // slides are left alone, and so is what has no clear pitch
                    val glide = if (hard) 1f else (1 - (speed - 10) / 15).coerceIn(0f, 1f)
                    val clear = if (hard) 1f else ((c - 0.6f) / 0.2f).coerceIn(0f, 1f)
                    periodic += (clear - periodic) * (1 - exp(-HOP / 0.025f))
                    val tau = how.retune / 1000
                    corr += (err * glide * periodic - corr) * if (tau <= 0.0005f) 1f else 1 - exp(-HOP / tau)
                } else if (f == 0f) { period = 0f; corr *= 0.9f; center = 0f; smooth = 0f; speed = 0f }
                ratio = 2f.pow(corr / 12)
            }
            val y = p.process(if (i in behind until behind + x.size) x[i - behind] else 0f, period, ratio)
            if (i >= late) out[i - late] = y
        }
        return Audio(out, audio.rate)
    }

    private fun snap(m: Float, scale: BooleanArray): Float {
        val base = round(m).toInt(); var best = base.toFloat(); var least = Float.MAX_VALUE
        for (n in base - 6..base + 6) if (scale[Math.floorMod(n, 12)]) { val d = abs(n - m); if (d < least) { least = d; best = n.toFloat() } }
        return best
    }

    private companion object {
        const val HOP = 0.004f
        /** Estimates in the middle of a note: 170 ms. */
        const val CENTER = 43
        /** Not to be believed: everything stays as it is. */
        const val HOLD = -1f
        fun midi(hz: Float) = 69 + 12 * log2(hz / 440)
    }
}

private const val LOWEST = 60f
private const val HIGHEST = 1100f

private class Low(sr: Float, f: Float, q: Float) {
    private val w = 2 * Math.PI.toFloat() * f / sr; private val alpha = sin(w) / (2 * q); private val a0 = 1 + alpha
    private val b0 = (1 - cos(w)) / 2 / a0; private val b1 = (1 - cos(w)) / a0; private val a1 = -2 * cos(w) / a0; private val a2 = (1 - alpha) / a0
    private var z1 = 0f; private var z2 = 0f
    fun tick(x: Float): Float { val y = b0 * x + z1; z1 = still(b1 * x - a1 * y + z2); z2 = still(b0 * x - a2 * y); return y }
    // numbers too small to hear are slow to compute with
    private fun still(x: Float) = if (abs(x) < 1e-20f) 0f else x
}

/** YIN on a quarter of the samples, an estimate every 4 ms. */
private class Detector(sr: Float) {
    private val dec = max(1, Math.round(sr / 12000)); private val rate = sr / dec
    private val lp1 = Low(sr, rate * 0.4f, 0.54f); private val lp2 = Low(sr, rate * 0.4f, 1.31f)
    private val tauMax = (rate / LOWEST).toInt() + 2; private val tauMin = max(2, (rate / HIGHEST).toInt())
    private val win = max(256, (tauMax * 2 - 1).takeHighestOneBit() * 2)
    private val hop = (rate * 0.004f).toInt() + 1
    private val buf = FloatArray(win + tauMax + 4); private val x = FloatArray(buf.size); private val d = FloatArray(tauMax + 2)
    private var phase = 0; private var w = 0; private var since = 0
    var hz = 0f; private set
    var confidence = 0f; private set
    /** The pitch expected: without a clear answer, the one nearest to it is taken before a louder harmonic. */
    var hint = 0f
    val latency = (win + tauMax) / 2 * dec

    fun push(v: Float): Boolean {
        val y = lp2.tick(lp1.tick(v))
        if (++phase < dec) return false
        phase = 0; buf[w] = y; w = (w + 1) % buf.size
        if (++since < hop) return false
        since = 0; analyze(); return true
    }

    private fun analyze() {
        for (i in buf.indices) x[i] = buf[(w + i) % buf.size]
        var e = 0f; for (i in 0 until win) e += x[i] * x[i]
        if (kotlin.math.sqrt(e / win) < 1e-4f) { hz = 0f; confidence = 0f; return }
        d[0] = 1f; var run = 0f
        for (tau in 1..tauMax) {
            // four sums side by side: the processor does them at once
            var a = 0f; var b = 0f; var c = 0f; var g = 0f; var i = 0
            while (i < win) {
                val p = x[i] - x[i + tau]; val q = x[i + 1] - x[i + 1 + tau]; val r = x[i + 2] - x[i + 2 + tau]; val s = x[i + 3] - x[i + 3 + tau]
                a += p * p; b += q * q; c += r * r; g += s * s; i += 4
            }
            val s = a + b + c + g
            run += s; d[tau] = if (run > 0) s * tau / run else 1f
        }
        fun lowest(from: Int, to: Int): Int { var k = from; for (j in from + 1..to) if (d[j] < d[k]) k = j; return k }
        var best = 0; var i = tauMin
        while (i < tauMax) { if (d[i] < 0.15f) { while (i + 1 < tauMax && d[i + 1] < d[i]) i++; best = i; break }; i++ }
        if (best == 0) {
            best = lowest(tauMin, tauMax - 1)
            if (hint > 0) {
                val th = rate / hint; val a = max(tauMin, (th * 0.88f).toInt()); val b = min(tauMax - 1, (th * 1.14f).toInt() + 1)
                if (a < b) { val near = lowest(a, b); if (d[near] <= d[near - 1] && d[near] <= d[near + 1] && d[near] < 0.45f) best = near }
            }
        }
        // a phone hears little of a low voice's fundamental: the dips at multiples tell a harmonic from it
        fun dip(k: Int): Float? { val c = best * k; val s = k + 1; return if (c + s >= tauMax) null else d[lowest(c - s, c + s)] }
        val l2 = dip(2); val l3 = dip(3); val l4 = dip(4)
        fun low(v: Float?) = v != null && v < 0.25f
        fun high(v: Float?) = v != null && v > 0.4f
        val k = if (high(l2) && low(l3)) 3 else if (low(l2) && high(l3) && (l4 == null || low(l4))) 2
            else if (best >= 30 && d[best] > 0.03f && l2 != null && l2 < d[best] * 0.5f) 2 else if (high(l2) && high(l3) && low(l4)) 4 else 1
        if (k > 1) best = lowest(best * k - (k + 1), best * k + k + 1)
        val a = d[best - 1]; val b = d[best]; val c = d[best + 1]; val den = a - 2 * b + c
        val off = if (abs(den) > 1e-9f) 0.5f * (a - c) / den else 0f
        confidence = (1 - b).coerceIn(0f, 1f)
        hz = if (b < 0.35f) rate / (best + off.coerceIn(-1f, 1f)) else 0f
    }
}

/**
 * Shifts the pitch of a voice and keeps its vowels: grains of two periods, each cut around the same point
 * of the vocal cords' cycle, laid closer together or further apart. At ratio 1 the output is the input.
 */
private class Psola(sr: Float) {
    /** Half of the longest grain. */
    val half = (sr / LOWEST * 0.75f).toInt() + 1
    val latency = 2 * half
    private val size = (half * 8 - 1).takeHighestOneBit() * 2
    private val inp = FloatArray(size); private val soft = FloatArray(size); private val out = FloatArray(size)
    private val lp1 = Low(sr, 900f, 0.6f); private val lp2 = Low(sr, 900f, 0.6f)
    private val hann = FloatArray(1025) { 0.5f - 0.5f * cos(2 * Math.PI.toFloat() * it / 1024) }
    private var n = 0; private var nextOut = 0.0; private var mark = 0.0; private var nextMark = 0.0; private var wasVoiced = false

    private fun window(u: Float): Float { val p = u * 1024; val i = min(1023, p.toInt()); return hann[i] + (hann[i + 1] - hann[i]) * (p - i) }
    private fun read(t: Double): Float { val i = floor(t); val a = inp[i.toInt() and size - 1]; return a + (inp[i.toInt() + 1 and size - 1] - a) * (t - i).toFloat() }
    /** The strongest peak within [r] of [c]. */
    private fun peak(c: Double, r: Double): Double {
        val a = ceil(c - r).toInt(); val b = min(floor(c + r).toInt(), n)
        if (b <= a) return c
        var best = a; var top = -Float.MAX_VALUE
        for (k in a..b) { val v = soft[k and size - 1]; if (v > top) { top = v; best = k } }
        return best.toDouble()
    }

    /** [period] in samples, 0 where there is no pitch. */
    fun process(x: Float, period: Float, shift: Float): Float {
        inp[n and size - 1] = x; soft[n and size - 1] = lp2.tick(lp1.tick(x))
        val voiced = period >= 8
        val t = (if (voiced) min(period, half.toFloat()) else max(32f, half * 0.4f)).toDouble()
        val ratio = if (voiced) shift.coerceIn(0.25f, 4f) else 1f
        while (nextOut <= n) {
            val c = nextOut - half
            if (voiced != wasVoiced || abs(mark - c) > 2 * t) {
                mark = if (voiced) peak(c, t * 0.5) else c
                nextMark = mark + t; wasVoiced = voiced
                // the grain goes where its mark is, so what is not shifted stays exact
                val aligned = mark + half
                if (aligned > n) { nextOut = aligned; break }
                nextOut = max(aligned, nextOut - t * 0.5)
                continue
            }
            while (nextMark - c < c - mark) { mark = nextMark; nextMark = if (voiced) max(peak(mark + t, t * 0.2), mark + t * 0.6) else mark + t }
            val span = min((nextMark - mark).coerceIn(t * 0.6, t * 1.4), half.toDouble()); val norm = 1 / ratio
            for (k in ceil(nextOut - span).toInt()..floor(nextOut + span).toInt()) {
                val u = ((k - (nextOut - span)) / (2 * span)).toFloat()
                if (u in 0f..1f) out[k and size - 1] += read(mark + (k - nextOut)) * window(u) * norm
            }
            nextOut += span / ratio
        }
        // the sample that all grains are done with
        val e = n - half; n++
        return if (e < 0) 0f else out[e and size - 1].also { out[e and size - 1] = 0f }
    }
}
