package com.jarvis.core.models

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ModelCatalogTest {

    private lateinit var server: MockWebServer
    private val key = "sk-test-secret-123"

    @Before fun up() { server = MockWebServer().also { it.start() } }
    @After fun down() { server.shutdown() }

    private fun catalog() = ModelCatalog(
        OkHttpClient(),
        ModelEndpoints(
            geminiModels = server.url("/v1beta/models").toString(),
            openAiModels = server.url("/v1/models").toString(),
            openRouterModels = server.url("/api/v1/models").toString(),
            elevenLabsModels = server.url("/el/v1/models").toString(),
            elevenLabsVoices = server.url("/el/v1/voices").toString(),
        ),
    )

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun geminiFollowsEveryPageAndSendsKeyInHeader() = runTest {
        server.enqueue(json("""{"models":[{"name":"models/gemini-3.8-live","supportedGenerationMethods":["bidiGenerateContent"]},{"name":"models/emb","supportedGenerationMethods":["embedContent"]}],"nextPageToken":"p2"}"""))
        server.enqueue(json("""{"models":[{"name":"models/gemini-4-live","supportedGenerationMethods":["bidiGenerateContent","generateContent"]}]}"""))
        val list = catalog().fetch(ModelSource.GEMINI, key)
        assertEquals(listOf("models/gemini-3.8-live", "models/gemini-4-live"), list.models.map { it.id })
        assertEquals(3, list.totalListed)
        val first = server.takeRequest()
        assertEquals("/v1beta/models?pageSize=1000", first.path)
        assertEquals(key, first.getHeader("x-goog-api-key"))
        assertFalse(first.path!!.contains(key))
        val second = server.takeRequest()
        assertEquals("/v1beta/models?pageSize=1000&pageToken=p2", second.path)
        assertEquals(2, server.requestCount)
    }

    @Test fun openAiUsesBearer() = runTest {
        server.enqueue(json("""{"data":[{"id":"gpt-x"}]}"""))
        val list = catalog().fetch(ModelSource.OPENAI, key)
        assertEquals("gpt-x", list.models.single().id)
        val r = server.takeRequest()
        assertEquals("/v1/models", r.path)
        assertEquals("Bearer $key", r.getHeader("Authorization"))
    }

    @Test fun openRouterWorksWithoutKey() = runTest {
        server.enqueue(json("""{"data":[{"id":"a/b","name":"AB"}]}"""))
        assertEquals("a/b", catalog().fetch(ModelSource.OPENROUTER, "").models.single().id)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test fun customAppendsModelsToBaseUrl() = runTest {
        server.enqueue(json("""{"data":[{"id":"nvidia/nemotron-3-ultra-550b-a55b"}]}"""))
        val base = server.url("/v1/").toString()
        val list = catalog().fetch(ModelSource.CUSTOM, key, base)
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", list.models.single().id)
        val r = server.takeRequest()
        assertEquals("/v1/models", r.path)
        assertEquals("Bearer $key", r.getHeader("Authorization"))
    }

    @Test fun audioApiAndElevenLabs() = runTest {
        server.enqueue(json("""{"data":[{"id":"whisper-large-v3"},{"id":"playai-tts"}]}"""))
        assertEquals(2, catalog().fetch(ModelSource.AUDIO_API, key, server.url("/openai/v1").toString()).models.size)
        assertEquals("/openai/v1/models", server.takeRequest().path)

        server.enqueue(json("""[{"model_id":"eleven_flash_v2_5","can_do_text_to_speech":true},{"model_id":"scribe_v1","can_do_text_to_speech":false}]"""))
        assertEquals(listOf("eleven_flash_v2_5"), catalog().fetch(ModelSource.ELEVENLABS_TTS, key).models.map { it.id })
        assertEquals(key, server.takeRequest().getHeader("xi-api-key"))

        server.enqueue(json("""[{"model_id":"eleven_flash_v2_5","can_do_text_to_speech":true}]"""))
        val stt = catalog().fetch(ModelSource.ELEVENLABS_STT, key)
        assertTrue(stt.models.isEmpty())
        assertTrue(stt.filterNote.contains("manually"))
        server.takeRequest()

        server.enqueue(json("""{"voices":[{"voice_id":"v1","name":"Rachel"}]}"""))
        assertEquals("v1", catalog().fetch(ModelSource.ELEVENLABS_VOICES, key).models.single().id)
        assertEquals("/el/v1/voices", server.takeRequest().path)
    }

    @Test fun httpErrorCarriesCodeAndProviderReasonWithoutKey() = runTest {
        server.enqueue(json("""{"error":{"message":"Incorrect API key provided: $key","type":"invalid_request_error"}}""", 401))
        try {
            catalog().fetch(ModelSource.OPENAI, key)
            fail("expected an error")
        } catch (e: ModelListException) {
            assertEquals(401, e.httpCode)
            assertTrue(e.reason.startsWith("Incorrect API key provided"))
            assertFalse(e.message!!.contains(key))
            assertTrue(e.message!!.startsWith("HTTP 401: "))
        }
    }

    @Test fun httpErrorWithoutJsonFallsBackToStatusText() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody(""))
        val r = catalog().fetchSafely(ModelSource.OPENROUTER, "")
        val e = r.exceptionOrNull() as ModelListException
        assertEquals(503, e.httpCode)
        assertTrue(e.reason.isNotBlank())
    }

    @Test fun malformedBodyIsAnErrorNotACrash() = runTest {
        server.enqueue(json("""{"unexpected":true}"""))
        val r = catalog().fetchSafely(ModelSource.OPENAI, key)
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("unexpected list format"))
    }

    @Test fun networkErrorHasNoCode() = runTest {
        val port = server.port
        server.shutdown()
        val r = ModelCatalog(OkHttpClient(), ModelEndpoints(openAiModels = "http://127.0.0.1:$port/v1/models")).fetchSafely(ModelSource.OPENAI, key)
        val e = r.exceptionOrNull() as ModelListException
        assertNull(e.httpCode)
        assertFalse(e.message!!.contains(key))
        server = MockWebServer().also { it.start() }
    }

    @Test fun customWithoutBaseUrlFails() = runTest {
        val r = catalog().fetchSafely(ModelSource.CUSTOM, key, "  ")
        assertTrue(r.isFailure)
        assertEquals(0, server.requestCount)
    }
}
