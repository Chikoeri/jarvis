package com.jarvis.app

import com.jarvis.app.service.SessionBus
import com.jarvis.app.service.SessionControls
import com.jarvis.app.ui.avatar.AvatarState
import com.jarvis.app.ui.avatar.MouthEnvelope
import com.jarvis.core.voice.VoiceSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarAndBubbleTest {

    @Test fun fiveAvatarStatesMapFromTheSession() {
        assertEquals(listOf("IDLE", "LISTENING", "THINKING", "SPEAKING", "WORKING"), AvatarState.entries.map { it.name })
        VoiceSession.State.entries.forEach { assertEquals(it.name, AvatarState.from(it).name) }
        SessionBus.onState(VoiceSession.State.SPEAKING)
        assertEquals(AvatarState.SPEAKING, SessionBus.avatar.value)
    }

    @Test fun mouthFollowsPlaybackAmplitude() {
        assertEquals(0f, MouthEnvelope.openness(0f))
        assertTrue(MouthEnvelope.openness(0.3f) > MouthEnvelope.openness(0.05f))
        val env = MouthEnvelope()
        val opened = (1..10).map { env.update(0.25f) }.last()
        assertTrue(opened > 0.7f)
        val closed = (1..40).map { env.update(0f) }.last()
        assertTrue(closed < 0.01f)
        // the mouth moves with an amplitude pattern, not a fixed loop
        val e2 = MouthEnvelope()
        val trace = listOf(0f, 0.3f, 0.3f, 0f, 0f, 0.2f).map { e2.update(it) }
        assertTrue(trace[2] > trace[0] && trace[4] < trace[2] && trace[5] > trace[4])
    }

    @Test fun bubbleStopButtonCancelsTheTask() {
        var cancelled = 0
        SessionBus.controls = object : SessionControls {
            override fun cancelTask() { cancelled++ }
            override fun endSession() {}
            override fun onSessionEnded() {}
        }
        SessionBus.stopTask()
        assertEquals(1, cancelled)
        SessionBus.controls = null
    }
}
