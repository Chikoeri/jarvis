package com.jarvis.core.live

import com.jarvis.core.brain.CustomClient
import com.jarvis.core.brain.GeminiLiveClient
import com.jarvis.core.brain.PromptBuilder
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Language
import com.jarvis.core.config.Provider
import com.jarvis.core.fakes.FakeObserver
import com.jarvis.core.fakes.TestSchema
import com.jarvis.core.loop.LoopResult
import com.jarvis.core.loop.StopReason
import com.jarvis.core.models.ModelCatalog
import com.jarvis.core.models.ModelSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Real calls to real providers. See [LiveNetwork] for how they are enabled and how keys reach them. */
class LiveProvidersTest {

    private val prompts = PromptBuilder(TestSchema.systemPrompt())
    private val catalog get() = ModelCatalog(LiveNetwork.http)

    // ------------------------------------------------------------------ Gemini (key attached on the wire)

    @Test fun geminiModelList() = runBlocking {
        LiveNetwork.requireLive()
        val list = catalog.fetch(ModelSource.GEMINI, "")
        LiveNetwork.report("gemini-list", "${list.models.size} Live models of ${list.totalListed}: ${list.models.take(8).joinToString { it.id }}")
        assertTrue(list.models.any { it.id == GEMINI_MODEL })
    }

    @Test fun geminiLiveSessionWithToolCall() = runBlocking {
        LiveNetwork.requireLive()
        val cfg = BrainConfig(Provider.GEMINI_LIVE, GEMINI_MODEL, "", "", Language.ENGLISH)
        // No key in the config: the client mints an ephemeral token over REST (key attached by the
        // network) and opens the token endpoint with it on the direct socket client.
        val client = GeminiLiveClient(
            LiveNetwork.http, TestSchema.schema, TestSchema.validator, prompts, { cfg },
            liveHttp = LiveNetwork.liveSocketHttp,
        )
        val audioBytes = AtomicInteger()
        val transcript = StringBuilder()
        var turnDone = CompletableDeferred<Unit>()
        val trace = java.util.Collections.synchronizedList(mutableListOf<String>())
        val collector = CoroutineScope(Dispatchers.Default).launch {
            client.events.collect { e ->
                val tag = when (e) {
                    is GeminiLiveClient.LiveEvent.Audio -> "Audio"
                    is GeminiLiveClient.LiveEvent.UnsolicitedToolCall -> "ToolCall(${e.action.name} ${e.action.params})"
                    else -> e.toString()
                }
                if (trace.lastOrNull() != tag) trace += tag
                when (e) {
                    is GeminiLiveClient.LiveEvent.Audio -> audioBytes.addAndGet(e.pcm24k.size)
                    is GeminiLiveClient.LiveEvent.OutputTranscript -> synchronized(transcript) { transcript.append(e.text) }
                    is GeminiLiveClient.LiveEvent.TurnComplete -> turnDone.complete(Unit)
                    else -> {}
                }
            }
        }
        try {
            client.connect()
            assertTrue(client.isOpen)
            LiveNetwork.report("gemini-live", "setupComplete received for $GEMINI_MODEL (ephemeral token endpoint)")
            // 0.5 s of 16 kHz mono PCM16 silence on the realtime audio channel
            val sent = client.sendAudio(ByteArray(16000))
            LiveNetwork.report("gemini-live", "16 kHz PCM chunk sent=$sent")
            client.sendText("[APP] Reply with one short spoken sentence: say hello to the owner.")
            withTimeout(60_000) { turnDone.await() }
            LiveNetwork.report("gemini-live", "text turn: audio=${audioBytes.get()} bytes, transcript=\"${synchronized(transcript) { transcript.toString() }.take(120)}\"")
            LiveNetwork.report("gemini-live", "text turn events: ${trace.toList().take(12)}")
            // The model may answer in native audio or, under the app's tool schema, with a function call
            // such as speak(text); either is a real reply to the turn.
            val toolReply = trace.any { it.startsWith("ToolCall(") }
            assertTrue("model replied to the text turn", audioBytes.get() > 0 || transcript.isNotBlank() || toolReply)

            turnDone = CompletableDeferred()
            // A new goal arrives while the model may still hold a call of its own (e.g. speak) from the
            // text turn: plan() must deliver the goal, and the model must act on it with open_app.
            LiveNetwork.report("gemini-live", "pending call before the goal: ${client.pendingCall?.name ?: "none"}")
            val action = client.plan("Open the Settings app.", FakeObserver.obs(jpeg = null), emptyList())
            LiveNetwork.report("gemini-live", "toolCall: id=${action.callId} ${action.name} params=${action.params} final=${action.final}")
            assertTrue("toolCall carries a call id", !action.callId.isNullOrBlank())
            assertEquals("Open the Settings app. -> open_app", "open_app", action.name)
            assertEquals("com.android.settings", action.str("app"))
            val audioBefore = audioBytes.get()
            turnDone = CompletableDeferred()
            client.onLoopEnd(LoopResult(StopReason.DONE, "Settings is open.", 1), "Settings is open.")
            withTimeout(60_000) { turnDone.await() }
            LiveNetwork.report("gemini-live", "toolResponse sent -> turnComplete, reply audio=${audioBytes.get() - audioBefore} bytes")
        } finally {
            collector.cancel()
            client.close()
        }
    }

    // ------------------------------------------------------------------ NVIDIA via Custom (bearer attached on the wire)

    @Test fun nvidiaModelList() = runBlocking {
        LiveNetwork.requireLive()
        val list = catalog.fetch(ModelSource.CUSTOM, LiveNetwork.PLACEHOLDER_KEY, NVIDIA_BASE)
        LiveNetwork.report("nvidia-list", "${list.models.size} models; has $NVIDIA_MODEL=${list.models.any { it.id == NVIDIA_MODEL }}")
        assertTrue(list.models.isNotEmpty())
    }

    @Test fun nvidiaChatCompletionsWithTools() = runBlocking {
        LiveNetwork.requireLive()
        val cfg = BrainConfig(Provider.CUSTOM, NVIDIA_MODEL, NVIDIA_BASE, LiveNetwork.PLACEHOLDER_KEY, Language.ENGLISH)
        val client = CustomClient(LiveNetwork.http, TestSchema.schema, TestSchema.validator, prompts) { cfg }
        val action = client.plan("Open the Settings app.", FakeObserver.obs(jpeg = null), emptyList())
        LiveNetwork.report("nvidia-chat", "model=$NVIDIA_MODEL tool call: ${action.name} params=${action.params} final=${action.final}")
        assertEquals("open_app", action.name)
        assertEquals("com.android.settings", action.str("app"))
    }

    // ------------------------------------------------------------------ providers without a key here: skipped unless the env key is set

    @Test fun openAiModelList() = runBlocking {
        val key = LiveNetwork.requireEnvKey("JARVIS_LIVE_OPENAI_KEY")
        val list = catalog.fetch(ModelSource.OPENAI, key)
        LiveNetwork.report("openai-list", "${list.models.size} models")
        assertTrue(list.models.isNotEmpty())
    }

    @Test fun openRouterModelList() = runBlocking {
        val key = LiveNetwork.requireEnvKey("JARVIS_LIVE_OPENROUTER_KEY")
        val list = catalog.fetch(ModelSource.OPENROUTER, key)
        LiveNetwork.report("openrouter-list", "${list.models.size} models")
        assertTrue(list.models.isNotEmpty())
    }

    @Test fun elevenLabsModelsAndVoices() = runBlocking {
        val key = LiveNetwork.requireEnvKey("JARVIS_LIVE_ELEVENLABS_KEY")
        val tts = catalog.fetch(ModelSource.ELEVENLABS_TTS, key)
        val voices = catalog.fetch(ModelSource.ELEVENLABS_VOICES, key)
        LiveNetwork.report("elevenlabs", "${tts.models.size} TTS models, ${voices.models.size} voices")
        assertTrue(tts.models.isNotEmpty())
    }

    @Test fun groqAudioApiModelList() = runBlocking {
        val key = LiveNetwork.requireEnvKey("JARVIS_LIVE_GROQ_KEY")
        val list = catalog.fetch(ModelSource.AUDIO_API, key, "https://api.groq.com/openai/v1")
        LiveNetwork.report("groq-list", "${list.models.size} models")
        assertTrue(list.models.isNotEmpty())
    }

    companion object {
        const val GEMINI_MODEL = "models/gemini-3.8-live"
        const val NVIDIA_BASE = "https://integrate.api.nvidia.com/v1"
        const val NVIDIA_MODEL = "nvidia/nemotron-3-ultra-550b-a55b"
    }
}
