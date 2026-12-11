package com.jarvis.core.action

import com.jarvis.core.observe.Observation
import com.jarvis.core.observe.ObservationDelta
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * One validated action. Instances are created only by [ActionValidator]; there is no other path
 * from a provider response to an Action.
 */
class Action internal constructor(
    val type: ActionType,
    val params: JsonObject,
    /** The model declared that this one action completes the whole goal (single-step fast path). */
    val final: Boolean,
    val expect: String?,
    val thought: String?,
    /** Provider-side call id (Gemini Live toolCall id), when the provider uses one. */
    val callId: String? = null,
) {
    val name: String get() = type.wireName

    fun str(key: String): String? = (params[key] as? JsonPrimitive)?.contentOrNull
    fun int(key: String): Int? = (params[key] as? JsonPrimitive)?.intOrNull
    fun double(key: String): Double? = (params[key] as? JsonPrimitive)?.doubleOrNull
    fun bool(key: String): Boolean? = (params[key] as? JsonPrimitive)?.booleanOrNull
    fun intList(key: String): List<Int> = params[key]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull } ?: emptyList()

    fun withCallId(id: String?): Action = Action(type, params, final, expect, thought, id)

    override fun toString(): String = "$name $params" + (if (final) " final" else "")
}

/** Structured outcome of every action (spec 9.4.6): ok, error and an observation delta. */
@Serializable
data class ActionOutcome(
    val ok: Boolean,
    val error: String? = null,
    val data: JsonElement? = null,
    val delta: ObservationDelta? = null,
) {
    @kotlinx.serialization.Transient
    var observation: Observation? = null
        private set

    fun withObservation(o: Observation?): ActionOutcome = copy().also { it.observation = o }

    companion object {
        fun ok(data: JsonElement? = null) = ActionOutcome(true, null, data)
        fun fail(error: String, data: JsonElement? = null) = ActionOutcome(false, error, data)
    }
}
