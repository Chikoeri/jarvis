package com.jarvis.core.voice

/**
 * Barge-in (spec 8.4): while Jarvis speaks, real user speech above a calibrated threshold, and
 * clearly above the speaker tail that echo cancellation leaves, stops playback. Jarvis's own voice,
 * echo and ambient noise below the threshold never trigger it.
 */
class BargeInDetector(
    private val threshold: Float = BARGE_IN_THRESHOLD,
    private val echoTailRatio: Float = ECHO_TAIL_RATIO,
    private val minFrames: Int = BARGE_IN_MIN_FRAMES,
) {
    private var run = 0

    /**
     * @param micRms RMS of the echo-cancelled microphone frame (0..1)
     * @param playbackRms RMS of the audio currently leaving the speaker (0..1)
     * @return true exactly once when barge-in fires
     */
    fun process(micRms: Float, playbackRms: Float, playing: Boolean): Boolean {
        if (!playing) {
            run = 0
            return false
        }
        val speech = micRms >= threshold && micRms >= playbackRms * echoTailRatio
        run = if (speech) run + 1 else 0
        if (run >= minFrames) {
            run = 0
            return true
        }
        return false
    }

    companion object {
        /** Calibrated mic RMS (full scale = 1.0) that real speech near the phone exceeds. */
        const val BARGE_IN_THRESHOLD = 0.06f
        /** Mic level must exceed the playback level by this factor to rule out the speaker tail. */
        const val ECHO_TAIL_RATIO = 1.6f
        /** Consecutive 20 ms frames required (160 ms) so clicks and short noises do not fire. */
        const val BARGE_IN_MIN_FRAMES = 8
    }
}
