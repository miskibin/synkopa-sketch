package studio.synkopa.sketch.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/** A Standard MIDI File (format 0) with tempo, 4/4, key and the notes. */
object Midi {
    private const val PPQ = 480

    fun write(name: String, take: Take): ByteArray {
        val track = ByteArrayOutputStream()
        fun meta(type: Int, vararg data: Int) { track.write(0); track.write(0xFF); track.write(type); varLen(track, data.size); data.forEach(track::write) }
        meta(0x03, *name.toByteArray().map { it.toInt() and 0xFF }.toIntArray())
        val us = (60_000_000 / take.bpm).roundToInt()
        meta(0x51, us shr 16 and 0xFF, us shr 8 and 0xFF, us and 0xFF)
        meta(0x58, 4, 2, 24, 8)
        take.key?.let(Key::parse)?.let { meta(0x59, sharps(it) and 0xFF, if (it.minor) 1 else 0) }
        val tick = PPQ / 4
        // at the same tick a note ends before the next one starts
        val events = Renderer.voices(take).flatMap { (k, s, l, loud) -> listOf(Triple(s * tick, (loud * 127).roundToInt().coerceIn(1, 127), k), Triple((s + l) * tick, 0, k)) }
            .sortedWith(compareBy({ it.first }, { it.second }))
        var now = 0
        for ((t, hit, key) in events) {
            varLen(track, t - now); now = t
            track.write(if (hit > 0) 0x90 else 0x80); track.write(key); track.write(hit)
        }
        varLen(track, take.steps * tick - now); track.write(0xFF); track.write(0x2F); track.write(0)
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray()); int(out, 6); short(out, 0); short(out, 1); short(out, PPQ)
        out.write("MTrk".toByteArray()); int(out, track.size()); track.writeTo(out)
        return out.toByteArray()
    }

    /** Sharps (or, negative, flats) in the key signature. */
    private fun sharps(k: Key): Int = Math.floorMod((k.root + if (k.minor) 3 else 0) * 7, 12).let { if (it > 6) it - 12 else it }
    private fun varLen(o: OutputStream, v: Int) { for (s in listOf(21, 14, 7)) if (v shr s > 0) o.write((v shr s and 0x7F) or 0x80); o.write(v and 0x7F) }
    private fun int(o: OutputStream, v: Int) { short(o, v ushr 16); short(o, v) }
    private fun short(o: OutputStream, v: Int) { o.write(v shr 8 and 0xFF); o.write(v and 0xFF) }
}

/** A Synkopa project in a zip: `<name>.synkopa` beside a folder with the recording. */
object SynkopaProject {
    private val json = Json { prettyPrint = true }

    fun zip(name: String, take: Take, recording: Audio, sound: Sound, out: OutputStream, tuning: Tuning = Tuning.OFF) {
        val file = fileName(name)
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("$file/$file.synkopa"))
            z.write(json.encodeToString(JsonObject.serializer(), project(name, take, recording, sound, "$file Audio/$file.wav", tuning)).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("$file/$file Audio/$file.wav")); Wav.write(recording, z); z.closeEntry()
        }
    }

    /** Letters, digits, spaces and dashes: safe on Windows, macOS and Linux. */
    fun fileName(name: String) = name.map { if (it.isLetterOrDigit() || it in " -_") it else '-' }.joinToString("").trim().take(60).ifEmpty { "Sketch" }

    fun project(name: String, take: Take, recording: Audio, sound: Sound, path: String, tuning: Tuning = Tuning.OFF): JsonObject {
        val beat = 60 / take.bpm
        val beats = take.steps / 4.0
        val offset = take.offset / beat
        val peak = recording.samples.maxOf { abs(it) }.coerceAtLeast(1e-5f)
        val key = take.key?.let(Key::parse)
        // the recording plays when it was chosen, or when nothing else would sound
        val voices = Renderer.voices(take)
        return buildJsonObject {
            put("version", 10); put("bpm", take.bpm)
            put("tracks", buildJsonArray { track(1, "Recording", "#4f8ef7", sound != Sound.ORIGINAL, 1); track(2, "Notes", "#e0a44a", sound == Sound.ORIGINAL, 0) })
            putJsonArray("inserts") {
                insert(0, "Master", "#d5dae2", emptyList())
                // the recording as it was sung, and on it Synkopa's Pitch Correct as the app had it, to go on with
                insert(1, "Voice", "#4f8ef7", if (tuning == Tuning.OFF || key == null) emptyList() else listOf(buildJsonObject {
                    put("id", 30); put("type", "tune"); put("bypass", false); put("mix", 1.0)
                    putJsonObject("params") { put("key", key.root); put("scale", if (key.minor) 2 else 1); put("retune", tuning.retune); put("vibrato", (tuning.vibrato * 100).roundToInt()) }
                }))
            }
            putJsonArray("patterns") {
                addJsonObject {
                    put("id", 10); put("name", name); put("color", "#e0a44a"); put("len", beats); put("minLen", beats)
                    putJsonArray("notes") { voices.forEach { (k, s, l, loud) -> addJsonObject { put("ch", 12); put("step", s); put("len", l); put("p", k); put("v", loud) } } }
                }
            }
            putJsonArray("sources") {
                source(11, name, path, recording.seconds, recording.rate, 20 * log10(peak))
            }
            putJsonArray("clips") {
                clip(20, 0, 0.0, minOf(beats, recording.seconds / beat - offset), offset, "audio", 11)
                clip(21, 1, 0.0, beats, 0.0, "pat", 10)
            }
            putJsonObject("loop") { put("a", 0.0); put("b", beats) }
            putJsonArray("channels") {
                addJsonObject {
                    put("id", 12); put("name", Sound.PIANO.label); put("color", "#e0a44a"); level(); put("mute", false); put("solo", false); put("root", 60)
                    Piano().channel().forEach { (k, v) -> put(k, v) }
                }
            }
            put("key", key?.root); put("scale", if (key?.minor == true) 2 else 1); put("nextId", 100)
        }
    }

    private fun JsonObjectBuilder.level(vol: Double = 0.7937) { put("vol", vol); put("pan", 0.0) }
    private fun kotlinx.serialization.json.JsonArrayBuilder.insert(id: Int, name: String, color: String, fx: List<JsonObject>) = addJsonObject {
        put("id", id); put("name", name); put("color", color); level(); put("width", 1.0); put("muted", false); put("solo", false); put("fx", JsonArray(fx))
    }
    private fun kotlinx.serialization.json.JsonArrayBuilder.track(id: Int, name: String, color: String, muted: Boolean, insert: Int) = addJsonObject {
        put("id", id); put("name", name); put("color", color); put("muted", muted); put("solo", false); put("arm", false); put("vol", 0.7937); put("h", 56.0); put("insert", insert)
    }
    private fun kotlinx.serialization.json.JsonArrayBuilder.source(id: Int, name: String, path: String, dur: Double, rate: Int, peak: Float) = addJsonObject {
        put("id", id); put("name", name); put("color", "#4f8ef7"); put("path", path); put("dur", dur); put("sr", rate); put("ch", 1); put("peakDb", peak)
    }
    private fun kotlinx.serialization.json.JsonArrayBuilder.clip(id: Int, track: Int, start: Double, len: Double, offset: Double, kind: String, ref: Int) = addJsonObject {
        put("id", id); put("track", track); put("start", start); put("len", len); put("offset", offset); put("kind", kind); put("ref", ref); put("muted", false); put("gain", 0.0)
    }
}
