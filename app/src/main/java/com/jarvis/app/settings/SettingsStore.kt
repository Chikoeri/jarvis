package com.jarvis.app.settings

import android.content.Context
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceConfig
import com.jarvis.core.config.VoiceProvider
import com.jarvis.core.security.KeyVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Settings persistence. Non-secret values in shared preferences; API keys only through [KeyVault]
 * (Keystore AES-GCM). [brainConfig] and [voiceConfig] read the stored values on every call, so a
 * changed model, voice or base URL applies on the next request with no rebuild or reinstall.
 */
class SettingsStore(context: Context, private val vault: KeyVault) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<SettingsState> = _state

    private fun load(): SettingsState {
        val provider = Provider.fromName(prefs.getString(K_PROVIDER, SettingsDefaults.PROVIDER.name))
        val voiceProvider = VoiceProvider.fromName(prefs.getString(K_VOICE_PROVIDER, SettingsDefaults.VOICE_PROVIDER.name))
        val brainModels = Provider.entries.associateWith { p ->
            prefs.getString(modelKey(p), null) ?: prefs.getString(K_MODEL, null) ?: SettingsState.initialModel(p)
        }
        val voiceModels = VoiceProvider.entries.associateWith { v ->
            val initial = SettingsState.initialVoice(v)
            VoiceChoice(
                stt = prefs.getString(sttKey(v), null) ?: prefs.getString(K_STT_MODEL, null) ?: initial.stt,
                tts = prefs.getString(ttsKey(v), null) ?: prefs.getString(K_TTS_MODEL, null) ?: initial.tts,
                voiceId = prefs.getString(voiceIdKey(v), null) ?: prefs.getString(K_VOICE_ID, null) ?: initial.voiceId,
            )
        }
        val voice = voiceModels.getValue(voiceProvider)
        return SettingsState(
            provider = provider,
            brainBaseUrl = prefs.getString(K_BRAIN_BASE_URL, SettingsDefaults.BRAIN_BASE_URL)!!,
            modelName = brainModels.getValue(provider),
            voiceProvider = voiceProvider,
            voiceBaseUrl = prefs.getString(K_VOICE_BASE_URL, SettingsDefaults.VOICE_BASE_URL)!!,
            sttModel = voice.stt,
            ttsModel = voice.tts,
            voiceId = voice.voiceId,
            language = Language.fromName(prefs.getString(K_LANGUAGE, SettingsDefaults.LANGUAGE.name)),
            brainModels = brainModels - provider,
            voiceModels = voiceModels - voiceProvider,
        )
    }

    /** Persists every provider's chosen model, so each provider keeps the owner's own choice. */
    fun save(s: SettingsState, brainKey: String?, voiceKey: String?) {
        val e = prefs.edit()
            .putString(K_PROVIDER, s.provider.name)
            .putString(K_BRAIN_BASE_URL, s.brainBaseUrl.trim())
            .putString(K_VOICE_PROVIDER, s.voiceProvider.name)
            .putString(K_VOICE_BASE_URL, s.voiceBaseUrl.trim())
            .putString(K_LANGUAGE, s.language.name)
        s.allBrainModels().forEach { (p, m) -> e.putString(modelKey(p), m.trim()) }
        s.allVoiceModels().forEach { (v, c) ->
            e.putString(sttKey(v), c.stt.trim()).putString(ttsKey(v), c.tts.trim()).putString(voiceIdKey(v), c.voiceId.trim())
        }
        e.apply()
        // A blank secret field means "keep the stored key".
        brainKey?.takeIf { it.isNotBlank() }?.let { vault.put(KeyVault.Alias.BRAIN, it.trim()) }
        voiceKey?.takeIf { it.isNotBlank() }?.let { vault.put(KeyVault.Alias.VOICE, it.trim()) }
        _state.value = load()
    }

    /** Key for a list fetch: the one typed in the field (not yet saved) or else the stored one. Never logged. */
    fun brainKeyForFetch(typed: String): String = typed.trim().ifBlank { vault.get(KeyVault.Alias.BRAIN) }
    fun voiceKeyForFetch(typed: String): String = typed.trim().ifBlank { vault.get(KeyVault.Alias.VOICE) }

    fun hasBrainKey(): Boolean = vault.has(KeyVault.Alias.BRAIN)
    fun hasVoiceKey(): Boolean = vault.has(KeyVault.Alias.VOICE)

    /** Read from storage on every request. The model name is sent with every request. */
    fun brainConfig(): BrainConfig {
        val s = _state.value
        return BrainConfig(
            provider = s.provider,
            model = s.modelName,
            brainBaseUrl = SettingsVisibility.effectiveBrainBaseUrl(s),
            apiKey = vault.get(KeyVault.Alias.BRAIN),
            language = s.language,
        )
    }

    fun voiceConfig(): VoiceConfig {
        val s = _state.value
        return VoiceConfig(
            provider = s.voiceProvider,
            voiceBaseUrl = s.voiceBaseUrl,
            apiKey = vault.get(KeyVault.Alias.VOICE),
            sttModel = s.sttModel,
            ttsModel = s.ttsModel,
            voiceId = s.voiceId,
            language = s.language,
        )
    }

    companion object {
        const val PREFS = "jarvis_settings"
        private const val K_PROVIDER = "provider"
        private const val K_BRAIN_BASE_URL = "brain_base_url"
        private const val K_MODEL = "model_name"
        private const val K_VOICE_PROVIDER = "voice_provider"
        private const val K_VOICE_BASE_URL = "voice_base_url"
        private const val K_STT_MODEL = "stt_model"
        private const val K_TTS_MODEL = "tts_model"
        private const val K_VOICE_ID = "voice_id"
        private const val K_LANGUAGE = "language"

        /** One stored model per brain provider; the single legacy key above is read only as a starting value. */
        fun modelKey(p: Provider) = "$K_MODEL.${p.name}"
        fun sttKey(v: VoiceProvider) = "$K_STT_MODEL.${v.name}"
        fun ttsKey(v: VoiceProvider) = "$K_TTS_MODEL.${v.name}"
        fun voiceIdKey(v: VoiceProvider) = "$K_VOICE_ID.${v.name}"
    }
}
