package com.jarvis.core.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/** A consumer of the session microphone frames (used by record_audio and Gemini Live streaming). */
interface MicTap {
    val isActive: Boolean
    fun addFrameListener(listener: (pcm: ByteArray, rms: Float) -> Unit)
    fun removeFrameListener(listener: (pcm: ByteArray, rms: Float) -> Unit)
}

/**
 * The custom capture pipeline (spec 8.1): AudioRecord at 16 kHz mono PCM16 with
 * AcousticEchoCanceler and NoiseSuppressor attached when available, and a VAD endpointer with a
 * 700 ms end-of-utterance window. It is the only microphone consumer: a second instance cannot start
 * while one is running, and every other consumer subscribes to its frames.
 */
class AudioCapture : MicTap {

    companion object {
        private const val TAG = "AudioCapture"
        const val SAMPLE_RATE = 16000
        const val FRAME_MS = 20
        const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS / 1000
        const val FRAME_BYTES = FRAME_SAMPLES * 2
        /** End-of-utterance silence window. */
        const val END_OF_UTTERANCE_SILENCE_MS = 700L
        const val MAX_UTTERANCE_MS = 30_000L
        private const val PRE_ROLL_FRAMES = 15
        private val microphoneInUse = AtomicBoolean(false)
    }

    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var thread: Thread? = null
    private val running = AtomicBoolean(false)
    private val listeners = CopyOnWriteArrayList<(ByteArray, Float) -> Unit>()

    var echoCancellationActive: Boolean = false
        private set

    override val isActive: Boolean get() = running.get()

    override fun addFrameListener(listener: (pcm: ByteArray, rms: Float) -> Unit) { listeners += listener }
    override fun removeFrameListener(listener: (pcm: ByteArray, rms: Float) -> Unit) { listeners -= listener }

    /** Starts the pipeline. Requires RECORD_AUDIO, which the main screen banner requests. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running.get()) return true
        if (!microphoneInUse.compareAndSet(false, true)) {
            Log.w(TAG, "microphone already owned by another capture pipeline")
            return false
        }
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME_BYTES * 10),
            )
        } catch (e: Exception) {
            microphoneInUse.set(false)
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            microphoneInUse.set(false)
            return false
        }
        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true }
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = true }
        }
        echoCancellationActive = aec?.enabled == true
        record = rec
        rec.startRecording()
        running.set(true)
        thread = Thread({ readLoop(rec) }, "jarvis-mic").also { it.start() }
        return true
    }

    private fun readLoop(rec: AudioRecord) {
        val buf = ByteArray(FRAME_BYTES)
        while (running.get()) {
            var off = 0
            while (off < FRAME_BYTES && running.get()) {
                val n = rec.read(buf, off, FRAME_BYTES - off)
                if (n <= 0) break
                off += n
            }
            if (off < FRAME_BYTES) continue
            val frame = buf.copyOf()
            val level = Pcm.rms(frame)
            for (l in listeners) runCatching { l(frame, level) }
        }
    }

    /**
     * Waits for the next utterance: returns its PCM (16 kHz mono) once the VAD sees 700 ms of
     * silence after speech, or null when no speech starts within [noSpeechTimeoutMs].
     * Frames for which [accept] returns false are ignored (used while Jarvis is speaking).
     */
    suspend fun nextUtterance(noSpeechTimeoutMs: Long, accept: () -> Boolean = { true }): ByteArray? {
        val frames = Channel<Pair<ByteArray, Float>>(Channel.UNLIMITED)
        val listener: (ByteArray, Float) -> Unit = { pcm, rms -> frames.trySend(pcm to rms) }
        addFrameListener(listener)
        val vad = Vad()
        val preRoll = ArrayDeque<ByteArray>()
        val out = ByteArrayOutputStream()
        try {
            val started = withTimeoutOrNull(noSpeechTimeoutMs) {
                while (true) {
                    val (pcm, rms) = frames.receive()
                    if (!accept()) { vad.reset(); preRoll.clear(); continue }
                    preRoll.addLast(pcm)
                    if (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                    if (vad.process(rms) == Vad.Event.SPEECH_START) {
                        preRoll.forEach { out.write(it) }
                        return@withTimeoutOrNull true
                    }
                }
                @Suppress("UNREACHABLE_CODE") false
            } ?: return null
            if (!started) return null
            withTimeoutOrNull(MAX_UTTERANCE_MS) {
                while (true) {
                    val (pcm, rms) = frames.receive()
                    out.write(pcm)
                    if (vad.process(rms) == Vad.Event.END_OF_UTTERANCE) break
                }
            }
            return out.toByteArray()
        } finally {
            removeFrameListener(listener)
            frames.close()
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        thread?.join(500)
        thread = null
        runCatching { record?.stop() }
        aec?.release(); aec = null
        ns?.release(); ns = null
        record?.release(); record = null
        listeners.clear()
        microphoneInUse.set(false)
    }
}
