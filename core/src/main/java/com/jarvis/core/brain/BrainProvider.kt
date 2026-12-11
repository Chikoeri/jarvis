package com.jarvis.core.brain

import com.jarvis.core.action.Action
import com.jarvis.core.config.Provider
import com.jarvis.core.loop.LoopResult
import com.jarvis.core.loop.StepRecord
import com.jarvis.core.observe.Observation
import kotlinx.coroutines.flow.Flow
import java.io.IOException

/**
 * The one internal brain interface (spec 7.3). Four implementations: [GeminiLiveClient],
 * [OpenAiClient], [OpenRouterClient], [CustomClient]. All of them validate through the single
 * ActionValidator against the single action_schema.json.
 */
interface BrainProvider {
    val provider: Provider

    /** plan(goal, observation, history) -> exactly one validated Action. */
    suspend fun plan(goal: String, observation: Observation, history: List<StepRecord>): Action

    /** converse(utterance, context) -> plain reply text, no actions. */
    suspend fun converse(utterance: String, context: String): Reply

    /** Raw incremental action JSON as the provider streams it. */
    fun stream(goal: String, observation: Observation, history: List<StepRecord>): Flow<String>

    /** Real round-trip to the provider for Save & Test Connection. */
    suspend fun testConnection(): ConnectionResult

    /** True when the provider's own voice speaks loop results (Gemini Live native audio). */
    val speaksLoopResults: Boolean get() = false

    /** Called once when a loop ends, so a provider with an open function call can close it. */
    suspend fun onLoopEnd(result: LoopResult, spokenMessage: String) {}

    fun close() {}
}

data class Reply(val text: String)

data class ConnectionResult(val ok: Boolean, val detail: String)

/** The AI could not be reached (network, HTTP error, auth failure). Jarvis says so and stops. */
class BrainUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Removes the API key from any text before it can reach a log, a message or the screen (spec 7.6.2). */
internal fun String.redact(secret: String): String =
    if (secret.length >= 4) replace(secret, "[redacted]") else this
