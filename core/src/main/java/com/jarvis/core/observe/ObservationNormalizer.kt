package com.jarvis.core.observe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Turns an [Observation] into the compact JSON the model receives (spec 6.4: at most 24 KB after
 * normalization). The screenshot travels separately as an image part; this text payload only says
 * whether one is attached.
 */
object ObservationNormalizer {
    const val MAX_OBSERVATION_BYTES = 24 * 1024
    private const val MAX_TEXT = 160

    fun isInformative(n: UiNode): Boolean =
        !n.text.isNullOrBlank() || !n.desc.isNullOrBlank() || !n.hint.isNullOrBlank() || n.c || n.lc || n.e || n.s

    fun nodeJson(n: UiNode): JsonObject = buildJsonObject {
        put("id", n.id)
        n.text?.takeIf { it.isNotBlank() }?.let { put("text", it.take(MAX_TEXT)) }
        n.desc?.takeIf { it.isNotBlank() }?.let { put("desc", it.take(MAX_TEXT)) }
        n.hint?.takeIf { it.isNotBlank() }?.let { put("hint", it.take(MAX_TEXT)) }
        n.cls?.let { put("cls", it.substringAfterLast('.')) }
        put("b", JsonArray(n.b.map { JsonPrimitive(it) }))
        if (n.c) put("c", true)
        if (n.lc) put("lc", true)
        if (n.e) put("e", true)
        if (n.s) put("s", true)
        if (n.f) put("f", true)
        if (n.w != 0) put("w", n.w)
    }

    private fun envelope(o: Observation, nodes: List<JsonObject>, truncated: Boolean): JsonObject = buildJsonObject {
        put("package", o.packageName)
        put("activity", o.activity?.let { JsonPrimitive(it) } ?: JsonNull)
        put("secure", o.secure)
        put("error_dialog", o.errorDialog)
        put("focused", o.focusedNode?.let { nodeJson(it) } ?: JsonNull)
        o.toast?.let { put("toast", it.take(MAX_TEXT)) }
        put("screen", buildJsonArray { add(JsonPrimitive(o.screenWidth)); add(JsonPrimitive(o.screenHeight)) })
        put("screenshot", if (o.screenshotJpeg != null) "attached" else "none")
        put("nodes", JsonArray(nodes))
        put("truncated", truncated)
    }

    /** Returns the normalized JSON string, guaranteed to be at most [MAX_OBSERVATION_BYTES] bytes. */
    fun normalize(o: Observation): String {
        val all = o.nodes.filter(::isInformative).map(::nodeJson)
        val full = envelope(o, all, false).toString()
        if (full.toByteArray(Charsets.UTF_8).size <= MAX_OBSERVATION_BYTES) return full
        var lo = 0
        var hi = all.size
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            val size = envelope(o, all.subList(0, mid), true).toString().toByteArray(Charsets.UTF_8).size
            if (size <= MAX_OBSERVATION_BYTES) lo = mid else hi = mid - 1
        }
        return envelope(o, all.subList(0, lo), true).toString()
    }
}
