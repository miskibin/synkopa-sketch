package studio.synkopa.sketch.bench

import studio.synkopa.sketch.core.*
import java.io.File
import kotlin.math.log2
import kotlin.math.roundToInt

/** Choosing a base note by humming it: every note of Vocadito held long enough, and as a counter-check every moment with two notes in it. */
fun base(dir: File) {
    var held = 0; var right = 0; var wrong = 0; var changing = 0; var taken = 0
    for (f in File(dir, "Audio").listFiles()!!.filter { it.extension == "wav" }.sorted()) {
        val csv = File(dir, "Annotations/Notes/${f.nameWithoutExtension}_notesA1.csv"); if (!csv.exists()) continue
        val audio = Wav.read(f); val s = BaseNote.SECONDS
        val notes = csv.readLines().mapNotNull { l -> l.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size >= 3 } }.map { (at, hz, long) -> Triple(at, 69 + 12 * log2(hz / 440), long) }
        for ((at, pitch, long) in notes) if (long >= s) {
            // the app looks every tenth of a second
            val got = generateSequence(at) { it + 0.1 }.takeWhile { it + s <= at + long }.firstNotNullOfOrNull { BaseNote.of(audio.slice(it, it + s)) }
            held++; if (got == null) continue
            val off = Math.floorMod(got * 100 - (pitch * 100).roundToInt() + 600, 1200) - 600
            if (off in -75..75) right++ else wrong++
        }
        for ((a, b) in notes.zipWithNext()) if (b.first - a.first - a.third < 0.1 && a.third > 0.25 && b.third > 0.25 && kotlin.math.abs(a.second - b.second) > 1.5) {
            changing++; if (BaseNote.of(audio.slice(b.first - s / 2, b.first + s / 2)) != null) taken++
        }
    }
    println("held notes $held: right $right, wrong $wrong, not taken ${held - right - wrong}; across two notes $changing: taken $taken")
}
