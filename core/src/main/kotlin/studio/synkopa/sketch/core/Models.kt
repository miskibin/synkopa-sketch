package studio.synkopa.sketch.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import kotlin.math.ln
import kotlin.math.max

private fun session(model: ByteArray): OrtSession {
    val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    val env = OrtEnvironment.getEnvironment()
    env.setTelemetry(false)
    return env.createSession(model, options)
}

/** YAMNet (Google, Apache-2.0): what a sound is, as 521 AudioSet scores for every 0.975 s. */
class Yamnet(model: ByteArray) : AutoCloseable {
    private val session = session(model)
    private val input = session.inputNames.first()

    /** Scores averaged over the recording's louder parts, as logarithms; null for silence. */
    fun describe(audio: Audio): FloatArray? {
        val x = audio.resampled(RATE).samples
        val starts = if (x.size <= SIZE) listOf(0) else (0..x.size - SIZE step SIZE / 2).toList()
        val loud = starts.maxOf { rms(x, it, it + SIZE) }
        if (loud < 1e-4) return null
        val sum = FloatArray(CLASSES); var n = 0
        for (s in starts) {
            if (rms(x, s, s + SIZE) < loud * 0.1) continue
            val frame = FloatArray(SIZE) { x.getOrElse(s + it) { 0f } }
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(frame), longArrayOf(SIZE.toLong())).use { t ->
                session.run(mapOf(input to t)).use { r ->
                    @Suppress("UNCHECKED_CAST") val out = (r[0].value as Array<FloatArray>)[0]
                    for (i in out.indices) sum[i] += ln(max(out[i], 1e-5f))
                }
            }
            n++
        }
        return FloatArray(CLASSES) { sum[it] / n }
    }

    override fun close() = session.close()

    companion object { const val RATE = 16000; const val SIZE = 15600; const val CLASSES = 521 }
}

/** How likely each piano key sounds ([notes]) and starts ([onsets]) in every [hop] seconds. */
class Keys(val hop: Double, val notes: Array<FloatArray>, val onsets: Array<FloatArray>)

/** Basic Pitch (Spotify, Apache-2.0): notes of any instrument, several at once. */
class BasicPitch(model: ByteArray) : AutoCloseable {
    private val session = session(model)
    private val input = session.inputNames.first()

    fun listen(audio: Audio): Keys {
        val x = audio.resampled(RATE).samples
        val frames = x.size / HOP
        val notes = Array(frames) { FloatArray(KEYS) }
        val onsets = Array(frames) { FloatArray(KEYS) }
        var start = -EDGE * HOP
        // windows overlap; a window's first and last frames lack context and are dropped
        while (start < x.size) {
            val w = FloatArray(SIZE) { x.getOrElse(start + it) { 0f } }
            OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(w), longArrayOf(1, SIZE.toLong(), 1)).use { t ->
                session.run(mapOf(input to t)).use { r ->
                    val n = grid(r, "StatefulPartitionedCall:1"); val o = grid(r, "StatefulPartitionedCall:2")
                    for (f in EDGE until FRAMES - EDGE) {
                        val at = start / HOP + f
                        if (at in 0 until frames) { notes[at] = n[f]; onsets[at] = o[f] }
                    }
                }
            }
            start += (FRAMES - 2 * EDGE) * HOP
        }
        return Keys(HOP.toDouble() / RATE, notes, onsets)
    }

    @Suppress("UNCHECKED_CAST")
    private fun grid(r: OrtSession.Result, name: String) = (r.get(name).get().value as Array<Array<FloatArray>>)[0]

    override fun close() = session.close()

    companion object {
        const val RATE = 22050; const val HOP = 256; const val KEYS = 88; const val LOWEST = 21
        private const val SIZE = 43844; private const val FRAMES = 172; private const val EDGE = 15
    }
}
