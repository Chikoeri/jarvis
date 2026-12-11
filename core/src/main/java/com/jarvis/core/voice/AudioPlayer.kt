package com.jarvis.core.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference

/**
 * Streaming playback through AudioTrack (MODE_STREAM): playback starts on the first chunk.
 * [amplitude] reports the RMS of the audio currently leaving the speaker, found by the track's
 * playback head position, and drives the avatar's mouth and barge-in.
 */
class AudioPlayer {

    private class Chunk(val endFrame: Long, val rms: Float)

    private val lock = Any()
    private var track: AudioTrack? = null
    private var sampleRate = 0
    private var framesWritten = 0L
    private val chunks = ArrayDeque<Chunk>()
    private val generation = AtomicReference(0)

    /** Prepares the track for a stream at [rate] Hz mono PCM16. */
    fun begin(rate: Int) = synchronized(lock) {
        if (track != null && sampleRate == rate) return@synchronized
        releaseLocked()
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuf, rate / 5 * 2))
            .build()
            .also { it.play() }
        sampleRate = rate
        framesWritten = 0
        chunks.clear()
    }

    /** Writes one chunk; blocks only while the track buffer is full. */
    fun write(pcm: ByteArray, length: Int = pcm.size) {
        val t: AudioTrack
        synchronized(lock) {
            t = track ?: return
            framesWritten += length / 2
            chunks.addLast(Chunk(framesWritten, Pcm.rms(pcm, length)))
            while (chunks.size > 2000) chunks.removeFirst()
        }
        val gen = generation.get()
        var off = 0
        while (off < length && gen == generation.get()) {
            val n = t.write(pcm, off, length - off)
            if (n <= 0) break
            off += n
        }
    }

    private fun headFrames(t: AudioTrack): Long = t.playbackHeadPosition.toLong() and 0xffffffffL

    val isPlaying: Boolean
        get() = synchronized(lock) {
            val t = track ?: return false
            framesWritten - headFrames(t) > sampleRate / 50
        }

    /** RMS (0..1) of the chunk the speaker is playing right now. */
    val amplitude: Float
        get() = synchronized(lock) {
            val t = track ?: return 0f
            val head = headFrames(t)
            if (head >= framesWritten) return 0f
            while (chunks.isNotEmpty() && chunks.first().endFrame < head) chunks.removeFirst()
            chunks.firstOrNull()?.rms ?: 0f
        }

    /** Waits until everything written has been played (or [stopNow] was called). */
    suspend fun awaitDrain(timeoutMs: Long = 120_000) {
        val gen = generation.get()
        var waited = 0L
        while (isPlaying && gen == generation.get() && waited < timeoutMs) {
            delay(30)
            waited += 30
        }
    }

    /** Barge-in / cancel: drops queued audio immediately. */
    fun stopNow() = synchronized(lock) {
        generation.set(generation.get() + 1)
        releaseLocked()
    }

    private fun releaseLocked() {
        track?.let { runCatching { it.pause(); it.flush(); it.stop() }; it.release() }
        track = null
        sampleRate = 0
        framesWritten = 0
        chunks.clear()
    }

    fun release() = stopNow()
}
