package studio.synkopa.sketch.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.exp

/** What was recorded. The voice is split by range, which the notes need, not by who is singing. */
@Serializable
enum class Source(val label: String, val does: String) {
    LOW("Low voice", "Finds the tune"),
    HIGH("High voice", "Finds the tune"),
    MUMBLE("Mumbling", "Keeps your voice, finds the tune"),
    GUITAR("Guitar", "Finds the chords or the riff"),
    PIANO("Piano", "Finds the chords or the tune");

    val voice get() = this == LOW || this == HIGH || this == MUMBLE
}

data class SourceGuess(val source: Source, val sure: Double)

/** A linear layer over YAMNet's scores and four traits of the pitch curve (scripts/train_source.py). */
class SourceFinder(json: String = SourceFinder::class.java.getResource("/source.json")!!.readText()) {
    @Serializable
    private class Weights(val classes: List<String>, val bias: List<Double>, val weights: List<List<Double>>)
    private val w = Json.decodeFromString<Weights>(json)

    fun find(scores: FloatArray, curve: PitchCurve): SourceGuess {
        val x = scores.map { it.toDouble() } + traits(curve).toList()
        val raw = w.classes.indices.map { c -> w.bias[c] + x.indices.sumOf { x[it] * w.weights[c][it] } }
        val named = w.classes.indices.filter { w.classes[it] != "other" }
        val top = named.maxOf { raw[it] }
        val e = named.associateWith { exp(raw[it] - top) }
        val best = named.maxBy { e.getValue(it) }
        val sure = e.getValue(best) / e.values.sum()
        return SourceGuess(when (w.classes[best]) {
            "voice" -> range(curve)
            "talk" -> Source.MUMBLE
            "guitar" -> Source.GUITAR
            else -> Source.PIANO
        }, sure)
    }

    companion object {
        /** Low or high: which side of A3 (220 Hz) most of the singing is on. */
        fun range(c: PitchCurve): Source {
            val sung = c.midi.filter { !it.isNaN() }
            return if (sung.isNotEmpty() && median(sung.toDoubleArray()) >= 57.0) Source.HIGH else Source.LOW
        }

        /** Sung share, steady share, how pure the pitch is, and how long it holds (all about 0..1). */
        fun traits(c: PitchCurve): DoubleArray {
            val loud = percentile(c.level, 0.95) - 30
            val sound = c.level.count { it > loud }.coerceAtLeast(1)
            var sung = 0; var steady = 0; var pure = 0.0; var run = 0; val runs = ArrayList<Int>()
            for (f in 0 until c.size) {
                val v = !c.midi[f].isNaN()
                if (v) { sung++; pure += c.strength[f] }
                val hold = v && f + 5 < c.size && f >= 5 && abs(c.midi[f + 5] - c.midi[f - 5]) < 0.35
                if (hold) { steady++; run++ } else { if (run > 4) runs += run; run = 0 }
            }
            if (run > 4) runs += run
            // the length of the hold a random held moment belongs to, in half seconds
            val held = if (runs.isEmpty()) 0.0 else runs.sumOf { it.toDouble() * it } / runs.sum() * c.hop / 0.5
            return doubleArrayOf((sung.toDouble() / sound).coerceAtMost(1.5), if (sung == 0) 0.0 else steady.toDouble() / sung, if (sung == 0) 0.0 else pure / sung, held.coerceAtMost(3.0))
        }
    }
}
