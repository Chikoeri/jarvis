package com.jarvis.core.models

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Fixed list endpoints. Overridable only so tests can point them at a local server. */
data class ModelEndpoints(
    val geminiModels: String = "https://generativelanguage.googleapis.com/v1beta/models",
    val openAiModels: String = "https://api.openai.com/v1/models",
    val openRouterModels: String = "https://openrouter.ai/api/v1/models",
    val elevenLabsModels: String = "https://api.elevenlabs.io/v1/models",
    val elevenLabsVoices: String = "https://api.elevenlabs.io/v1/voices",
)

/**
 * Fetches a provider's real model (or voice) list over the app's shared OkHttp client.
 * Keys are sent only in request headers and are removed from every error message.
 */
class ModelCatalog(
    private val http: OkHttpClient,
    private val endpoints: ModelEndpoints = ModelEndpoints(),
) {

    /** `{baseUrl}/models` for the OpenAI-compatible Custom brain and Custom Audio API. */
    fun modelsUrl(baseUrl: String): String = baseUrl.trim().trimEnd('/') + "/models"

    suspend fun fetch(source: ModelSource, apiKey: String, baseUrl: String = ""): ModelList = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        when (source) {
            ModelSource.GEMINI -> fetchGemini(key)
            ModelSource.OPENAI -> ModelList(ModelListParsers.parseOpenAiStyle(get(endpoints.openAiModels, bearer(key), key)), -1).withTotal()
            ModelSource.OPENROUTER -> ModelList(ModelListParsers.parseOpenRouter(get(endpoints.openRouterModels, bearer(key), key)), -1).withTotal()
            ModelSource.CUSTOM, ModelSource.AUDIO_API -> {
                if (baseUrl.isBlank()) throw ModelListException(null, "base URL is empty")
                ModelList(ModelListParsers.parseOpenAiStyle(get(modelsUrl(baseUrl), bearer(key), key)), -1).withTotal()
            }
            ModelSource.ELEVENLABS_TTS, ModelSource.ELEVENLABS_STT -> {
                val all = ModelListParsers.parseElevenLabsModels(get(endpoints.elevenLabsModels, xi(key), key))
                if (source == ModelSource.ELEVENLABS_TTS) {
                    ModelList(ModelListParsers.elevenLabsTts(all), all.size, "text-to-speech models")
                } else {
                    val stt = ModelListParsers.elevenLabsStt(all)
                    ModelList(
                        stt, all.size,
                        if (stt.isEmpty()) "ElevenLabs /v1/models lists no speech-to-text model; type the STT model id manually"
                        else "speech-to-text models",
                    )
                }
            }
            ModelSource.ELEVENLABS_VOICES -> ModelList(ModelListParsers.parseElevenLabsVoices(get(endpoints.elevenLabsVoices, xi(key), key)), -1).withTotal()
        }
    }

    /** Walks every page (`pageToken`) and keeps the models the Live client can use. */
    private fun fetchGemini(key: String): ModelList {
        val all = mutableListOf<ModelListParsers.GeminiModel>()
        var token: String? = null
        var pages = 0
        do {
            val url = endpoints.geminiModels.toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("pageSize", PAGE_SIZE.toString())
                ?.apply { token?.let { addQueryParameter("pageToken", it) } }
                ?.build()?.toString() ?: throw ModelListException(null, "invalid Gemini URL")
            val page = ModelListParsers.parseGeminiPage(get(url, googKey(key), key))
            all += page.models
            token = page.nextPageToken
            pages++
        } while (token != null && pages < MAX_PAGES)
        val live = ModelListParsers.geminiLiveModels(all)
        return ModelList(live, all.size, "models supporting ${ModelListParsers.GEMINI_LIVE_METHOD} (Live)")
    }

    private fun ModelList.withTotal() = copy(totalListed = models.size)

    private fun bearer(key: String): Map<String, String> = if (key.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $key")
    private fun xi(key: String): Map<String, String> = if (key.isEmpty()) emptyMap() else mapOf("xi-api-key" to key)
    private fun googKey(key: String): Map<String, String> = if (key.isEmpty()) emptyMap() else mapOf("x-goog-api-key" to key)

    private fun get(url: String, headers: Map<String, String>, key: String): String {
        val builder = try { Request.Builder().url(url) } catch (e: IllegalArgumentException) {
            throw ModelListException(null, "invalid URL: ${url.scrub(key)}")
        }
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.header("Accept", "application/json")
        try {
            http.newCall(builder.get().build()).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    val reason = ModelListParsers.errorMessage(body)
                        ?: r.message.takeIf { it.isNotBlank() }
                        ?: body.take(160).ifBlank { "no reason given" }
                    throw ModelListException(r.code, reason.scrub(key).take(300))
                }
                return body
            }
        } catch (e: ModelListException) {
            throw e
        } catch (e: IOException) {
            throw ModelListException(null, (e.message ?: e.javaClass.simpleName).scrub(key))
        }
    }

    companion object {
        const val PAGE_SIZE = 1000
        private const val MAX_PAGES = 50

        private fun String.scrub(key: String): String = if (key.length >= 4) replace(key, "[redacted]") else this
    }
}

/** Parse failures surface as a list error, never as a crash. */
suspend fun ModelCatalog.fetchSafely(source: ModelSource, apiKey: String, baseUrl: String = ""): Result<ModelList> =
    try {
        Result.success(fetch(source, apiKey, baseUrl))
    } catch (e: ModelListException) {
        Result.failure(e)
    } catch (e: IllegalArgumentException) {
        Result.failure(ModelListException(200, "unexpected list format: ${e.message}"))
    } catch (e: kotlinx.serialization.SerializationException) {
        Result.failure(ModelListException(200, "unexpected list format"))
    }
