package com.jarvis.core.models

import java.io.IOException

/** One entry of a provider's model (or voice) list, as shown in the Settings picker. */
data class ModelInfo(
    val id: String,
    val label: String = id,
    val note: String = "",
)

/** A fetched list. [totalListed] counts every entry the provider returned, before filtering. */
data class ModelList(
    val models: List<ModelInfo>,
    val totalListed: Int,
    val filterNote: String = "",
)

/** Which list a picker shows. One cached list per source (and per base URL where one applies). */
enum class ModelSource(val label: String) {
    GEMINI("Gemini"),
    OPENAI("OpenAI"),
    OPENROUTER("OpenRouter"),
    CUSTOM("Custom"),
    ELEVENLABS_TTS("ElevenLabs TTS models"),
    ELEVENLABS_STT("ElevenLabs STT models"),
    ELEVENLABS_VOICES("ElevenLabs voices"),
    AUDIO_API("Custom Audio API models");

    /** True when the list endpoint depends on a base URL the owner typed. */
    val usesBaseUrl: Boolean get() = this == CUSTOM || this == AUDIO_API
}

/**
 * A list fetch failed. [httpCode] is null for network errors. [reason] is the provider's own
 * error message when the body carries one, otherwise the HTTP reason phrase. Never contains the key.
 */
class ModelListException(val httpCode: Int?, val reason: String, cause: Throwable? = null) :
    IOException(if (httpCode != null) "HTTP $httpCode: $reason" else "network error: $reason", cause)
