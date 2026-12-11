package com.jarvis.core.brain

import android.content.Context
import com.jarvis.core.config.Language
import com.jarvis.core.loop.LoopConstants
import com.jarvis.core.loop.StepRecord
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Builds model input. The system prompt itself lives only in the asset system_prompt.txt (spec 7.7).
 */
class PromptBuilder(private val systemPromptText: String) {

    private val json = Json { encodeDefaults = false; explicitNulls = false }

    fun systemPrompt(language: Language): String =
        systemPromptText.trimEnd() + "\n\nLANGUAGE\nSpeak and write to the owner in ${language.label} (${language.locale})."

    /** Compact rolling history: never more than [LoopConstants.HISTORY_CAP] records, plus the goal. */
    fun planText(goal: String, history: List<StepRecord>, observationJson: String): String {
        val recent = history.takeLast(LoopConstants.HISTORY_CAP)
        return buildString {
            append("GOAL: ").append(goal).append('\n')
            append("HISTORY (last ").append(recent.size).append(" of at most ").append(LoopConstants.HISTORY_CAP).append(" steps):\n")
            if (recent.isEmpty()) append("[]\n") else recent.forEach { append(json.encodeToString(it)).append('\n') }
            append("OBSERVATION:\n").append(observationJson).append('\n')
            append("Reply with exactly one function call.")
        }
    }

    fun historyJson(record: StepRecord?): String = record?.let { json.encodeToString(it) } ?: "null"

    companion object {
        const val ASSET_NAME = "system_prompt.txt"

        fun load(context: Context): PromptBuilder =
            PromptBuilder(context.assets.open(ASSET_NAME).use { it.readBytes().toString(Charsets.UTF_8) })
    }
}
