package com.jarvis.core.brain

import com.jarvis.core.action.ActionOutcome
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.fakes.FakeObserver
import com.jarvis.core.fakes.TestSchema
import com.jarvis.core.loop.StepRecord
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The same new-goal check as [GeminiLiveNewGoalTest] for the OpenAI-compatible clients (OpenAI,
 * OpenRouter, Custom): they are stateless, so every plan() request must carry the current goal text,
 * also right after an earlier call of the model's own (e.g. speak) and with history present.
 */
class ChatCompletionsGoalDeliveryTest {

    private val prompts = PromptBuilder(TestSchema.systemPrompt())
    private lateinit var server: MockWebServer

    @Before fun up() { server = MockWebServer().also { it.start() } }
    @After fun down() { server.shutdown() }

    private fun userText(body: JsonObject): String =
        body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    private val speakHistory = listOf(StepRecord(1, "speak", null, null, ActionOutcome.ok()))

    @Test fun everyProviderPutsTheNewGoalInThePlanBody() {
        val cfgs = listOf(
            OpenAiClient(OkHttpClient(), TestSchema.schema, TestSchema.validator, prompts) {
                BrainConfig(Provider.OPENAI, "gpt-x", "", "k", Language.ENGLISH)
            },
            OpenRouterClient(OkHttpClient(), TestSchema.schema, TestSchema.validator, prompts) {
                BrainConfig(Provider.OPENROUTER, "r/x", "", "k", Language.ENGLISH)
            },
            CustomClient(OkHttpClient(), TestSchema.schema, TestSchema.validator, prompts) {
                BrainConfig(Provider.CUSTOM, "c/x", "https://h/v1", "k", Language.ENGLISH)
            },
        )
        for (c in cfgs) {
            val cfg = BrainConfig(c.provider, "m", "https://h/v1", "k", Language.ENGLISH)
            val body = c.planBody(cfg, GOAL, FakeObserver.obs(jpeg = null), speakHistory, stream = false)
            assertTrue("${c.provider}: goal text in the user turn", userText(body).startsWith("GOAL: $GOAL"))
        }
    }

    @Test fun customClientSendsTheNewGoalAfterAnEarlierSpeakCall() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"tool_calls":[{"id":"s1","function":{"name":"speak","arguments":"{\"params\":{\"text\":\"Hello!\"}}"}}]}}]}"""))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"tool_calls":[{"id":"o1","function":{"name":"open_app","arguments":"{\"params\":{\"app\":\"com.android.settings\"}}"}}]}}]}"""))
        val c = CustomClient(OkHttpClient(), TestSchema.schema, TestSchema.validator, prompts) {
            BrainConfig(Provider.CUSTOM, "m", server.url("/v1").toString(), "k", Language.ENGLISH)
        }
        assertEquals("speak", c.plan("Say hello to the owner.", FakeObserver.obs(jpeg = null), emptyList()).name)
        val a = c.plan(GOAL, FakeObserver.obs(jpeg = null), speakHistory)
        assertEquals("open_app", a.name)
        server.takeRequest()
        val second = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertTrue(userText(second).startsWith("GOAL: $GOAL"))
    }

    companion object {
        const val GOAL = "Open the Settings app."
    }
}
