package studio.synkopa.sketch.bench

import studio.synkopa.sketch.core.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

private fun File.floats() = readBytes().let { b -> FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) } }
private fun File.floats(x: FloatArray) = writeBytes(ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(x) }.array())

/** The port against Synkopa's own Pitch Correct. [ref] is a small program around the engine: `ref tune in rate key scale retune vibrato out`. */
fun againstSynkopa(dir: File, ref: String) {
    val files = File(dir, "Audio").listFiles()!!.filter { it.extension == "wav" }.sorted().filterIndexed { i, _ -> i % 4 == 0 }
    for (how in listOf(Tuning.NATURAL, Tuning.STRONG, Tuning.ROBOT)) {
        val rows = files.parallelStream().map { f ->
            val a = Wav.read(f).slice(0.0, 20.0).resampled(48000); val key = Key.sung(NoteFinder().find(PitchTracker().track(a))).first().first
            val i = File.createTempFile("voice", ".f32"); val o = File.createTempFile("tuned", ".f32"); i.floats(a.samples)
            check(ProcessBuilder(ref, "tune", "$i", "48000", "${key.root}", if (key.minor) "2" else "1", "${how.retune}", "${how.vibrato * 100}", "$o").inheritIO().start().waitFor() == 0)
            val theirs = o.floats(); val t = System.nanoTime(); val tuner = Tuner(a); val t1 = System.nanoTime(); val ours = tuner.tune(key, how).samples; val t2 = System.nanoTime(); i.delete(); o.delete()
            val d = rms(FloatArray(ours.size) { ours[it] - theirs[it] }, 0, ours.size); val v = rms(theirs, 0, theirs.size); val changed = rms(FloatArray(ours.size) { ours[it] - a.samples[it] }, 0, ours.size)
            val p = PitchTracker().track(Audio(ours, 48000)).midi; val q = PitchTracker().track(Audio(theirs, 48000)).midi
            val cents = p.indices.mapNotNull { i -> (100 * abs(p[i] - q[i])).takeIf { !it.isNaN() } }.sorted()
            doubleArrayOf(20 * log10(d / v), 20 * log10(changed / v), (t1 - t) / 1e9 / a.seconds, (t2 - t1) / 1e9 / a.seconds, cents[cents.size / 2], cents[cents.size * 95 / 100], colour(ours, theirs))
        }.toList()
        println("%-8s difference from Synkopa: median %.0f dB, worst %.0f dB (from the untuned voice %.0f dB); in pitch at most %.1f cents, for 95 %% of the time %.1f; in colour at most %.2f dB; a minute takes %.1f + %.1f s".format(how.label, median(rows.map { it[0] }.toDoubleArray()), rows.maxOf { it[0] }, median(rows.map { it[1] }.toDoubleArray()), rows.maxOf { it[4] }, rows.maxOf { it[5] }, rows.maxOf { it[6] }, 60 * median(rows.map { it[2] }.toDoubleArray()), 60 * median(rows.map { it[3] }.toDoubleArray())))
    }
}

/** The mean difference of the long-term spectra, in thirds of an octave from 100 Hz to 10 kHz. */
private fun colour(a: FloatArray, b: FloatArray): Double {
    fun bands(x: FloatArray): DoubleArray {
        val fft = Fft(4096); val w = hann(4096); val sum = DoubleArray(20)
        for (t in 0..x.size - 4096 step 2048) { val re = DoubleArray(4096) { x[t + it] * w[it] }; val im = DoubleArray(4096); fft.forward(re, im); for (k in 9..853) sum[min(19, (3 * log2(k * 48000 / 4096 / 100.0)).toInt().coerceAtLeast(0))] += re[k] * re[k] + im[k] * im[k] }
        return DoubleArray(20) { 10 * log10(sum[it] + 1e-12) }
    }
    val p = bands(a); val q = bands(b); return p.indices.map { abs(p[it] - q[it]) }.average()
}

/**
 * Does tuning bring notes where they belong? Takes of Vocadito moved off the piano's pitch as a whole, as by someone who
 * sings without a reference. A note belongs to the semitone the annotators heard, under one shift of the whole tune.
 * Once in the key the app hears in the take itself, once in the key that has most of the notes: what a key known beforehand is worth.
 */
fun inTune(dir: File) {
    val files = File(dir, "Audio").listFiles()!!.filter { it.extension == "wav" }.sorted()
    println("share of notes within 25 cents of where they belong, median take (whole takes moved by -0.4..0.4 semitones)")
    val rows = files.parallelStream().map { f ->
        val csv = dir.walk().first { it.name == "${f.nameWithoutExtension}_notesA1.csv" && !it.path.contains("MACOSX") }
        val notes = csv.readLines().mapNotNull { l -> l.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size >= 3 } }.map { (at, hz, long) -> Triple(at, 69 + 12 * log2(hz / 440), long) }.filter { it.third > 0.15 }
        val home = notes.map { it.second - round(it.second) }.let { d -> atan2(d.sumOf { sin(2 * PI * it) }, d.sumOf { cos(2 * PI * it) }) / (2 * PI) }
        val move = (f.name.hashCode().mod(9) - 4) * 0.1; val r = 2.0.pow(move / 12); val a = Wav.read(f); val moved = Audio(Audio(a.samples, (a.rate * r).roundToInt()).resampled(48000).samples, 48000)
        val heard = Key.sung(NoteFinder().find(PitchTracker().track(moved))).first().first
        val known = (0..11).map { Key(it, false) }.maxBy { k -> notes.sumOf { (_, p, long) -> if (Math.floorMod(round(p - home + home + move).toInt(), 12) in k.scale) long else 0.0 } }
        val t = Tuner(moved)
        listOf(heard to Tuning.OFF, heard to Tuning.NATURAL, heard to Tuning.STRONG, heard to Tuning.ROBOT, known to Tuning.NATURAL, known to Tuning.STRONG, known to Tuning.ROBOT).map { (key, how) ->
            val c = PitchTracker().track(t.tune(key, how))
            val got = notes.mapNotNull { (at, p, long) -> val i = (at / r / c.hop).toInt(); val j = ((at + long) / r / c.hop).toInt(); val m = (i + (j - i) / 4..j - (j - i) / 4).mapNotNull { c.midi.getOrNull(it)?.takeIf { v -> !v.isNaN() } }; if (m.isEmpty()) null else median(m.toDoubleArray()) - round(p - home) }
            (-2..2).maxOf { s -> got.count { abs(it - s) < 0.25 } }.toDouble() / got.size
        } + (if (heard.scale == known.scale) 1.0 else 0.0)
    }.toList()
    listOf("as sung", "Natural, key heard in the take", "Strong, key heard in the take", "Robot, key heard in the take", "Natural, key known", "Strong, key known", "Robot, key known").forEachIndexed { i, n -> val q = rows.map { it[i] }.sorted(); println("%-32s median %.2f  worst tenth %.2f".format(n, median(q.toDoubleArray()), q[q.size / 10])) }
    println("the key heard in the take is the known one in ${rows.count { it[7] == 1.0 }} of ${rows.size}")
}
