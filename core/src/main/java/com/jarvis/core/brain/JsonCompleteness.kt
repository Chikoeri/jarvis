package com.jarvis.core.brain

/** Tells whether streamed text already holds one complete top-level JSON object (string-aware). */
object JsonCompleteness {
    fun isCompleteObject(text: String): Boolean {
        var depth = 0
        var inString = false
        var escape = false
        var started = false
        for (ch in text) {
            if (inString) {
                when {
                    escape -> escape = false
                    ch == '\\' -> escape = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> { depth++; started = true }
                '}' -> { depth--; if (started && depth == 0) return true }
            }
        }
        return false
    }
}
