package com.jarvis.core.loop

import com.jarvis.core.action.ActionOutcome
import com.jarvis.core.action.ActionType
import com.jarvis.core.action.InvalidActionException
import com.jarvis.core.brain.BrainUnavailableException
import com.jarvis.core.config.Language
import com.jarvis.core.fakes.FakeBrain
import com.jarvis.core.fakes.FakeObserver
import com.jarvis.core.fakes.FakeObserver.Companion.node
import com.jarvis.core.fakes.FakeObserver.Companion.obs
import com.jarvis.core.fakes.FakeRunner
import com.jarvis.core.fakes.FakeSpeaker
import com.jarvis.core.fakes.TestSchema.action
import com.jarvis.core.guard.Confirmer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopTest {

    private val messages = LoopMessages(Language.ENGLISH)

    private fun loop(
        brain: FakeBrain,
        observer: FakeObserver = FakeObserver(),
        runner: FakeRunner = FakeRunner(),
        speaker: FakeSpeaker = FakeSpeaker(),
        confirmer: Confirmer = Confirmer { false },
    ) = AgentLoop(brain, observer, runner, speaker, messages, confirmer = confirmer)

    @Test fun maxStepsConstantIs25AndIsEnforced() = runTest {
        assertEquals(25, LoopConstants.MAX_STEPS)
        val brain = FakeBrain { i, _, _, _ -> action("""{"action":"tap_xy","params":{"x":$i,"y":1}}""") }
        val runner = FakeRunner()
        val speaker = FakeSpeaker()
        val r = loop(brain, runner = runner, speaker = speaker).run("loop forever")
        assertEquals(StopReason.MAX_STEPS, r.reason)
        assertEquals(25, brain.planCalls)
        assertEquals(25, runner.executed.size)
        assertTrue(speaker.waited.single().contains("25 steps"))
    }

    @Test fun doneWhenModelFinishesAndScreenAgrees() = runTest {
        val speaker = FakeSpeaker()
        val brain = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"tap_text","params":{"text":"Hello"}}""")
            else action("""{"action":"finish","params":{"summary":"All set."}}""")
        }
        val r = loop(brain, speaker = speaker).run("tap hello")
        assertEquals(StopReason.DONE, r.reason)
        assertEquals("All set.", r.message)
        assertEquals(listOf("All set."), speaker.waited)
    }

    @Test fun singleStepFastPathIsOneRoundTripPlusOneVerification() = runTest {
        val observer = FakeObserver()
        val runner = FakeRunner()
        val brain = FakeBrain { _, _, _, _ -> action("""{"action":"open_app","params":{"app":"com.android.settings"},"final":true,"expect":"Settings is open"}""") }
        val r = loop(brain, observer, runner).run("open settings")
        assertEquals(StopReason.DONE, r.reason)
        assertEquals("one model round-trip", 1, brain.planCalls)
        assertEquals("initial observation + one verification observation", 2, observer.calls)
        assertEquals(1, runner.executed.size)
        assertEquals(1, r.steps)
    }

    @Test fun fastPathDoesNotClaimSuccessWhenVerificationShowsErrorDialog() = runTest {
        var n = 0
        val observer = FakeObserver { obs(errorDialog = n++ > 0) }
        val brain = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"open_app","params":{"app":"x"},"final":true}""")
            else action("""{"action":"ask_user","params":{"question":"The app crashed. Try again?"}}""")
        }
        val r = loop(brain, observer).run("open x")
        assertEquals(StopReason.NEEDS_USER, r.reason)
        assertEquals(2, brain.planCalls)
        val rec = brain.seenHistories[1].last()
        assertFalse(rec.outcome.ok)
        assertTrue(rec.outcome.error!!.contains("error dialog"))
    }

    @Test fun finishIsSuppressedWhileErrorDialogIsOnScreen() = runTest {
        val observer = FakeObserver { obs(errorDialog = true) }
        val speaker = FakeSpeaker()
        val brain = FakeBrain { _, _, _, _ -> action("""{"action":"finish","params":{"summary":"Message sent!"}}""") }
        val r = loop(brain, observer, speaker = speaker).run("send it")
        assertEquals(StopReason.FAILED, r.reason)
        assertTrue(speaker.waited.none { it.contains("Message sent!") })
        assertTrue(brain.seenHistories[1].last().outcome.error!!.startsWith("finish rejected"))
    }

    @Test fun okOutcomeWithErrorDialogIsRecordedAsFailure() = runTest {
        var n = 0
        val observer = FakeObserver { obs(errorDialog = n++ == 1) }
        val brain = FakeBrain { i, _, _, _ ->
            when (i) {
                0 -> action("""{"action":"tap_text","params":{"text":"Hello"}}""")
                1 -> action("""{"action":"back","params":{}}""")
                else -> action("""{"action":"finish","params":{"summary":"done"}}""")
            }
        }
        val r = loop(brain, observer).run("g")
        assertEquals(StopReason.DONE, r.reason)
        val first = brain.seenHistories[1].first()
        assertFalse(first.outcome.ok)
        assertTrue(first.outcome.delta!!.errorDialog)
    }

    @Test fun needsUserForQuestionAndOtpAndPayment() = runTest {
        val s1 = FakeSpeaker()
        val q = loop(FakeBrain { _, _, _, _ -> action("""{"action":"ask_user","params":{"question":"Which Ali?"}}""") }, speaker = s1).run("call ali")
        assertEquals(StopReason.NEEDS_USER, q.reason)
        assertEquals(listOf("Which Ali?"), s1.waited)

        val s2 = FakeSpeaker()
        val otp = loop(FakeBrain { _, _, _, _ -> action("""{"action":"pause_for_user","params":{"reason":"otp","message":"Enter the SMS code."}}""") }, speaker = s2).run("log in")
        assertEquals(StopReason.NEEDS_USER, otp.reason)
        assertTrue(s2.waited.single().contains("one-time code"))
        assertTrue(s2.waited.single().contains("waiting for you to enter it yourself"))

        val s3 = FakeSpeaker()
        val pay = loop(FakeBrain { _, _, _, _ -> action("""{"action":"pause_for_user","params":{"reason":"payment","message":"Confirm 10 USD."}}""") }, speaker = s3).run("buy")
        assertEquals(StopReason.NEEDS_USER, pay.reason)
        assertTrue(s3.waited.single().contains("payment confirmation"))
    }

    @Test fun otpPauseNeverExecutesAnything() = runTest {
        val runner = FakeRunner()
        loop(FakeBrain { _, _, _, _ -> action("""{"action":"pause_for_user","params":{"reason":"otp","message":"code"}}""") }, runner = runner).run("x")
        assertTrue(runner.executed.isEmpty())
    }

    @Test fun failedWhenBrainUnreachableAndItIsSpoken() = runTest {
        val speaker = FakeSpeaker()
        val runner = FakeRunner()
        val r = loop(FakeBrain { _, _, _, _ -> throw BrainUnavailableException("HTTP 503") }, runner = runner, speaker = speaker).run("x")
        assertEquals(StopReason.FAILED, r.reason)
        assertTrue(speaker.waited.single().startsWith("I can't reach the AI"))
        assertTrue("no local fallback ran", runner.executed.isEmpty())
    }

    @Test fun failedAfterRepeatedStepFailures() = runTest {
        val runner = FakeRunner { ActionOutcome.fail("nothing matched") }
        val r = loop(FakeBrain { _, _, _, _ -> action("""{"action":"tap_text","params":{"text":"Nope"}}""") }, runner = runner).run("x")
        assertEquals(StopReason.FAILED, r.reason)
        assertEquals(LoopConstants.MAX_CONSECUTIVE_FAILURES, runner.executed.size)
    }

    @Test fun invalidModelOutputIsRejectedAndReportedNotExecuted() = runTest {
        val runner = FakeRunner()
        val brain = FakeBrain { i, _, _, _ ->
            if (i < 2) throw InvalidActionException(listOf("$.params: missing required 'x'"), rawName = "tap_xy")
            action("""{"action":"finish","params":{"summary":"ok"}}""")
        }
        val r = loop(brain, runner = runner).run("x")
        assertEquals(StopReason.DONE, r.reason)
        assertTrue(runner.executed.isEmpty())
        assertTrue(brain.seenHistories[2].all { it.outcome.error!!.startsWith("schema_validation_failed") })
    }

    @Test fun cancelledByStopWordWhileActing() = runTest {
        for (word in listOf("stop", "بسه", "STOP please", "خب بسه دیگه")) {
            val started = CompletableDeferred<Unit>()
            val runner = FakeRunner { started.complete(Unit); awaitCancellation() }
            val speaker = FakeSpeaker()
            val l = loop(FakeBrain { _, _, _, _ -> action("""{"action":"tap_xy","params":{"x":1,"y":1}}""") }, runner = runner, speaker = speaker)
            val job = async { l.run("long task") }
            started.await()
            assertTrue(l.onUserUtterance(word))
            val r = job.await()
            assertEquals(word, StopReason.CANCELLED, r.reason)
            assertTrue(speaker.waited.single().startsWith("Okay, stopped."))
        }
    }

    @Test fun otherWordsDoNotCancel() {
        val l = loop(FakeBrain { _, _, _, _ -> action("""{"action":"back","params":{}}""") })
        for (w in listOf("stopwatch", "unstoppable", "بسته", "wait", "cancel", "enough", "نه")) assertFalse(w, l.onUserUtterance(w))
        assertEquals(setOf("بسه", "stop"), LoopConstants.STOP_WORDS)
    }

    @Test fun cancelFromBubbleStopButton() = runTest {
        val started = CompletableDeferred<Unit>()
        val l = loop(FakeBrain { _, _, _, _ -> action("""{"action":"wait","params":{"ms":100}}""") }, runner = FakeRunner { started.complete(Unit); awaitCancellation() })
        val job = async { l.run("x") }
        started.await()
        l.cancel()
        assertEquals(StopReason.CANCELLED, job.await().reason)
    }

    @Test fun historyIsCappedAtLastEightIterations() = runTest {
        assertEquals(8, LoopConstants.HISTORY_CAP)
        val brain = FakeBrain { i, _, _, _ ->
            if (i < 12) action("""{"action":"tap_xy","params":{"x":$i,"y":0}}""") else action("""{"action":"finish","params":{"summary":"ok"}}""")
        }
        loop(brain).run("g")
        assertTrue(brain.seenHistories.all { it.size <= 8 })
        val last = brain.seenHistories[12]
        assertEquals(8, last.size)
        assertEquals((5..12).toList(), last.map { it.step })
    }

    @Test fun flagSecureFrameIsNeverSentAndIsAnnounced() = runTest {
        val observer = FakeObserver { obs(secure = true, jpeg = byteArrayOf(0, 0, 0)) }
        val speaker = FakeSpeaker()
        val brain = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"tap_text","params":{"text":"Hello"}}""") else action("""{"action":"finish","params":{"summary":"ok"}}""")
        }
        val r = loop(brain, observer, speaker = speaker).run("g")
        assertEquals(StopReason.DONE, r.reason)
        brain.seenObservations.forEach { assertNull("protected frame must not be sent", it.screenshotJpeg) }
        assertEquals("announced once", 1, speaker.said.count { it.contains("protected") })
    }

    @Test fun allBlackCaptureIsTreatedAsProtected() = runTest {
        val observer = FakeObserver { obs(black = true, jpeg = ByteArray(10)) }
        val speaker = FakeSpeaker()
        val brain = FakeBrain { _, _, _, _ -> action("""{"action":"finish","params":{"summary":"ok"}}""") }
        loop(brain, observer, speaker = speaker).run("g")
        assertNull(brain.seenObservations.single().screenshotJpeg)
        assertTrue(speaker.said.any { it.contains("protected") })
    }

    @Test fun protectedSurfaceWithoutInterfaceTextIsHandedOver() = runTest {
        val observer = FakeObserver { obs(secure = true, nodes = listOf(node(0))) }
        val brain = FakeBrain { _, _, _, _ -> action("""{"action":"back","params":{}}""") }
        val r = loop(brain, observer).run("g")
        assertEquals(StopReason.NEEDS_USER, r.reason)
        assertEquals(0, brain.planCalls)
    }

    @Test fun passiveActionsSkipTheVerificationObservation() = runTest {
        val observer = FakeObserver()
        val brain = FakeBrain { i, _, _, _ ->
            when (i) {
                0 -> action("""{"action":"get_battery","params":{}}""")
                1 -> action("""{"action":"speak","params":{"text":"hi"}}""")
                else -> action("""{"action":"finish","params":{"summary":"ok"}}""")
            }
        }
        loop(brain, observer).run("g")
        assertEquals("only the initial observation", 1, observer.calls)
    }

    @Test fun destructiveActionNeedsOneSpokenConfirmation() = runTest {
        val asked = mutableListOf<String>()
        val runnerNo = FakeRunner()
        val brainNo = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"delete_file","params":{"path":"/sdcard/a.txt"}}""") else action("""{"action":"finish","params":{"summary":"kept"}}""")
        }
        loop(brainNo, runner = runnerNo, confirmer = Confirmer { q -> asked += q; false }).run("delete a")
        assertTrue(runnerNo.executed.none { it.type == ActionType.DELETE_FILE })
        assertEquals(1, asked.size)
        assertTrue(asked.single().contains("/sdcard/a.txt"))

        val runnerYes = FakeRunner()
        val brainYes = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"delete_file","params":{"path":"/sdcard/a.txt"}}""") else action("""{"action":"finish","params":{"summary":"deleted"}}""")
        }
        loop(brainYes, runner = runnerYes, confirmer = Confirmer { true }).run("delete a")
        assertEquals(ActionType.DELETE_FILE, runnerYes.executed.single().type)
    }

    @Test fun nonDestructiveActionsAreNeverConfirmed() = runTest {
        var asked = 0
        val brain = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"shell_root","params":{"command":"ls /data"}}""") else action("""{"action":"finish","params":{"summary":"ok"}}""")
        }
        val runner = FakeRunner()
        loop(brain, runner = runner, confirmer = Confirmer { asked++; false }).run("g")
        assertEquals(0, asked)
        assertEquals(1, runner.executed.size)
    }

    @Test fun everyStopReasonIsReportedOutLoud() = runTest {
        // DONE, NEEDS_USER, MAX_STEPS, FAILED are covered above via speaker.waited; CANCELLED via cancelledByStopWordWhileActing.
        assertEquals(listOf("DONE", "NEEDS_USER", "MAX_STEPS", "FAILED", "CANCELLED"), StopReason.entries.map { it.name })
        yield()
    }

    @Test fun nonNetworkStepTimeIsLogged() = runTest {
        val brain = FakeBrain { i, _, _, _ ->
            if (i == 0) action("""{"action":"tap_xy","params":{"x":1,"y":1}}""") else action("""{"action":"finish","params":{"summary":"ok"}}""")
        }
        val l = loop(brain)
        l.run("g")
        val e = l.stepLog.all().single()
        assertEquals("tap_xy", e.action)
        assertTrue("fake step must be well under 150 ms, was ${e.nonNetworkMs}", e.nonNetworkMs < LoopConstants.NON_NETWORK_STEP_BUDGET_MS)
        println("STEP_LOG step=${e.step} action=${e.action} nonNetworkMs=${e.nonNetworkMs} heapMb=${e.heapUsedMb}")
    }
}
