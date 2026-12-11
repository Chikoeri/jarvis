package com.jarvis.core.brain

import com.jarvis.core.action.ActionType
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.fakes.FakeObserver
import com.jarvis.core.fakes.TestSchema
import com.jarvis.core.loop.LoopResult
import com.jarvis.core.loop.StopReason
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class GeminiLiveClientTest {

    @Test fun exactEndpointAndKeyParameter() {
        assertEquals(
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=AB%2Bc",
            GeminiLiveClient.endpointUrl("AB+c"),
        )
        assertEquals(GeminiLiveClient.ENDPOINT, GeminiLiveClient.endpointUrl("  "))
        assertEquals(16000, GeminiLiveClient.INPUT_SAMPLE_RATE)
        assertEquals(24000, GeminiLiveClient.OUTPUT_SAMPLE_RATE)
        assertEquals("models/gemini-3.8-live", GeminiLiveClient.normalizedModel("gemini-3.8-live"))
        assertEquals("models/gemini-3.8-live", GeminiLiveClient.normalizedModel("models/gemini-3.8-live"))
    }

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
                    m.containsKey("clientContent") -> webSocket.send(
                        """{"toolCall":{"functionCalls":[{"id":"fc1","name":"open_app","args":{"params":{"app":"com.android.settings"},"final":true}}]}}"""
                    )
                    m.containsKey("toolResponse") -> webSocket.send(
                        """{"toolCall":{"functionCalls":[{"id":"fc2","name":"finish","args":{"params":{"summary":"Settings is open."}}}]}}"""
                    )
                }
            }
        }))
        server.start()
    }

    @After fun down() {
        serverSocket?.close(1000, "test end")
        Thread.sleep(300)
        // MockWebServer may time out waiting for its own websocket thread; that is teardown only.
        runCatching { server.shutdown() }
    }

    private fun client() = GeminiLiveClient(
        OkHttpClient(), TestSchema.schema, TestSchema.validator, PromptBuilder(TestSchema.systemPrompt()),
        { BrainConfig(Provider.GEMINI_LIVE, "models/gemini-3.8-live", "", "live-key", Language.PERSIAN) },
        endpoint = "ws://${server.hostName}:${server.port}/ws",
    )

    private fun next(): JsonObject = received.poll(5, TimeUnit.SECONDS) ?: error("no message from client")

    @Test fun setupToolCallToolResponseRoundTrip() = runBlocking {
        withContext(Dispatchers.IO) {
            val c = client()
            c.connect()
            val req = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/ws?key=live-key", req.path)

            val setup = next()["setup"]!!.jsonObject
            assertEquals("models/gemini-3.8-live", setup["model"]!!.jsonPrimitive.content)
            assertEquals("AUDIO", setup["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
            assertEquals("fa-IR", setup["generationConfig"]!!.jsonObject["speechConfig"]!!.jsonObject["languageCode"]!!.jsonPrimitive.content)
            val decls = setup["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
            assertEquals(61, decls.size)

            // plan -> clientContent -> toolCall
            val a = c.plan("open settings", FakeObserver.obs(), emptyList())
            assertEquals(ActionType.OPEN_APP, a.type)
            assertEquals("fc1", a.callId)
            assertTrue(next().containsKey("clientContent"))

            // next plan sends the outcome back as toolResponse on the same socket
            val b = c.plan("open settings", FakeObserver.obs(), listOf(
                com.jarvis.core.loop.StepRecord(1, "open_app", a.params, null, com.jarvis.core.action.ActionOutcome.ok())
            ))
            assertEquals(ActionType.FINISH, b.type)
            var m = next()
            if (m.containsKey("realtimeInput")) {
                // the observation frame travels on realtimeInput before the toolResponse
                assertEquals("image/jpeg", m["realtimeInput"]!!.jsonObject["video"]!!.jsonObject["mimeType"]!!.jsonPrimitive.content)
                m = next()
            }
            val fr = m["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
            assertEquals("fc1", fr["id"]!!.jsonPrimitive.content)
            assertEquals("open_app", fr["name"]!!.jsonPrimitive.content)
            assertTrue(fr["response"]!!.jsonObject.containsKey("observation"))

            // loop end answers the pending finish call
            c.onLoopEnd(LoopResult(StopReason.DONE, "Settings is open.", 2), "Settings is open.")
            val end = next()["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
            assertEquals("fc2", end["id"]!!.jsonPrimitive.content)
            assertEquals("DONE", end["response"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            c.close()
        }
    }

    @Test fun realtimeInputAudioAndServerContentAudio() = runBlocking {
        withContext(Dispatchers.IO) {
            val c = client()
            c.connect()
            next() // setup
            val pcm = ByteArray(640) { (it % 7).toByte() }
            assertTrue(c.sendAudio(pcm))
            val rt = next()["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
            assertEquals("audio/pcm;rate=16000", rt["mimeType"]!!.jsonPrimitive.content)
            assertEquals(pcm.toList(), Base64.getDecoder().decode(rt["data"]!!.jsonPrimitive.content).toList())

            val out = ByteArray(960) { 3 }
            val got = async { withTimeout(5_000) { c.events.first { it is GeminiLiveClient.LiveEvent.Audio } as GeminiLiveClient.LiveEvent.Audio } }
            Thread.sleep(200)
            serverSocket!!.send("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(out)}"}}]}}}""")
            assertEquals(out.toList(), got.await().pcm24k.toList())
            c.close()
        }
    }

    @Test fun handshakeReportsSetupComplete() = runBlocking {
        withContext(Dispatchers.IO) {
            val r = client().handshake()
            assertTrue(r.detail, r.ok)
            assertTrue(r.detail.contains("setupComplete"))
        }
    }

    @Test fun unreachableSocketIsBrainUnavailable() = runBlocking {
        withContext(Dispatchers.IO) {
            server.shutdown()
            val c = client()
            val done = CompletableDeferred<Throwable?>()
            try { c.connect(); done.complete(null) } catch (e: Throwable) { done.complete(e) }
            assertTrue(done.await() is BrainUnavailableException)
        }
    }

    // ------------------------------------------------------------------ ephemeral token (no key configured)

    @Test fun tokenEndpointAndRequestBody() {
        assertEquals(
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContentConstrained?access_token=auth_tokens%2Fab%2Bc",
            GeminiLiveClient.tokenEndpointUrl("auth_tokens/ab+c"),
        )
        val body = GeminiLiveClient.tokenRequestBody(java.time.Instant.parse("2026-12-11T18:00:00Z"))
        assertEquals(1, body["uses"]!!.jsonPrimitive.content.toInt())
        assertEquals("2026-12-11T18:30:00Z", body["expireTime"]!!.jsonPrimitive.content)
        assertEquals("2026-12-11T18:01:00Z", body["newSessionExpireTime"]!!.jsonPrimitive.content)
    }

    private fun keylessClient(tokenServer: MockWebServer) = GeminiLiveClient(
        OkHttpClient(), TestSchema.schema, TestSchema.validator, PromptBuilder(TestSchema.systemPrompt()),
        { BrainConfig(Provider.GEMINI_LIVE, "models/gemini-3.8-live", "", "", Language.ENGLISH) },
        endpoint = "ws://${server.hostName}:${server.port}/ws",
        tokenEndpoint = "ws://${server.hostName}:${server.port}/ws-token",
        tokenUrl = tokenServer.url("/v1alpha/auth_tokens").toString(),
    )

    @Test fun noKeyMintsEphemeralTokenAndOpensTokenEndpoint() = runBlocking {
        withContext(Dispatchers.IO) {
            val tokens = MockWebServer()
            tokens.enqueue(MockResponse().setBody("""{"name":"auth_tokens/t1"}"""))
            tokens.start()
            try {
                val c = keylessClient(tokens)
                c.connect()
                assertTrue(c.isOpen)
                val mint = tokens.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals("POST", mint.method)
                assertEquals("/v1alpha/auth_tokens", mint.path)
                assertEquals(null, mint.getHeader("x-goog-api-key"))
                val mintBody = Json.parseToJsonElement(mint.body.readUtf8()).jsonObject
                assertEquals("1", mintBody["uses"]!!.jsonPrimitive.content)
                val ws = server.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals("/ws-token?access_token=auth_tokens%2Ft1", ws.path)
                assertTrue(next().containsKey("setup"))
                c.close()
            } finally {
                runCatching { tokens.shutdown() }
            }
        }
    }

    @Test fun failedMintFallsBackToBareEndpoint() = runBlocking {
        withContext(Dispatchers.IO) {
            val tokens = MockWebServer()
            tokens.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"denied"}"""))
            tokens.start()
            try {
                val c = keylessClient(tokens)
                c.connect()
                assertTrue(c.isOpen)
                assertEquals("/ws", server.takeRequest(5, TimeUnit.SECONDS)!!.path)
                c.close()
            } finally {
                runCatching { tokens.shutdown() }
            }
        }
    }
}
