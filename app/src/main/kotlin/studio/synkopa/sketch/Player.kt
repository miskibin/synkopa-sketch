package studio.synkopa.sketch

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import studio.synkopa.sketch.core.Audio
import kotlin.concurrent.thread

/** Plays one loop round and round. A new loop takes over at the same place in the bar. */
class Player(context: Context, private val onLost: () -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost() }.build()
    @Volatile private var loop: Audio? = null
    @Volatile private var session: Session? = null

    private inner class Session(val track: AudioTrack) {
        @Volatile var alive = true
        @Volatile var place = 0L // frames written, counted within the loop
        @Volatile var written = 0L
        fun run() {
            val chunk = FloatArray(1024); var last: Audio? = null; var at = 0
            while (alive) {
                val now = loop ?: break
                if (now !== last) { at = if (last == null) 0 else (at.toDouble() / last.samples.size * now.samples.size).toInt() % now.samples.size; last = now }
                for (i in chunk.indices) { chunk[i] = now.samples[at]; at = (at + 1) % now.samples.size }
                if (track.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING) < 0) break
                written += chunk.size; place = at.toLong()
            }
            try { track.pause(); track.flush() } catch (_: IllegalStateException) { }; track.release()
        }
    }

    fun set(audio: Audio) { loop = audio }

    fun play() {
        if (session?.alive == true || loop == null) return
        manager.requestAudioFocus(focus)
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format).setBufferSizeInBytes(maxOf(min, 4096 * 4) * 2).build()
        track.play()
        session = Session(track).also { s -> thread(name = "player", priority = Thread.MAX_PRIORITY) { s.run() } }
    }

    fun stop() {
        session?.alive = false; session = null
        manager.abandonAudioFocusRequest(focus)
    }

    /** Where the loop sounds now, 0..1: what was written less what still waits in the buffer. */
    fun position(): Float {
        val s = session ?: return 0f; val size = loop?.samples?.size ?: return 0f
        val waiting = runCatching { s.written - (s.track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) }.getOrDefault(0)
        return Math.floorMod(s.place - waiting, size.toLong()).toFloat() / size
    }

    companion object { const val RATE = 44100 }
}
