package com.jarvis.app.settings

import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceProvider

/** Exact defaults of spec Section 12. */
object SettingsDefaults {
    val PROVIDER = Provider.GEMINI_LIVE
    const val BRAIN_BASE_URL = "https://integrate.api.nvidia.com/v1"
    const val MODEL_NAME = "models/gemini-3.8-live"
    val VOICE_PROVIDER = VoiceProvider.ELEVENLABS
    const val VOICE_BASE_URL = "https://api.groq.com/openai/v1"
    const val STT_MODEL = "scribe_v1"
    const val TTS_MODEL = "eleven_flash_v2_5"
    const val VOICE_ID = "21m00Tcm4TlvDq8ikWAM"
    val LANGUAGE = Language.ENGLISH
}

/**
 * Non-secret settings. Keys live only in KeyVault.
 * [modelName], [sttModel], [ttsModel] and [voiceId] are the values of the selected provider; the
 * choices made for the other providers are kept in [brainModels] / [voiceModels] so that switching
 * provider never overwrites or replaces the owner's choice for another one.
 */
data class SettingsState(
    val provider: Provider = SettingsDefaults.PROVIDER,
    val brainBaseUrl: String = SettingsDefaults.BRAIN_BASE_URL,
    val modelName: String = SettingsDefaults.MODEL_NAME,
    val voiceProvider: VoiceProvider = SettingsDefaults.VOICE_PROVIDER,
    val voiceBaseUrl: String = SettingsDefaults.VOICE_BASE_URL,
    val sttModel: String = SettingsDefaults.STT_MODEL,
    val ttsModel: String = SettingsDefaults.TTS_MODEL,
    val voiceId: String = SettingsDefaults.VOICE_ID,
    val language: Language = SettingsDefaults.LANGUAGE,
    val brainModels: Map<Provider, String> = emptyMap(),
    val voiceModels: Map<VoiceProvider, VoiceChoice> = emptyMap(),
) {
    /** Switch brain provider: remember this provider's model, restore the other one's saved choice. */
    fun withProvider(p: Provider): SettingsState {
        if (p == provider) return this
        val kept = brainModels + (provider to modelName)
        return copy(provider = p, brainModels = kept, modelName = kept[p] ?: initialModel(p))
    }

    /** Switch voice provider the same way, for STT model, TTS model and voice. */
    fun withVoiceProvider(v: VoiceProvider): SettingsState {
        if (v == voiceProvider) return this
        val kept = voiceModels + (voiceProvider to VoiceChoice(sttModel, ttsModel, voiceId))
        val next = kept[v] ?: initialVoice(v)
        return copy(voiceProvider = v, voiceModels = kept, sttModel = next.stt, ttsModel = next.tts, voiceId = next.voiceId)
    }

    /** Every provider's model, current edits included. */
    fun allBrainModels(): Map<Provider, String> = brainModels + (provider to modelName)
    fun allVoiceModels(): Map<VoiceProvider, VoiceChoice> = voiceModels + (voiceProvider to VoiceChoice(sttModel, ttsModel, voiceId))

    companion object {
        /**
         * Starting value for a provider the owner has not chosen a model for yet: the spec default
         * (Section 12). It is only a starting value; whatever the owner picks or types replaces it and
         * nothing ever swaps it for another model.
         */
        fun initialModel(@Suppress("UNUSED_PARAMETER") p: Provider): String = SettingsDefaults.MODEL_NAME

        /** Starting STT / TTS / voice values (spec 12.2 defaults, for either voice provider). */
        fun initialVoice(@Suppress("UNUSED_PARAMETER") v: VoiceProvider): VoiceChoice =
            VoiceChoice(SettingsDefaults.STT_MODEL, SettingsDefaults.TTS_MODEL, SettingsDefaults.VOICE_ID)
    }
}

data class VoiceChoice(val stt: String, val tts: String, val voiceId: String)

/** Visibility rules of spec 12.1 / 12.2. */
object SettingsVisibility {
    /** Brain Base URL: only when Provider = Custom. */
    fun brainBaseUrl(s: SettingsState): Boolean = s.provider == Provider.CUSTOM

    /** The whole Backup Voice Engine group: only when Provider != Gemini Live. */
    fun backupVoiceGroup(s: SettingsState): Boolean = s.provider != Provider.GEMINI_LIVE

    /** Voice Base URL: only when Voice provider = Custom Audio API (and the group is visible). */
    fun voiceBaseUrl(s: SettingsState): Boolean = backupVoiceGroup(s) && s.voiceProvider == VoiceProvider.CUSTOM_AUDIO_API

    /** The Brain Base URL is ignored unless the provider is Custom (spec 7.5.5). */
    fun effectiveBrainBaseUrl(s: SettingsState): String = if (s.provider == Provider.CUSTOM) s.brainBaseUrl else ""
}
