package com.jarvis.core.brain

import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Provider
import okhttp3.OkHttpClient

/**
 * Custom OpenAI-compatible provider (NVIDIA NIM and equivalents), spec 7.1 / 7.3.
 * The URL is `{BRAIN_BASE_URL}/chat/completions`: the suffix is appended verbatim and no second
 * `/v1` is ever added, whether or not the base URL already ends in `/v1`.
 * Loads action_schema.json through the shared [ActionSchema].
 */
class CustomClient(
    http: OkHttpClient,
    schema: ActionSchema,
    validator: ActionValidator,
    prompts: PromptBuilder,
    config: () -> BrainConfig,
) : ChatCompletionsClient(http, schema, validator, prompts, config) {
    override val provider = Provider.CUSTOM
    override val sendParallelToolCallsFlag: Boolean = false
    override fun endpoint(cfg: BrainConfig): String = chatCompletionsUrl(cfg.brainBaseUrl)

    companion object {
        const val PATH_SUFFIX = "/chat/completions"

        /** `{BRAIN_BASE_URL}/chat/completions`; only trailing slashes of the base are trimmed. */
        fun chatCompletionsUrl(brainBaseUrl: String): String = brainBaseUrl.trim().trimEnd('/') + PATH_SUFFIX
    }
}
