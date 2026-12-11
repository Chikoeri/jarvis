package com.jarvis.core.brain

import com.jarvis.core.action.ActionType
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.fakes.FakeObserver
import com.jarvis.core.fakes.TestSchema
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class CustomClientTest {

    @Test fun appendsChatCompletionsVerbatimWithoutDoubleV1() {
        assertEquals("https://integrate.api.nvidia.com/v1/chat/completions", CustomClient.chatCompletionsUrl("https://integrate.api.nvidia.com/v1"))
        assertEquals("https://integrate.api.nvidia.com/v1/chat/completions", CustomClient.chatCompletionsUrl("https://integrate.api.nvidia.com/v1/"))
        assertEquals("http://10.0.0.2:8000/chat/completions", CustomClient.chatCompletionsUrl("http://10.0.0.2:8000"))
        assertEquals("https://host/openai/v1/chat/completions", CustomClient.chatCompletionsUrl(" https://host/openai/v1 "))
        assertFalse(CustomClient.chatCompletionsUrl("https://x/v1").contains("/v1/v1"))
    }

    @Test fun fixedProviderEndpoints() {
        assertEquals("https://api.openai.com/v1/chat/completions", OpenAiClient.ENDPOINT)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", OpenRouterClient.ENDPOINT)
    }

    private lateinit var server: MockWebServer
    private val prompts = PromptBuilder(TestSchema.systemPrompt())

    @Before fun up() { server = MockWebServer().also { it.start() } }
    @After fun down() { server.shutdown() }

    private fun client(model: String = "meta/llama-4") = CustomClient(OkHttpClient(), TestSchema.schema, TestSchema.validator, prompts) {
        BrainConfig(Provider.CUSTOM, model, server.url("/v1").toString().trimEnd('/'), "test-key-123", Language.ENGLISH)
    }

    @Test fun planSendsToolsAndModelAndParsesOneToolCall() = runTest {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
            """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"open_app","arguments":"{\"params\":{\"app\":\"com.android.settings\"},\"final\":true}"}}]}}]}"""
        ))
        val a = client().plan("open settings", FakeObserver.obs(), emptyList())
        assertEquals(ActionType.OPEN_APP, a.type)
        assertTrue(a.final)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer test-key-123", req.getHeader("Authorization"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("meta/llama-4", body["model"]!!.jsonPrimitive.content)
        assertEquals(61, body["tools"]!!.jsonArray.size)
        assertEquals("required", body["tool_choice"]!!.jsonPrimitive.content)
        val user = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertTrue("screenshot is attached as an image part", user.any { it.jsonObject["type"]!!.jsonPrimitive.content == "image_url" })
    }

    @Test fun streamingIsParsedAsSoonAsOneActionObjectIsComplete() = runTest {
        val sse = buildString {
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c9\",\"function\":{\"name\":\"tap_xy\",\"arguments\":\"\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"params\\\":{\\\"x\\\":5,\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"y\\\":7}}\"}}]}}]}\n\n")
            // Anything after the complete object is never read.
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"GARBAGE\"}}]}}]}\n\n")
            append("data: [DONE]\n\n")
        }
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
        val a = client().plan("tap", FakeObserver.obs(), emptyList())
        assertEquals(ActionType.TAP_XY, a.type)
        assertEquals(5, a.int("x"))
        assertEquals(7, a.int("y"))
    }

    @Test fun httpErrorIsBrainUnavailableAndKeyIsRedacted() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"bad key test-key-123"}"""))
        try {
            client().plan("x", FakeObserver.obs(), emptyList())
            fail()
        } catch (e: BrainUnavailableException) {
            assertTrue(e.message!!.contains("HTTP 401"))
            assertFalse("key must not appear in errors", e.message!!.contains("test-key-123"))
        }
    }

    @Test fun modelChangeAppliesOnNextRequestWithoutRebuild() = runTest {
        var model = "first-model"
        val c = CustomClient(OkHttpClient(), TestSchema.schema, TestSchema.validator, prompts) {
            BrainConfig(Provider.CUSTOM, model, server.url("/v1").toString(), "k", Language.ENGLISH)
        }
        repeat(2) {
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"tool_calls":[{"id":"a","function":{"name":"back","arguments":"{\"params\":{}}"}}]}}]}"""))
        }
        c.plan("x", FakeObserver.obs(), emptyList())
        model = "second-model"
        c.plan("x", FakeObserver.obs(), emptyList())
        val m1 = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["model"]!!.jsonPrimitive.content
        val m2 = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject["model"]!!.jsonPrimitive.content
        assertEquals("first-model", m1)
        assertEquals("second-model", m2)
    }

    @Test fun invalidToolCallIsRejected() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"tool_calls":[{"id":"a","function":{"name":"tap_xy","arguments":"{\"params\":{\"x\":1}}"}}]}}]}"""))
        try {
            client().plan("x", FakeObserver.obs(), emptyList())
            fail()
        } catch (e: com.jarvis.core.action.InvalidActionException) {
            assertTrue(e.errors.any { it.contains("'y'") })
        }
    }

    @Test fun testConnectionDoesARealRoundTrip() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
        val r = client().testConnection()
        assertTrue(r.ok)
        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }
}
