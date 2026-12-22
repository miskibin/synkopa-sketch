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
private fun hum(notes: List<Triple<Int, Double, Double>>, seconds: Double, noise: Float = 0.002f): Audio {
    val x = FloatArray((seconds * RATE).toInt()); val r = java.util.Random(1)
    for ((key, start, len) in notes) {
        var phase = 0.0; val n = (len * RATE).toInt()
        for (i in 0 until n) {
            phase += 2 * PI * hz(key + 0.15 * sin(2 * PI * 5.5 * i / RATE)) / RATE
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
    }

    /** A bar of count-in, then the hum [late] seconds behind the ticks, which reach the microphone at [level], [lag] seconds after they should. */
    private fun toMetronome(bpm: Int, late: Double, level: Float, lag: Double, notes: List<Pair<Int, Int>> = tune.mapIndexed { i, k -> k to i * 4 }): Pair<Audio, Double> {
        val rate = 44100; val m = Metronome(bpm, rate); val step = 60.0 / bpm / 4; val down = m.downbeat.toDouble() / rate + lag
        val sung = hum(notes.map { (k, s) -> Triple(k, down + late + s * step, step * 3.3) }, down + late + (notes.last().second + 5) * step, 0.004f).resampled(rate)
        val ticks = FloatArray(sung.samples.size).also { m.fill(it, -(lag * rate).toLong()) }
        return Audio(FloatArray(ticks.size) { sung.samples[it] + level * ticks[it] }, rate) to down - lag
    }

    @Test fun metronomeIsFoundAndCutOut() {
        for (lag in listOf(0.0, 0.08, 0.21)) {
            val (audio, guess) = toMetronome(96, 0.05, 0.1f, lag); val (cut, beat) = Metronome.cut(audio, 96, guess)
            assertEquals("lag $lag", audio.seconds - (guess + lag), cut.seconds - beat.at, 0.006)
            // what is left of the ticks, against the same recording without them
            val (clean, _) = toMetronome(96, 0.05, 0f, lag); val quiet = Metronome.quiet(clean).samples; val from = quiet.size - cut.samples.size
            val left = cut.samples.indices.maxOf { abs(cut.samples[it] - quiet[from + it]) }
            assertTrue("left $left", left < 0.1 * 0.9 * 0.05)
        }
        // on headphones there is nothing to hear: the clock decides, and the sound is left alone
        val (audio, guess) = toMetronome(96, 0.05, 0f, 0.0); val (cut, beat) = Metronome.cut(audio, 96, guess)
        assertEquals(guess, audio.seconds - cut.seconds + beat.at, 0.001)
        assertEquals(audio.samples.last(), cut.samples.last(), 0f)
        Metronome.cut(Audio(FloatArray(400), 44100), 96, 3.0)
    }

    @Test fun quietLeavesTheVoiceAlone() {
        val x = Audio(FloatArray(44100) { (0.5 * sin(2 * PI * 3000 * it / 44100)).toFloat() }, 44100)
        assertEquals(rms(x.samples, 9000, 44100), rms(Metronome.quiet(x).samples, 9000, 44100), 0.01)
    }

    @Test fun listenerKeepsToTheMetronome() = Listener().use { l ->
        // off the beat and with rests, which left alone reads as another tempo; the first bar is silent
        val notes = tune.zip(listOf(16, 22, 28, 32, 38, 44, 48, 56))
        for (level in listOf(0.1f, 0f)) {
            val (audio, guess) = toMetronome(84, 0.06, level, if (level > 0) 0.12 else 0.0, notes); val (cut, beat) = Metronome.cut(audio, 84, guess)
            val t = l.hear(cut, "x", Source.LOW, beat)
            assertEquals(84.0, t.bpm, 0.0); assertEquals(tune, t.notes.map { it.key })
            assertEquals(notes.map { it.second - 16 }, t.notes.map { it.step })
            assertEquals(beat, t.beat); assertEquals(t, l.hear(cut, "x", Source.LOW, t.beat))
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
        val (key, off) = Key.ofSung(sung)!!
        assertEquals(tune, sung.map { key.nearest(it.pitch - off) })
        assertTrue(key.name, key.scale == Key(0, false).scale)
        assertNull(Key.ofSung(emptyList()))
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
        assertEquals(tune.map { it + 12 }, Renderer.voices(up, Sound.PIANO).map { it.key })
        assertEquals(Renderer.voices(take, Sound.CELLO_PIZZ).map { it.key + 12 }, Renderer.voices(up, Sound.CELLO_PIZZ).map { it.key })
    }

    @Test fun violinAndCelloPlayTheWholeTuneInTheirRange() {
        for ((sound, range) in mapOf(Sound.VIOLIN to 55..97, Sound.VIOLIN_PIZZ to 55..97, Sound.CELLO_PIZZ to 36..77)) for (octave in listOf(0, -24, 12)) {
            val notes = take.notes.map { it.copy(key = it.key + octave) }
            val t = take.copy(notes = notes, octave = Renderer.octaveFor(median(notes.map { it.key.toDouble() }.toDoubleArray())))
            val plays = Renderer.voices(t, sound).map { it.key }
            assertEquals(tune.zipWithNext { a, b -> b - a }, plays.zipWithNext { a, b -> b - a })
            assertTrue("$sound $plays", plays.all { it in range })
        }
        val chord = take.copy(notes = emptyList(), chords = (0..11).map { ChordBlock(it, 1, it, it % 2 == 0) })
        assertTrue(Renderer.voices(chord, Sound.VIOLIN).all { it.key >= 55 })
    }

    @Test fun keysAndChords() {
        assertEquals("G major", Key.of(DoubleArray(12).also { w -> listOf(7, 9, 11, 0, 2, 4, 6, 7, 2, 11).forEach { w[it] += 1.0 } })?.name)
        assertNull(Key.of(DoubleArray(12)))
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
        for (s in listOf(Sound.GUITAR, Sound.VIOLIN)) {
            val heard = NoteFinder().find(PitchTracker().track(Renderer().loop(take, null, s).mono())).map { it.key }
            // a bow can swell twice in one note
            assertEquals(s.name, Renderer.voices(take, s).map { it.key }, heard.filterIndexed { i, k -> i == 0 || k != heard[i - 1] })
        }
    }

    @Test fun everyKeyOfEveryInstrumentIsInTune() {
        val r = Renderer()
        for (s in Sound.entries - Sound.ORIGINAL) for (key in when (s) { Sound.CELLO_PIZZ -> 36..76; Sound.PIANO -> 36..84 /* above, a grand is stretched sharp */; Sound.GUITAR -> 40..85; else -> 55..97 } step 5) {
            val one = Take("x", 2.0, Source.PIANO, 1.0, 120.0, 0.0, 1, notes = listOf(Note(0, 14, key, loud = 1.0)))
            val a = r.loop(one, null, s, 44100).mono(); val fft = Fft(1 shl 17)
            // a bow swings, so its whole note counts; of a plucked one the start, before only the body rings
            val window = if (s == Sound.VIOLIN) DoubleArray(a.frames) { 1.0 } else DoubleArray(1300) { 0.0 } + hann(20700)
            val re = DoubleArray(fft.size) { if (it < min(a.frames, window.size)) a.samples[it] * window[it] else 0.0 }; val im = DoubleArray(fft.size); fft.forward(re, im)
            // the first three partials agree, but for one the body of the instrument may pull aside
            val off = median((1..3).map { h ->
                val f = 440 * Math.pow(2.0, (key - 69) / 12.0) * h
                val near = (f * 0.97 * fft.size / 44100).toInt()..(f * 1.03 * fft.size / 44100).toInt()
                fun power(i: Int) = re[i] * re[i] + im[i] * im[i]
                val all = near.sumOf { power(it) }
                val at = if (s == Sound.VIOLIN) near.sumOf { it * power(it) } / all else near.maxBy { power(it) }.toDouble()
                1200 * Math.log(at * 44100 / fft.size / f) / Math.log(2.0)
            }.toDoubleArray())
            assertTrue("$s $key is $off cents off", abs(off) < 20)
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

    @Test fun celloCanBeHeardOnAPhone() {
        // what is left above 150 Hz, roughly what a phone speaker plays
        val a = Renderer().loop(take, null, Sound.CELLO_PIZZ).mono(); val k = 1 - kotlin.math.exp(-2 * PI * 150 / a.rate)
        var low = 0.0; var low2 = 0.0; var rest = 0.0; var all = 0.0
        for (v in a.samples) { low += k * (v - low); val h = v - low; low2 += k * (h - low2); rest += (h - low2) * (h - low2); all += v * v }
        assertTrue("share ${rest / all}", rest / all > 0.03)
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
            val out = ByteArrayOutputStream(); SynkopaProject.zip("My: hum / 1", take, hummed, s, out)
            val files = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { z -> while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes() } }
            assertEquals(setOf("My- hum - 1/My- hum - 1.synkopa", "My- hum - 1/My- hum - 1 Audio/My- hum - 1.wav"), files.keys)
            val p = Json.parseToJsonElement(String(files.getValue("My- hum - 1/My- hum - 1.synkopa"))).jsonObject
            assertEquals(100.0, p.getValue("bpm").jsonPrimitive.double, 0.0)
            assertEquals(hummed.seconds, Wav.read(ByteArrayInputStream(files.values.maxBy { it.size })).seconds, 0.001)
            val channel = p.getValue("channels").jsonArray.single().jsonObject
            assertEquals(when (s) { Sound.GUITAR -> "jazz-guitar"; Sound.VIOLIN, Sound.VIOLIN_PIZZ -> "solo-violin"; Sound.CELLO_PIZZ -> "cello"; else -> "grand-piano" }, channel["keys"]?.jsonObject?.get("instrument")?.jsonPrimitive?.content)
            if (s == Sound.VIOLIN_PIZZ || s == Sound.CELLO_PIZZ) assertEquals("26", channel["keys"]?.jsonObject?.get("articulation")?.jsonPrimitive?.content)
            File("build/exports").mkdirs(); File("build/exports/${s.name}.zip").writeBytes(out.toByteArray())
            File("build/exports/${s.name}.wav").outputStream().use { Wav.write(Renderer().loop(take, hummed, s), it) }
        }
        File("build/exports/hum.mid").writeBytes(Midi.write("Hum", take))
        assertEquals("Sketch", SynkopaProject.fileName("")); assertEquals("a-b", SynkopaProject.fileName("a/b"))
    }

    @Test fun ideaSurvivesStorage() {
        val idea = Idea("1", "Hum", 5, listOf(take, take.copy(chords = listOf(ChordBlock(0, 16, 9, true)))), 1, Sound.VIOLIN)
        assertEquals(idea, Json.decodeFromString<Idea>(Json.encodeToString(Idea.serializer(), idea)))
    }
}
