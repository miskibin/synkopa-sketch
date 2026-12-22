package studio.synkopa.sketch.bench

import kotlinx.serialization.json.*
import studio.synkopa.sketch.core.*
import java.io.File
import java.util.Random
import kotlin.math.roundToInt

/**
 * Real tunes sung badly, by numbers: solos of GuitarSet that stay in their key, each note moved
 * by a random miss, the whole by a random tuning and drift. How many notes come back right?
 * Counted under the best shift of one semitone, as nobody can tell a tuning from a transposition.
 */
fun offKey(data: File) {
    val takes = Json.parseToJsonElement(File(data, "guitarset/labels.json").readText()).jsonObject.filterKeys { it.endsWith("solo") }.values.mapNotNull { v ->
        val o = v.jsonObject; val (r, m) = o.getValue("key").jsonPrimitive.content.split(':')
        val root = (mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11).getValue(r[0]) + r.count { it == '#' } - r.drop(1).count { it == 'b' } + 12) % 12
        val key = Key(root, m == "minor")
        val notes = o.getValue("notes").jsonArray.map { n -> n.jsonArray.map { it.jsonPrimitive.double } }.map { HeardNote(it[0], it[1], it[2].roundToInt().toDouble(), 1.0) }.take(28)
        if (notes.size < 12 || notes.count { Math.floorMod(it.key, 12) in key.scale } < notes.size * 0.95) null else key to notes
    }
    println("${takes.size} tunes that stay in key")
    for (miss in listOf(0.2, 0.35, 0.5, 0.65)) {
        var plain = 0.0; var pulled = 0.0; var keys = 0
        for ((i, t) in takes.withIndex()) {
            val r = Random(i.toLong()); val tuning = r.nextDouble() - 0.5; val drift = r.nextGaussian() * 0.3
            val sung = t.second.mapIndexed { k, n -> n.copy(pitch = n.pitch + tuning + drift * k / t.second.size + miss * r.nextGaussian()) }
            fun right(found: List<Int>) = (-1..1).maxOf { s -> found.indices.count { found[it] + s == t.second[it].key } }.toDouble() / found.size
            plain += right(sung.map { (it.pitch - tuning).roundToInt() })
            val (key, off) = Key.ofSung(sung)!!
            pulled += right(sung.map { key.nearest(it.pitch - off) })
            if ((-1..1).any { Key(Math.floorMod(key.root + it, 12), key.minor).scale == t.first.scale }) keys++
        }
        println("miss of %.2f semitones: notes right as sung %.2f, pulled to the key %.2f; the right set of notes found %.2f".format(miss, plain / takes.size, pulled / takes.size, keys / takes.size.toDouble()))
    }
}
