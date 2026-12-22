package studio.synkopa.sketch.bench

import studio.synkopa.sketch.core.*
import java.io.File
import java.util.Random

/** The key of songs after so many seconds of listening. [dir] holds NAME.wav and NAME.key ("A minor"). */
fun songs(dir: File, rooms: List<Boolean> = listOf(false, true), every: Int = 1) {
    val times = listOf(5, 10, 20, 30, 60); val files = dir.listFiles()!!.filter { it.extension == "wav" }.sorted().filterIndexed { i, _ -> i % every == 0 }
    println("${dir.name}: ${files.size} songs. Right key; right notes (it or its relative); right key among the three; the app is sure, and has the right notes then")
    for (room in rooms) {
        val rows = files.parallelStream().map { f ->
            val truth = Key.parse(File(dir, f.nameWithoutExtension + ".key").readText().trim())!!; val a = Wav.read(f).slice(0.0, 60.0); var x = a.samples
            if (room) { val r = Random(1); x = small(x, DoubleArray(a.rate / 3) { i -> if (i == 0) 1.0 else 0.03 * r.nextGaussian() * Math.exp(-i / (0.08 * a.rate)) }, a.rate); val v = rms(x, 0, x.size); for (i in x.indices) x[i] += (0.15 * v * r.nextGaussian()).toFloat() }
            val ear = KeyEar(a.rate); var at = 0
            times.map { s -> val to = minOf(x.size, s * a.rate); ear.add(x.copyOfRange(at, to)); at = to; val k = ear.heard.keys; intArrayOf(near(k.firstOrNull(), truth), if (truth in k) 1 else 0, if (ear.heard.sure) 1 else 0) }
        }.toList(); val n = rows.size / 100.0
        println(if (room) " from another speaker, in a room" else " the file itself")
        times.forEachIndexed { i, s -> val q = rows.map { it[i] }; val sure = q.filter { it[2] == 1 }; println("  %2d s: %.0f%%  %.0f%%  %.0f%%   sure %.0f%%, right notes %.0f%%".format(s, q.count { it[0] == 0 } / n, q.count { it[0] <= 1 } / n, q.count { it[1] == 1 } / n, sure.size / n, 100.0 * sure.count { it[0] <= 1 } / sure.size.coerceAtLeast(1))) }
    }
}

/** The key of voices alone after so many seconds, against the one that has most of the notes the annotators wrote down. */
fun voices(dir: File) {
    val rows = File(dir, "Audio").listFiles()!!.filter { it.extension == "wav" }.sorted().parallelStream().map { f ->
        val a = Wav.read(f); val csv = dir.walk().first { it.name == "${f.nameWithoutExtension}_notesA1.csv" && !it.path.contains("MACOSX") }; val w = DoubleArray(12)
        val notes = csv.readLines().mapNotNull { l -> l.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size >= 3 } }.map { (_, hz, long) -> 69 + 12 * kotlin.math.log2(hz / 440) to long }
        // how far off the piano the singer is as a whole; near the middle between two keys either is right
        val home = notes.fold(0.0 to 0.0) { (a, b), (p, l) -> a + l * Math.sin(2 * Math.PI * p) to b + l * Math.cos(2 * Math.PI * p) }.let { Math.atan2(it.first, it.second) / (2 * Math.PI) }
        notes.forEach { (p, long) -> w[Math.floorMod(Math.round(p - home).toInt(), 12)] += long }
        val all = (0..11).map { Key(it, false) }.sortedByDescending { k -> k.scale.sumOf { w[it] } }; val best = all[0].scale.sumOf { w[it] }
        // several keys can hold all the notes of a small tune
        val fits = all.filter { k -> k.scale.sumOf { w[it] } > best - 0.01 * w.sum() }.map { it.scale }.let { l -> if (kotlin.math.abs(home) < 0.25) l else l + l.map { x -> x.map { Math.floorMod(it + if (home > 0) 1 else -1, 12) }.toSet() } }
        val ear = KeyEar(a.rate); var at = 0; val seen = ArrayList<IntArray>(); val leads = StringBuilder()
        for (s in 1..a.seconds.toInt()) { ear.add(a.samples.copyOfRange(at, s * a.rate)); at = s * a.rate; val k = ear.heard.keys.firstOrNull(); seen += intArrayOf(if (k == null) 0 else if (k.scale in fits) 1 else 0, if (ear.heard.sure) 1 else 0, if (ear.heard.keys.any { it.scale in fits }) 1 else 0); if (s >= 8 && s % 4 == 0) leads.append("LEAD %.2f %d\n".format(ear.lead, seen.last()[0])) }
        print(leads); seen
    }.toList()
    for (t in listOf(3, 5, 8, 12, 16, 20)) { val q = rows.filter { it.size >= t }.map { it[t - 1] }; val sure = q.filter { it[1] == 1 }; println("%2d s, %d voices: right notes %.0f%%, among the three %.0f%%; sure %.0f%%, right notes then %.0f%%".format(t, q.size, 100.0 * q.count { it[0] == 1 } / q.size, 100.0 * q.count { it[2] == 1 } / q.size, 100.0 * sure.size / q.size, 100.0 * sure.count { it[0] == 1 } / sure.size.coerceAtLeast(1))) }
}

private fun near(k: Key?, t: Key): Int = when {
    k == null -> 4
    k == t -> 0
    k.scale == t.scale -> 1
    k.root == t.root -> 2
    k.minor == t.minor && (Math.floorMod(k.root - t.root, 12) == 7 || Math.floorMod(k.root - t.root, 12) == 5) -> 3
    else -> 4
}

/** What tells a voice alone from music: how much of what is loud has one clear pitch. Every wav below each folder. */
fun alone(dirs: List<String>) {
    for (d in dirs) for (room in listOf(false, true)) {
        val files = File(d).listFiles()!!.filter { it.extension == "wav" }.sorted().let { l -> l.filterIndexed { i, _ -> i % (l.size / 40).coerceAtLeast(1) == 0 } }
        val v = files.parallelStream().map { f ->
            val a = Wav.read(f).slice(0.0, 12.0); var x = a.samples
            if (room) { val r = Random(1); x = small(x, DoubleArray(a.rate / 3) { i -> if (i == 0) 1.0 else 0.03 * r.nextGaussian() * Math.exp(-i / (0.08 * a.rate)) }, a.rate); val q = rms(x, 0, x.size); for (i in x.indices) x[i] += (0.05 * q * r.nextGaussian()).toFloat() }
            val c = PitchTracker().track(Audio(x, a.rate)); val top = c.level.sorted()[c.size * 95 / 100]; val loud = (0 until c.size).filter { c.level[it] > top - 25 }
            doubleArrayOf(loud.map { c.strength[it] }.sorted()[loud.size / 2], loud.count { !c.midi[it].isNaN() && c.strength[it] > 0.85 }.toDouble() / loud.size)
        }.toList()
        for (k in 0..1) { val s = v.map { it[k] }.sorted(); println("%-10s %-5s %s: 5%% %.2f  half %.2f  95%% %.2f".format(File(d).name, if (room) "room" else "", if (k == 0) "strength" else "clear share", s[s.size / 20], s[s.size / 2], s[s.size * 19 / 20])) }
    }
}

/** What a second of listening costs, early and after minutes. */
fun cost(f: File) {
    val a = Wav.read(f); val ear = KeyEar(a.rate)
    repeat(2) { pass -> val e = if (pass == 0) KeyEar(a.rate) else ear; val ms = (0 until 180).map { s -> val at = s % a.seconds.toInt() * a.rate; val x = a.samples.copyOfRange(at, at + a.rate); val t = System.nanoTime(); e.add(x); (System.nanoTime() - t) / 1e6 }
        if (pass == 1) for (r in listOf(0..19, 50..69, 160..179)) println("seconds $r: %.0f ms each".format(ms.slice(r).average())) }
}
