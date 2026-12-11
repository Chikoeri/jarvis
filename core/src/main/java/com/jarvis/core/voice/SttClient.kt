package com.jarvis.core.voice

import com.jarvis.core.config.VoiceConfig
import com.jarvis.core.config.VoiceProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Backup voice engine, speech to text (spec 8.2). The recorded utterance goes straight from the app
 * to the configured provider (ElevenLabs or Custom Audio API). The transcript is the only input to
 * the brain; there is no on-device recognizer of any kind.
 */
class SttClient(private val http: OkHttpClient, private val config: () -> VoiceConfig) {

    private val json = Json { ignoreUnknownKeys = true }

    class SttException(message: String) : IOException(message)

    suspend fun transcribe(pcm16k: ByteArray): String = withContext(Dispatchers.IO) {
        val cfg = config()
        val wav = Pcm.wav(pcm16k, AudioCapture.SAMPLE_RATE).toRequestBody("audio/wav".toMediaType())
        val request = when (cfg.provider) {
            VoiceProvider.ELEVENLABS -> Request.Builder()
                .url(VoiceEndpoints.ELEVENLABS_STT)
                .header("xi-api-key", cfg.apiKey)
                .post(
                    MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("model_id", cfg.sttModel)
                        .addFormDataPart("language_code", cfg.language.isoCode)
                        .addFormDataPart("file", "utterance.wav", wav)
                        .build()
                ).build()
            VoiceProvider.CUSTOM_AUDIO_API -> Request.Builder()
                .url(VoiceEndpoints.customTranscriptions(cfg.voiceBaseUrl))
                .header("Authorization", "Bearer ${cfg.apiKey}")
                .post(
                    MultipartBody.Builder().setType(MultipartBody.FORM)
                        .addFormDataPart("model", cfg.sttModel)
                        .addFormDataPart("language", cfg.language.isoCode)
                        .addFormDataPart("response_format", "json")
                        .addFormDataPart("file", "utterance.wav", wav)
                        .build()
                ).build()
        }
        http.newCall(request).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw SttException("speech-to-text HTTP ${r.code}: ${body.take(200).replace(cfg.apiKey, "[redacted]")}")
            val text = runCatching { (json.parseToJsonElement(body).jsonObject["text"] as? JsonPrimitive)?.contentOrNull }.getOrNull()
            text?.trim() ?: throw SttException("speech-to-text returned no text")
        }
    }
}
