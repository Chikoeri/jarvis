package com.jarvis.core.brain

import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.config.Provider
import okhttp3.OkHttpClient

/** OpenAI over HTTPS POST (spec 7.1). Loads action_schema.json through the shared [ActionSchema]. */
class OpenAiClient(
    http: OkHttpClient,
    schema: ActionSchema,
    validator: ActionValidator,
    prompts: PromptBuilder,
    config: () -> BrainConfig,
) : ChatCompletionsClient(http, schema, validator, prompts, config) {
    override val provider = Provider.OPENAI
    override fun endpoint(cfg: BrainConfig): String = ENDPOINT

    companion object {
        const val ENDPOINT = "https://api.openai.com/v1/chat/completions"
    }
}
