package studio.synkopa.sketch.bench

import java.io.File

/** Scores the detectors on public datasets. See docs/detection.md for where the data comes from. */
fun main(args: Array<String>) {
    val data = File(System.getProperty("data") ?: System.getenv("SKETCH_DATA") ?: "data")
    when (args.firstOrNull()) {
        "notes" -> VocalNotes(File(data, "vocadito")).run(args.drop(1))
        "guitar" -> Guitar(data).run(args.drop(1))
        "sources" -> Sources(data).dump()
        else -> println("usage: bench notes|guitar|sources   (datasets in ${data.path})")
    }
}
