package com.jarvis.core.loop

/** Agent loop limits (spec 6.1, 6.2). Each value is declared exactly once, here. */
object LoopConstants {
    /** Bounded step budget (spec 6.1.4). */
    const val MAX_STEPS = 25

    /** The complete stop-word set (spec 6.1.6). No other word terminates a task. */
    val STOP_WORDS = setOf("بسه", "stop")

    /** Rolling history sent to the model: the last 8 iterations plus the original goal (spec 6.2.4). */
    const val HISTORY_CAP = 8

    /** After this many consecutive failed steps the model is judged unable to recover -> FAILED. */
    const val MAX_CONSECUTIVE_FAILURES = 3

    /** Non-network step time budget: observe + act + verify, excluding the model round-trip (spec 6.4). */
    const val NON_NETWORK_STEP_BUDGET_MS = 150L
}
