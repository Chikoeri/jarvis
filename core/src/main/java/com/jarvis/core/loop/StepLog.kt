package com.jarvis.core.loop

import android.util.Log

/** Per-step log with the non-network timing of observe + act + verify (spec 6.4). */
class StepLog {
    data class Entry(
        val step: Int,
        val action: String?,
        val ok: Boolean,
        val error: String?,
        val nonNetworkMs: Long,
        val modelMs: Long,
        val heapUsedMb: Long,
    ) {
        val overBudget: Boolean get() = nonNetworkMs > LoopConstants.NON_NETWORK_STEP_BUDGET_MS
    }

    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun add(entry: Entry) {
        entries += entry
        Log.i(TAG, "step=${entry.step} action=${entry.action} ok=${entry.ok} nonNetworkMs=${entry.nonNetworkMs} " +
            "modelMs=${entry.modelMs} heapMb=${entry.heapUsedMb}" + (if (entry.overBudget) " OVER_BUDGET" else "") +
            (entry.error?.let { " error=${it.take(120)}" } ?: ""))
    }

    @Synchronized
    fun all(): List<Entry> = entries.toList()

    companion object {
        private const val TAG = "JarvisStep"

        fun heapUsedMb(): Long {
            val rt = Runtime.getRuntime()
            return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        }
    }
}
