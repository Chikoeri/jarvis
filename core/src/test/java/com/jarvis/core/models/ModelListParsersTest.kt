package com.jarvis.core.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelListParsersTest {

    @Test fun geminiPageWithTokenAndLiveFilter() {
        val page = ModelListParsers.parseGeminiPage(
            """{"models":[
                {"name":"models/gemini-3.8-live","displayName":"Gemini 3.8 Live","supportedGenerationMethods":["bidiGenerateContent","countTokens"]},
                {"name":"models/text-embedding-9","displayName":"Embedding","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-4-live","supportedGenerationMethods":["bidiGenerateContent"]},
                {"displayName":"no name, skipped"}
            ],"nextPageToken":"tok-2"}"""
        )
        assertEquals(3, page.models.size)
        assertEquals("tok-2", page.nextPageToken)
        val live = ModelListParsers.geminiLiveModels(page.models)
        assertEquals(listOf("models/gemini-3.8-live", "models/gemini-4-live"), live.map { it.id })
        assertEquals("Gemini 3.8 Live", live[0].label)
        assertEquals("models/gemini-4-live", live[1].label)
    }

    @Test fun geminiLastPageHasNoToken() {
        assertNull(ModelListParsers.parseGeminiPage("""{"models":[]}""").nextPageToken)
        assertNull(ModelListParsers.parseGeminiPage("""{"models":[],"nextPageToken":""}""").nextPageToken)
    }

    @Test fun openAiStyleSortedAndDeduplicated() {
        val list = ModelListParsers.parseOpenAiStyle(
            """{"object":"list","data":[{"id":"gpt-b","owned_by":"openai"},{"id":"gpt-a","owned_by":"system"},{"id":"gpt-a"},{"object":"model"}]}"""
        )
        assertEquals(listOf("gpt-a", "gpt-b"), list.map { it.id })
        assertEquals("system", list[0].note)
    }

    @Test fun nvidiaCustomListShape() {
        val list = ModelListParsers.parseOpenAiStyle(
            """{"object":"list","data":[{"id":"nvidia/nemotron-3-ultra-550b-a55b","object":"model","created":735790403,"owned_by":"nvidia"}]}"""
        )
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", list.single().id)
    }

    @Test fun openRouterNotes() {
        val list = ModelListParsers.parseOpenRouter(
            """{"data":[{"id":"z/model","name":"Z Model","context_length":128000,"supported_parameters":["tools","temperature"]},{"id":"a/model","name":"A"}]}"""
        )
        assertEquals(listOf("a/model", "z/model"), list.map { it.id })
        assertEquals("Z Model", list[1].label)
        assertEquals("ctx 128000 · tools", list[1].note)
    }

    @Test fun elevenLabsModelsSplitIntoTtsAndStt() {
        val all = ModelListParsers.parseElevenLabsModels(
            """[{"model_id":"eleven_flash_v2_5","name":"Flash v2.5","can_do_text_to_speech":true},
                {"model_id":"eleven_english_sts_v2","name":"STS","can_do_text_to_speech":false},
                {"model_id":"scribe_v1","name":"Scribe"}]"""
        )
        assertEquals(listOf("eleven_flash_v2_5", "scribe_v1"), ModelListParsers.elevenLabsTts(all).map { it.id })
        assertEquals(listOf("eleven_english_sts_v2", "scribe_v1"), ModelListParsers.elevenLabsStt(all).map { it.id })
    }

    @Test fun elevenLabsVoices() {
        val v = ModelListParsers.parseElevenLabsVoices(
            """{"voices":[{"voice_id":"21m00Tcm4TlvDq8ikWAM","name":"Rachel","category":"premade"},{"voice_id":"x1","name":"adam"}]}"""
        )
        assertEquals(listOf("x1", "21m00Tcm4TlvDq8ikWAM"), v.map { it.id })
        assertEquals("premade", v[1].note)
    }

    @Test fun errorMessagesOfEachProvider() {
        assertEquals("Incorrect API key provided", ModelListParsers.errorMessage("""{"error":{"message":"Incorrect API key provided","type":"invalid_request_error"}}"""))
        assertEquals("API key not valid.", ModelListParsers.errorMessage("""{"error":{"code":400,"message":"API key not valid.","status":"INVALID_ARGUMENT"}}"""))
        assertEquals("Invalid API key", ModelListParsers.errorMessage("""{"detail":{"status":"invalid_api_key","message":"Invalid API key"}}"""))
        assertEquals("Not authenticated", ModelListParsers.errorMessage("""{"detail":"Not authenticated"}"""))
        assertNull(ModelListParsers.errorMessage("<html>bad gateway</html>"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun openAiStyleWithoutDataFails() {
        ModelListParsers.parseOpenAiStyle("""{"error":"x"}""")
    }

    @Test fun bareArrayAccepted() {
        assertTrue(ModelListParsers.parseOpenAiStyle("""[{"id":"m"}]""").any { it.id == "m" })
    }
}
