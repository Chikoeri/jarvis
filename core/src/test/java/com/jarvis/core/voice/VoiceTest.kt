package com.jarvis.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTest {

    @Test fun captureConstants() {
        assertEquals(16000, AudioCapture.SAMPLE_RATE)
        assertEquals(700L, AudioCapture.END_OF_UTTERANCE_SILENCE_MS)
        assertEquals(20_000L, VoiceSession.SESSION_SILENCE_TIMEOUT_MS)
    }

    @Test fun vadEndsUtteranceAfter700msOfSilence() {
        val vad = Vad()
        repeat(20) { assertEquals(Vad.Event.NONE, vad.process(0.002f)) }
        var started = false
        repeat(10) { if (vad.process(0.2f) == Vad.Event.SPEECH_START) started = true }
        assertTrue(started)
        var framesToEnd = 0
        while (true) {
            framesToEnd++
            if (vad.process(0.002f) == Vad.Event.END_OF_UTTERANCE) break
            assertTrue(framesToEnd < 100)
        }
        assertEquals(700 / AudioCapture.FRAME_MS, framesToEnd)
    }

    @Test fun shortPausesDoNotEndTheUtterance() {
        val vad = Vad()
        repeat(5) { vad.process(0.2f) }
        repeat(30) { assertFalse(vad.process(0.002f) == Vad.Event.END_OF_UTTERANCE) } // 600 ms
        vad.process(0.2f)
        repeat(30) { assertFalse(vad.process(0.002f) == Vad.Event.END_OF_UTTERANCE) }
    }

    @Test fun bargeInFiresOnRealSpeechOnly() {
        val b = BargeInDetector()
        // Jarvis's own voice leaking through: mic level tracks the playback level -> never fires
        repeat(100) { assertFalse(b.process(micRms = 0.09f, playbackRms = 0.08f, playing = true)) }
        // ambient noise below the threshold -> never fires
        repeat(100) { assertFalse(b.process(micRms = 0.03f, playbackRms = 0.0f, playing = true)) }
        // real speech above threshold and well above the speaker tail -> fires after 160 ms
        var fired = -1
        for (i in 1..20) if (b.process(micRms = 0.25f, playbackRms = 0.05f, playing = true)) { fired = i; break }
        assertEquals(BargeInDetector.BARGE_IN_MIN_FRAMES, fired)
        // nothing playing -> no barge-in
        repeat(20) { assertFalse(b.process(0.5f, 0f, playing = false)) }
        assertEquals(0.06f, BargeInDetector.BARGE_IN_THRESHOLD)
    }

    @Test fun wavRoundTripAndStreamingHeaderParse() {
        val pcm = ByteArray(3200) { it.toByte() }
        val wav = Pcm.wav(pcm, 16000)
        val h = Pcm.parseWavHeader(wav)
        assertNotNull(h)
        assertEquals(16000, h!!.sampleRate)
        assertEquals(44, h.dataOffset)
        assertEquals(null, Pcm.parseWavHeader(wav, 20))
    }

    @Test fun rmsOfSilenceAndFullScale() {
        assertEquals(0f, Pcm.rms(ByteArray(640)))
        val loud = ByteArray(640).also { for (i in it.indices step 2) { it[i] = 0xff.toByte(); it[i + 1] = 0x7f } }
        assertTrue(Pcm.rms(loud) > 0.99f)
    }

    @Test fun voiceEndpointsFollowSettings() {
        assertEquals("https://api.groq.com/openai/v1/audio/transcriptions", VoiceEndpoints.customTranscriptions("https://api.groq.com/openai/v1"))
        assertEquals("https://api.groq.com/openai/v1/audio/speech", VoiceEndpoints.customSpeech("https://api.groq.com/openai/v1/"))
        assertEquals("https://api.elevenlabs.io/v1/text-to-speech/21m00Tcm4TlvDq8ikWAM/stream?output_format=pcm_16000", VoiceEndpoints.elevenLabsTtsStream("21m00Tcm4TlvDq8ikWAM"))
    }
}
