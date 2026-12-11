package com.jarvis.core.config

/** Brain providers selectable in Settings (spec 7.1). */
enum class Provider(val label: String) {
    GEMINI_LIVE("Gemini Live"),
    OPENAI("OpenAI"),
    OPENROUTER("OpenRouter"),
    CUSTOM("Custom");

    companion object {
        fun fromName(name: String?): Provider = entries.firstOrNull { it.name == name } ?: GEMINI_LIVE
    }
}

/** Backup voice engine providers (spec 8.2). */
enum class VoiceProvider(val label: String) {
    ELEVENLABS("ElevenLabs"),
    CUSTOM_AUDIO_API("Custom Audio API");

    companion object {
        fun fromName(name: String?): VoiceProvider = entries.firstOrNull { it.name == name } ?: ELEVENLABS
    }
}

/** Interface, recognition, conversation and speech language (spec 8.6). */
enum class Language(val label: String, val locale: String) {
    ENGLISH("English", Locales.EN_US),
    PERSIAN("Persian (fa-IR)", Locales.FA_IR);

    /** ISO-639-1 code used by speech endpoints. */
    val isoCode: String get() = locale.substringBefore('-')

    companion object {
        fun fromName(name: String?): Language = entries.firstOrNull { it.name == name } ?: ENGLISH
    }
}

object Locales {
    const val EN_US = "en-US"
    const val FA_IR = "fa-IR"
}

/**
 * Everything a brain request needs. Built fresh from Settings for every request, so a changed
 * model name, base URL or key applies on the next request without a rebuild.
 */
data class BrainConfig(
    val provider: Provider,
    val model: String,
    val brainBaseUrl: String,
    val apiKey: String,
    val language: Language,
)

/** Everything a backup voice engine request needs, built fresh from Settings for every request. */
data class VoiceConfig(
    val provider: VoiceProvider,
    val voiceBaseUrl: String,
    val apiKey: String,
    val sttModel: String,
    val ttsModel: String,
    val voiceId: String,
    val language: Language,
)
