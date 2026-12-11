package com.jarvis.core.voice

/**
 * Energy-based voice activity detection / endpointer. Speech starts after a few frames clearly
 * above the adaptive noise floor; the utterance ends after [silenceMs] of continuous silence
 * (AudioCapture.END_OF_UTTERANCE_SILENCE_MS = 700 ms).
 */
class Vad(
    private val frameMs: Int = AudioCapture.FRAME_MS,
    private val silenceMs: Long = AudioCapture.END_OF_UTTERANCE_SILENCE_MS,
    private val startFrames: Int = 3,
    private val minSpeechRms: Float = 0.015f,
    private val floorFactor: Float = 3.0f,
) {
    enum class Event { NONE, SPEECH_START, SPEECH, END_OF_UTTERANCE }

    var noiseFloor: Float = 0.004f
        private set
    var speaking: Boolean = false
        private set
    private var loudRun = 0
    private var silentMs = 0L

    fun threshold(): Float = maxOf(minSpeechRms, noiseFloor * floorFactor)

    fun isSpeechFrame(rms: Float): Boolean = rms >= threshold()

    fun process(rms: Float): Event {
        val loud = isSpeechFrame(rms)
        if (!speaking) {
            if (!loud) noiseFloor = (noiseFloor * 0.95f + rms * 0.05f).coerceIn(0.001f, 0.05f)
            loudRun = if (loud) loudRun + 1 else 0
            if (loudRun >= startFrames) {
                speaking = true
                silentMs = 0
                return Event.SPEECH_START
            }
            return Event.NONE
        }
        if (loud) silentMs = 0 else silentMs += frameMs
        if (silentMs >= silenceMs) {
            speaking = false
            loudRun = 0
            silentMs = 0
            return Event.END_OF_UTTERANCE
        }
        return Event.SPEECH
    }

    fun reset() {
        speaking = false
        loudRun = 0
        silentMs = 0
    }
}
