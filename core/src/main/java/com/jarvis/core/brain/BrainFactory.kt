package com.jarvis.core.brain

import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Provider
import okhttp3.OkHttpClient

/** Builds the provider selected in Settings. All four share one schema and one validator. */
class BrainFactory(
    private val http: OkHttpClient,
    val schema: ActionSchema,
    val validator: ActionValidator,
    val prompts: PromptBuilder,
) {
    fun create(config: () -> BrainConfig): BrainProvider = when (config().provider) {
        Provider.GEMINI_LIVE -> GeminiLiveClient(http, schema, validator, prompts, config)
        Provider.OPENAI -> OpenAiClient(http, schema, validator, prompts, config)
        Provider.OPENROUTER -> OpenRouterClient(http, schema, validator, prompts, config)
        Provider.CUSTOM -> CustomClient(http, schema, validator, prompts, config)
    }
}
