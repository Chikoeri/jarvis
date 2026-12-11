package com.jarvis.core.brain

import com.jarvis.core.action.Action
import com.jarvis.core.action.ActionSchema
import com.jarvis.core.action.ActionValidator
import com.jarvis.core.action.InvalidActionException
import com.jarvis.core.config.BrainConfig
import com.jarvis.core.loop.StepRecord
import com.jarvis.core.observe.Observation
import com.jarvis.core.observe.ObservationNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

/**
 * Shared HTTPS client for the three OpenAI-compatible providers (OpenAI, OpenRouter, Custom).
 * Function calling through `tools`; token streaming (SSE) with early parse as soon as one
 * complete action object has arrived (spec 6.2.3).
 */
abstract class ChatCompletionsClient(
    protected val http: OkHttpClient,
    protected val schema: ActionSchema,
    protected val validator: ActionValidator,
    protected val prompts: PromptBuilder,
    protected val config: () -> BrainConfig,
) : BrainProvider {

    init {
        // Every provider validates against the one schema file, core/src/main/assets/action_schema.json.
        require(schema.assetName == ActionSchema.ASSET_NAME)
    }

    /** Full chat/completions URL for this provider. */
    abstract fun endpoint(cfg: BrainConfig): String

    protected open fun decorate(builder: Request.Builder) {}

    /** Whether to send `parallel_tool_calls: false` (not every compatible server accepts it). */
    protected open val sendParallelToolCallsFlag: Boolean = true

    protected val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /** One streamed piece of the single tool call. */
    data class ToolCallChunk(val id: String?, val name: String?, val argumentsFragment: String, val text: String)

    private data class Acc(val id: String? = null, val name: String? = null, val args: String = "", val text: String = "", val chunks: Int = 0) {
        val complete: Boolean get() = name != null && JsonCompleteness.isCompleteObject(args)
    }

    protected fun request(cfg: BrainConfig, body: JsonObject): Request {
        val b = Request.Builder()
            .url(endpoint(cfg))
            .header("Authorization", "Bearer ${cfg.apiKey}")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonType))
        decorate(b)
        return b.build()
    }

    internal fun planBody(cfg: BrainConfig, goal: String, observation: Observation, history: List<StepRecord>, stream: Boolean): JsonObject {
        val obsJson = ObservationNormalizer.normalize(observation)
        val userContent = buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", prompts.planText(goal, history, obsJson))
            })
            observation.screenshotJpeg?.let { jpeg ->
                add(buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject {
                        put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg))
                    })
                })
            }
        }
        return buildJsonObject {
            put("model", cfg.model)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", prompts.systemPrompt(cfg.language)) })
                add(buildJsonObject { put("role", "user"); put("content", userContent) })
            })
            put("tools", schema.chatCompletionsTools())
            put("tool_choice", "required")
            if (sendParallelToolCallsFlag) put("parallel_tool_calls", false)
            put("temperature", 0.2)
            put("stream", stream)
        }
    }

    /** Streams the single tool call as it arrives. Falls back to a whole JSON body if the server does not stream. */
    fun streamToolCall(goal: String, observation: Observation, history: List<StepRecord>): Flow<ToolCallChunk> = flow {
        val cfg = config()
        val call = http.newCall(request(cfg, planBody(cfg, goal, observation, history, stream = true)))
        val response = try {
            call.execute()
        } catch (e: IOException) {
            throw BrainUnavailableException("network error: ${e.message.orEmpty().redact(cfg.apiKey)}", e)
        }
        try {
            if (!response.isSuccessful) {
                val snippet = response.body?.string().orEmpty().take(300).redact(cfg.apiKey)
                throw BrainUnavailableException("HTTP ${response.code}: $snippet")
            }
            val body = response.body ?: throw BrainUnavailableException("empty response body")
            val type = response.header("Content-Type").orEmpty()
            if (type.contains("text/event-stream")) {
                val source = body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue
                    val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    parseDelta(obj)?.let { emit(it) }
                }
            } else {
                val obj = json.parseToJsonElement(body.string()).jsonObject
                parseMessage(obj)?.let { emit(it) }
            }
        } finally {
            response.close()
        }
    }.flowOn(Dispatchers.IO)

    private fun parseDelta(obj: JsonObject): ToolCallChunk? {
        val choice = (obj["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return null
        val delta = choice["delta"] as? JsonObject ?: return null
        val text = (delta["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val tc = (delta["tool_calls"] as? JsonArray)?.map { it.jsonObject }?.firstOrNull { tcObj ->
            ((tcObj["index"] as? JsonPrimitive)?.intOrNull ?: 0) == 0
        }
        if (tc == null) return if (text.isNotEmpty()) ToolCallChunk(null, null, "", text) else null
        val fn = tc["function"] as? JsonObject
        return ToolCallChunk(
            id = (tc["id"] as? JsonPrimitive)?.contentOrNull,
            name = (fn?.get("name") as? JsonPrimitive)?.contentOrNull,
            argumentsFragment = (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull.orEmpty(),
            text = text,
        )
    }

    private fun parseMessage(obj: JsonObject): ToolCallChunk? {
        val msg = (obj["choices"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("message") as? JsonObject ?: return null
        val text = (msg["content"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val tc = (msg["tool_calls"] as? JsonArray)?.firstOrNull()?.jsonObject
            ?: return ToolCallChunk(null, null, "", text)
        val fn = tc["function"]?.jsonObject
        return ToolCallChunk(
            id = (tc["id"] as? JsonPrimitive)?.contentOrNull,
            name = (fn?.get("name") as? JsonPrimitive)?.contentOrNull,
            argumentsFragment = (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull.orEmpty(),
            text = text,
        )
    }

    override fun stream(goal: String, observation: Observation, history: List<StepRecord>): Flow<String> =
        streamToolCall(goal, observation, history).map { it.argumentsFragment }

    override suspend fun plan(goal: String, observation: Observation, history: List<StepRecord>): Action {
        var last = Acc()
        val acc = try {
            streamToolCall(goal, observation, history)
                .scan(Acc()) { a, c ->
                    Acc(
                        id = a.id ?: c.id,
                        name = a.name ?: c.name,
                        args = a.args + c.argumentsFragment,
                        text = a.text + c.text,
                        chunks = a.chunks + 1,
                    ).also { last = it }
                }
                .first { it.complete }
        } catch (e: NoSuchElementException) {
            last
        }
        val name = acc.name
            ?: throw InvalidActionException(listOf("$: no function call in the reply" + if (acc.text.isNotBlank()) " (text: ${acc.text.take(160)})" else ""))
        return validator.fromFunctionCall(name, acc.args, acc.id)
    }

    override suspend fun converse(utterance: String, context: String): Reply = withContext(Dispatchers.IO) {
        val cfg = config()
        val body = buildJsonObject {
            put("model", cfg.model)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", context) })
                add(buildJsonObject { put("role", "user"); put("content", utterance) })
            })
            put("temperature", 0.2)
        }
        val obj = executeJson(cfg, body)
        val text = (obj["choices"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?.get("content")?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        Reply(text)
    }

    override suspend fun testConnection(): ConnectionResult = withContext(Dispatchers.IO) {
        val cfg = config()
        val body = buildJsonObject {
            put("model", cfg.model)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "user"); put("content", "Reply with the single word OK.") })
            })
            put("max_tokens", 8)
        }
        try {
            val obj = executeJson(cfg, body)
            val text = (obj["choices"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                ?.get("content")?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            ConnectionResult(true, "HTTP 200 from ${endpoint(cfg)}; model ${cfg.model} replied: ${text.take(40)}")
        } catch (e: BrainUnavailableException) {
            ConnectionResult(false, e.message.orEmpty())
        }
    }

    protected fun executeJson(cfg: BrainConfig, body: JsonObject): JsonObject {
        val response = try {
            http.newCall(request(cfg, body)).execute()
        } catch (e: IOException) {
            throw BrainUnavailableException("network error: ${e.message.orEmpty().redact(cfg.apiKey)}", e)
        }
        response.use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw BrainUnavailableException("HTTP ${r.code}: ${text.take(300).redact(cfg.apiKey)}")
            return try {
                json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw BrainUnavailableException("unreadable response: ${text.take(200).redact(cfg.apiKey)}", e)
            }
        }
    }

    protected fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    protected fun JsonElement?.arr(): JsonArray? = this?.jsonArray
}
