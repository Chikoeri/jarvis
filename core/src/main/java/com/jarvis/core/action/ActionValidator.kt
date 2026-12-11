package com.jarvis.core.action

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A provider response that failed schema validation. It is rejected, never coerced or repaired. */
class InvalidActionException(val errors: List<String>, val callId: String? = null, val rawName: String? = null) :
    Exception("action rejected by schema: " + errors.joinToString("; "))

/**
 * The one and only validator (spec 7.4.3). It is the only code path that turns a provider response
 * into an [Action]. It validates against the loaded [ActionSchema] (JSON Schema subset: \$ref, type,
 * enum, const, required, properties, additionalProperties, minProperties, oneOf, allOf, minimum,
 * maximum, minLength, maxLength, items, minItems, maxItems).
 */
class ActionValidator(private val schema: ActionSchema) {

    private val json = Json { ignoreUnknownKeys = false }

    init {
        // The executor dispatch list must match the schema exactly, in both directions.
        val wire = ActionType.entries.map { it.wireName }.toSet()
        val names = schema.actionNames.toSet()
        check(wire == names) { "schema/executor mismatch: missing=${names - wire} extra=${wire - names}" }
    }

    /** Validates a raw JSON envelope string {"action","params",...}. */
    fun parse(raw: String, callId: String? = null): Action {
        val el = try {
            json.parseToJsonElement(raw)
        } catch (e: Exception) {
            throw InvalidActionException(listOf("$: not valid JSON (${e.message?.take(120)})"), callId)
        }
        return validate(el, callId)
    }

    /** Validates a function call: name + arguments object {params, final, expect, thought}. */
    fun fromFunctionCall(name: String, arguments: JsonElement?, callId: String? = null): Action {
        val args = arguments ?: JsonObject(emptyMap())
        if (args !is JsonObject) throw InvalidActionException(listOf("$.arguments: expected object"), callId, name)
        val env = JsonObject(LinkedHashMap<String, JsonElement>().apply {
            put("action", JsonPrimitive(name))
            putAll(args)
        })
        return validate(env, callId)
    }

    fun fromFunctionCall(name: String, argumentsJson: String, callId: String? = null): Action {
        val el = try {
            if (argumentsJson.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(argumentsJson)
        } catch (e: Exception) {
            throw InvalidActionException(listOf("$.arguments: not valid JSON (${e.message?.take(120)})"), callId, name)
        }
        return fromFunctionCall(name, el, callId)
    }

    fun validate(envelope: JsonElement, callId: String? = null): Action {
        val errors = mutableListOf<String>()
        check(schema.root, envelope, "$", errors)
        if (errors.isNotEmpty()) {
            val name = ((envelope as? JsonObject)?.get("action") as? JsonPrimitive)?.contentOrNull
            throw InvalidActionException(errors, callId, name)
        }
        val obj = envelope.jsonObject
        val name = obj["action"]!!.jsonPrimitive.content
        val type = ActionType.fromWire(name)
            ?: throw InvalidActionException(listOf("$.action: '$name' has no executor entry"), callId, name)
        return Action(
            type = type,
            params = obj["params"]!!.jsonObject,
            final = (obj["final"] as? JsonPrimitive)?.booleanOrNull ?: false,
            expect = (obj["expect"] as? JsonPrimitive)?.contentOrNull,
            thought = (obj["thought"] as? JsonPrimitive)?.contentOrNull,
            callId = callId,
        )
    }

    /** Structured error sent back to the model (spec 7.4.4). */
    fun errorReport(e: InvalidActionException): JsonObject = buildJsonObject {
        put("error", "schema_validation_failed")
        e.rawName?.let { put("action", it) }
        put("details", JsonArray(e.errors.map { JsonPrimitive(it) }))
        put("hint", "Call exactly one function whose arguments match its schema: {\"params\": {...}}.")
    }

    // ---------------------------------------------------------------- generic JSON Schema subset

    private fun resolve(node: JsonObject): JsonObject {
        val ref = (node["\$ref"] as? JsonPrimitive)?.contentOrNull ?: return node
        require(ref.startsWith("#/")) { "only local refs supported: $ref" }
        var cur: JsonElement = schema.root
        for (part in ref.removePrefix("#/").split('/')) cur = cur.jsonObject[part] ?: error("bad ref $ref")
        return resolve(cur.jsonObject)
    }

    private fun typeMatches(type: String, v: JsonElement): Boolean = when (type) {
        "object" -> v is JsonObject
        "array" -> v is JsonArray
        "null" -> v is JsonNull
        "string" -> v is JsonPrimitive && v !is JsonNull && v.isString
        "boolean" -> v is JsonPrimitive && v !is JsonNull && !v.isString && v.booleanOrNull != null
        "number" -> v is JsonPrimitive && v !is JsonNull && !v.isString && v.doubleOrNull != null
        "integer" -> v is JsonPrimitive && v !is JsonNull && !v.isString &&
            v.doubleOrNull?.let { d -> d == Math.floor(d) && !d.isInfinite() } == true
        else -> false
    }

    private fun check(rawNode: JsonObject, v: JsonElement, path: String, errors: MutableList<String>) {
        val node = resolve(rawNode)

        node["type"]?.let { t ->
            val types = if (t is JsonArray) t.map { it.jsonPrimitive.content } else listOf(t.jsonPrimitive.content)
            if (types.none { typeMatches(it, v) }) {
                errors += "$path: expected ${types.joinToString("|")}"
                return
            }
        }
        node["const"]?.let { c -> if (c != v) errors += "$path: must equal $c" }
        (node["enum"] as? JsonArray)?.let { e -> if (v !in e) errors += "$path: must be one of ${e.joinToString(",") { it.jsonPrimitive.content }}" }

        if (v is JsonPrimitive && v.isString) {
            val len = v.content.codePointCount(0, v.content.length)
            node["minLength"]?.jsonPrimitive?.doubleOrNull?.let { if (len < it) errors += "$path: shorter than ${it.toInt()}" }
            node["maxLength"]?.jsonPrimitive?.doubleOrNull?.let { if (len > it) errors += "$path: longer than ${it.toInt()}" }
        }
        if (v is JsonPrimitive && !v.isString && v !is JsonNull) {
            v.doubleOrNull?.let { d ->
                node["minimum"]?.jsonPrimitive?.doubleOrNull?.let { if (d < it) errors += "$path: below minimum $it" }
                node["maximum"]?.jsonPrimitive?.doubleOrNull?.let { if (d > it) errors += "$path: above maximum $it" }
            }
        }
        if (v is JsonObject) {
            val props = node["properties"] as? JsonObject
            (node["required"] as? JsonArray)?.forEach { r ->
                val key = r.jsonPrimitive.content
                if (!v.containsKey(key)) errors += "$path: missing required '$key'"
            }
            node["minProperties"]?.jsonPrimitive?.doubleOrNull?.let { if (v.size < it) errors += "$path: needs at least ${it.toInt()} properties" }
            val additionalAllowed = (node["additionalProperties"] as? JsonPrimitive)?.booleanOrNull != false
            for ((k, child) in v) {
                val ps = props?.get(k) as? JsonObject
                if (ps != null) check(ps, child, "$path.$k", errors)
                else if (!additionalAllowed) errors += "$path: unexpected property '$k'"
            }
        }
        if (v is JsonArray) {
            node["minItems"]?.jsonPrimitive?.doubleOrNull?.let { if (v.size < it) errors += "$path: fewer than ${it.toInt()} items" }
            node["maxItems"]?.jsonPrimitive?.doubleOrNull?.let { if (v.size > it) errors += "$path: more than ${it.toInt()} items" }
            (node["items"] as? JsonObject)?.let { itemSchema -> v.forEachIndexed { i, item -> check(itemSchema, item, "$path[$i]", errors) } }
        }
        (node["allOf"] as? JsonArray)?.forEach { check(it.jsonObject, v, path, errors) }
        (node["oneOf"] as? JsonArray)?.let { branches ->
            val results = branches.map { b -> mutableListOf<String>().also { check(b.jsonObject, v, path, it) } }
            val valid = results.count { it.isEmpty() }
            if (valid == 0) {
                // Report the branch whose discriminating const matched; otherwise the closest branch.
                val discriminated = results.filter { r -> r.none { it.contains(": must equal ") } }
                errors += (discriminated.ifEmpty { results }).minByOrNull { it.size }.orEmpty()
            }
            else if (valid > 1) errors += "$path: matches more than one schema branch"
        }
    }
}
