package com.jarvis.core.voice

import com.jarvis.core.config.VoiceConfig
import com.jarvis.core.config.VoiceProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Backup voice engine, text to speech (spec 8.3). Reply text goes straight to the configured provider;
 * the audio is streamed and playback begins on the first chunk through [AudioPlayer].
 * ElevenLabs streams raw PCM 16 kHz; the Custom Audio API streams WAV whose header is parsed on the fly.
 */
class TtsClient(
    private val http: OkHttpClient,
    private val config: () -> VoiceConfig,
    private val player: AudioPlayer,
) {
    class TtsException(message: String) : IOException(message)

    /** Time from request to the first audio chunk handed to the player, for the last call. */
    @Volatile var lastFirstChunkMs: Long = -1
        private set

    suspend fun speak(text: String) = withContext(Dispatchers.IO) {
        val cfg = config()
        val jsonType = "application/json".toMediaType()
        val request = when (cfg.provider) {
            VoiceProvider.ELEVENLABS -> Request.Builder()
                .url(VoiceEndpoints.elevenLabsTtsStream(cfg.voiceId))
                .header("xi-api-key", cfg.apiKey)
                .header("Accept", "audio/pcm")
                .post(buildJsonObject {
                    put("text", text)
                    put("model_id", cfg.ttsModel)
                    put("language_code", cfg.language.isoCode)
                }.toString().toRequestBody(jsonType))
                .build()
            VoiceProvider.CUSTOM_AUDIO_API -> Request.Builder()
                .url(VoiceEndpoints.customSpeech(cfg.voiceBaseUrl))
                .header("Authorization", "Bearer ${cfg.apiKey}")
                .post(buildJsonObject {
                    put("model", cfg.ttsModel)
                    put("input", text)
                    put("voice", cfg.voiceId)
                    put("response_format", "wav")
                }.toString().toRequestBody(jsonType))
                .build()
        }
        val t0 = System.nanoTime()
        lastFirstChunkMs = -1
        val call = http.newCall(request)
        val cancelHook = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { call.cancel() }
        val response = try { call.execute() } finally { }
        response.use { r ->
            if (!r.isSuccessful) {
                throw TtsException("text-to-speech HTTP ${r.code}: ${r.body?.string().orEmpty().take(200).replace(cfg.apiKey, "[redacted]")}")
            }
            val source = r.body?.source() ?: throw TtsException("text-to-speech returned no audio")
            val buf = ByteArray(4096)
            var header: Pcm.WavHeader? = null
            val headBuf = java.io.ByteArrayOutputStream()
            var odd: Byte? = null
            if (cfg.provider == VoiceProvider.ELEVENLABS) player.begin(VoiceEndpoints.ELEVENLABS_PCM_RATE)
            while (true) {
                coroutineContext.ensureActive()
                val n = source.read(buf)
                if (n <= 0) break
                var chunk = buf.copyOf(n)
                if (cfg.provider == VoiceProvider.CUSTOM_AUDIO_API && header == null) {
                    headBuf.write(chunk)
                    val all = headBuf.toByteArray()
                    val h = Pcm.parseWavHeader(all) ?: continue
                    header = h
                    player.begin(h.sampleRate)
                    chunk = all.copyOfRange(h.dataOffset, all.size)
                }
                // keep PCM16 sample alignment across network chunks
                odd?.let { chunk = byteArrayOf(it) + chunk; odd = null }
                if (chunk.size % 2 == 1) { odd = chunk.last(); chunk = chunk.copyOf(chunk.size - 1) }
                if (chunk.isEmpty()) continue
                if (lastFirstChunkMs < 0) lastFirstChunkMs = (System.nanoTime() - t0) / 1_000_000
                player.write(chunk)
            }
        }
        cancelHook?.dispose()
        player.awaitDrain()
    }
}
