package com.jarvis.app

import com.jarvis.app.settings.ModelTargets
import com.jarvis.app.settings.SettingsDefaults
import com.jarvis.app.settings.SettingsState
import com.jarvis.app.settings.filterModels
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceProvider
import com.jarvis.core.models.ModelInfo
import com.jarvis.core.models.ModelListException
import com.jarvis.core.models.ModelSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelChoiceTest {

    @Test fun eachProviderKeepsItsOwnChoice() {
        var s = SettingsState()
        assertEquals(SettingsDefaults.MODEL_NAME, s.modelName)
        s = s.copy(modelName = "models/gemini-4-live")
        s = s.withProvider(Provider.CUSTOM).copy(modelName = "nvidia/nemotron-3-ultra-550b-a55b")
        s = s.withProvider(Provider.OPENROUTER).copy(modelName = "any/typed-model")
        s = s.withProvider(Provider.GEMINI_LIVE)
        assertEquals("models/gemini-4-live", s.modelName)
        s = s.withProvider(Provider.CUSTOM)
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", s.modelName)
        assertEquals(
            mapOf(
                Provider.GEMINI_LIVE to "models/gemini-4-live",
                Provider.CUSTOM to "nvidia/nemotron-3-ultra-550b-a55b",
                Provider.OPENROUTER to "any/typed-model",
            ),
            s.allBrainModels(),
        )
    }

    @Test fun voiceProviderKeepsItsOwnChoice() {
        var s = SettingsState(provider = Provider.OPENAI).copy(ttsModel = "eleven_multilingual_v2", voiceId = "v-el")
        s = s.withVoiceProvider(VoiceProvider.CUSTOM_AUDIO_API).copy(sttModel = "whisper-large-v3", ttsModel = "playai-tts", voiceId = "Fritz-PlayAI")
        s = s.withVoiceProvider(VoiceProvider.ELEVENLABS)
        assertEquals("eleven_multilingual_v2", s.ttsModel)
        assertEquals("v-el", s.voiceId)
        s = s.withVoiceProvider(VoiceProvider.CUSTOM_AUDIO_API)
        assertEquals("whisper-large-v3", s.sttModel)
        assertEquals("playai-tts", s.ttsModel)
    }

    @Test fun targets() {
        assertEquals(ModelSource.GEMINI, ModelTargets.brain(Provider.GEMINI_LIVE))
        assertEquals(ModelSource.CUSTOM, ModelTargets.brain(Provider.CUSTOM))
        assertEquals(ModelSource.ELEVENLABS_STT, ModelTargets.stt(VoiceProvider.ELEVENLABS))
        assertEquals(ModelSource.AUDIO_API, ModelTargets.tts(VoiceProvider.CUSTOM_AUDIO_API))
        assertNull(ModelTargets.voice(VoiceProvider.CUSTOM_AUDIO_API))
        val s = SettingsState(brainBaseUrl = "https://b/v1", voiceBaseUrl = "https://v/v1")
        assertEquals("https://b/v1", ModelTargets.baseUrl(ModelSource.CUSTOM, s))
        assertEquals("https://v/v1", ModelTargets.baseUrl(ModelSource.AUDIO_API, s))
        assertTrue(ModelTargets.isVoice(ModelSource.ELEVENLABS_VOICES))
    }

    @Test fun errorTextShowsCodeAndReason() {
        assertEquals("Could not load the list — HTTP 401: Invalid API key", ModelTargets.errorText(ModelListException(401, "Invalid API key")))
        assertEquals("Could not load the list — network error: timeout", ModelTargets.errorText(ModelListException(null, "timeout")))
    }

    @Test fun searchFilter() {
        val all = listOf(ModelInfo("models/gemini-3.8-live", "Gemini 3.8 Live"), ModelInfo("gpt-x", "GPT X", "tools"))
        assertEquals(2, filterModels(all, " ").size)
        assertEquals("gpt-x", filterModels(all, "TOOLS").single().id)
        assertEquals("models/gemini-3.8-live", filterModels(all, "3.8").single().id)
        assertTrue(filterModels(all, "nothing").isEmpty())
    }
}
