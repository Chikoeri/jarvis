package com.jarvis.core.brain

import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Provider
import okhttp3.OkHttpClient
import okhttp3.Request

/** OpenRouter over HTTPS POST (spec 7.1). Loads action_schema.json through the shared [ActionSchema]. */
class OpenRouterClient(
    http: OkHttpClient,
    schema: ActionSchema,
    validator: ActionValidator,
    prompts: PromptBuilder,
    config: () -> BrainConfig,
) : ChatCompletionsClient(http, schema, validator, prompts, config) {
    override val provider = Provider.OPENROUTER
    override fun endpoint(cfg: BrainConfig): String = ENDPOINT
    override fun decorate(builder: Request.Builder) {
        builder.header("X-Title", "Jarvis")
    }

    companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
    }
}
