package com.jarvis.core.loop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopWordsTest {
    @Test fun exactlyTwoStopWords() {
        assertTrue(LoopConstants.STOP_WORDS == setOf("بسه", "stop"))
    }

    @Test fun matchesWholeTokensOnly() {
        assertTrue(StopWords.containsStopWord("stop"))
        assertTrue(StopWords.containsStopWord("Stop!"))
        assertTrue(StopWords.containsStopWord("okay stop now"))
        assertTrue(StopWords.containsStopWord("بسه"))
        assertTrue(StopWords.containsStopWord("دیگه بسه."))
        assertFalse(StopWords.containsStopWord("bus stops here"))
        assertFalse(StopWords.containsStopWord("stopwatch"))
        assertFalse(StopWords.containsStopWord("بسته"))
        assertFalse(StopWords.containsStopWord("cancel"))
        assertFalse(StopWords.containsStopWord(""))
    }
}
