package studio.synkopa.sketch.bench

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import studio.synkopa.sketch.core.*
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Chords, riffs, tempo and key against GuitarSet. Players 00–03 tune, 04 and 05 test. */
class Guitar(private val data: File) {
    private class Take(val name: String, val keys: Keys, val chords: List<HeardChord>, val played: List<HeardChord>, val notes: List<Truth>, val bpm: Double, val key: Key) {
        val test get() = name.take(2).toInt() >= 4
    }

    fun run(args: List<String>) {
        val labels = Json.parseToJsonElement(File(data, "guitarset/labels.json").readText()).jsonObject
        val model = File(data, "models/nmp.onnx").readBytes()
        val t0 = System.nanoTime(); var seconds = 0.0
        val pitch = ThreadLocal.withInitial { BasicPitch(model) }
        val takes = labels.entries.toList().parallelStream().map { (name, v) ->
            val o = v.jsonObject
            val audio = Wav.read(File(data, "guitarset/mic/${name}_mic.wav"))
            synchronized(this) { seconds += audio.seconds }
            val (k, m) = o.getValue("key").jsonPrimitive.content.split(':')
            Take(name, cached(name) { pitch.get().listen(audio) }, o.getValue("chords").jsonArray.map { chord(it.jsonArray) }, o.getValue("played").jsonArray.mapNotNull { triad(it.jsonArray) },
                o.getValue("notes").jsonArray.map { n -> Truth(n.jsonArray[0].jsonPrimitive.double, n.jsonArray[1].jsonPrimitive.double, n.jsonArray[2].jsonPrimitive.double) },
                o.getValue("bpm").jsonPrimitive.double, Key(root(k), m == "minor"))
        }.toList()
        println("%.0f s of guitar in %.1f s".format(seconds, (System.nanoTime() - t0) / 1e9))
        val comp = takes.filter { it.name.endsWith("comp") }; val solo = takes.filter { it.name.endsWith("solo") }

        fun chords(p: ChordParams, of: List<Take>) = of.parallelStream().mapToDouble { overlap(it.chords, ChordFinder(p).find(it.keys)) }.average().asDouble
        var p = ChordParams()
        if ("--sweep" in args) {
            val tune = comp.filter { !it.test }
            val all = ArrayList<Pair<Double, ChordParams>>()
            for (change in listOf(3.5, 5.0, 7.0)) for (bass in listOf(0.3, 0.45, 0.6)) for (other in listOf(0.2, 0.6)) for (power in listOf(1.0, 1.4, 2.0))
                ChordParams(change, bass, other, power).let { all += chords(it, tune) to it }
            all.sortByDescending { it.first }; all.take(4).forEach { println("%.3f %s".format(it.first, it.second)) }
            p = all[0].second
        }
        for (test in listOf(false, true)) {
            val c = comp.filter { it.test == test }; val s = solo.filter { it.test == test }
            println(if (test) "test (players 04, 05)" else "tune (players 00-03)")
            println("  chords right, share of time: %.3f".format(chords(p, c)))
            println("  the same against what was really played (where that is a major or minor chord): %.3f".format(c.filter { it.played.isNotEmpty() }.map { overlap(it.played, ChordFinder(p).find(it.keys)) }.average()))
            println("  the player against the chord sheet: %.3f".format(c.filter { it.played.isNotEmpty() }.map { overlap(it.played, it.chords) }.average()))
            val polyC = c.map { polyphony(it.keys) }.sorted(); val polyS = s.map { polyphony(it.keys) }.sorted()
            println("  several keys at once: strummed p5 %.2f median %.2f, solo median %.2f p95 %.2f".format(polyC[polyC.size / 20], polyC[polyC.size / 2], polyS[polyS.size / 2], polyS[polyS.size * 19 / 20]))
            val f = s.map { t -> val n = line(t.keys); f1(matches(t.notes, n), t.notes.size, n.size) }.average()
            println("  solo notes COnP: %.3f".format(f))
            for ((what, set) in listOf("strummed" to c, "solo" to s)) {
                val tempo = set.map { t -> Tempo.of(onsets(t.keys)) / t.bpm }
                fun near(r: Double, x: Double) = abs(r / x - 1) < 0.04
                println("  tempo %-8s: right %.2f, right or half/double %.2f".format(what, tempo.count { near(it, 1.0) } / tempo.size.toDouble(), tempo.count { r -> listOf(1.0, 2.0, 0.5).any { near(r, it) } } / tempo.size.toDouble()))
            }
            val keys = c.map { t -> Key.ofChords(ChordFinder(p).find(t.keys)).firstOrNull() to t.key }
            println("  key: right %.2f, same notes %.2f".format(keys.count { it.first == it.second } / keys.size.toDouble(), keys.count { it.first?.scale == it.second.scale } / keys.size.toDouble()))
        }
    }

    /** The network's output does not change between sweeps: keep it, in bytes. */
    private fun cached(name: String, make: () -> Keys): Keys {
        val f = File(data, "cache/$name.bin")
        val row = BasicPitch.KEYS
        if (!f.exists()) {
            val k = make(); f.parentFile.mkdirs()
            val b = ByteArray(k.notes.size * row * 2)
            for (t in k.notes.indices) for (i in 0 until row) { b[t * row * 2 + i] = (k.notes[t][i] * 255).toInt().toByte(); b[(t * 2 + 1) * row + i] = (k.onsets[t][i] * 255).toInt().toByte() }
            f.writeBytes(b)
        }
        val b = f.readBytes()
        fun grid(o: Int) = Array(b.size / row / 2) { t -> FloatArray(row) { i -> (b[(t * 2 + o) * row + i].toInt() and 255) / 255f } }
        return Keys(BasicPitch.HOP.toDouble() / BasicPitch.RATE, grid(0), grid(1))
    }

    private fun overlap(truth: List<HeardChord>, found: List<HeardChord>): Double {
        var ok = 0.0; var all = 0.0
        for (t in truth) { all += t.end - t.start; for (f in found) if (f.chord == t.chord) ok += max(0.0, min(t.end, f.end) - max(t.start, f.start)) }
        return ok / all
    }

    private fun root(n: String) = (mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11).getValue(n[0]) + n.count { it == '#' } - n.drop(1).count { it == 'b' } + 12) % 12
    /** The performed chord, when it is a plain or extended major or minor one. */
    private fun triad(a: JsonArray): HeardChord? {
        val name = a[2].jsonPrimitive.content.substringBefore('/').substringBefore('(')
        if (':' !in name) return null
        val (r, q) = name.split(':')
        val minor = q.startsWith("min")
        if (!minor && !q.startsWith("maj") && q !in setOf("7", "9", "11", "13")) return null
        return HeardChord(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double, Chord(root(r), minor), 1.0)
    }
    private fun chord(a: JsonArray): HeardChord {
        val (r, q) = a[2].jsonPrimitive.content.split(':')
        return HeardChord(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double, Chord(root(r), q.startsWith("min") || q.startsWith("hdim")), 1.0)
    }
}
