package studio.synkopa.sketch

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import studio.synkopa.sketch.core.Audio
import studio.synkopa.sketch.core.Metronome
import kotlin.concurrent.thread

/** Records the microphone into memory, mono. Needs the RECORD_AUDIO permission. */
class Recorder {
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val lock = Any()
    private var data = FloatArray(RATE * 20)
    private var size = 0
    @Volatile private var running = false
    val seconds get() = synchronized(lock) { size.toDouble() / RATE }
    /** The microphone stopped by itself (another app took it), or the recording is as long as it may get. */
    val ended get() = !running

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        if (min <= 0) return false
        // VOICE_RECOGNITION: the source phones process least, without the call-style noise gate
        val r = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, RATE / 2) * 4)
        }.getOrNull() ?: return false
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        try { r.startRecording() } catch (_: IllegalStateException) { }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return false }
        record = r; size = 0; running = true
        worker = thread(name = "recorder", priority = Thread.MAX_PRIORITY) {
            val chunk = FloatArray(1024)
            while (running) {
                val n = r.read(chunk, 0, chunk.size, AudioRecord.READ_BLOCKING)
                if (n <= 0) break
                synchronized(lock) {
                    if (size + n > data.size) data = data.copyOf(data.size * 2)
                    chunk.copyInto(data, size, 0, n); size += n
                }
                if (size >= RATE * MAX_SECONDS) break
            }
            running = false
        }
        return true
    }

    /** When the first frame was heard, on the clock of System.nanoTime. */
    fun began(): Long {
        val t = AudioTimestamp()
        if (record?.getTimestamp(t, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) return t.nanoTime - (t.framePosition * 1e9 / RATE).toLong()
        return System.nanoTime() - (seconds * 1e9).toLong()
    }

    /** The last [seconds] recorded so far, and the frame they begin at. */
    fun recent(seconds: Double): Pair<Audio, Int> = synchronized(lock) { val from = maxOf(0, size - (seconds * RATE).toInt()); Audio(data.copyOfRange(from, size), RATE) to from }

    fun stop(): Audio {
        running = false
        worker?.join(1000); worker = null
        record?.run { try { stop() } catch (_: IllegalStateException) { }; release() }; record = null
        return synchronized(lock) { Audio(data.copyOf(size), RATE).also { data = FloatArray(RATE * 20); size = 0 } }
    }

    companion object { /** The metronome's own rate, so that its beats fall on whole frames here too. */ const val RATE = Metronome.RATE; const val MAX_SECONDS = 180 }
}
