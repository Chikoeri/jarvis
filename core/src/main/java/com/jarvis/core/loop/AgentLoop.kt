package com.jarvis.core.loop

import com.jarvis.core.action.Action
import com.jarvis.core.action.ActionOutcome
import com.jarvis.core.action.ActionType
import com.jarvis.core.action.InvalidActionException
import com.jarvis.core.brain.BrainProvider
import com.jarvis.core.brain.BrainUnavailableException
import com.jarvis.core.guard.Confirmer
import com.jarvis.core.guard.DestructiveActionGuard
import com.jarvis.core.observe.Observation
import com.jarvis.core.observe.ObservationDelta
import com.jarvis.core.observe.ObservationNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The agent loop (spec 6): observe -> plan -> act -> verify, one action per iteration, a fresh
 * observation after every state-changing action, at most [LoopConstants.MAX_STEPS] steps, and five
 * honestly reported stop conditions ([StopReason]).
 */
class AgentLoop(
    private val brain: BrainProvider,
    private val observer: ScreenObserver,
    private val runner: ActionRunner,
    private val speaker: Speaker,
    private val messages: LoopMessages,
    private val guard: DestructiveActionGuard = DestructiveActionGuard(),
    private val confirmer: Confirmer = Confirmer { false },
    private val listener: LoopListener = object : LoopListener {},
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    val stepLog = StepLog()

    private val cancelled = AtomicBoolean(false)
    @Volatile private var work: Deferred<LoopResult>? = null
    @Volatile private var stepsTaken = 0
    @Volatile private var lastAction: String? = null
    @Volatile private var lastOk: Boolean? = null

    val isRunning: Boolean get() = work?.isActive == true

    /** Cancels the current task; the loop ends with [StopReason.CANCELLED]. */
    fun cancel() {
        cancelled.set(true)
        work?.cancel(CancellationException("cancelled by owner"))
    }

    /** Feeds every transcript heard during a task. A stop word cancels the task. Returns true if it did. */
    fun onUserUtterance(text: String): Boolean {
        if (StopWords.containsStopWord(text)) {
            cancel()
            return true
        }
        return false
    }

    suspend fun run(goal: String, initialAction: Action? = null): LoopResult = coroutineScope {
        cancelled.set(false)
        stepsTaken = 0
        lastAction = null
        lastOk = null
        val job = async { body(goal, initialAction) }
        work = job
        try {
            job.await()
        } catch (e: CancellationException) {
            if (cancelled.get()) end(StopReason.CANCELLED, messages.cancelled(progress()))
            else throw e
        } finally {
            work = null
        }
    }

    private fun progress(): String = messages.stepProgress(stepsTaken, lastAction, lastOk)

    private var secureAnnounced = false

    /** FLAG_SECURE / black-frame handling (spec 6.3.2): drop the frame, announce once, use tree text. */
    private fun prepare(o: Observation): Observation {
        if (!o.secure && !o.screenshotBlack) return o
        if (!secureAnnounced) {
            secureAnnounced = true
            speaker.say(messages.secureScreen())
        }
        return o.copy(screenshotJpeg = null)
    }

    private fun record(history: ArrayDeque<StepRecord>, rec: StepRecord) {
        history.addLast(rec)
        while (history.size > LoopConstants.HISTORY_CAP) history.removeFirst()
    }

    private suspend fun body(goal: String, initialAction: Action?): LoopResult {
        secureAnnounced = false
        val history = ArrayDeque<StepRecord>()
        var consecutiveFailures = 0
        var pending: Action? = initialAction
        var obs: Observation
        try {
            obs = prepare(observer.observe())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return end(StopReason.FAILED, messages.failed("screen observation failed: ${e.message}"))
        }

        for (step in 1..LoopConstants.MAX_STEPS) {
            stepsTaken = step
            listener.onStep(step, "planning")

            // A protected (FLAG_SECURE / black) surface that also exposes no interface text cannot be
            // worked from accessibility either: it is handed over to the owner (spec 6.3.3).
            if ((obs.secure || obs.screenshotBlack) && obs.nodes.none(ObservationNormalizer::isInformative)) {
                return end(StopReason.NEEDS_USER, messages.handOver(messages.secureScreen()))
            }

            // ---- plan: exactly one action from the model
            val tModel = clock()
            val action: Action = pending ?: try {
                brain.plan(goal, obs, history.toList())
            } catch (e: InvalidActionException) {
                record(history, StepRecord(step, e.rawName, null, null,
                    ActionOutcome.fail("schema_validation_failed: " + e.errors.joinToString("; "))))
                consecutiveFailures++
                lastAction = e.rawName; lastOk = false
                if (consecutiveFailures >= LoopConstants.MAX_CONSECUTIVE_FAILURES) {
                    return end(StopReason.FAILED, messages.failed("the model's replies kept failing schema validation"))
                }
                continue
            } catch (e: BrainUnavailableException) {
                return end(StopReason.FAILED, messages.brainUnreachable(e.message.orEmpty()))
            }
            val modelMs = clock() - tModel
            pending = null
            lastAction = action.name

            // ---- terminal actions decided by the model
            when (action.type) {
                ActionType.FINISH -> {
                    if (obs.errorDialog) {
                        // Verification disagrees: never a success sentence next to an error dialog.
                        record(history, StepRecord(step, action.name, action.params, action.expect, ActionOutcome.fail(messages.finishRejected())))
                        consecutiveFailures++
                        lastOk = false
                        if (consecutiveFailures >= LoopConstants.MAX_CONSECUTIVE_FAILURES) {
                            return end(StopReason.FAILED, messages.failed("an error dialog is on screen"))
                        }
                        continue
                    }
                    return end(StopReason.DONE, messages.done(action.str("summary")), endSession = action.bool("end_session") == true)
                }
                ActionType.ASK_USER -> {
                    val q = action.str("question").orEmpty()
                    return end(StopReason.NEEDS_USER, messages.needsUser(q), question = q)
                }
                ActionType.PAUSE_FOR_USER -> {
                    val msg = action.str("message").orEmpty()
                    val spoken = when (action.str("reason")) {
                        "otp" -> messages.otpWait(msg)          // OTP entry is always manual: halt here.
                        "payment" -> messages.paymentWait(msg)  // Payment confirmation is always manual: halt here.
                        else -> messages.handOver(msg)          // CAPTCHA / security screen / blocked surface.
                    }
                    return end(StopReason.NEEDS_USER, spoken, question = msg)
                }
                else -> {}
            }

            // ---- the one remaining confirmation: irreversible destructive actions
            if (guard.requiresConfirmation(action)) {
                val approved = confirmer.confirm(messages.confirmDestructive(guard.describe(action)))
                if (!approved) {
                    record(history, StepRecord(step, action.name, action.params, action.expect, ActionOutcome.fail("owner did not confirm; action not executed")))
                    speaker.say(messages.declined())
                    lastOk = false
                    continue
                }
            }

            // ---- act
            listener.onStep(step, action.name)
            val tAct = clock()
            var outcome = try {
                runner.execute(action)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ActionOutcome.fail("${action.name} threw ${e.javaClass.simpleName}: ${e.message}")
            }

            // ---- verify: re-observe after every state-changing action (passive ones skip it)
            val newObs: Observation = if (action.type.passive) {
                outcome.observation?.let { prepare(it) } ?: obs
            } else {
                try {
                    prepare(observer.observe())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    outcome = ActionOutcome.fail("verification observation failed: ${e.message}")
                    obs
                }
            }
            if (!action.type.passive) {
                outcome = outcome.copy(delta = ObservationDelta.between(obs, newObs))
                if (outcome.ok && newObs.errorDialog) {
                    // Success suppression: a step that reports success while an error dialog is on screen is a failure.
                    outcome = outcome.copy(ok = false, error = "error dialog visible after ${action.name}")
                }
            }
            val nonNetworkMs = clock() - tAct
            stepLog.add(StepLog.Entry(step, action.name, outcome.ok, outcome.error, nonNetworkMs, modelMs, StepLog.heapUsedMb()))
            listener.onAction(step, action, outcome)
            obs = newObs
            lastOk = outcome.ok
            record(history, StepRecord(step, action.name, action.params, action.expect, outcome))

            if (outcome.ok) consecutiveFailures = 0 else consecutiveFailures++

            // ---- single-step fast path: the model declared this action final and verification agrees
            if (action.final && outcome.ok && (!action.type.passive || action.type == ActionType.SPEAK)) {
                return end(StopReason.DONE, messages.done(action.expect))
            }
            if (consecutiveFailures >= LoopConstants.MAX_CONSECUTIVE_FAILURES) {
                return end(StopReason.FAILED, messages.failed(outcome.error ?: "repeated failures"))
            }
        }
        return end(StopReason.MAX_STEPS, messages.maxSteps(progress()))
    }

    /** Reports the stop condition out loud and returns the result. */
    private suspend fun end(
        reason: StopReason,
        message: String,
        endSession: Boolean = false,
        question: String? = null,
    ): LoopResult = withContext(NonCancellable) {
        val result = LoopResult(reason, message, stepsTaken, endSession, question)
        listener.onStep(stepsTaken, reason.name)
        brain.onLoopEnd(result, message)
        // Gemini Live speaks the result in its native voice; every other provider uses the Speaker.
        if (!brain.speaksLoopResults) speaker.sayAndWait(message)
        listener.onFinished(result)
        result
    }
}
