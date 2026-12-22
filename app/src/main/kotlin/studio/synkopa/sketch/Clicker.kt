package studio.synkopa.sketch

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import studio.synkopa.sketch.core.Metronome
import kotlin.concurrent.thread

/** Plays the metronome while recording. */
class Clicker {
    private class Session(val track: AudioTrack, val metronome: Metronome) { @Volatile var alive = true }
    @Volatile private var session: Session? = null

    fun start(metronome: Metronome): Boolean {
        stop()
        val rate = metronome.rate
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = runCatching { track(rate, maxOf(min, 4096 * 4), AudioTrack.MODE_STREAM) }.getOrNull() ?: return false
        if (track.state != AudioTrack.STATE_INITIALIZED) { track.release(); return false }
        track.play()
        val s = Session(track, metronome); session = s
        thread(name = "metronome", priority = Thread.MAX_PRIORITY) {
            val chunk = FloatArray(512); var at = 0L
            while (s.alive) { metronome.fill(chunk, at); if (track.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING) < 0) break; at += chunk.size }
            synchronized(s) { s.alive = false; runCatching { track.pause(); track.flush() }; track.release() }
        }
        return true
    }

    /** Plays the first note of the key once. */
    fun sample(note: Int) {
        val x = Metronome.sample(note)
        thread(name = "key note") {
            val track = runCatching { track(x.rate, x.samples.size * 4, AudioTrack.MODE_STATIC) }.getOrNull() ?: return@thread
            if (track.write(x.samples, 0, x.samples.size, AudioTrack.WRITE_BLOCKING) > 0) { runCatching { track.play() }; Thread.sleep((x.seconds * 1000).toLong() + 300) }
            track.release()
        }
    }

    private fun track(rate: Int, bytes: Int, mode: Int) = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(mode).setBufferSizeInBytes(bytes).build()

    fun stop() { session?.alive = false; session = null }

    /** Beats since the count-in ended, below 0 while it runs. */
    fun beats(): Double { val s = session ?: return 0.0; return s.metronome.beats(((System.nanoTime() - (zero(s) ?: return -Metronome.COUNT_IN.toDouble())) * Player.RATE / 1e9).toLong()) }

    /** When the first beat after the count-in sounds, on the clock of System.nanoTime. */
    fun downbeat(): Long? { val s = session ?: return null; return zero(s)?.plus((s.metronome.downbeat * 1e9 / Player.RATE).toLong()) }

    /** When the first frame sounded. */
    private fun zero(s: Session): Long? = synchronized(s) {
        if (!s.alive) return null
        val t = AudioTimestamp(); val now = System.nanoTime()
        val (frame, at) = if (s.track.getTimestamp(t) && t.framePosition > 0) t.framePosition to t.nanoTime else (s.track.playbackHeadPosition.toLong() and 0xFFFFFFFFL).also { if (it == 0L) return null } to now
        at - (frame * 1e9 / Player.RATE).toLong()
    }
}
