package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A note as it was sung or played: seconds, a MIDI pitch with cents, how sure we are and how loud it was (0..1). */
data class HeardNote(val start: Double, val end: Double, val pitch: Double, val sure: Double, val loud: Double = 0.7) {
    val key: Int get() = pitch.roundToInt()
}

data class NoteParams(
    /** Spread of a sung pitch around its note, in semitones. */
    val sigma: Double = 0.8,
    /** What it costs to move to another note; keeps vibrato in one note. */
    val change: Double = 14.0,
    val minNote: Double = 0.1,
    /** A dip this deep (dB) inside one pitch is the same note sung again. */
    val dip: Double = 4.5,
    val joinGap: Double = 0.0,
)

/** Turns a pitch curve into notes: a Viterbi path over semitones, then cuts where the voice dips. */
class NoteFinder(private val p: NoteParams = NoteParams()) {

    fun find(c: PitchCurve): List<HeardNote> {
        val tuning = tuning(c)
        val out = ArrayList<HeardNote>()
        var f = 0
        while (f < c.size) {
            if (c.midi[f].isNaN()) { f++; continue }
            var end = f
            // a gap of a few frames is a consonant or a tracker drop-out, not a rest
            var gap = 0
            var last = f
            while (end < c.size && gap <= (p.joinGap / c.hop).toInt()) {
                if (c.midi[end].isNaN()) gap++ else { gap = 0; last = end }
                end++
            }
            phrase(c, f, last + 1, tuning, out)
            f = last + 1
        }
        // loudness against the loudest note: 24 dB down is as soft as it gets
        val top = out.maxOfOrNull { it.loud } ?: 0.0
        return out.filter { it.end - it.start >= p.minNote }.map { it.copy(loud = (1 + (it.loud - top) / 24 * 0.65).coerceIn(0.35, 1.0)) }
    }

    /** How far the singer is from A440, in semitones: nobody hums to a tuning fork. */
    fun tuning(c: PitchCurve): Double {
        var re = 0.0; var im = 0.0
        for (f in 1 until c.size - 1) {
            val m = c.midi[f]
            if (m.isNaN() || abs(c.midi[f + 1] - c.midi[f - 1]).let { it.isNaN() || it > 0.15 }) continue
            re += kotlin.math.cos(2 * Math.PI * m) * c.strength[f]; im += kotlin.math.sin(2 * Math.PI * m) * c.strength[f]
        }
        return if (re == 0.0 && im == 0.0) 0.0 else kotlin.math.atan2(im, re) / (2 * Math.PI)
    }

    private fun phrase(c: PitchCurve, a: Int, b: Int, tuning: Double, out: MutableList<HeardNote>) {
        val pitch = DoubleArray(b - a); var prev = c.midi[a]
        for (i in a until b) { if (!c.midi[i].isNaN()) prev = c.midi[i]; pitch[i - a] = prev - tuning }
        val lo = pitch.min().roundToInt() - 1; val hi = pitch.max().roundToInt() + 1
        val n = hi - lo + 1
        val len = pitch.size
        val cost = Array(len) { DoubleArray(n) }
        val from = Array(len) { IntArray(n) }
        for (t in 0 until len) {
            val w = 0.3 + c.strength[a + t]
            var best = 0
            if (t > 0) for (s in 1 until n) if (cost[t - 1][s] < cost[t - 1][best]) best = s
            for (s in 0 until n) {
                val off = (pitch[t] - (lo + s)) / p.sigma
                val own = w * min(0.5 * off * off, 6.0)
                if (t == 0) { cost[t][s] = own; continue }
                val stay = cost[t - 1][s]; val move = cost[t - 1][best] + p.change
                if (stay <= move) { cost[t][s] = stay + own; from[t][s] = s } else { cost[t][s] = move + own; from[t][s] = best }
            }
        }
        val path = IntArray(len)
        var s = cost[len - 1].indices.minBy { cost[len - 1][it] }
        for (t in len - 1 downTo 0) { path[t] = s; s = from[t][s] }
        var i = 0
        while (i < len) {
            var j = i
            while (j < len && path[j] == path[i]) j++
            for ((x, y) in splitAtDips(c, a + i, a + j)) note(c, x, y, tuning)?.let(out::add)
            i = j
        }
    }

    private fun splitAtDips(c: PitchCurve, a: Int, b: Int): List<Pair<Int, Int>> {
        val edge = (0.06 / c.hop).toInt()
        val out = ArrayList<Pair<Int, Int>>()
        var start = a
        var t = a + edge
        while (t < b - edge) {
            val v = c.level[t]
            if (v <= c.level[t - 1] && v <= c.level[t + 1]) {
                val reach = (0.12 / c.hop).toInt()
                var left = v; for (k in max(start, t - reach) until t) left = max(left, c.level[k])
                var right = v; for (k in t + 1..min(b - 1, t + reach)) right = max(right, c.level[k])
                if (min(left, right) - v >= p.dip) { out += start to t; start = t; t += edge; continue }
            }
            t++
        }
        out += start to b
        return out
    }

    private fun note(c: PitchCurve, a: Int, b: Int, tuning: Double): HeardNote? {
        val cut = (b - a) / 5
        val mid = (a + cut until b - cut).map { c.midi[it] }.filter { !it.isNaN() }.ifEmpty { (a until b).map { c.midi[it] }.filter { !it.isNaN() } }
        if (mid.isEmpty()) return null
        val pitch = median(mid.toDoubleArray()) - tuning
        val spread = median(mid.map { abs(it - tuning - pitch) }.toDoubleArray())
        val strength = (a until b).map { c.strength[it] }.average()
        val offKey = abs(pitch - pitch.roundToInt())
        val long = min(1.0, (b - a) * c.hop / 0.15)
        // Unsure: between two keys, wobbling, breathy or very short.
        val sure = (1 - offKey * 1.3) * exp(-spread * 0.9) * (0.35 + 0.65 * strength) * (0.5 + 0.5 * long)
        val level = (a until b).map { c.level[it] }.sorted().let { it[it.size * 3 / 4] }
        return HeardNote(a * c.hop, b * c.hop, pitch, sure.coerceIn(0.0, 1.0), level)
    }
}
