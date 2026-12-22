package studio.synkopa.sketch.bench

import studio.synkopa.sketch.core.*
import java.io.File
import java.util.Random
import kotlin.math.*

/**
 * Singing recorded next to a phone that plays the metronome: each voice of Vocadito after a count-in,
 * plus the ticks through a made-up small speaker (no low end, some distortion), its case and a room.
 */
fun speaker(dir: File, own: File?) {
    val files = own?.let { listOf(it) } ?: File(dir, "Audio").listFiles()!!.filter { it.extension == "wav" }.sorted().filterIndexed { i, _ -> i % 2 == 0 }.take(14)
    val rate = Metronome.RATE
    println("%-22s %7s %7s %7s | notes like in the clean recording: with ticks, cleaned".format("", "ticks", "left", "worst"))
    for ((name, note, loud, drift) in listOf(Case("6 kHz tick, loud", null, 1.0), Case("6 kHz tick, very loud", null, 2.5), Case("tick, loud, hand moves", null, 1.0, true), Case("note first, loud", 0, 1.0), Case("note first, very loud", 0, 2.5))) {
        var before = 0.0; var left = 0.0; var worst = -99.0; var fDirty = 0.0; var fClean = 0.0; var none = 0
        val rows = files.parallelStream().map { f ->
            val r = Random(f.name.hashCode().toLong()); val bpm = listOf(72, 96, 118, 140)[r.nextInt(4)]
            val voice = Wav.read(f).let { it.slice(0.0, 24.0) }.resampled(rate); val peak = voice.samples.maxOf { abs(it) }
            // the note the tune has most of: the likeliest to be chosen, and the hardest to tell apart
            val heard = NoteFinder().find(PitchTracker().track(voice))
            val tonic = heard.groupBy { Math.floorMod(it.key, 12) }.maxByOrNull { e -> e.value.sumOf { it.end - it.start } }?.key ?: 0
            val m = Metronome(bpm, note?.let { tonic }); val lag = 0.03 + r.nextDouble() * 0.15; val head = m.downbeat + (lag * rate).toInt()
            val x = FloatArray(head + voice.samples.size); val ticks = FloatArray(x.size).also { m.fill(it, -(lag * rate).toLong()) }
            val room = DoubleArray(rate / 3) { i -> if (i == 0) 1.0 else (if (i in 30..400) 0.25 else 0.03) * r.nextGaussian() * exp(-i / (0.05 * rate)) * 0.3 }
            val bleed = small(ticks, room, rate); val top = bleed.maxOf { abs(it) }
            for (i in bleed.indices) bleed[i] = bleed[i] / top * peak * loud.toFloat() * (if (drift) (1 - 0.2 * i / bleed.size).toFloat() else 1f)
            val clean = FloatArray(x.size) { (if (it >= head) voice.samples[it - head] else 0f) + (peak * 0.002 * r.nextGaussian()).toFloat() }
            for (i in x.indices) x[i] = clean[i] + bleed[i]
            val (cut, beat) = Metronome.cut(Audio(x, rate), m, bpm, m.downbeat.toDouble() / rate)
            val from = x.size - cut.samples.size; val v = rms(clean, from, x.size)
            val rest = FloatArray(cut.samples.size) { cut.samples[it] - clean[from + it] }
            fun notes(a: Audio) = NoteFinder().find(PitchTracker().track(a))
            val truth = notes(Audio(clean.copyOfRange(from, x.size), rate))
            fun like(n: List<HeardNote>): Double {
                val used = HashSet<Int>(); val hit = truth.count { t -> val i = n.indices.firstOrNull { i -> i !in used && abs(n[i].start - t.start) < .05 && abs(n[i].pitch - t.pitch) < .5 }; if (i != null) used += i; i != null }
                return 2.0 * hit / (truth.size + n.size).coerceAtLeast(1)
            }
            fun db(a: Double) = 20 * log10(a / v)
            doubleArrayOf(db(rms(bleed, from, x.size)), db(rms(rest, 0, rest.size)), like(notes(Audio(x.copyOfRange(from, x.size), rate))), like(notes(cut)), abs(beat.at + from.toDouble() / rate - head.toDouble() / rate))
        }.toList()
        println("%-22s %4.0f dB %4.0f dB %4.0f dB |   %.2f  %.2f   beat off by up to %.0f ms".format(name, rows.map { it[0] }.average(), rows.map { it[1] }.average(), rows.maxOf { it[1] }, rows.map { it[2] }.average(), rows.map { it[3] }.average(), rows.maxOf { it[4] } * 1000))
    }
}
private data class Case(val name: String, val note: Int?, val loud: Double, val drift: Boolean = false)

private fun small(x: FloatArray, room: DoubleArray, rate: Int): FloatArray {
    val y = DoubleArray(x.size); var low = 0.0; val k = 1 - exp(-2 * PI * 500 / rate)
    for (i in x.indices) { low += k * (x[i] - low); val v = x[i] - low; y[i] = tanh(2.2 * v + 0.3 * v * v) }
    var n = 1; while (n < x.size + room.size) n *= 2
    val fft = Fft(n); val ar = y.copyOf(n); val ai = DoubleArray(n); val br = room.copyOf(n); val bi = DoubleArray(n); fft.forward(ar, ai); fft.forward(br, bi)
    for (i in 0 until n) { val re = ar[i] * br[i] - ai[i] * bi[i]; val im = ar[i] * bi[i] + ai[i] * br[i]; ar[i] = re; ai[i] = -im }
    fft.forward(ar, ai)
    return FloatArray(x.size) { (ar[it] / n).toFloat() }
}
