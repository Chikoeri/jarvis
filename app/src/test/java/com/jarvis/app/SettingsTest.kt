package com.jarvis.app

import com.jarvis.app.settings.SettingsDefaults
import com.jarvis.app.settings.SettingsState
import com.jarvis.app.settings.SettingsVisibility
import com.jarvis.core.config.Language
import com.jarvis.core.config.Locales
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {

    @Test fun exactDefaults() {
        val s = SettingsState()
        assertEquals(Provider.GEMINI_LIVE, s.provider)
        assertEquals("Gemini Live", s.provider.label)
        assertEquals("https://integrate.api.nvidia.com/v1", s.brainBaseUrl)
        assertEquals("models/gemini-3.8-live", s.modelName)
        assertEquals(VoiceProvider.ELEVENLABS, s.voiceProvider)
        assertEquals("https://api.groq.com/openai/v1", s.voiceBaseUrl)
        assertEquals("scribe_v1", s.sttModel)
        assertEquals("eleven_flash_v2_5", s.ttsModel)
        assertEquals("21m00Tcm4TlvDq8ikWAM", s.voiceId)
        assertEquals(Language.ENGLISH, s.language)
        assertEquals(SettingsDefaults.MODEL_NAME, s.modelName)
    }

    @Test fun exactOptionLists() {
        assertEquals(listOf("Gemini Live", "OpenAI", "OpenRouter", "Custom"), Provider.entries.map { it.label })
        assertEquals(listOf("ElevenLabs", "Custom Audio API"), VoiceProvider.entries.map { it.label })
        assertEquals(listOf("English", "Persian (fa-IR)"), Language.entries.map { it.label })
        assertEquals("fa-IR", Language.PERSIAN.locale)
        assertEquals("fa-IR", Locales.FA_IR)
        assertEquals("en-US", Language.ENGLISH.locale)
    }

    @Test fun brainBaseUrlOnlyForCustom() {
        for (p in Provider.entries) {
            val s = SettingsState(provider = p)
            assertEquals(p == Provider.CUSTOM, SettingsVisibility.brainBaseUrl(s))
            assertEquals(if (p == Provider.CUSTOM) s.brainBaseUrl else "", SettingsVisibility.effectiveBrainBaseUrl(s))
        }
    }

    @Test fun backupVoiceGroupOnlyWhenNotGeminiLive() {
        assertFalse(SettingsVisibility.backupVoiceGroup(SettingsState(provider = Provider.GEMINI_LIVE)))
        assertFalse(SettingsVisibility.voiceBaseUrl(SettingsState(provider = Provider.GEMINI_LIVE, voiceProvider = VoiceProvider.CUSTOM_AUDIO_API)))
        for (p in listOf(Provider.OPENAI, Provider.OPENROUTER, Provider.CUSTOM)) {
            assertTrue(SettingsVisibility.backupVoiceGroup(SettingsState(provider = p)))
            assertFalse(SettingsVisibility.voiceBaseUrl(SettingsState(provider = p, voiceProvider = VoiceProvider.ELEVENLABS)))
            assertTrue(SettingsVisibility.voiceBaseUrl(SettingsState(provider = p, voiceProvider = VoiceProvider.CUSTOM_AUDIO_API)))
        }
    }
}
