package studio.synkopa.sketch.bench

import kotlinx.serialization.json.*
import studio.synkopa.sketch.core.Audio
import studio.synkopa.sketch.core.PitchTracker
import studio.synkopa.sketch.core.SourceFinder
import studio.synkopa.sketch.core.Wav
import studio.synkopa.sketch.core.Yamnet
import java.io.File

/** Writes YAMNet's description of every clip, for scripts/train_source.py to learn from. */
class Sources(private val data: File) {
    fun dump() {
        val clips = ArrayList<List<String>>() // label, split, group, path
        Json.parseToJsonElement(File(data, "fsd/sel.json").readText()).jsonArray.map { it.jsonArray.map { x -> x.jsonPrimitive.content } }
            .forEach { clips += listOf(it[0], it[1], "fsd-" + it[3].replace(Regex("\\W"), "_"), "fsd/wav/${it[2]}.wav") }
        File(data, "guitarset/mic").list()!!.sorted().forEach { clips += listOf("guitar", if (it.take(2).toInt() >= 4) "eval" else "dev", "gs-${it.take(2)}", "guitarset/mic/$it") }
        File(data, "vocadito/vocadito_metadata.csv").readLines().drop(1).map { it.split(',') }
            .forEach { clips += listOf("sing", if (it[1].drop(1).toInt() % 2 == 1) "eval" else "dev", "voc-${it[1]}", "vocadito/Audio/vocadito_${it[0]}.wav") }
        // YAMNet is the slow part and does not change: reuse its scores from the last run
        val scores = File(data, "yamnet.tsv").takeIf { it.exists() }?.readLines()?.associate { l -> l.split('\t').let { it[3] to it[4] } }.orEmpty()
        val net = File(data, "models/yamnet.onnx").readBytes()
        val local = ThreadLocal.withInitial { Yamnet(net) }
        val rows = clips.parallelStream().map { c ->
            val a = runCatching { Wav.read(File(data, c[3])) }.getOrNull() ?: return@map null
            val short = Audio(a.samples.copyOf(minOf(a.samples.size, a.rate * 10)), a.rate)
            val d = scores[c[3]] ?: local.get().describe(short)?.joinToString(",") { "%.3f".format(it) } ?: return@map null
            val traits = SourceFinder.traits(PitchTracker().track(short)).joinToString(",") { "%.3f".format(it) }
            listOf(c[0], c[1], c[2], c[3], d, traits).joinToString("\t")
        }.toList().filterNotNull()
        File(data, "yamnet.tsv").writeText(rows.joinToString("\n"))
        println("${rows.size} of ${clips.size} clips")
    }
}
