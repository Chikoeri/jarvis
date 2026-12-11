package com.jarvis.core.action

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.InputStream

/**
 * The single action schema (spec 7.4), loaded at runtime from core/src/main/assets/action_schema.json.
 * Every provider receives this one instance; no provider carries its own schema, field list or action enum.
 */
class ActionSchema private constructor(val root: JsonObject, val assetName: String) {

    val defs: JsonObject = root["\$defs"]!!.jsonObject

    /** Action names in schema order. */
    val actionNames: List<String> = defs.keys.toList()

    fun definition(action: String): JsonObject? = defs[action]?.jsonObject

    fun description(action: String): String =
        definition(action)?.get("description")?.jsonPrimitive?.content ?: action

    /** Function parameters for one action: {params, final, expect, thought}. */
    fun envelopeParameters(action: String): JsonObject {
        val def = definition(action) ?: error("unknown action $action")
        val paramsSchema = JsonObject(def.filterKeys { it != "description" })
        val envProps = root["properties"]!!.jsonObject
        return buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("params", paramsSchema)
                put("final", envProps["final"]!!)
                put("expect", envProps["expect"]!!)
                put("thought", envProps["thought"]!!)
            })
            put("required", JsonArray(listOf(JsonPrimitive("params"))))
            put("additionalProperties", false)
        }
    }

    /** OpenAI-compatible `tools` array (OpenAI, OpenRouter, Custom). */
    fun chatCompletionsTools(): JsonArray = JsonArray(actionNames.map { name ->
        buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", description(name))
                put("parameters", envelopeParameters(name))
            })
        }
    })

    /** Gemini `functionDeclarations` (OpenAPI subset: upper-case types, no additionalProperties). */
    fun geminiFunctionDeclarations(): JsonArray = JsonArray(actionNames.map { name ->
        buildJsonObject {
            put("name", name)
            put("description", description(name))
            put("parameters", toGeminiSchema(envelopeParameters(name)))
        }
    })

    companion object {
        const val ASSET_NAME = "action_schema.json"
        private val json = Json { ignoreUnknownKeys = true }
        private val GEMINI_KEYS = setOf("type", "description", "enum", "properties", "required", "items", "minimum", "maximum")

        fun load(context: Context): ActionSchema = context.assets.open(ASSET_NAME).use { fromStream(it) }

        fun fromStream(input: InputStream): ActionSchema =
            fromString(input.readBytes().toString(Charsets.UTF_8))

        fun fromString(text: String): ActionSchema =
            ActionSchema(json.parseToJsonElement(text).jsonObject, ASSET_NAME)

        internal fun toGeminiSchema(el: JsonElement): JsonElement {
            if (el !is JsonObject) return el
            val out = LinkedHashMap<String, JsonElement>()
            for ((k, v) in el) {
                if (k !in GEMINI_KEYS) continue
                out[k] = when (k) {
                    "type" -> JsonPrimitive(v.jsonPrimitive.content.uppercase())
                    "properties" -> JsonObject(v.jsonObject.mapValues { toGeminiSchema(it.value) })
                    "items" -> toGeminiSchema(v)
                    else -> v
                }
            }
            if (out["type"]?.jsonPrimitive?.content == "OBJECT" && (out["properties"] as? JsonObject)?.isEmpty() == true) {
                out.remove("properties")
                out.remove("required")
            }
            return JsonObject(out)
        }
    }
}
