package com.jarvis.core.brain

import com.jarvis.core.action.ActionOutcome
import com.jarvis.core.action.ActionType
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.fakes.FakeObserver
import com.jarvis.core.fakes.TestSchema
import com.jarvis.core.loop.StepRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Regression: the model made a function call on its own (speak) and then a new owner goal arrived.
 * plan() must deliver that goal text to the model, not only the toolResponse of the pending call.
 * The fake model below behaves like the real one did: it answers a toolResponse that carries no goal
 * with finish, and acts (open_app) only once it has seen the goal.
 */
class GeminiLiveNewGoalTest {

    private lateinit var server: MockWebServer
    private val received = LinkedBlockingQueue<JsonObject>()
    @Volatile private var serverSocket: WebSocket? = null

    @Before fun up() {
        server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { serverSocket = webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = Json.parseToJsonElement(text).jsonObject
                received += m
                when {
                    m.containsKey("setup") -> webSocket.send("""{"setupComplete":{}}""")
                    m.containsKey("clientContent") && text.contains("Say hello") -> webSocket.send(
                        """{"toolCall":{"functionCalls":[{"id":"sp1","name":"speak","args":{"params":{"text":"Hello!"}}}]}}"""
                    )
                    (m.containsKey("clientContent") || m.containsKey("toolResponse")) && text.contains(GOAL) -> webSocket.send(
                        """{"toolCall":{"functionCalls":[{"id":"oa1","name":"open_app","args":{"params":{"app":"com.android.settings"}}}]}}"""
                    )
                    m.containsKey("toolResponse") -> webSocket.send(
                        """{"toolCall":{"functionCalls":[{"id":"fin1","name":"finish","args":{"params":{"summary":"Hello!"}}}]}}"""
                    )
                }
            }
        }))
        server.start()
    }

    @After fun down() {
        serverSocket?.close(1000, "test end")
        Thread.sleep(300)
        runCatching { server.shutdown() }
    }

    private fun client() = GeminiLiveClient(
        OkHttpClient(), TestSchema.schema, TestSchema.validator, PromptBuilder(TestSchema.systemPrompt()),
        { BrainConfig(Provider.GEMINI_LIVE, "models/gemini-3.8-live", "", "live-key", Language.ENGLISH) },
        endpoint = "ws://${server.hostName}:${server.port}/ws",
    )

    /** Next message from the client, skipping realtimeInput screen frames. */
    private fun nextNonFrame(): JsonObject {
        while (true) {
            val m = received.poll(5, TimeUnit.SECONDS) ?: error("no message from client")
            if (!m.containsKey("realtimeInput")) return m
        }
    }

    @Test fun newGoalAfterUnsolicitedCallReachesTheModel() = runBlocking {
        withContext(Dispatchers.IO) {
            val c = client()
            c.connect()
            assertTrue(nextNonFrame().containsKey("setup"))

            // The model answers a conversational turn with a function call of its own.
            val unsolicited = async { withTimeout(5_000) { c.events.first { it is GeminiLiveClient.LiveEvent.UnsolicitedToolCall } } }
            Thread.sleep(100)
            c.sendText("[APP] Say hello to the owner.")
            assertTrue(nextNonFrame().containsKey("clientContent"))
            unsolicited.await()
            assertEquals("speak", c.pendingCall?.name)

            // A new goal arrives: the model must see it and act on it.
            val a = c.plan(GOAL, FakeObserver.obs(jpeg = null), emptyList())
            assertEquals(ActionType.OPEN_APP, a.type)
            assertEquals("com.android.settings", a.str("app"))

            // The pending speak call was still answered, by id, so the session stays consistent.
            val tr = nextNonFrame()["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
            assertEquals("sp1", tr["id"]!!.jsonPrimitive.content)
            assertTrue("the goal text is delivered with the toolResponse", tr.toString().contains(GOAL))
            c.close()
        }
    }

    @Test fun sameGoalContinuationIsNotFlaggedAsNew() = runBlocking {
        withContext(Dispatchers.IO) {
            val c = client()
            c.connect()
            nextNonFrame() // setup
            val first = c.plan(GOAL, FakeObserver.obs(jpeg = null), emptyList())
            assertEquals(ActionType.OPEN_APP, first.type)
            assertTrue(nextNonFrame().containsKey("clientContent"))

            c.plan(GOAL, FakeObserver.obs(jpeg = null), listOf(StepRecord(1, "open_app", first.params, null, ActionOutcome.ok())))
            val resp = nextNonFrame()["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject["response"]!!.jsonObject
            assertFalse("continuation of the same goal is not a new goal", resp.containsKey("new_goal"))
            assertEquals(GOAL, resp["goal"]!!.jsonPrimitive.content)
            c.close()
        }
    }

    companion object {
        const val GOAL = "Open the Settings app."
    }
}
