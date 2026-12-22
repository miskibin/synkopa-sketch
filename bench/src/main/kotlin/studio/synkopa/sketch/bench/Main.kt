package studio.synkopa.sketch.bench

import java.io.File

/** Scores the detectors on public datasets. See docs/detection.md for where the data comes from. */
fun main(args: Array<String>) {
    val data = File(System.getProperty("data") ?: System.getenv("SKETCH_DATA") ?: "data")
    when (args.firstOrNull()) {
        "notes" -> VocalNotes(File(data, "vocadito")).run(args.drop(1))
        "guitar" -> Guitar(data).run(args.drop(1))
        "pitch" -> {
            val makes = LinkedHashMap<String, () -> studio.synkopa.sketch.core.PitchTracker>()
            for ((top, bottom) in listOf(0.0 to 0.0, 1200.0 to 60.0, 800.0 to 60.0)) for (v in listOf(0.42, 0.5, 0.58)) makes["top $top bottom $bottom voicing $v"] = { studio.synkopa.sketch.core.PitchTracker(voicing = v, top = top, bottom = bottom) }
            if (args.size > 1) for ((n, m) in makes) { val c = m().track(studio.synkopa.sketch.core.Wav.read(File(args[1]))); fun got(a: Double, b: Double) = (0 until c.size).count { it * c.hop in a..b && !c.midi[it].isNaN() } * c.hop
                println("$n: sung %.1f s, of the lost low note %.2f, 14.2-15 s %.2f, notes %d".format(got(0.0, 99.0), got(4.65, 5.4), got(14.2, 15.0), studio.synkopa.sketch.core.NoteFinder().find(c).size)) }
            else VocalNotes(File(data, "vocadito")).trackers(false, makes)
        }
        "offkey" -> offKey(data)
        "speaker" -> speaker(File(data, "vocadito"), args.getOrNull(1)?.let(::File))
        "tune" -> againstSynkopa(File(data, "vocadito"), args[1])
        "songs" -> songs(File(args[1]), args.getOrNull(2)?.let { listOf(it == "room") } ?: listOf(false, true), args.getOrNull(3)?.toInt() ?: 1)
        "alone" -> alone(args.drop(1))
        "cost" -> cost(File(args[1]))
        "voices" -> voices(File(data, "vocadito"))
        "intune" -> inTune(File(data, "vocadito"))
        "hear" -> inspect(File(args[1]))
        "sources" -> Sources(data).dump()
        else -> println("usage: bench notes|guitar|sources|hear FILE   (datasets in ${data.path})")
    }
}
