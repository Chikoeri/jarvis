package com.jarvis.core.loop

/** Stop-word detection over a transcript: a whole-token match against [LoopConstants.STOP_WORDS]. */
object StopWords {
    private val splitter = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun tokens(utterance: String): List<String> =
        utterance.lowercase().split(splitter).filter { it.isNotEmpty() }

    fun containsStopWord(utterance: String): Boolean =
        tokens(utterance).any { it in LoopConstants.STOP_WORDS }
}
