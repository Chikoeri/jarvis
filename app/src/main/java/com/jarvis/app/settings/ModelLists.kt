package com.jarvis.app.settings

import android.content.Context
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceProvider
import com.jarvis.core.models.CachedModelList
import com.jarvis.core.models.KeyValueStore
import com.jarvis.core.models.ModelCatalog
import com.jarvis.core.models.ModelListCache
import com.jarvis.core.models.ModelListException
import com.jarvis.core.models.ModelSource
import com.jarvis.core.models.fetchSafely
import okhttp3.OkHttpClient

/** Which list each Settings field picks from. Null means the provider publishes no list for it. */
object ModelTargets {
    fun brain(p: Provider): ModelSource = when (p) {
        Provider.GEMINI_LIVE -> ModelSource.GEMINI
        Provider.OPENAI -> ModelSource.OPENAI
        Provider.OPENROUTER -> ModelSource.OPENROUTER
        Provider.CUSTOM -> ModelSource.CUSTOM
    }

    fun stt(v: VoiceProvider): ModelSource = when (v) {
        VoiceProvider.ELEVENLABS -> ModelSource.ELEVENLABS_STT
        VoiceProvider.CUSTOM_AUDIO_API -> ModelSource.AUDIO_API
    }

    fun tts(v: VoiceProvider): ModelSource = when (v) {
        VoiceProvider.ELEVENLABS -> ModelSource.ELEVENLABS_TTS
        VoiceProvider.CUSTOM_AUDIO_API -> ModelSource.AUDIO_API
    }

    /** An OpenAI-compatible audio API has no standard voice-list endpoint: Voice ID stays typed. */
    fun voice(v: VoiceProvider): ModelSource? = when (v) {
        VoiceProvider.ELEVENLABS -> ModelSource.ELEVENLABS_VOICES
        VoiceProvider.CUSTOM_AUDIO_API -> null
    }

    /** The base URL a source's list endpoint uses, from the current (possibly unsaved) settings. */
    fun baseUrl(source: ModelSource, s: SettingsState): String = when (source) {
        ModelSource.CUSTOM -> s.brainBaseUrl
        ModelSource.AUDIO_API -> s.voiceBaseUrl
        else -> ""
    }

    /** Brain sources use the brain key; voice sources use the voice key. */
    fun isVoice(source: ModelSource): Boolean = source in setOf(
        ModelSource.ELEVENLABS_STT, ModelSource.ELEVENLABS_TTS, ModelSource.ELEVENLABS_VOICES, ModelSource.AUDIO_API,
    )

    /** Text shown in the UI for a failed fetch: HTTP code and reason. */
    fun errorText(e: Throwable): String = when (e) {
        is ModelListException -> if (e.httpCode != null) "Could not load the list — HTTP ${e.httpCode}: ${e.reason}"
            else "Could not load the list — network error: ${e.reason}"
        else -> "Could not load the list — ${e.message ?: e.javaClass.simpleName}"
    }
}

/** Real list fetches plus the per-provider cache, persisted in its own preferences file. */
class ModelLists(context: Context, http: OkHttpClient) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val cache = ModelListCache(object : KeyValueStore {
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    })
    private val catalog = ModelCatalog(http)

    fun cached(source: ModelSource, baseUrl: String): CachedModelList? = cache.get(source, baseUrl)

    /** Fetches and caches; on failure the previous cached list stays as it was. */
    suspend fun refresh(source: ModelSource, apiKey: String, baseUrl: String): Result<CachedModelList> =
        catalog.fetchSafely(source, apiKey, baseUrl).map { list ->
            val now = System.currentTimeMillis()
            cache.put(source, baseUrl, list, now)
            CachedModelList(list, now)
        }

    companion object {
        const val PREFS = "jarvis_model_lists"
    }
}
