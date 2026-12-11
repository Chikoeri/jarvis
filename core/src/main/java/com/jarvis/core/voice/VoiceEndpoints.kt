package com.jarvis.core.voice

/** Endpoints of the backup voice engine providers (spec 8.2, 8.3). */
object VoiceEndpoints {
    const val ELEVENLABS_STT = "https://api.elevenlabs.io/v1/speech-to-text"
    private const val ELEVENLABS_TTS_BASE = "https://api.elevenlabs.io/v1/text-to-speech/"
    const val ELEVENLABS_PCM_FORMAT = "pcm_16000"
    const val ELEVENLABS_PCM_RATE = 16000

    fun elevenLabsTtsStream(voiceId: String): String =
        ELEVENLABS_TTS_BASE + voiceId.trim() + "/stream?output_format=" + ELEVENLABS_PCM_FORMAT

    /** `{Voice Base URL}/audio/transcriptions` (OpenAI-compatible audio API, e.g. Groq). */
    fun customTranscriptions(voiceBaseUrl: String): String = voiceBaseUrl.trim().trimEnd('/') + "/audio/transcriptions"

    /** `{Voice Base URL}/audio/speech`. */
    fun customSpeech(voiceBaseUrl: String): String = voiceBaseUrl.trim().trimEnd('/') + "/audio/speech"
}
