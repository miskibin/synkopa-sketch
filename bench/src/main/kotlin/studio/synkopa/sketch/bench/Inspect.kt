package studio.synkopa.sketch.bench

import studio.synkopa.sketch.core.*
import java.io.File

/** Prints everything the app makes of one recording: bench hear file.wav */
fun inspect(file: File) {
    val audio = Wav.read(file)
    val curve = PitchTracker().track(audio)
    File(file.path + ".curve.csv").writeText((0 until curve.size).joinToString("\n") { "%.3f,%.3f,%.3f,%.1f".format(it * curve.hop, curve.midi[it], curve.strength[it], curve.level[it]) })
    println("tuning %.2f".format(NoteFinder().tuning(curve)))
    NoteFinder().find(curve).forEach { println("%.2f-%.2f  %.2f -> %s  sure %.2f".format(it.start, it.end, it.pitch, PITCH_NAMES[Math.floorMod(it.key, 12)] + (it.key / 12 - 1), it.sure)) }
    Listener().use { l ->
        println(l.guess(audio))
        val t = l.hear(audio, file.name)
        println("${t.source} ${t.sure} bpm ${t.bpm} offset ${t.offset} bars ${t.bars} key ${t.key}")
        val r = Renderer()
        for (sound in Sound.entries) for (pass in 1..2) { val at = System.nanoTime(); r.loop(t, audio, sound); println("$sound ${t.loopSeconds} s rendered in ${(System.nanoTime() - at) / 1000000} ms") }
        for (sound in Sound.entries) File(file.path.removeSuffix(".wav") + "-${sound.name.lowercase()}.wav").outputStream().use { Wav.write(Renderer().loop(t, audio, sound), it) }
        t.notes.forEach { println(it) }; t.chords.forEach { println(it) }
    }
}
