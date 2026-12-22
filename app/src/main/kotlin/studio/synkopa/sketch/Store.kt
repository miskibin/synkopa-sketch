package studio.synkopa.sketch

import kotlinx.serialization.json.Json
import studio.synkopa.sketch.core.Audio
import studio.synkopa.sketch.core.Idea
import studio.synkopa.sketch.core.Wav
import java.io.File

/** Ideas on the phone: a folder each, with `idea.json` and its recordings. */
class Store(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true /* a sound that is gone becomes the recording */; encodeDefaults = true }

    /** Newest first. A folder that cannot be read is left alone and skipped. */
    fun all(): List<Idea> = root.listFiles().orEmpty().mapNotNull { dir ->
        runCatching { json.decodeFromString<Idea>(File(dir, "idea.json").readText()).takeIf { it.takes.isNotEmpty() && it.id == dir.name } }.getOrNull()
    }.sortedByDescending { it.created }

    fun save(idea: Idea) {
        val dir = File(root, idea.id).apply { mkdirs() }
        val tmp = File(dir, "idea.json.tmp")
        tmp.writeText(json.encodeToString(Idea.serializer(), idea))
        check(tmp.renameTo(File(dir, "idea.json"))) { "could not save the idea" }
    }

    fun saveAudio(id: String, name: String, audio: Audio) {
        File(root, id).mkdirs()
        audio(id, name).outputStream().buffered().use { Wav.write(audio, it) }
    }

    fun audio(id: String, name: String) = File(File(root, id), name)
    fun delete(id: String) { File(root, id).deleteRecursively() }
}
