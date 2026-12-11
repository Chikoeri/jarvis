package com.jarvis.core.loop

import com.jarvis.core.action.Action
import com.jarvis.core.action.ActionOutcome
import com.jarvis.core.observe.Observation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** The five stop conditions (spec 6.1.5). */
enum class StopReason { DONE, NEEDS_USER, MAX_STEPS, FAILED, CANCELLED }

data class LoopResult(
    val reason: StopReason,
    val message: String,
    val steps: Int,
    /** The model asked to end the voice session (owner said goodbye). */
    val endSession: Boolean = false,
    /** For NEEDS_USER: the question or hand-over reason that was spoken. */
    val question: String? = null,
)

/** One iteration as it is remembered in the rolling history. */
@Serializable
data class StepRecord(
    val step: Int,
    val action: String?,
    val params: JsonObject? = null,
    val expect: String? = null,
    val outcome: ActionOutcome,
)

/** The loop's eyes: captures a full observation (interface tree + flags + screenshot). */
fun interface ScreenObserver {
    suspend fun observe(): Observation
}

/** The loop's hands: executes exactly one validated action. */
fun interface ActionRunner {
    suspend fun execute(action: Action): ActionOutcome
}

/** Speech output. [say] queues and returns at once so speech never serializes with screen capture. */
interface Speaker {
    fun say(text: String)
    suspend fun sayAndWait(text: String)
}

/** Live step status for the avatar bubble and the chat screen. */
interface LoopListener {
    fun onStep(step: Int, status: String) {}
    fun onAction(step: Int, action: Action, outcome: ActionOutcome) {}
    fun onFinished(result: LoopResult) {}
}
