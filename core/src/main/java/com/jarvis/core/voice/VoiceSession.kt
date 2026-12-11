package com.jarvis.core.voice

import com.jarvis.core.brain.BrainFactory
import com.jarvis.core.brain.BrainProvider
import com.jarvis.core.brain.GeminiLiveClient
import com.jarvis.core.brain.HttpClients
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Provider
import com.jarvis.core.config.VoiceConfig
import com.jarvis.core.guard.Confirmer
import com.jarvis.core.loop.ActionRunner
import com.jarvis.core.loop.AgentLoop
import com.jarvis.core.loop.LoopListener
import com.jarvis.core.loop.LoopMessages
import com.jarvis.core.loop.LoopResult
import com.jarvis.core.loop.ScreenObserver
import com.jarvis.core.loop.Speaker
import com.jarvis.core.loop.StopReason
import com.jarvis.core.loop.StopWords
import com.jarvis.core.root.RootShell
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient

/**
 * One on-demand voice session (spec 8.5). Started by the Quick Settings tile, the assistant gesture,
 * the floating avatar or the main screen; it opens the microphone only for its own lifetime.
 *
 * Gemini Live branch: captured PCM goes to realtimeInput, reply audio comes from serverContent and is
 * played directly; the backup TTS client is never constructed on this branch.
 * Backup branch: utterance -> SttClient -> brain -> reply -> TtsClient (streamed playback).
 *
 * Session ends: stop words cancel the current task; a spoken goodbye (model's finish with
 * end_session) ends the session; [SESSION_SILENCE_TIMEOUT_MS] of silence ends the session.
 */
class VoiceSession(
    private val brainFactory: BrainFactory,
    private val brainConfig: () -> BrainConfig,
    private val voiceConfig: () -> VoiceConfig,
    private val observer: ScreenObserver,
    private val runnerFactory: (speaker: Speaker, mic: MicTap) -> ActionRunner,
    private val root: RootShell,
    private val ui: Ui,
    private val http: OkHttpClient = HttpClients.shared,
) {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING, WORKING }
    enum class EndReason { GOODBYE, SILENCE, STOPPED, ERROR }

    /** Everything the interface shows: avatar state, chat lines, live step status. */
    interface Ui {
        fun onState(state: State)
        fun onUserText(text: String)
        fun onJarvisText(text: String)
        fun onStep(status: String?)
        fun onTaskRunning(running: Boolean)
        fun onEnded(reason: EndReason, detail: String)
    }

    companion object {
        /** 20 seconds of silence ends the session. */
        const val SESSION_SILENCE_TIMEOUT_MS = 20_000L
        private const val CONFIRM_ANSWER_TIMEOUT_MS = 15_000L
        private const val MAX_STT_FAILURES = 3
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val capture = AudioCapture()
    val player = AudioPlayer()
    private val bargeIn = BargeInDetector()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var loop: AgentLoop? = null
    @Volatile private var activeBrain: BrainProvider? = null
    @Volatile private var ended = false
    @Volatile private var lastActivityMs = System.currentTimeMillis()

    val isTaskRunning: Boolean get() = loop?.isRunning == true

    /** Amplitude of the audio playing right now, for the avatar's mouth. */
    fun playbackAmplitude(): Float = player.amplitude

    fun start(): Job = scope.launch {
        if (!capture.start()) {
            finish(EndReason.ERROR, "microphone unavailable")
            return@launch
        }
        root.resetSession()
        root.probe()
        when (brainConfig().provider) {
            Provider.GEMINI_LIVE -> runLive()
            else -> runBackup()
        }
    }

    /** Stop button / stop word: cancels the current task with CANCELLED. */
    fun cancelTask() {
        player.stopNow()
        loop?.cancel()
    }

    fun stop() {
        loop?.cancel()
        scope.launch { finish(EndReason.STOPPED, "stopped") }
    }

    private fun touch() { lastActivityMs = System.currentTimeMillis() }

    private fun loopListener() = object : LoopListener {
        override fun onStep(step: Int, status: String) {
            ui.onStep("${step}: $status")
        }
    }

    private suspend fun runTask(
        brain: BrainProvider,
        speaker: Speaker,
        confirmer: Confirmer,
        goal: String,
        initial: com.jarvis.core.action.Action? = null,
    ): LoopResult {
        val messages = LoopMessages(brainConfig().language)
        val l = AgentLoop(
            brain = brain,
            observer = observer,
            runner = runnerFactory(speaker, capture),
            speaker = speaker,
            messages = messages,
            confirmer = confirmer,
            listener = loopListener(),
        )
        loop = l
        ui.onTaskRunning(true)
        ui.onState(State.WORKING)
        try {
            return l.run(goal, initial)
        } finally {
            loop = null
            ui.onTaskRunning(false)
            ui.onStep(null)
            touch()
        }
    }

    // ================================================================== backup voice engine branch

    private inner class TtsSpeaker(private val tts: TtsClient) : Speaker {
        private val queue = Channel<Pair<String, CompletableDeferred<Unit>?>>(Channel.UNLIMITED)

        init {
            scope.launch {
                for ((text, done) in queue) {
                    ui.onJarvisText(text)
                    ui.onState(State.SPEAKING)
                    runCatching { tts.speak(text) }.onFailure { ui.onJarvisText("[voice error] ${it.message}") }
                    done?.complete(Unit)
                    touch()
                    ui.onState(if (isTaskRunning) State.WORKING else State.LISTENING)
                }
            }
        }

        override fun say(text: String) { queue.trySend(text to null) }

        override suspend fun sayAndWait(text: String) {
            val d = CompletableDeferred<Unit>()
            queue.trySend(text to d)
            d.await()
        }
    }

    private suspend fun runBackup() {
        val brain = brainFactory.create(brainConfig)
        activeBrain = brain
        val stt = SttClient(http, voiceConfig)
        val tts = TtsClient(http, voiceConfig, player)
        val speaker = TtsSpeaker(tts)
        var awaitingAnswer: CompletableDeferred<String>? = null
        val bargeInListener: (ByteArray, Float) -> Unit = { _, rms ->
            if (bargeIn.process(rms, player.amplitude, player.isPlaying)) {
                player.stopNow()
            }
        }
        capture.addFrameListener(bargeInListener)
        val messages = LoopMessages(brainConfig().language)

        val confirmer = Confirmer { question ->
            speaker.sayAndWait(question)
            val d = CompletableDeferred<String>()
            awaitingAnswer = d
            val answer = withTimeoutOrNull(CONFIRM_ANSWER_TIMEOUT_MS) { d.await() }
            awaitingAnswer = null
            if (answer.isNullOrBlank()) return@Confirmer false
            val reply = runCatching {
                brain.converse(
                    "CONFIRMATION_CHECK\nQuestion: $question\nOwner's reply: $answer",
                    brainFactory.prompts.systemPrompt(brainConfig().language),
                ).text
            }.getOrNull() ?: return@Confirmer false
            parseConfirmed(reply)
        }

        // Listen during the whole session; frames are ignored while Jarvis speaks unless barge-in fired.
        val acceptFrame: () -> Boolean = { !player.isPlaying }

        speaker.sayAndWait(greeting())
        var followUp: String? = null
        var sttFailures = 0
        while (scope.isActive && !ended) {
            ui.onState(State.LISTENING)
            val pcm = capture.nextUtterance(SESSION_SILENCE_TIMEOUT_MS, acceptFrame)
            if (pcm == null) {
                finish(EndReason.SILENCE, "20 s of silence")
                return
            }
            touch()
            ui.onState(State.THINKING)
            val text = try {
                stt.transcribe(pcm).also { sttFailures = 0 }
            } catch (e: Exception) {
                sttFailures++
                speaker.sayAndWait(messages.failed(e.message ?: "speech-to-text failed"))
                if (sttFailures >= MAX_STT_FAILURES) { finish(EndReason.ERROR, e.message ?: "speech-to-text failed"); return }
                continue
            }
            if (text.isBlank()) continue
            ui.onUserText(text)
            if (StopWords.containsStopWord(text)) {
                // No task is running at this point; nothing else to stop.
                speaker.sayAndWait(messages.cancelled(""))
                followUp = null
                continue
            }
            val goal = followUp?.let { "$it\nOwner's answer: $text" } ?: text

            // During the task: every utterance is checked for a stop word or delivered as a confirmation answer.
            val monitor = scope.launch {
                while (isActive) {
                    val p = capture.nextUtterance(Long.MAX_VALUE / 4, acceptFrame) ?: continue
                    val t = runCatching { stt.transcribe(p) }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
                    ui.onUserText(t)
                    touch()
                    val l = loop
                    if (l != null && l.onUserUtterance(t)) { player.stopNow(); continue }
                    awaitingAnswer?.complete(t)
                }
            }
            val result = try {
                runTask(brain, speaker, confirmer, goal)
            } finally {
                monitor.cancel()
            }
            followUp = if (result.reason == StopReason.NEEDS_USER) "Previous goal: $goal\nYou said to the owner: ${result.question ?: result.message}" else null
            if (result.endSession) {
                finish(EndReason.GOODBYE, result.message)
                return
            }
        }
    }

    internal fun parseConfirmed(reply: String): Boolean {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return false
        return runCatching {
            (json.parseToJsonElement(reply.substring(start, end + 1)).jsonObject["confirmed"] as? JsonPrimitive)?.booleanOrNull
        }.getOrNull() == true
    }

    // ================================================================== Gemini Live branch

    private inner class LiveSpeaker(private val live: GeminiLiveClient) : Speaker {
        override fun say(text: String) {
            ui.onJarvisText(text)
            live.say(text)
        }

        override suspend fun sayAndWait(text: String) {
            ui.onJarvisText(text)
            val done = CompletableDeferred<Unit>()
            val job = scope.launch {
                live.events.collect { if (it is GeminiLiveClient.LiveEvent.TurnComplete) done.complete(Unit) }
            }
            live.say(text)
            withTimeoutOrNull(20_000) { done.await() }
            job.cancel()
        }
    }

    private suspend fun runLive() {
        val live = brainFactory.create(brainConfig) as GeminiLiveClient
        activeBrain = live
        try {
            live.connect()
        } catch (e: Exception) {
            // Without the socket there is no voice on this branch: the error is shown on screen.
            ui.onJarvisText(LoopMessages(brainConfig().language).brainUnreachable(e.message.orEmpty()))
            finish(EndReason.ERROR, e.message ?: "Gemini Live unreachable")
            return
        }
        val speaker = LiveSpeaker(live)
        val confirmer = Confirmer { q -> live.confirmOverVoice(q) }
        val heard = StringBuilder()
        val said = StringBuilder()
        var lastUtterance = ""

        // Microphone -> realtimeInput (16 kHz PCM), plus local VAD for the silence timer and barge-in.
        val vad = Vad()
        val micListener: (ByteArray, Float) -> Unit = { pcm, rms ->
            live.sendAudio(pcm)
            if (vad.process(rms) != Vad.Event.NONE) touch()
            if (bargeIn.process(rms, player.amplitude, player.isPlaying)) player.stopNow()
        }
        capture.addFrameListener(micListener)

        val events = scope.launch {
            live.events.collect { e ->
                when (e) {
                    is GeminiLiveClient.LiveEvent.Audio -> {
                        // serverContent native audio, 24 kHz mono PCM, played directly.
                        player.begin(GeminiLiveClient.OUTPUT_SAMPLE_RATE)
                        player.write(e.pcm24k)
                        ui.onState(State.SPEAKING)
                        touch()
                    }
                    is GeminiLiveClient.LiveEvent.InputTranscript -> {
                        heard.append(e.text)
                        touch()
                        if (StopWords.containsStopWord(heard.toString())) {
                            player.stopNow()
                            loop?.onUserUtterance(heard.toString())
                        }
                    }
                    is GeminiLiveClient.LiveEvent.OutputTranscript -> said.append(e.text)
                    is GeminiLiveClient.LiveEvent.Interrupted -> player.stopNow()
                    is GeminiLiveClient.LiveEvent.TurnComplete -> {
                        if (heard.isNotBlank()) { lastUtterance = heard.toString().trim(); ui.onUserText(lastUtterance); heard.clear() }
                        if (said.isNotBlank()) { ui.onJarvisText(said.toString().trim()); said.clear() }
                        ui.onState(if (isTaskRunning) State.WORKING else State.LISTENING)
                    }
                    is GeminiLiveClient.LiveEvent.UnsolicitedToolCall -> {
                        if (isTaskRunning) {
                            live.sendToolResponse(e.action.callId, e.action.name, kotlinx.serialization.json.buildJsonObject {
                                put("error", JsonPrimitive("busy"))
                                put("detail", JsonPrimitive("A task is already running; one action at a time."))
                            })
                        } else {
                            val goal = (heard.toString().trim().ifBlank { lastUtterance }).ifBlank { "(spoken request in the conversation)" }
                            if (heard.isNotBlank()) { lastUtterance = heard.toString().trim(); ui.onUserText(lastUtterance); heard.clear() }
                            scope.launch {
                                val result = runTask(live, speaker, confirmer, goal, e.action)
                                if (result.endSession) finish(EndReason.GOODBYE, result.message)
                            }
                        }
                    }
                    is GeminiLiveClient.LiveEvent.Closed -> if (!ended) finish(EndReason.ERROR, "Gemini Live closed: ${e.reason}")
                    else -> {}
                }
            }
        }

        live.sendText("[APP] The owner just started a voice session. Greet them in one short sentence in ${brainConfig().language.label} and listen.")
        ui.onState(State.LISTENING)
        touch()
        while (scope.isActive && !ended) {
            delay(500)
            val idle = !isTaskRunning && !player.isPlaying
            if (idle && System.currentTimeMillis() - lastActivityMs >= SESSION_SILENCE_TIMEOUT_MS) {
                finish(EndReason.SILENCE, "20 s of silence")
            }
        }
        events.cancel()
    }

    private fun greeting(): String =
        if (brainConfig().language == com.jarvis.core.config.Language.PERSIAN) "سلام، گوش می‌دهم." else "Hi, I'm listening."

    @Synchronized
    private fun markEnded(): Boolean {
        if (ended) return false
        ended = true
        return true
    }

    private fun finish(reason: EndReason, detail: String) {
        if (!markEnded()) return
        loop?.cancel()
        capture.stop()
        player.release()
        // The Gemini Live socket is closed on session end and reopened on the next activation.
        activeBrain?.close()
        activeBrain = null
        ui.onState(State.IDLE)
        ui.onEnded(reason, detail)
        scope.launch {
            delay(50)
            scope.cancel()
        }
    }
}
