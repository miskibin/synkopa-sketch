package studio.synkopa.sketch.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

val PITCH_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** A major or minor triad; [root] 0 = C. */
data class Chord(val root: Int, val minor: Boolean) {
    val name get() = PITCH_NAMES[root] + if (minor) "m" else ""
    val tones get() = listOf(root, (root + if (minor) 3 else 4) % 12, (root + 7) % 12)

    companion object {
        val all = (0..11).flatMap { listOf(Chord(it, false), Chord(it, true)) }
        fun parse(name: String): Chord? {
            val minor = name.endsWith("m")
            val root = PITCH_NAMES.indexOf(name.removeSuffix("m"))
            return if (root < 0) null else Chord(root, minor)
        }
    }
}

data class HeardChord(val start: Double, val end: Double, val chord: Chord, val sure: Double)

data class ChordParams(val change: Double = 7.0, val bass: Double = 0.3, val other: Double = 0.6, val power: Double = 1.0)

/** Chords from key probabilities: how well each triad explains every moment, and few changes. */
class ChordFinder(private val p: ChordParams = ChordParams()) {
    fun find(keys: Keys): List<HeardChord> {
        val score = scores(keys)
        return if (score.isEmpty()) emptyList() else path(score)
    }

    private val step = 0.1

    private fun scores(keys: Keys): Array<DoubleArray> {
        val per = step / keys.hop
        val n = (keys.notes.size / per).toInt()
        return Array(n) { t ->
            val a = (t * per).toInt(); val b = min(keys.notes.size, ((t + 1) * per).toInt())
            val chroma = DoubleArray(12); val low = DoubleArray(12)
            var total = 0.0
            for (k in 0 until BasicPitch.KEYS) {
                var s = 0.0
                for (f in a until b) s += keys.notes[f][k]
                s = (s / max(1, b - a)).pow(p.power)
                if (s < 0.15) continue
                val midi = k + BasicPitch.LOWEST
                chroma[midi % 12] += s; total += s
                low[midi % 12] += s * exp(-(midi - 40).coerceAtLeast(0) / 6.0)
            }
            val lowSum = low.sum().coerceAtLeast(1e-9)
            val norm = sqrt(chroma.sumOf { it * it }).coerceAtLeast(1e-9)
            DoubleArray(24) { c ->
                if (total < 0.3) 0.0 else {
                    val ch = Chord.all[c]
                    val inside = ch.tones.sumOf { chroma[it] } / norm / sqrt(3.0)
                    val outside = (0..11).filter { it !in ch.tones }.sumOf { chroma[it] } / norm / 3
                    3 * (inside - p.other * outside * 0.5) + p.bass * 3 * low[ch.root] / lowSum
                }
            }
        }
    }

    private fun path(score: Array<DoubleArray>): List<HeardChord> {
        val n = score.size
        val best = Array(n) { DoubleArray(24) }; val from = Array(n) { IntArray(24) }
        for (t in 0 until n) for (c in 0 until 24) {
            if (t == 0) { best[t][c] = score[t][c]; continue }
            val top = best[t - 1].indices.maxBy { best[t - 1][it] }
            if (best[t - 1][c] >= best[t - 1][top] - p.change) { best[t][c] = best[t - 1][c] + score[t][c]; from[t][c] = c }
            else { best[t][c] = best[t - 1][top] - p.change + score[t][c]; from[t][c] = top }
        }
        val path = IntArray(n)
        var c = best[n - 1].indices.maxBy { best[n - 1][it] }
        for (t in n - 1 downTo 0) { path[t] = c; c = from[t][c] }
        val out = ArrayList<HeardChord>()
        var i = 0
        while (i < n) {
            var j = i
            while (j < n && path[j] == path[i]) j++
            val sums = DoubleArray(24) { k -> (i until j).sumOf { score[it][k] } / (j - i) }
            val rival = sums.indices.filter { it != path[i] }.maxOf { sums[it] }
            out += HeardChord(i * step, j * step, Chord.all[path[i]], ((sums[path[i]] - rival) * 2.5).coerceIn(0.0, 1.0))
            i = j
        }
        return out
    }
}

/** Share of the sounding time with two or more keys down: a riff is a melody, strumming is not. */
fun polyphony(keys: Keys): Double {
    var sound = 0; var many = 0
    for (f in keys.notes) {
        val on = f.count { it > 0.4 }
        if (on > 0) sound++
        if (on > 1) many++
    }
    return if (sound == 0) 0.0 else many.toDouble() / sound
}

/** The strongest single line in a set of key probabilities, for a riff on a guitar or piano. */
fun line(keys: Keys, onset: Double = 0.5, frame: Double = 0.3): List<HeardNote> {
    val out = ArrayList<HeardNote>()
    val f = keys.notes.size
    val busy = Array(BasicPitch.KEYS) { BooleanArray(f) }
    val starts = ArrayList<Triple<Int, Int, Float>>()
    for (t in 1 until f - 1) for (k in 0 until BasicPitch.KEYS) {
        val o = keys.onsets[t][k]
        if (o >= onset && o >= keys.onsets[t - 1][k] && o > keys.onsets[t + 1][k]) starts += Triple(t, k, o)
    }
    for ((t, k, o) in starts.sortedByDescending { it.third }) {
        if (busy[k][t]) continue
        var e = t; var gap = 0
        while (e < f && gap < 8) { if (keys.notes[e][k] < frame) gap++ else gap = 0; e++ }
        e -= gap
        if ((e - t) * keys.hop < 0.06) continue
        for (i in t until e) busy[k][i] = true
        val level = (t until e).sumOf { keys.notes[it][k].toDouble() } / (e - t)
        out += HeardNote(t * keys.hop, e * keys.hop, (k + BasicPitch.LOWEST).toDouble(), (0.5 * o + 0.5 * level).coerceIn(0.0, 1.0))
    }
    out.sortBy { it.start }
    // one voice: a stronger note silences what overlaps it
    val mono = ArrayList<HeardNote>()
    for (n in out) {
        val last = mono.lastOrNull()
        if (last != null && n.start - last.start < 0.05) { if (n.sure > last.sure) mono[mono.size - 1] = n; continue }
        if (last != null && last.end > n.start) mono[mono.size - 1] = last.copy(end = n.start)
        mono += n
    }
    return mono.filter { it.end - it.start >= 0.05 }
}

data class Key(val root: Int, val minor: Boolean) {
    val name get() = PITCH_NAMES[root] + if (minor) " minor" else " major"
    val scale: Set<Int> get() = (if (minor) listOf(0, 2, 3, 5, 7, 8, 10) else listOf(0, 2, 4, 5, 7, 9, 11)).map { (it + root) % 12 }.toSet()
    /**
     * The note of the key a pitch was most likely meant to be. The nearest one, but where it falls
     * between two, the one tunes use more: the root before the second.
     */
    fun nearest(pitch: Double): Int {
        val profile = profile(minor)
        return (Math.floor(pitch).toInt() - 2..Math.floor(pitch).toInt() + 3).filter { Math.floorMod(it, 12) in scale }
            .maxBy { ln(profile[Math.floorMod(it - root, 12)]) - 0.5 * ((pitch - it) / SUNG).pow(2) }
    }

    /** The triads that belong to the key, from its first degree up. */
    val chords: List<Chord> get() {
        val degrees = if (minor) listOf(0 to true, 3 to false, 5 to true, 7 to true, 8 to false, 10 to false)
        else listOf(0 to false, 2 to true, 4 to true, 5 to false, 7 to false, 9 to true)
        return degrees.map { (d, m) -> Chord((root + d) % 12, m) }
    }

    companion object {
        /** How far, in semitones, an untrained voice strays from the note it means. */
        private const val SUNG = 0.55
        private fun profile(minor: Boolean) = if (minor) MINOR else MAJOR

        /**
         * Key and tuning of a tune sung out of tune. Every key at every tuning is tried against the
         * pitches as sung, not as rounded: rounding first would turn each miss into a wrong note.
         * Returns the keys, the likeliest first, and how many semitones the voice sits above each.
         */
        fun sung(notes: List<HeardNote>): List<Pair<Key, Double>> = fits(notes).map { it.first to it.second }

        /** As [sung], with how well each fits: a difference of these is the logarithm of how much likelier one is. */
        fun fits(notes: List<HeardNote>): List<Triple<Key, Double, Double>> {
            if (notes.isEmpty()) return emptyList()
            val all = ArrayList<Triple<Key, Double, Double>>()
            for (minor in listOf(false, true)) {
                val scale = Key(0, minor).scale; val p = profile(minor)
                val odds = DoubleArray(12) { if (it in scale) p[it] else 0.35 }.let { o -> val s = o.sum(); DoubleArray(12) { o[it] / s } }
                for (root in 0..11) all += (-5..5).map { step ->
                    val off = step * 0.1
                    var fit = -0.5 * (off / 0.25).pow(2)
                    for ((i, n) in notes.withIndex()) {
                        var sum = 1e-6
                        val x = n.pitch - off - root
                        for (d in Math.floor(x).toInt() - 2..Math.floor(x).toInt() + 3) sum += odds[Math.floorMod(d, 12)] * exp(-0.5 * ((x - d) / SUNG).pow(2))
                        // a tune rests, and above all ends, on notes that belong
                        fit += ln(sum) * min(1.5, 0.4 + (n.end - n.start) * 1.6) * if (i == notes.lastIndex) 1.5 else 1.0
                    }
                    Triple(Key(root, minor), off, fit)
                }.maxBy { it.third }
            }
            return all.sortedByDescending { it.third }
        }

        private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

        /** Krumhansl–Kessler profiles against how long each pitch class sounds: the keys, the likeliest first. */
        fun of(weights: DoubleArray): List<Key> {
            if (weights.sum() <= 0) return emptyList()
            fun fit(profile: DoubleArray, root: Int): Double {
                val y = DoubleArray(12) { profile[(it - root + 12) % 12] }
                val mx = weights.average(); val my = y.average()
                var a = 0.0; var b = 0.0; var c = 0.0
                for (i in 0..11) { a += (weights[i] - mx) * (y[i] - my); b += (weights[i] - mx).pow(2); c += (y[i] - my).pow(2) }
                return a / sqrt(b * c).coerceAtLeast(1e-12)
            }
            return (0..11).flatMap { listOf(Key(it, false) to fit(MAJOR, it), Key(it, true) to fit(MINOR, it)) }.sortedByDescending { it.second }.map { it.first }
        }

        fun ofNotes(notes: List<HeardNote>) = of(DoubleArray(12).also { w -> notes.forEach { w[Math.floorMod(it.key, 12)] += min(1.0, it.end - it.start) } })
        fun ofChords(chords: List<HeardChord>) = of(DoubleArray(12).also { w ->
            chords.forEach { c -> c.chord.tones.forEachIndexed { i, t -> w[t] += (c.end - c.start) * if (i == 0) 1.3 else 1.0 } }
            chords.firstOrNull()?.let { w[it.chord.root] += 0.1 * chords.sumOf { c -> c.end - c.start } }
        })
        fun parse(name: String): Key? {
            val (r, m) = name.split(' ').takeIf { it.size == 2 } ?: return null
            val root = PITCH_NAMES.indexOf(r)
            return if (root < 0) null else Key(root, m == "minor")
        }
    }
}

/** Tempo of a set of onsets (seconds, strength): the pulse most of them agree on, 70–160 BPM. */
object Tempo {
    fun of(onsets: List<Pair<Double, Double>>): Double {
        if (onsets.size < 3) return 92.0
        val t = onsets.map { it.first }.toDoubleArray(); val w = onsets.map { sqrt(it.second.coerceAtLeast(1e-3)) }.toDoubleArray()
        val total = w.sum()
        fun fit(bpm: Double): Double {
            val beat = 60 / bpm
            // the onsets as points on a circle one beat, half a beat and a quarter of a beat around
            fun pull(period: Double): Double {
                var re = 0.0; var im = 0.0
                for (i in t.indices) { val a = 2 * Math.PI * t[i] / period; re += w[i] * kotlin.math.cos(a); im += w[i] * kotlin.math.sin(a) }
                return sqrt(re * re + im * im) / total
            }
            val prior = exp(-0.5 * (ln(bpm / 105) / ln(2.0) / 0.55).pow(2))
            return (pull(beat) * 0.55 + pull(beat / 2) * 0.75 + pull(beat / 4) * 0.45) * (0.55 + 0.45 * prior)
        }
        var best = 92.0; var top = -1.0
        var b = 66.0
        while (b <= 170) { val f = fit(b); if (f > top) { top = f; best = b }; b += 0.25 }
        return best
    }
}

/** When something is struck, and how strongly: keys struck together are one onset. */
fun onsets(keys: Keys): List<Pair<Double, Double>> {
    val sum = DoubleArray(keys.onsets.size) { t -> keys.onsets[t].sumOf { if (it > 0.25f) it.toDouble() else 0.0 } }
    val near = (0.05 / keys.hop).toInt()
    return sum.indices.filter { t -> sum[t] > 0.25 && (t - near..t + near).all { it !in sum.indices || sum[it] < sum[t] || (sum[it] == sum[t] && it >= t) } }
        .map { it * keys.hop to sum[it] }
}
