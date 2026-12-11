package com.jarvis.app.ui.avatar

import com.jarvis.core.voice.VoiceSession

/** The five avatar states (spec 11.1.2). */
enum class AvatarState {
    IDLE,       // idle / present
    LISTENING,
    THINKING,
    SPEAKING,
    WORKING;

    companion object {
        fun from(s: VoiceSession.State): AvatarState = when (s) {
            VoiceSession.State.IDLE -> IDLE
            VoiceSession.State.LISTENING -> LISTENING
            VoiceSession.State.THINKING -> THINKING
            VoiceSession.State.SPEAKING -> SPEAKING
            VoiceSession.State.WORKING -> WORKING
        }
    }
}

/**
 * Lip-sync (spec 11.1.3): mouth openness from the real playback amplitude envelope.
 * Fast attack, slower release, so syllables read clearly.
 */
class MouthEnvelope(private val attack: Float = 0.55f, private val release: Float = 0.18f) {
    var value: Float = 0f
        private set

    /** @param amplitude RMS of the audio playing now (0..1) */
    fun update(amplitude: Float): Float {
        val target = openness(amplitude)
        val k = if (target > value) attack else release
        value += (target - value) * k
        return value
    }

    companion object {
        /** Maps speech RMS (typically 0.01..0.3) to 0..1 openness. */
        fun openness(amplitude: Float): Float {
            if (amplitude <= 0.008f) return 0f
            return (kotlin.math.sqrt(amplitude.coerceAtMost(0.35f) / 0.35f)).coerceIn(0f, 1f)
        }
    }
}
