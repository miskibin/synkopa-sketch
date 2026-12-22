package studio.synkopa.sketch.bench

import studio.synkopa.sketch.core.Audio
import studio.synkopa.sketch.core.rms
import studio.synkopa.sketch.core.HeardNote
import studio.synkopa.sketch.core.NoteFinder
import studio.synkopa.sketch.core.NoteParams
import studio.synkopa.sketch.core.PitchCurve
import studio.synkopa.sketch.core.PitchTracker
import studio.synkopa.sketch.core.Wav
import studio.synkopa.sketch.core.hzToMidi
import java.io.File
import kotlin.math.abs
import kotlin.math.max

class Truth(val start: Double, val end: Double, val pitch: Double)

/** mir_eval's note matching: onset within 50 ms, pitch within 50 cents (offset: 50 ms or 20 %). */
fun matches(truth: List<Truth>, found: List<HeardNote>, offsets: Boolean = false): Int {
    val edges = truth.map { t ->
        found.indices.filter { j ->
            val n = found[j]
            abs(n.start - t.start) <= 0.05 && abs(n.pitch - t.pitch) <= 0.5 &&
                (!offsets || abs(n.end - t.end) <= max(0.05, 0.2 * (t.end - t.start)))
        }
    }
    val owner = IntArray(found.size) { -1 }
    fun place(i: Int, seen: BooleanArray): Boolean {
        for (j in edges[i]) if (!seen[j]) {
            seen[j] = true
            if (owner[j] < 0 || place(owner[j], seen)) { owner[j] = i; return true }
        }
        return false
    }
    return truth.indices.count { place(it, BooleanArray(found.size)) }
}

fun f1(hit: Int, truth: Int, found: Int) = if (truth + found == 0) 1.0 else 2.0 * hit / (truth + found)

/** Sung notes against vocadito's two annotators. Even singers tune, odd singers test. */
class VocalNotes(private val root: File) {
    private class Take(val id: Int, val test: Boolean, val curve: PitchCurve, val a1: List<Truth>, val a2: List<Truth>)

    /** A phone held close: rumble and breath over the singing, 12 dB below it. */
    private fun rough(a: Audio, seed: Long): Audio {
        val r = java.util.Random(seed); var brown = 0.0
        val n = FloatArray(a.samples.size) { brown = brown * 0.995 + r.nextGaussian() * 0.1; (brown + 0.35 * r.nextGaussian()).toFloat() }
        val g = (rms(a.samples, 0, a.samples.size) / rms(n, 0, n.size) * 0.25).toFloat()
        return Audio(FloatArray(n.size) { a.samples[it] + n[it] * g }, a.rate)
    }

    /** Pitch trackers against each other, on clean and on rough recordings. */
    fun trackers(test: Boolean, makes: Map<String, () -> PitchTracker>) {
        val singers = File(root, "vocadito_metadata.csv").readLines().drop(1).map { it.split(',') }.associate { it[0].toInt() to it[1].drop(1).toInt() }.filter { (it.value % 2 == 1) == test }
        val audio = singers.keys.map { it to Wav.read(File(root, "Audio/vocadito_$it.wav")) }
        for ((name, make) in makes) {
            val line = StringBuilder("%-34s".format(name))
            for (noisy in listOf(false, true)) {
                val s = score(audio.parallelStream().map { (id, a) -> Take(id, test, make().track(if (noisy) rough(a, id.toLong()) else a), notes(id, "A1"), notes(id, "A2")) }.toList(), NoteParams())
                line.append("  %s %.3f, with ends %.3f, %.0f notes".format(if (noisy) "rough" else "clean", (s[0] + s[1]) / 2, (s[2] + s[3]) / 2, s[4]))
            }
            println(line)
        }
    }

    fun run(args: List<String>) {
        val singers = File(root, "vocadito_metadata.csv").readLines().drop(1).map { it.split(',') }.associate { it[0].toInt() to it[1].drop(1).toInt() }
        val t0 = System.nanoTime(); var seconds = 0.0
        val takes = singers.keys.toList().parallelStream().map { id ->
            val audio = Wav.read(File(root, "Audio/vocadito_$id.wav"))
            synchronized(this) { seconds += audio.seconds }
            Take(id, singers.getValue(id) % 2 == 1, PitchTracker().track(audio), notes(id, "A1"), notes(id, "A2"))
        }.toList()
        println("%.0f s of singing in %.1f s".format(seconds, (System.nanoTime() - t0) / 1e9))
        report("default", takes, NoteParams())
        if ("--sweep" in args) {
            val tune = takes.filter { !it.test }
            val all = ArrayList<Pair<Double, NoteParams>>()
            for (sigma in listOf(0.6, 0.8, 1.0)) for (change in listOf(8.0, 11.0, 14.0, 18.0)) for (min in listOf(0.08, 0.1, 0.12)) for (dip in listOf(3.5, 4.5, 6.0)) for (gap in listOf(0.0, 0.03)) {
                val p = NoteParams(sigma, change, min, dip, gap)
                all += score(tune, p).let { (it[0] + it[1]) / 2 } to p
            }
            all.sortByDescending { it.first }
            all.take(6).forEach { println("%.3f %s".format(it.first, it.second)) }
            report("best on tuning singers", takes, all[0].second)
        }
    }

    private fun score(takes: List<Take>, p: NoteParams): DoubleArray {
        val r = takes.parallelStream().map { t ->
            val f = NoteFinder(p); val tune = f.tuning(t.curve)
            val n = f.find(t.curve).map { it.copy(pitch = it.pitch + tune) }
            doubleArrayOf(f1(matches(t.a1, n), t.a1.size, n.size), f1(matches(t.a2, n), t.a2.size, n.size),
                f1(matches(t.a1, n, true), t.a1.size, n.size), f1(matches(t.a2, n, true), t.a2.size, n.size), n.size.toDouble())
        }.toList()
        return DoubleArray(5) { i -> r.sumOf { it[i] } / r.size }
    }

    private fun report(name: String, takes: List<Take>, p: NoteParams) {
        for (test in listOf(false, true)) {
            val s = takes.filter { it.test == test }
            val r = score(s, p)
            println("%-24s %-5s %2d takes  COnP A1 %.3f  A2 %.3f   with ends A1 %.3f  A2 %.3f".format(name, if (test) "test" else "tune", s.size, r[0], r[1], r[2], r[3]))
        }
        val agree = takes.filter { it.test }.map { t -> val n = t.a2.map { HeardNote(it.start, it.end, it.pitch, 1.0) }; f1(matches(t.a1, n), t.a1.size, n.size) }.average()
        println("%-24s the two annotators against each other: %.3f".format("", agree))
    }

    private fun notes(id: Int, who: String) = File(root, "Annotations/Notes/vocadito_${id}_notes$who.csv").readLines().filter { it.isNotBlank() }
        .map { l -> val (s, hz, d) = l.split(',').map { it.toDouble() }; Truth(s, s + d, hzToMidi(hz)) }
}
