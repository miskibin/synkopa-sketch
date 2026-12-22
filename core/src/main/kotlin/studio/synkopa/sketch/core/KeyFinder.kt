package studio.synkopa.sketch.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The key of music as it plays: a song from another speaker, an instrument, or someone humming. Synkopa's
 * way (crates/engine/src/music.rs): the peaks of the spectrum, with and without their overtones held back, against the profile of each key. The longer it listens the surer it is.
 */
class KeyFinder(rate: Int) {
    private val size = max(1024, (rate * 0.18).toInt().let { Integer.highestOneBit(it - 1) * 2 }); private val hop = size / 2
    private val fft = Fft(size); private val win = hann(size); private val bin = rate.toDouble() / size
    private val from = max(2, (60 / bin).toInt()); private val to = min(size / 2 - 2, (2100 / bin).toInt())
    private val pending = FloatArray(size); private var filled = 0
    private val re = DoubleArray(size); private val im = DoubleArray(size); private val mag = DoubleArray(size / 2 + 1)
    /** Pitch and strength of the peaks of every frame. */
    private val peaks = ArrayList<Array<DoubleArray>>(); private val energy = ArrayList<Double>()
    private var sx = 0.0; private var sy = 0.0

    fun add(x: FloatArray) = x.forEach { v -> pending[filled++] = v; if (filled == size) { frame(); pending.copyInto(pending, 0, hop); filled = size - hop } }

    private fun frame() {
        for (i in 0 until size) { re[i] = pending[i] * win[i]; im[i] = 0.0 }
        fft.forward(re, im)
        for (k in mag.indices) mag[k] = hypot(re[k], im[k])
        var top = 0.0; var e = 0.0
        for (k in from until to) { top = max(top, mag[k]); e += mag[k] * mag[k] }
        val found = ArrayList<DoubleArray>()
        for (k in from until to) {
            val a = mag[k - 1]; val b = mag[k]; val c = mag[k + 1]
            if (b <= top * 0.05 || b <= a || b < c) continue
            val la = ln(a + 1e-12); val lb = ln(b + 1e-12); val lc = ln(c + 1e-12)
            val m = 69 + 12 * log2((k + 0.5 * (la - lc) / min(la - 2 * lb + lc, -1e-9)) * bin / 440)
            found += doubleArrayOf(m, b); sx += b * cos(2 * PI * m); sy += b * sin(2 * PI * m)
        }
        peaks += found.toTypedArray(); energy += e
    }

    /** The keys and how well each fits so far, the best first; empty while there is nothing to go by. */
    fun keys(): List<Pair<Key, Double>> {
        val gate = (energy.maxOrNull() ?: return emptyList()) * 1e-5; val tuning = atan2(sy, sx) / (2 * PI); val notes = DoubleArray(12); val loud = DoubleArray(12); val bass = DoubleArray(12)
        for ((t, ps) in peaks.withIndex()) {
            if (energy[t] <= gate || ps.isEmpty()) continue
            val top = ps.maxOf { it[1] }; val c = DoubleArray(12)
            for ((m, b) in ps) {
                val over = OVERTONES.any { h -> ps.any { abs(it[0] - (m - h)) < 0.35 && it[1] >= b * 0.5 } }
                val at = m - tuning; val r = Math.round(at).toInt(); loud[Math.floorMod(r, 12)] += b / top
                c[Math.floorMod(r, 12)] += b / top * (if (over) 0.4 else 1.0) * cos(PI * (at - r)).let { it * it }
            }
            val most = c.max(); if (most > 0) for (i in 0..11) notes[i] += c[i] / most
            ps.filter { it[0] < 52 }.maxByOrNull { it[1] }?.let { bass[Math.floorMod((it[0] - tuning).roundToInt(), 12)] += it[1] / top }
        }
        if (notes.max() <= 0) return emptyList()
        val c = DoubleArray(12) { notes[it] / notes.max() + loud[it] / loud.max() }; val deep = bass.sum().coerceAtLeast(1e-9)
        return (0..11).flatMap { r -> listOf(false, true).map { minor -> Key(r, minor) to like(c, if (minor) MINOR else MAJOR, r) + 0.15 * bass[r] / deep } }.sortedByDescending { it.second }
    }

    companion object {
        private val OVERTONES = doubleArrayOf(12.0, 19.02, 24.0, 27.86)
        // Albrecht & Shanahan 2013
        private val MAJOR = doubleArrayOf(0.238, 0.006, 0.111, 0.006, 0.137, 0.094, 0.016, 0.214, 0.009, 0.080, 0.008, 0.081)
        private val MINOR = doubleArrayOf(0.220, 0.006, 0.104, 0.123, 0.019, 0.103, 0.012, 0.214, 0.062, 0.022, 0.061, 0.052)
        private fun like(x: DoubleArray, p: DoubleArray, root: Int): Double {
            val mx = x.average(); val mp = p.average(); var s = 0.0; var a2 = 0.0; var b2 = 0.0
            for (i in 0..11) { val a = x[i] - mx; val b = p[Math.floorMod(i - root, 12)] - mp; s += a * b; a2 += a * a; b2 += b * b }
            return if (a2 <= 0) 0.0 else s / kotlin.math.sqrt(a2 * b2)
        }
    }
}
private operator fun DoubleArray.component1() = this[0]

/**
 * The key of whatever the phone is held to. A voice alone is read as notes, since it is seldom in tune and a
 * spectrum would take every miss for another note ([Key.sung]); anything else by its spectrum ([KeyFinder]).
 */
class KeyEar(private val rate: Int) {
    /** [keys] are the likeliest, at most three. [note]: only this one was hummed, and the keys are the two on it. */
    data class Heard(val keys: List<Key> = emptyList(), val sure: Boolean = false, val note: Int? = null)

    private val finder = KeyFinder(rate); private val piece = FloatArray(rate); private var filled = 0
    private val curves = ArrayList<PitchCurve>()
    private var seconds = 0; private var scale: Set<Int>? = null; private var since = 0
    var heard = Heard(); private set
    /** For a voice alone, how far the best key is ahead of the best one with other notes. */
    var lead = 0.0; private set

    /** Goes on listening; [heard] is new after every second. */
    fun add(x: FloatArray) { for (v in x) { piece[filled++] = v; if (filled == rate) { filled = 0; second() } } }

    private fun second() {
        finder.add(piece); curves += PitchTracker().track(Audio(piece.copyOf(), rate)); seconds++
        heard = look()
        val now = heard.keys.firstOrNull()?.scale
        if (now != scale) { scale = now; since = seconds }
        if (seconds - since < STEADY) heard = heard.copy(sure = false)
    }

    private fun look(): Heard {
        val level = curves.flatMap { it.level.asList() }.toDoubleArray(); val strength = curves.flatMap { it.strength.asList() }.toDoubleArray()
        val top = level.sorted().let { it[it.size * 95 / 100] }; val loud = level.indices.filter { level[it] > top - 25 }
        if (top < QUIET || loud.isEmpty()) return Heard()
        if (median(loud.map { strength[it] }.toDoubleArray()) < ALONE) {
            val all = finder.keys(); val best = all.firstOrNull() ?: return Heard()
            return Heard(all.take(3).map { it.first }, seconds >= 20 && best.second - all.first { it.first.scale != best.first.scale }.second >= CLEAR)
        }
        val notes = NoteFinder().find(PitchCurve(curves[0].hop, curves.flatMap { it.midi.asList() }.toDoubleArray(), strength, level)).filter { it.end - it.start > 0.1 }
        if (notes.isEmpty()) return Heard()
        val middle = median(notes.map { it.pitch }.toDoubleArray())
        if (notes.all { abs(it.pitch - middle) < 0.8 }) { val n = Math.floorMod(middle.roundToInt(), 12); return Heard(listOf(Key(n, true), Key(n, false)), note = n) }
        val all = Key.fits(notes); lead = all[0].third - all.first { it.first.scale != all[0].first.scale }.third
        return Heard(all.take(3).map { it.first }, notes.size >= 8 && lead >= SUNG)
    }

    private companion object {
        /** Seconds the same notes must have led before the answer counts as sure. */
        const val STEADY = 4
        /** Median clearness of pitch: voices alone 0.84 and more, songs and guitars 0.77 and less (`bench alone`). */
        const val ALONE = 0.8
        /** Lead over the best key with other notes from which the notes were right in 74 to 91 % of songs (`bench songs`). */
        const val CLEAR = 0.12
        /** The same for a voice alone (`bench voices`). */
        const val SUNG = 2.0
        const val QUIET = -55
    }
}
