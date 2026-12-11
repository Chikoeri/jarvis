package com.jarvis.core.models

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Pure parsers for every model-list response the Settings picker reads. */
object ModelListParsers {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Method name a model must list to be usable by the Gemini Live (WebSocket) brain. */
    const val GEMINI_LIVE_METHOD = "bidiGenerateContent"

    data class GeminiModel(val name: String, val displayName: String, val methods: List<String>)
    data class GeminiPage(val models: List<GeminiModel>, val nextPageToken: String?)

    /** `GET v1beta/models` page: `{"models":[{"name","displayName","supportedGenerationMethods"}],"nextPageToken"}`. */
    fun parseGeminiPage(body: String): GeminiPage {
        val root = obj(body)
        val models = (root["models"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o.str("name") ?: return@mapNotNull null
            val methods = (o["supportedGenerationMethods"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            GeminiModel(name, o.str("displayName") ?: name, methods)
        }
        return GeminiPage(models, root.str("nextPageToken")?.takeIf { it.isNotBlank() })
    }

    /** Gemini models the Live client can open a session with. */
    fun geminiLiveModels(all: List<GeminiModel>): List<ModelInfo> =
        all.filter { GEMINI_LIVE_METHOD in it.methods }
            .map { ModelInfo(it.name, it.displayName, it.methods.joinToString(", ")) }
            .sortedBy { it.id }

    /** OpenAI-compatible `GET /models`: `{"data":[{"id":...}]}` (OpenAI, Custom/NVIDIA, Groq). */
    fun parseOpenAiStyle(body: String): List<ModelInfo> {
        val root = json.parseToJsonElement(body)
        val data = when (root) {
            is JsonObject -> root["data"] as? JsonArray ?: throw IllegalArgumentException("no data array")
            is JsonArray -> root
            else -> throw IllegalArgumentException("unexpected model list")
        }
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            ModelInfo(id, id, o.str("owned_by").orEmpty())
        }.distinctBy { it.id }.sortedBy { it.id }
    }

    /** OpenRouter `GET /api/v1/models`: `{"data":[{"id","name","context_length","supported_parameters"}]}`. */
    fun parseOpenRouter(body: String): List<ModelInfo> {
        val data = obj(body)["data"] as? JsonArray ?: throw IllegalArgumentException("no data array")
        return data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("id") ?: return@mapNotNull null
            val params = (o["supported_parameters"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val notes = buildList {
                o.str("context_length")?.let { add("ctx $it") }
                if ("tools" in params) add("tools")
            }
            ModelInfo(id, o.str("name") ?: id, notes.joinToString(" · "))
        }.distinctBy { it.id }.sortedBy { it.id }
    }

    data class ElevenModel(val id: String, val name: String, val tts: Boolean?)

    /** ElevenLabs `GET /v1/models`: a bare array of `{"model_id","name","can_do_text_to_speech"}`. */
    fun parseElevenLabsModels(body: String): List<ElevenModel> {
        val arr = json.parseToJsonElement(body) as? JsonArray ?: throw IllegalArgumentException("expected an array")
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("model_id") ?: return@mapNotNull null
            ElevenModel(id, o.str("name") ?: id, (o["can_do_text_to_speech"] as? JsonPrimitive)?.booleanOrNull)
        }
    }

    fun elevenLabsTts(all: List<ElevenModel>): List<ModelInfo> =
        all.filter { it.tts != false }.map { ModelInfo(it.id, it.name) }.sortedBy { it.id }

    /** Speech-to-text entries ElevenLabs lists (models that are not text-to-speech, or Scribe models). */
    fun elevenLabsStt(all: List<ElevenModel>): List<ModelInfo> =
        all.filter { it.tts == false || it.id.startsWith("scribe") }.map { ModelInfo(it.id, it.name) }.sortedBy { it.id }

    /** ElevenLabs `GET /v1/voices`: `{"voices":[{"voice_id","name","category"}]}`. */
    fun parseElevenLabsVoices(body: String): List<ModelInfo> {
        val voices = obj(body)["voices"] as? JsonArray ?: throw IllegalArgumentException("no voices array")
        return voices.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.str("voice_id") ?: return@mapNotNull null
            ModelInfo(id, o.str("name") ?: id, o.str("category").orEmpty())
        }.sortedBy { it.label.lowercase() }
    }

    /**
     * The provider's own error text from an error body: `{"error":{"message"}}` (OpenAI, Gemini,
     * OpenRouter), `{"detail":{"message"}}` / `{"detail":"..."}` (ElevenLabs), `{"message"}`.
     */
    fun errorMessage(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        (root["error"] as? JsonObject)?.let { e -> e.str("message")?.let { return it } }
        root.str("error")?.let { return it }
        when (val d = root["detail"]) {
            is JsonObject -> d.str("message")?.let { return it }
            is JsonPrimitive -> d.contentOrNull?.let { return it }
            else -> {}
        }
        return root.str("message")
    }

    private fun obj(body: String): JsonObject = json.parseToJsonElement(body).jsonObject

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
