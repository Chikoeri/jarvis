package com.jarvis.core.brain

import android.util.Log
import com.jarvis.core.action.Action
import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.action.InvalidActionException
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Provider
import com.jarvis.core.loop.LoopResult
import com.jarvis.core.loop.StepRecord
import com.jarvis.core.observe.Observation
import com.jarvis.core.observe.ObservationNormalizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gemini Live (default brain), spec 7.2. One persistent bidirectional WebSocket per voice session
 * against the BidiGenerateContent endpoint:
 *  - realtimeInput carries microphone audio in, 16 kHz mono PCM;
 *  - serverContent carries native audio out, 24 kHz mono PCM, played directly (no external TTS);
 *  - toolCall / toolResponse carry function calling over the same socket.
 * Function declarations come from the shared action_schema.json via [ActionSchema].
 */
class GeminiLiveClient(
    private val http: OkHttpClient,
    private val schema: ActionSchema,
    private val validator: ActionValidator,
    private val prompts: PromptBuilder,
    private val config: () -> BrainConfig,
    /** The exact Live endpoint of spec 7.1; overridable only so tests can point at a local socket. */
    private val endpoint: String = ENDPOINT,
    private val httpBase: String = HTTP_BASE,
    /** Client for the Live WebSocket only; defaults to [http]. */
    private val liveHttp: OkHttpClient = http,
    /** Live endpoint that takes an ephemeral token (used when no key is configured). */
    private val tokenEndpoint: String = ENDPOINT_TOKEN,
    /** REST endpoint that mints ephemeral tokens. */
    private val tokenUrl: String = TOKEN_URL,
) : BrainProvider {

    init {
        require(schema.assetName == ActionSchema.ASSET_NAME)
    }

    override val provider = Provider.GEMINI_LIVE
    override val speaksLoopResults: Boolean = true

    sealed interface LiveEvent {
        class Audio(val pcm24k: ByteArray) : LiveEvent
        data class InputTranscript(val text: String) : LiveEvent
        data class OutputTranscript(val text: String) : LiveEvent
        data object TurnComplete : LiveEvent
        data object Interrupted : LiveEvent
        data object SetupComplete : LiveEvent
        /** A function call that arrived while no loop was waiting for one: it starts a task. */
        class UnsolicitedToolCall(val action: Action) : LiveEvent
        data class Closed(val reason: String) : LiveEvent
    }

    private sealed interface ToolSignal {
        class Call(val action: Action) : ToolSignal
        class Rejected(val error: InvalidActionException) : ToolSignal
        data object TurnEnded : ToolSignal
        class SocketClosed(val reason: String) : ToolSignal
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val _events = MutableSharedFlow<LiveEvent>(extraBufferCapacity = 512)
    val events: SharedFlow<LiveEvent> = _events

    private val toolSignals = Channel<ToolSignal>(Channel.UNLIMITED)
    private val awaitingPlan = AtomicBoolean(false)

    @Volatile private var socket: WebSocket? = null
    @Volatile private var setupDone: CompletableDeferred<Unit>? = null
    @Volatile private var lastCloseReason: String = ""

    /** The function call the app is executing; its toolResponse is sent on the next plan(). */
    @Volatile var pendingCall: Action? = null
        private set

    /** Lines the app wants spoken while a call is pending; delivered inside the next toolResponse. */
    private val sayQueue = mutableListOf<String>()

    /** An action stashed by the confirmation exchange, returned by the next plan(). */
    @Volatile private var stashed: Action? = null

    /**
     * The goal text the model was last given by plan(). Null when the model acted on its own (an
     * unsolicited function call from the conversation), so the next plan() always delivers its goal.
     */
    @Volatile private var deliveredGoal: String? = null

    val isOpen: Boolean get() = socket != null && setupDone?.isCompleted == true && setupDone?.isCancelled == false

    companion object {
        private const val TAG = "GeminiLive"
        const val ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val HTTP_BASE = "https://generativelanguage.googleapis.com/v1beta/"
        /** Live endpoint authenticated by an ephemeral token: ...BidiGenerateContentConstrained?access_token={TOKEN}. */
        const val ENDPOINT_TOKEN =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContentConstrained"
        /** auth_tokens.create: mints a single-use ephemeral token for one Live session. */
        const val TOKEN_URL = "https://generativelanguage.googleapis.com/v1alpha/auth_tokens"
        private const val TOKEN_SESSION_START_WINDOW_S = 60L
        private const val TOKEN_LIFETIME_S = 30 * 60L
        const val INPUT_SAMPLE_RATE = 16000
        const val OUTPUT_SAMPLE_RATE = 24000
        const val INPUT_MIME = "audio/pcm;rate=16000"
        private const val SETUP_TIMEOUT_MS = 15_000L
        private const val PLAN_TIMEOUT_MS = 90_000L
        private const val MAX_PLAN_ATTEMPTS = 3

        /**
         * wss://...BidiGenerateContent?key={KEY}. A blank key adds no query parameter, for networks
         * that attach the key on the wire themselves.
         */
        fun endpointUrl(key: String, base: String = ENDPOINT): String =
            if (key.isBlank()) base else "$base?key=" + URLEncoder.encode(key, "UTF-8")

        fun tokenEndpointUrl(token: String, base: String = ENDPOINT_TOKEN): String =
            "$base?access_token=" + URLEncoder.encode(token, "UTF-8")

        /** Body of auth_tokens.create: one session, which must start within a minute. */
        fun tokenRequestBody(now: java.time.Instant): JsonObject = buildJsonObject {
            put("uses", 1)
            put("expireTime", now.plusSeconds(TOKEN_LIFETIME_S).toString())
            put("newSessionExpireTime", now.plusSeconds(TOKEN_SESSION_START_WINDOW_S).toString())
        }

        fun normalizedModel(model: String): String = model.trim().let { if (it.startsWith("models/")) it else "models/$it" }
    }

    // ------------------------------------------------------------------ socket lifecycle

    internal fun setupMessage(cfg: BrainConfig): JsonObject = buildJsonObject {
        put("setup", buildJsonObject {
            put("model", normalizedModel(cfg.model))
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                put("speechConfig", buildJsonObject { put("languageCode", cfg.language.locale) })
            })
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", prompts.systemPrompt(cfg.language)) }) })
            })
            put("tools", buildJsonArray {
                add(buildJsonObject { put("functionDeclarations", schema.geminiFunctionDeclarations()) })
            })
            put("inputAudioTranscription", JsonObject(emptyMap()))
            put("outputAudioTranscription", JsonObject(emptyMap()))
        })
    }

    /** Opens the session socket (once per voice session) and waits for setupComplete. */
    suspend fun connect() {
        if (isOpen) return
        val cfg = config()
        val deferred = CompletableDeferred<Unit>()
        setupDone = deferred
        while (toolSignals.tryReceive().isSuccess) { /* drop signals of a previous session */ }
        // With a key: the exact endpoint with ?key= (spec 7.1). Without one (the network attaches the key
        // on the wire): mint an ephemeral token over REST, where the attached key works, and open the
        // token endpoint with it. A failed mint falls back to the bare endpoint.
        var mintError = ""
        val url = if (cfg.apiKey.isNotBlank()) {
            endpointUrl(cfg.apiKey, endpoint)
        } else {
            try {
                tokenEndpointUrl(mintEphemeralToken(cfg), tokenEndpoint)
            } catch (e: IOException) {
                mintError = "ephemeral token: ${e.message.orEmpty()}; "
                endpoint
            }
        }
        lastCloseReason = ""
        val request = Request.Builder().url(url).build()
        socket = liveHttp.newWebSocket(request, Listener(cfg.apiKey, deferred))
        try {
            withTimeout(SETUP_TIMEOUT_MS) { deferred.await() }
        } catch (e: Exception) {
            close()
            throw BrainUnavailableException("Gemini Live handshake failed: $mintError${(lastCloseReason.ifBlank { e.message.orEmpty() }).redact(cfg.apiKey)}", e)
        }
    }

    /** auth_tokens.create over REST; returns the token name ("auth_tokens/..."). Never logged. */
    internal suspend fun mintEphemeralToken(cfg: BrainConfig): String = withContext(Dispatchers.IO) {
        val body = tokenRequestBody(java.time.Instant.now()).toString()
            .toRequestBody("application/json".toMediaType())
        val b = Request.Builder().url(tokenUrl).post(body)
        if (cfg.apiKey.isNotBlank()) b.header("x-goog-api-key", cfg.apiKey)
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}: ${text.take(200).redact(cfg.apiKey)}")
            val name = try {
                (json.parseToJsonElement(text).jsonObject["name"] as? JsonPrimitive)?.contentOrNull
            } catch (e: Exception) { null }
            if (name.isNullOrBlank()) throw IOException("HTTP ${r.code}: no token in response")
            name
        }
    }

    private inner class Listener(private val key: String, private val deferred: CompletableDeferred<Unit>) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(setupMessage(config()).toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text, deferred)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8(), deferred)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            lastCloseReason = "closed $code $reason".redact(key)
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed("closed $code $reason".redact(key), webSocket)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val detail = "failure ${response?.code ?: ""} ${t.message.orEmpty()}".redact(key)
            lastCloseReason = detail
            if (!deferred.isCompleted) deferred.completeExceptionally(IOException(detail))
            closed(detail, webSocket)
        }

        private fun closed(reason: String, ws: WebSocket) {
            if (socket === ws) socket = null
            if (!deferred.isCompleted) deferred.completeExceptionally(IOException(reason))
            toolSignals.trySend(ToolSignal.SocketClosed(reason))
            _events.tryEmit(LiveEvent.Closed(reason))
        }
    }

    private fun handle(text: String, deferred: CompletableDeferred<Unit>) {
        val msg = try { json.parseToJsonElement(text).jsonObject } catch (e: Exception) { return }
        if (msg.containsKey("setupComplete")) {
            deferred.complete(Unit)
            _events.tryEmit(LiveEvent.SetupComplete)
        }
        (msg["serverContent"] as? JsonObject)?.let { sc ->
            (sc["modelTurn"] as? JsonObject)?.get("parts")?.let { parts ->
                (parts as? JsonArray)?.forEach { p ->
                    val inline = (p as? JsonObject)?.get("inlineData") as? JsonObject
                    val data = (inline?.get("data") as? JsonPrimitive)?.contentOrNull
                    if (data != null) _events.tryEmit(LiveEvent.Audio(Base64.getDecoder().decode(data)))
                }
            }
            (sc["inputTranscription"] as? JsonObject)?.get("text")?.let { t ->
                (t as? JsonPrimitive)?.contentOrNull?.let { _events.tryEmit(LiveEvent.InputTranscript(it)) }
            }
            (sc["outputTranscription"] as? JsonObject)?.get("text")?.let { t ->
                (t as? JsonPrimitive)?.contentOrNull?.let { _events.tryEmit(LiveEvent.OutputTranscript(it)) }
            }
            if ((sc["interrupted"] as? JsonPrimitive)?.booleanOrNull == true) _events.tryEmit(LiveEvent.Interrupted)
            if ((sc["turnComplete"] as? JsonPrimitive)?.booleanOrNull == true) {
                _events.tryEmit(LiveEvent.TurnComplete)
                if (awaitingPlan.get()) toolSignals.trySend(ToolSignal.TurnEnded)
            }
        }
        (msg["toolCall"] as? JsonObject)?.get("functionCalls")?.let { calls ->
            // One action per turn: only the first function call is taken; any extra is answered as rejected.
            val list = (calls as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            list.forEachIndexed { index, fc ->
                val id = (fc["id"] as? JsonPrimitive)?.contentOrNull
                val name = (fc["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (index > 0) {
                    sendToolResponse(id, name, buildJsonObject {
                        put("error", "only_one_action_per_turn")
                        put("detail", "Only the first function call of a turn is executed.")
                    })
                    return@forEachIndexed
                }
                try {
                    val action = validator.fromFunctionCall(name, fc["args"], id)
                    if (awaitingPlan.get()) {
                        toolSignals.trySend(ToolSignal.Call(action))
                    } else {
                        pendingCall = action
                        deliveredGoal = null
                        _events.tryEmit(LiveEvent.UnsolicitedToolCall(action))
                    }
                } catch (e: InvalidActionException) {
                    sendToolResponse(id, name, validator.errorReport(e))
                    if (awaitingPlan.get()) toolSignals.trySend(ToolSignal.Rejected(e))
                }
            }
        }
    }

    override fun close() {
        socket?.close(1000, "session end")
        socket = null
        setupDone = null
        pendingCall = null
        stashed = null
        deliveredGoal = null
        synchronized(sayQueue) { sayQueue.clear() }
    }

    // ------------------------------------------------------------------ outbound messages

    private fun send(obj: JsonObject): Boolean = socket?.send(obj.toString()) ?: false

    /** realtimeInput: microphone audio, 16 kHz mono PCM. */
    fun sendAudio(pcm16k: ByteArray, length: Int = pcm16k.size): Boolean = send(buildJsonObject {
        put("realtimeInput", buildJsonObject {
            put("audio", buildJsonObject {
                put("mimeType", INPUT_MIME)
                put("data", Base64.getEncoder().encodeToString(pcm16k.copyOf(length)))
            })
        })
    })

    /** realtimeInput: one screenshot frame, so the model sees the screen on its own channel. */
    fun sendScreenFrame(jpeg: ByteArray): Boolean = send(buildJsonObject {
        put("realtimeInput", buildJsonObject {
            put("video", buildJsonObject {
                put("mimeType", "image/jpeg")
                put("data", Base64.getEncoder().encodeToString(jpeg))
            })
        })
    })

    /** clientContent: a text (and optional image) user turn. */
    fun sendText(text: String, jpeg: ByteArray? = null): Boolean = send(buildJsonObject {
        put("clientContent", buildJsonObject {
            put("turns", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", text) })
                        if (jpeg != null) add(buildJsonObject {
                            put("inlineData", buildJsonObject {
                                put("mimeType", "image/jpeg")
                                put("data", Base64.getEncoder().encodeToString(jpeg))
                            })
                        })
                    })
                })
            })
            put("turnComplete", true)
        })
    })

    /** toolResponse: the structured outcome of one function call. */
    fun sendToolResponse(id: String?, name: String, response: JsonObject): Boolean = send(buildJsonObject {
        put("toolResponse", buildJsonObject {
            put("functionResponses", buildJsonArray {
                add(buildJsonObject {
                    if (id != null) put("id", id)
                    put("name", name)
                    put("response", response)
                })
            })
        })
    })

    /** Speech in Live mode goes through the model's native voice, never through an external TTS. */
    fun say(text: String) {
        if (pendingCall != null) synchronized(sayQueue) { sayQueue += text }
        else sendText("[APP] Say this to the owner now, word for word, then wait silently: \"$text\"")
    }

    private fun drainSayQueue(): List<String> = synchronized(sayQueue) { sayQueue.toList().also { sayQueue.clear() } }

    // ------------------------------------------------------------------ BrainProvider

    override suspend fun plan(goal: String, observation: Observation, history: List<StepRecord>): Action {
        stashed?.let { stashed = null; pendingCall = it; return it }
        if (!isOpen) connect()
        val obsJson = ObservationNormalizer.normalize(observation)
        while (toolSignals.tryReceive().isSuccess) { /* stale */ }
        awaitingPlan.set(true)
        try {
            val pending = pendingCall
            if (pending != null) {
                observation.screenshotJpeg?.let { sendScreenFrame(it) }
                if (!sendToolResponse(pending.callId, pending.name, pendingResponse(pending, goal, history, obsJson))) {
                    throw BrainUnavailableException("Gemini Live socket is not open")
                }
                pendingCall = null
            } else {
                if (!sendText(prompts.planText(goal, history, obsJson), observation.screenshotJpeg)) {
                    throw BrainUnavailableException("Gemini Live socket is not open")
                }
            }
            deliveredGoal = goal
            return awaitAction()
        } finally {
            awaitingPlan.set(false)
        }
    }

    /**
     * The toolResponse that answers the pending call on the next plan(). It always carries the goal.
     * When the goal is not the one the model was last given (the model made a call of its own, e.g.
     * speak, and then the owner asked for something), it is marked new_goal and carries the full plan
     * text, so the model acts on the goal instead of treating the answered call as the end of the turn.
     * The goal rides inside the toolResponse, never as a second clientContent turn, so the model gives
     * exactly one function call back.
     */
    internal fun pendingResponse(pending: Action, goal: String, history: List<StepRecord>, obsJson: String): JsonObject {
        val isNewGoal = goal != deliveredGoal
        return buildJsonObject {
            put("outcome", json.parseToJsonElement(prompts.historyJson(history.lastOrNull())))
            if (isNewGoal) {
                put("status", "done")
                put("new_goal", goal)
                // planText already holds the goal, the history and the observation.
                put("task", prompts.planText(goal, history, obsJson))
            } else {
                put("observation", json.parseToJsonElement(obsJson))
            }
            put("goal", goal)
            val say = drainSayQueue()
            if (say.isNotEmpty()) put("say_to_owner", buildJsonArray { say.forEach { add(JsonPrimitive(it)) } })
            put("next", if (isNewGoal) {
                "Your call ${pending.name} is done. The owner's goal is now: \"$goal\". " +
                    "Work on this goal: call exactly one function for the next step toward it, " +
                    "and call finish only once this goal is actually met on screen."
            } else {
                "Call exactly one function for the next step toward the goal."
            })
        }
    }

    private suspend fun awaitAction(): Action {
        var lastError: InvalidActionException? = null
        repeat(MAX_PLAN_ATTEMPTS) {
            val signal = withTimeoutOrNull(PLAN_TIMEOUT_MS) { toolSignals.receive() }
                ?: throw BrainUnavailableException("Gemini Live did not answer within ${PLAN_TIMEOUT_MS / 1000} s")
            when (signal) {
                is ToolSignal.Call -> {
                    pendingCall = signal.action
                    return signal.action
                }
                is ToolSignal.Rejected -> lastError = signal.error
                is ToolSignal.TurnEnded -> {
                    lastError = InvalidActionException(listOf("$: the turn ended without a function call"))
                    sendText("[APP] {\"error\":\"no_function_call\",\"detail\":\"Respond by calling exactly one function.\"}")
                }
                is ToolSignal.SocketClosed -> throw BrainUnavailableException("Gemini Live closed: ${signal.reason}")
            }
        }
        throw lastError ?: InvalidActionException(listOf("$: no valid function call"))
    }

    override fun stream(goal: String, observation: Observation, history: List<StepRecord>): Flow<String> = flow {
        val action = plan(goal, observation, history)
        emit(buildJsonObject {
            put("action", action.name)
            put("params", action.params)
            put("final", action.final)
        }.toString())
    }

    override suspend fun converse(utterance: String, context: String): Reply {
        // Live replies are native audio; the text of the reply is read from the output transcription.
        if (!isOpen) connect()
        val sb = StringBuilder()
        val done = CompletableDeferred<Unit>()
        val collector = CoroutineScope(Dispatchers.Default).launchCollector(sb, done)
        sendText("$context\n\n$utterance")
        withTimeoutOrNull(30_000) { done.await() }
        collector.cancel()
        return Reply(sb.toString().trim())
    }

    private fun CoroutineScope.launchCollector(sb: StringBuilder, done: CompletableDeferred<Unit>) =
        launch {
            events.collect { e ->
                when (e) {
                    is LiveEvent.OutputTranscript -> sb.append(e.text)
                    is LiveEvent.TurnComplete -> done.complete(Unit)
                    else -> {}
                }
            }
        }

    /**
     * Confirmation in Live mode: the model asks the owner out loud over its native voice, hears the
     * answer on the audio channel, and repeats the identical call only if the owner approved.
     */
    suspend fun confirmOverVoice(question: String): Boolean {
        val pending = pendingCall ?: return false
        while (toolSignals.tryReceive().isSuccess) { }
        awaitingPlan.set(true)
        try {
            sendToolResponse(pending.callId, pending.name, buildJsonObject {
                put("status", "confirmation_required")
                put("say_to_owner", question)
                put("instruction", "Ask the owner this question out loud now and listen to the answer. If the owner approves, call this same function again with identical params. If the owner declines or is unsure, call speak or finish instead.")
            })
            pendingCall = null
            val signal = withTimeoutOrNull(PLAN_TIMEOUT_MS) { toolSignals.receive() } ?: return false
            if (signal !is ToolSignal.Call) return false
            val next = signal.action
            val approved = next.type == pending.type && next.params == pending.params
            if (approved) pendingCall = next else stashed = next
            return approved
        } finally {
            awaitingPlan.set(false)
        }
    }

    override suspend fun onLoopEnd(result: LoopResult, spokenMessage: String) {
        val pending = pendingCall ?: run {
            say(spokenMessage)
            return
        }
        sendToolResponse(pending.callId, pending.name, buildJsonObject {
            put("status", result.reason.name)
            put("say_to_owner", buildJsonArray {
                drainSayQueue().forEach { add(JsonPrimitive(it)) }
                add(JsonPrimitive(spokenMessage))
            })
            put("instruction", "The task loop has ended. Say the say_to_owner lines to the owner now, word for word, then wait for the owner.")
        })
        pendingCall = null
    }

    // ------------------------------------------------------------------ Save & Test Connection

    /** Real HTTP round-trip: models.get for the configured model. */
    override suspend fun testConnection(): ConnectionResult = withContext(Dispatchers.IO) {
        val cfg = config()
        val url = httpBase + normalizedModel(cfg.model)
        val req = Request.Builder().url(url).header("x-goog-api-key", cfg.apiKey).get().build()
        try {
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (r.isSuccessful) ConnectionResult(true, "HTTP ${r.code}: model ${normalizedModel(cfg.model)} found")
                else ConnectionResult(false, "HTTP ${r.code}: ${body.take(200).redact(cfg.apiKey)}")
            }
        } catch (e: IOException) {
            ConnectionResult(false, "network error: ${e.message.orEmpty().redact(cfg.apiKey)}")
        }
    }

    /**
     * Real WebSocket handshake against the Gemini Live endpoint: open, send setup, wait for
     * setupComplete. When [sayText] is given, the model speaks it and the audio goes to [audioSink].
     */
    suspend fun handshake(sayText: String? = null, audioSink: ((ByteArray) -> Unit)? = null): ConnectionResult {
        val probe = GeminiLiveClient(http, schema, validator, prompts, config, endpoint, httpBase, liveHttp, tokenEndpoint, tokenUrl)
        return try {
            probe.connect()
            var spoken = ""
            if (sayText != null && audioSink != null) {
                val done = CompletableDeferred<Unit>()
                val job = CoroutineScope(Dispatchers.Default).launch {
                    probe.events.collect { e ->
                        when (e) {
                            is LiveEvent.Audio -> audioSink(e.pcm24k)
                            is LiveEvent.TurnComplete -> done.complete(Unit)
                            is LiveEvent.Closed -> done.complete(Unit)
                            else -> {}
                        }
                    }
                }
                probe.sendText("[APP] Say this to the owner now, word for word: \"$sayText\"")
                spoken = if (withTimeoutOrNull(20_000) { done.await() } != null) "; spoken reply received" else "; no spoken reply within 20 s"
                job.cancel()
            }
            ConnectionResult(true, "WebSocket handshake OK (setupComplete received)$spoken")
        } catch (e: Exception) {
            Log.w(TAG, "handshake failed")
            ConnectionResult(false, e.message ?: "handshake failed")
        } finally {
            probe.close()
        }
    }

}
