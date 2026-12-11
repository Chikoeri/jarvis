package com.jarvis.core.fakes

import com.jarvis.core.action.Action
import com.jarvis.core.action.ActionOutcome
import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.brain.BrainProvider
import com.jarvis.core.brain.ConnectionResult
import com.jarvis.core.brain.Reply
import com.jarvis.core.config.Provider
import com.jarvis.core.loop.ActionRunner
import com.jarvis.core.loop.ScreenObserver
import com.jarvis.core.loop.Speaker
import com.jarvis.core.loop.StepRecord
import com.jarvis.core.observe.Observation
import com.jarvis.core.observe.UiNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File

/** Test-only fakes. Nothing here is part of the app. */
object TestSchema {
    val file: File = listOf("src/main/assets/action_schema.json", "core/src/main/assets/action_schema.json")
        .map(::File).first { it.exists() }
    val schema: ActionSchema by lazy { ActionSchema.fromString(file.readText()) }
    val validator: ActionValidator by lazy { ActionValidator(schema) }
    fun systemPrompt(): String = File(file.parentFile, "system_prompt.txt").readText()

    fun action(json: String): Action = validator.parse(json)
}

class FakeBrain(private val script: (call: Int, goal: String, obs: Observation, history: List<StepRecord>) -> Action) : BrainProvider {
    override val provider = Provider.CUSTOM
    var planCalls = 0
    val seenObservations = mutableListOf<Observation>()
    val seenHistories = mutableListOf<List<StepRecord>>()
    var ended: Pair<com.jarvis.core.loop.LoopResult, String>? = null

    override suspend fun plan(goal: String, observation: Observation, history: List<StepRecord>): Action {
        val n = planCalls++
        seenObservations += observation
        seenHistories += history
        return script(n, goal, observation, history)
    }

    override suspend fun converse(utterance: String, context: String) = Reply("")
    override fun stream(goal: String, observation: Observation, history: List<StepRecord>): Flow<String> = emptyFlow()
    override suspend fun testConnection() = ConnectionResult(true, "fake")
    override suspend fun onLoopEnd(result: com.jarvis.core.loop.LoopResult, spokenMessage: String) { ended = result to spokenMessage }
}

class FakeObserver(var next: () -> Observation = { obs() }) : ScreenObserver {
    var calls = 0
    override suspend fun observe(): Observation { calls++; return next() }

    companion object {
        fun node(id: Int, text: String? = null, desc: String? = null, hint: String? = null, b: List<Int> = listOf(0, 0, 100, 100),
                 c: Boolean = false, e: Boolean = false, s: Boolean = false, parent: Int = -1, cls: String? = null, viewId: String? = null) =
            UiNode(id = id, parent = parent, text = text, desc = desc, hint = hint, cls = cls, viewId = viewId, b = b, c = c, e = e, s = s)

        fun obs(pkg: String = "com.example", nodes: List<UiNode> = listOf(node(0, "Hello", c = true)), secure: Boolean = false,
                jpeg: ByteArray? = byteArrayOf(1, 2, 3), black: Boolean = false, errorDialog: Boolean = false) =
            Observation(pkg, null, nodes, secure, jpeg, black, errorDialog, null, screenWidth = 1080, screenHeight = 2340)
    }
}

class FakeRunner(var handler: suspend (Action) -> ActionOutcome = { ActionOutcome.ok() }) : ActionRunner {
    val executed = mutableListOf<Action>()
    override suspend fun execute(action: Action): ActionOutcome { executed += action; return handler(action) }
}

class FakeSpeaker : Speaker {
    val said = mutableListOf<String>()
    val waited = mutableListOf<String>()
    override fun say(text: String) { said += text }
    override suspend fun sayAndWait(text: String) { waited += text }
}
