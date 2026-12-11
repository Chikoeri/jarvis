package com.jarvis.core.voice

import com.jarvis.core.config.Language
import com.jarvis.core.config.VoiceConfig
import com.jarvis.core.config.VoiceProvider
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SttClientTest {
    private lateinit var server: MockWebServer
    @Before fun up() { server = MockWebServer().also { it.start() } }
    @After fun down() { server.shutdown() }

    @Test fun customAudioApiTranscribesDirectlyWithLocale() = runTest {
        server.enqueue(MockResponse().setBody("""{"text":"سلام جارویس"}"""))
        val cfg = VoiceConfig(VoiceProvider.CUSTOM_AUDIO_API, server.url("/openai/v1").toString(), "vk", "whisper-large-v3", "t", "v", Language.PERSIAN)
        val text = SttClient(OkHttpClient()) { cfg }.transcribe(ByteArray(3200))
        assertEquals("سلام جارویس", text)
        val req = server.takeRequest()
        assertEquals("/openai/v1/audio/transcriptions", req.path)
        assertEquals("Bearer vk", req.getHeader("Authorization"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("whisper-large-v3"))
        assertTrue(body.contains("name=\"language\"") && body.contains("\r\nfa\r\n"))
        assertTrue(body.contains("RIFF"))
    }
}
