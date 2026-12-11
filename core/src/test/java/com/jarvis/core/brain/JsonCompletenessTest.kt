package com.jarvis.core.brain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonCompletenessTest {
    @Test fun detectsCompleteObjectsStringAware() {
        assertFalse(JsonCompleteness.isCompleteObject(""))
        assertFalse(JsonCompleteness.isCompleteObject("{\"params\":{\"x\":1"))
        assertFalse(JsonCompleteness.isCompleteObject("{\"t\":\"}\""))
        assertTrue(JsonCompleteness.isCompleteObject("{\"t\":\"}\"}"))
        assertTrue(JsonCompleteness.isCompleteObject("{\"params\":{\"x\":1}}"))
    }
}
