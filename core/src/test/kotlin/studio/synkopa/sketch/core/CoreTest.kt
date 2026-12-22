package studio.synkopa.sketch.core

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private const val RATE = 44100
private fun hz(key: Double) = 440 * 2.0.pow((key - 69) / 12)

/** A voice-like tone: a few harmonics and vibrato. (key, start, length) in seconds. */
private fun hum(notes: List<Triple<Int, Double, Double>>, seconds: Double, noise: Float = 0.002f, transpose: Double = 0.0): Audio {
    val x = FloatArray((seconds * RATE).toInt()); val r = java.util.Random(1)
    for ((key, start, len) in notes) {
        var phase = start * 1000 /* no two notes begin alike */; val n = (len * RATE).toInt()
        for (i in 0 until n) {
            phase += 2 * PI * hz(key + transpose + 0.15 * sin(2 * PI * 5.5 * i / RATE)) / RATE
            val env = min(1.0, min(i / 1500.0, (n - i) / 1500.0))
            x[(start * RATE).toInt() + i] += (env * 0.3 * (sin(phase) + 0.5 * sin(2 * phase) + 0.25 * sin(3 * phase))).toFloat()
        }
    }
    for (i in x.indices) x[i] += noise * r.nextGaussian().toFloat()
    return Audio(x, RATE)
}

class CoreTest {
    private val beat = 60 / 100.0
    private val tune = listOf(57, 60, 64, 62, 60, 57, 55, 57)
    private val hummed = hum(tune.mapIndexed { i, k -> Triple(k, 0.4 + i * beat, beat * 0.85) }, 0.4 + 8 * beat + 0.3)
    private val take = Take("take-1.wav", hummed.seconds, Source.LOW, 0.9, 100.0, 0.4, 2, "A minor", tune.mapIndexed { i, k -> Note(i * 4, 3, k) })

    @Test fun findsTheHummedTune() {
        val heard = NoteFinder().find(PitchTracker().track(hummed))
        assertEquals(tune, heard.map { it.key })
        heard.forEachIndexed { i, n -> assertEquals(0.4 + i * beat, n.start, 0.05) }
    }

    @Test fun hearsNothingInSilenceOrNoise() {
        assertTrue(NoteFinder().find(PitchTracker().track(Audio(FloatArray(RATE * 2), RATE))).isEmpty())
        val r = java.util.Random(3)
        assertTrue(NoteFinder().find(PitchTracker().track(Audio(FloatArray(RATE * 2) { r.nextGaussian().toFloat() * 0.1f }, RATE))).size <= 1)
        PitchTracker().track(Audio(FloatArray(10), RATE)); PitchTracker().track(Audio(FloatArray(0), RATE))
    }

    @Test fun listenerMakesALoopFromAHum() = Listener().use { l ->
        val t = l.hear(hummed, "take-1.wav", Source.LOW)
        assertEquals(tune, t.notes.map { it.key })
        assertEquals("tempo ${t.bpm}", 100.0, t.bpm, 1.0)
        assertEquals(2, t.bars)
        assertEquals(List(8) { it * 4 }, t.notes.map { it.step })
        assertEquals("A minor", t.key)
        assertThrows(Listener.Silence::class.java) { l.hear(Audio(FloatArray(RATE), RATE), "x") }
        assertNull(l.guess(Audio(FloatArray(100), RATE)))
    }

    @Test fun tapsMakeATempo() {
        val t = Taps()
        assertNull(t.tap(1000)); assertNull(t.tap(1605)); assertEquals(100, t.tap(2198)); assertEquals(100, t.tap(2801))
        // one stumble does not move it, a pause starts over
        assertEquals(100.0, t.tap(3650)!!.toDouble(), 1.0); assertEquals(100.0, t.tap(4001)!!.toDouble(), 1.0)
        assertNull(t.tap(9000)); assertNull(t.tap(9400)); assertEquals(150, t.tap(9800))
        // tapping on in another tempo is followed at once
        t.tap(10200); t.tap(10600); t.tap(11100); assertEquals(120, t.tap(11600)); assertEquals(120, t.tap(12100))
    }

    /** A bar of count-in, then the hum [late] seconds behind the ticks, which reach the microphone at [level], [lag] seconds after they should. */
    private fun toMetronome(m: Metronome, late: Double, level: Float, lag: Double, notes: List<Pair<Int, Int>> = tune.mapIndexed { i, k -> k to i * 4 }, noise: Float = 0.004f): Pair<Audio, Double> {
        val step = m.beat / 4.0 / m.rate; val down = m.downbeat.toDouble() / m.rate + lag
        val sung = hum(notes.map { (k, s) -> Triple(k, down + late + s * step, step * 3.3) }, down + late + (notes.last().second + 5) * step, noise).resampled(m.rate)
        val ticks = FloatArray(sung.samples.size).also { m.fill(it, -(lag * m.rate).toLong()) }
        return Audio(FloatArray(ticks.size) { sung.samples[it] + level * ticks[it] }, m.rate) to down - lag
    }

    @Test fun metronomeIsFoundAndTakenOut() {
        for (note in listOf(null, 9)) for (lag in listOf(0.0, 0.08, 0.21)) {
            val m = Metronome(96, note); val level = 0.4f
            val (audio, guess) = toMetronome(m, 0.05, level, lag, noise = 0.001f); val (cut, beat) = Metronome.cut(audio, m, 96, guess)
            assertEquals("lag $lag", audio.seconds - (guess + lag), cut.seconds - beat.at, 0.006)
            // what is left of the ticks, against the same recording without them
            val clean = toMetronome(m, 0.05, 0f, lag, noise = 0.001f).first.samples; val from = clean.size - cut.samples.size
            val ticks = rms(FloatArray(cut.samples.size) { audio.samples[from + it] - clean[from + it] }, 0, cut.samples.size)
            val left = rms(FloatArray(cut.samples.size) { cut.samples[it] - clean[from + it] }, 0, cut.samples.size)
            assertTrue("note $note lag $lag: $ticks to $left", left < ticks * 0.1)
        }
        // on headphones there is nothing to hear: the clock decides, and the sound is left alone
        for (note in listOf(null, 9)) {
            val m = Metronome(96, note); val (audio, guess) = toMetronome(m, 0.05, 0f, 0.0); val (cut, beat) = Metronome.cut(audio, m, 96, guess)
            assertEquals(guess, audio.seconds - cut.seconds + beat.at, 0.001)
            assertArrayEquals(audio.samples.takeLast(48000).toFloatArray(), cut.samples.takeLast(48000).toFloatArray(), 0f)
        }
        Metronome.cut(Audio(FloatArray(400), 48000), Metronome(96), 96, 3.0)
    }

    @Test fun aSmallSpeakerAndAMovingHandAreFollowed() {
        val m = Metronome(100, 9); val (clean, guess) = toMetronome(m, 0.0, 0f, 0.05, noise = 0.001f); val (full, _) = toMetronome(m, 0.0, 1.5f, 0.05, noise = 0.001f)
        val n = clean.samples.size; val ticks = FloatArray(n) { full.samples[it] - clean.samples[it] }
        // a small speaker flattens what is loud, and the phone is slowly turned away
        val heard = FloatArray(n) { val t = kotlin.math.tanh(1.5 * ticks[it]).toFloat() / 1.5f * (1f - 0.3f * it / n); t }
        val bleed = Bleed(m); val x = FloatArray(n) { clean.samples[it] + heard[it] }
        assertTrue(bleed.learn(x, guess)); val out = bleed.clean(x, 0); val from = m.downbeat
        val left = rms(FloatArray(n) { out[it] - clean.samples[it] }, from, n); val had = rms(heard, from, n)
        assertTrue("$had to $left", left < had * 0.1)
        // a piece of it is the same as that piece of the whole
        assertArrayEquals(out.copyOfRange(100_000, 110_000), bleed.clean(x.copyOfRange(100_000, 110_000), 100_000), 0f)
    }

    private fun listen(a: Audio) = KeyEar(a.rate).also { it.add(a.samples) }.heard
    /** Triads as an organ would hold them, with a bass, [cents] off concert pitch. */
    private fun song(chords: List<List<Int>>, seconds: Int, cents: Double = 0.0): Audio {
        val x = FloatArray(seconds * RATE); val each = 2 * RATE
        for ((i, at) in (x.indices step each).withIndex()) { val c = chords[i % chords.size]
            for (key in c + (c[0] - 12)) { val w = 2 * PI * hz(key + cents / 100) / RATE; for (k in 0 until min(each, x.size - at)) x[at + k] += (min(1.0, min(k, each - k) / 2000.0) * 0.08 * (sin(w * k) + 0.5 * sin(2 * w * k) + 0.3 * sin(3 * w * k))).toFloat() } }
        return Audio(x, RATE)
    }

    @Test fun aSongTellsItsKeyAndWhetherItIsMinor() {
        val c = listOf(48, 52, 55); val cm = listOf(48, 51, 55); val g = listOf(55, 59, 62)
        for (cents in listOf(-35.0, 0.0, 35.0)) {
            assertEquals("C major", listen(song(listOf(c, listOf(53, 57, 60), g, c), 24, cents)).keys[0].name)
            assertEquals("C minor", listen(song(listOf(cm, listOf(53, 56, 60), g, cm), 24, cents)).keys[0].name)
        }
        val whole = song(listOf(c, listOf(53, 57, 60), g, c), 30); val ear = KeyEar(RATE)
        // a few seconds give a guess but no certainty; it does not matter in what pieces the sound comes
        ear.add(whole.samples.copyOf(5 * RATE)); assertFalse(ear.heard.sure); assertEquals(3, ear.heard.keys.size)
        for (at in 5 * RATE until whole.samples.size step 11_111) ear.add(whole.samples.copyOfRange(at, min(at + 11_111, whole.samples.size)))
        assertEquals(listen(whole), ear.heard); assertTrue(ear.heard.sure); assertNull(ear.heard.note)
    }

    @Test fun aHumTellsItsKeyAndOneNoteLeavesTheChoice() {
        val scale = listOf(60, 62, 64, 65, 67, 65, 64, 62, 60, 64, 67, 72, 71, 69, 67, 65, 64, 62, 59, 60)
        for (off in listOf(-0.3, 0.0, 0.3)) assertEquals("C major", listen(hum(scale.mapIndexed { i, k -> Triple(k, i * .5, .45) }, 10.0, transpose = off)).keys[0].name)
        for (key in listOf(43, 57, 66)) { val h = listen(hum(listOf(Triple(key, 0.0, 3.0)), 3.0, transpose = 0.2)); assertEquals(key % 12, h.note); assertEquals(listOf(Key(key % 12, true), Key(key % 12, false)), h.keys); assertFalse(h.sure) }
        assertEquals(KeyEar.Heard(), listen(Audio(FloatArray(4 * RATE), RATE))); assertEquals(KeyEar.Heard(), KeyEar(RATE).heard)
    }

    private fun pitches(a: Audio) = PitchTracker().track(a).let { c -> tune.indices.map { i -> val from = ((0.4 + i * beat + 0.15) / c.hop).toInt(); median((from..from + (0.3 / c.hop).toInt()).map { c.midi[it] }.toDoubleArray()) } }

    @Test fun tuningBringsFlatNotesHome() {
        val key = Key(9, true)
        for (off in listOf(-0.35, 0.35)) {
            val sung = hum(tune.mapIndexed { i, k -> Triple(k, 0.4 + i * beat, beat * 0.85) }, 0.4 + 8 * beat + 0.3, transpose = off); val t = Tuner(sung)
            assertSame(sung, t.tune(key, Tuning.OFF))
            for (how in Tuning.entries - Tuning.OFF) { val out = t.tune(key, how)
                assertEquals(sung.samples.size, out.samples.size); assertEquals(sung.rate, out.rate); assertTrue(out.samples.all { it.isFinite() && abs(it) < 1.2f })
                pitches(out).zip(tune) { p, k -> assertEquals("$how $off", k.toDouble(), p, 0.12) } }
            // to open in Synkopa, whose own Pitch Correct has to come to the same
            File("build/exports").mkdirs(); File("build/exports/flat.zip").outputStream().use { SynkopaProject.zip("flat", take, sung, Sound.ORIGINAL, it, Tuning.STRONG) }
            for ((n, how) in listOf("flat" to Tuning.OFF, "flat-tuned" to Tuning.STRONG)) File("build/exports/$n.wav").outputStream().use { Wav.write(t.tune(key, how), it) }
            // another key pulls the same take elsewhere
            assertTrue(pitches(t.tune(Key(6, false), Tuning.ROBOT)).all { p -> Math.floorMod(Math.round(p).toInt(), 12) in Key(6, false).scale && abs(p - Math.round(p)) < 0.12 })
        }
        // what was in tune stays; silence and a scrap are no trouble
        pitches(Tuner(hummed).tune(key, Tuning.NATURAL)).zip(pitches(hummed)) { a, b -> assertEquals(b, a, 0.08) }
        assertTrue(Tuner(Audio(FloatArray(RATE), RATE)).tune(key, Tuning.STRONG).samples.all { it == 0f })
        for (n in listOf(0, 1, 500)) assertEquals(n, Tuner(Audio(FloatArray(n) { 0.1f }, RATE)).tune(key, Tuning.ROBOT).samples.size)
    }

    @Test fun theNoteIsOnlyInTheCountIn() {
        val m = Metronome(100, 9); val bare = Metronome(100); val a = FloatArray(m.downbeat + 5 * m.beat); val b = a.copyOf(); m.fill(a, 0); bare.fill(b, 0)
        assertTrue(rms(FloatArray(a.size) { a[it] - b[it] }, 0, m.beat) > 0.03)
        val quiet = m.downbeat - (0.13 * m.rate).toInt(); assertArrayEquals(b.copyOfRange(quiet, b.size), a.copyOfRange(quiet, a.size), 0f)
    }

    @Test fun theChosenKeyIsKept() = Listener().use { l ->
        val x = hum(tune.mapIndexed { i, k -> Triple(k, i * .5, .4) }, 5.0, 0.004f)
        // the same notes, seen from their minor and from their major side
        for (key in listOf("A minor", "C major")) {
            val t = l.hear(x, "x", Source.LOW, key = Key.parse(key))
            assertEquals(key, t.key); assertEquals(key, t.set); assertEquals(tune, t.notes.map { it.key }); assertEquals(3, t.keys.distinct().size)
        }
        assertEquals(261.63, Metronome.hz(0), 0.01)
    }

    @Test fun listenerKeepsToTheMetronome() = Listener().use { l ->
        // off the beat and with rests, which left alone reads as another tempo; the first bar is silent
        // the second one comes in on the third beat, which only the metronome can tell
        for (at in listOf(listOf(16, 22, 28, 32, 38, 44, 48, 56), listOf(24, 28, 32, 36, 42, 48, 52, 56))) for (note in listOf(null, 9)) for (level in listOf(0.3f, 0f)) {
            val notes = tune.zip(at); val m = Metronome(84, note)
            val (audio, guess) = toMetronome(m, 0.06, level, if (level > 0) 0.12 else 0.0, notes); val (cut, beat) = Metronome.cut(audio, m, 84, guess)
            val t = l.hear(cut, "x", Source.LOW, beat, note?.let { Key(it, true) })
            assertEquals(84.0, t.bpm, 0.0); assertEquals("$note $level", tune, t.notes.map { it.key })
            assertEquals(notes.map { it.second - 16 }, t.notes.map { it.step })
            assertEquals(beat, t.beat); assertEquals(3, t.keys.distinct().size); assertEquals(t.key, t.keys[0]); assertEquals(t, l.hear(cut, "x", Source.LOW, t.beat, t.set?.let(Key::parse)))
        }
    }

    @Test fun listenerFindsChordsOfItsOwnPiano() = Listener().use { l ->
        val chords = listOf(9 to true, 5 to false, 0 to false, 7 to false)
        val written = Take("", 0.0, Source.PIANO, 1.0, 96.0, 0.0, 4, null, emptyList(),
            chords.flatMapIndexed { i, (r, m) -> List(4) { ChordBlock(i * 16 + it * 4, 4, r, m) } })
        val t = l.hear(Renderer().loop(written, null, Sound.PIANO).mono(), "x", Source.PIANO)
        assertEquals(listOf("Am", "F", "C", "G"), t.chords.map { it.chord.name })
        assertEquals(listOf(0, 16, 32, 48), t.chords.map { it.step })
        assertEquals(96.0, t.bpm, 1.0); assertEquals(4, t.bars)
        assertTrue(l.guess(Renderer().loop(written, null, Sound.PIANO).mono()) != null)
    }

    @Test fun tempoChangeKeepsNotesOnTheRecording() {
        val double = take.atTempo(200.0)
        assertEquals(4, double.bars); assertEquals(take.notes.map { it.step * 2 }, double.notes.map { it.step })
        assertEquals(take.loopSeconds, double.loopSeconds, 1e-9)
        assertEquals(take.notes, double.atTempo(100.0).notes)
        assertEquals(Take.MAX_BPM, take.atTempo(9999.0).bpm, 0.0)
        val slow = take.atTempo(50.0); assertEquals(1, slow.bars); assertEquals(8, slow.notes.size)
        val odd = take.atTempo(107.0); assertTrue(odd.notes.all { it.step + it.len <= odd.steps && it.len > 0 })
    }

    @Test fun fixingNotesStaysInsideTheLoopAndTheKey() {
        val n = take.notes; val key = Key.parse("A minor")
        assertEquals(59, Fix.move(n, 0, 1, key)[0].key); assertEquals(58, Fix.move(n, 0, 1, null)[0].key); assertEquals(69, Fix.move(n, 0, 12, key)[0].key)
        assertSame(n, Fix.shift(n, 0, -1, take.steps))
        val left = Fix.shift(n, 1, -2, take.steps); assertEquals(2, left[1].step); assertEquals(2, left[0].len)
        assertSame(n, Fix.stretch(n, 0, 2, take.steps)); assertEquals(4, Fix.stretch(n, 0, 1, take.steps)[0].len)
        assertEquals(1, Fix.stretch(n.map { it.copy(len = 1) }, 0, -1, take.steps)[0].len)
        assertEquals(7, Fix.remove(n, 3).size)
        assertFalse(Fix.accept(listOf(Note(0, 1, 60, true)), 0)[0].unsure)
    }

    @Test fun outOfTuneIsPulledToItsKey() {
        // a third of a semitone flat, each note off by up to 0.45 (the C by less: halfway to B it could be either)
        val miss = listOf(.1, .4, -.3, .45, -.25, .2, -.1, 0.0)
        val sung = tune.mapIndexed { i, k -> HeardNote(i * .6, i * .6 + .5, k - .33 + miss[i], .9) }
        val (key, off) = Key.sung(sung)[0]
        assertEquals(tune, sung.map { key.nearest(it.pitch - off) })
        assertTrue(key.name, key.scale == Key(0, false).scale)
        assertEquals(24, Key.sung(sung).distinctBy { it.first }.size); assertTrue(Key.sung(emptyList()).isEmpty())
    }

    @Test fun keyCanBeChangedSwitchedOffAndKeepsHandMoves() {
        val t = take.copy(notes = listOf(Note(0, 4, 60, sung = 60.4), Note(4, 4, 61, sung = 61.4), Note(8, 4, 66)))
        assertTrue(t.tunable); assertFalse(take.tunable)
        assertEquals(listOf(60, 62, 66), t.tuned(true, "C major").notes.map { it.key })
        assertEquals(listOf(61, 61, 66), t.tuned(true, "F# major").notes.map { it.key })
        assertEquals(listOf(60, 61, 66), t.tuned(true, "C major").tuned(false).notes.map { it.key })
        val moved = t.copy(notes = Fix.move(t.notes, 0, 5, null)); assertEquals(65, moved.tuned(true, "F# major").notes[0].key)
    }

    @Test fun slidesAndDropOutsAreNotNotes() {
        val k = Key(0, false)
        val out = Listener.tidy(listOf(HeardNote(0.0, .1, 58.0, .5), HeardNote(.1, .6, 60.1, .9), HeardNote(.62, 1.0, 59.7, .8), HeardNote(1.5, 2.0, 64.0, .9)), k)
        assertEquals(listOf(60, 64), out.map { it.key }); assertEquals(1.0, out[0].end, 1e-9); assertTrue(out[0].start < .1)
    }

    @Test fun octaveMovesWhatIsPlayedNotWhatWasSung() {
        val up = take.copy(octave = 1)
        assertEquals(tune.map { it + 12 }, Renderer.voices(up).map { it.key })
    }

    @Test fun keysAndChords() {
        assertEquals("G major", Key.of(DoubleArray(12).also { w -> listOf(7, 9, 11, 0, 2, 4, 6, 7, 2, 11).forEach { w[it] += 1.0 } })[0].name)
        assertTrue(Key.of(DoubleArray(12)).isEmpty())
        for (c in Chord.all) assertEquals(c, Chord.parse(c.name))
        assertEquals(listOf("C", "Dm", "Em", "F", "G", "Am"), Key(0, false).chords.map { it.name })
        assertNull(Key.parse("nonsense")); assertNull(Chord.parse("H"))
    }

    @Test fun loopIsExactlyAsLongAsItsBars() {
        for (s in Sound.entries) {
            val a = Renderer().loop(take, hummed, s)
            assertEquals(s.name, take.loopSeconds, a.seconds, 0.001)
            assertTrue(s.name, a.samples.maxOf { abs(it) } in 0.3f..0.9f)
        }
        // what sounds is what is written: the same finder hears the same tune in it
        val heard = NoteFinder().find(PitchTracker().track(Renderer().loop(take, null, Sound.PIANO).mono())).map { it.key }
        assertEquals(Renderer.voices(take).map { it.key }, heard.filterIndexed { i, k -> i == 0 || k != heard[i - 1] })
    }

    @Test fun everyKeyOfThePianoIsInTune() {
        val r = Renderer()
        for (key in 36..84 /* above, a grand is stretched sharp */ step 5) {
            val one = Take("x", 2.0, Source.PIANO, 1.0, 120.0, 0.0, 1, notes = listOf(Note(0, 14, key, loud = 1.0)))
            val a = r.loop(one, null, Sound.PIANO, 44100).mono(); val fft = Fft(1 shl 17)
            val window = DoubleArray(1300) { 0.0 } + hann(20700)
            val re = DoubleArray(fft.size) { if (it < min(a.frames, window.size)) a.samples[it] * window[it] else 0.0 }; val im = DoubleArray(fft.size); fft.forward(re, im)
            // the first three partials agree, but for one the body of the instrument may pull aside
            val off = median((1..3).map { h ->
                val f = 440 * Math.pow(2.0, (key - 69) / 12.0) * h
                val near = (f * 0.97 * fft.size / 44100).toInt()..(f * 1.03 * fft.size / 44100).toInt()
                fun power(i: Int) = re[i] * re[i] + im[i] * im[i]
                val at = near.maxBy { power(it) }.toDouble()
                1200 * Math.log(at * 44100 / fft.size / f) / Math.log(2.0)
            }.toDoubleArray())
            assertTrue("$key is $off cents off", abs(off) < 20)
        }
    }

    @Test fun loopHasNoClickWhereItComesRound() {
        for (s in Sound.entries - Sound.ORIGINAL) {
            val a = Renderer().loop(take, null, s); val n = a.frames
            fun step(i: Int) = abs(a.samples[(i % n) * 2] - a.samples[((i + n - 1) % n) * 2])
            assertTrue(s.name, step(0) <= (1 until n).maxOf { step(it) } * 0.5)
            assertTrue(s.name, a.samples.indices.any { it % 2 == 0 && a.samples[it] != a.samples[it + 1] })
        }
    }

    @Test fun midiHoldsTempoKeyAndNotes() {
        val b = Midi.write("Hum żółć", take)
        assertEquals("MThd", String(b, 0, 4))
        val hex = b.joinToString("") { "%02x".format(it) }
        assertTrue(hex.contains("ff51030927c0")) // 600000 µs = 100 BPM
        assertTrue(hex.contains("ff59020001")) // A minor: no sharps, minor
        assertEquals(8, Regex("90[0-9a-f]{2}72").findAll(hex).count())
        assertTrue(hex.endsWith("ff2f00"))
        assertEquals(b.size - 22, java.nio.ByteBuffer.wrap(b, 18, 4).int)
    }

    @Test fun projectZipHoldsTheProjectAndTheRecording() {
        for (s in Sound.entries) {
            val out = ByteArrayOutputStream(); SynkopaProject.zip("My: hum / 1", take, hummed, s, out, Tuning.STRONG)
            val files = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z -> while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes() } }
            assertEquals(setOf("My- hum - 1/My- hum - 1.synkopa", "My- hum - 1/My- hum - 1 Audio/My- hum - 1.wav"), files.keys)
            val p = Json.parseToJsonElement(String(files.getValue("My- hum - 1/My- hum - 1.synkopa"))).jsonObject
            assertEquals(100.0, p.getValue("bpm").jsonPrimitive.double, 0.0)
            assertEquals(hummed.seconds, Wav.read(ByteArrayInputStream(files.values.maxBy { it.size })).seconds, 0.001)
            val channel = p.getValue("channels").jsonArray.single().jsonObject
            assertEquals("grand-piano", channel["keys"]?.jsonObject?.get("instrument")?.jsonPrimitive?.content)
            // the voice is there as it was sung, on its own insert, with the tuning as an effect that can be changed
            val fx = p.getValue("inserts").jsonArray.map { it.jsonObject.getValue("fx").jsonArray }; assertEquals(listOf(0, 1), fx.map { it.size })
            val tune = fx[1][0].jsonObject; assertEquals("tune", tune.getValue("type").jsonPrimitive.content)
            assertEquals(mapOf("key" to 9.0, "scale" to 2.0, "retune" to 10.0, "vibrato" to 20.0), tune.getValue("params").jsonObject.mapValues { it.value.jsonPrimitive.double })
            File("build/exports").mkdirs(); File("build/exports/${s.name}.zip").writeBytes(out.toByteArray())
            File("build/exports/${s.name}.wav").outputStream().use { Wav.write(Renderer().loop(take, hummed, s), it) }
        }
        File("build/exports/hum.mid").writeBytes(Midi.write("Hum", take))
        assertEquals("Sketch", SynkopaProject.fileName("")); assertEquals("a-b", SynkopaProject.fileName("a/b"))
    }

    @Test fun ideaSurvivesStorage() {
        val idea = Idea("1", "Hum", 5, listOf(take, take.copy(chords = listOf(ChordBlock(0, 16, 9, true)))), 1, Sound.PIANO, Tuning.ROBOT)
        assertEquals(idea, Json.decodeFromString<Idea>(Json.encodeToString(Idea.serializer(), idea)))
    }
}
