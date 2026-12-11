package com.jarvis.core.models

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Minimal string store the cache persists into (shared preferences in the app). */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

data class CachedModelList(val list: ModelList, val fetchedAtMillis: Long)

/** The last fetched list per source (and per base URL for sources that use one). */
class ModelListCache(private val store: KeyValueStore) {

    fun key(source: ModelSource, baseUrl: String = ""): String =
        "models." + source.name + if (source.usesBaseUrl) "|" + baseUrl.trim().trimEnd('/') else ""

    fun put(source: ModelSource, baseUrl: String, list: ModelList, fetchedAtMillis: Long) {
        val encoded = buildJsonObject {
            put("at", fetchedAtMillis)
            put("total", list.totalListed)
            put("filter", list.filterNote)
            putJsonArray("models") {
                list.models.forEach { m -> addJsonObject { put("id", m.id); put("label", m.label); put("note", m.note) } }
            }
        }
        store.putString(key(source, baseUrl), encoded.toString())
    }

    fun get(source: ModelSource, baseUrl: String = ""): CachedModelList? {
        val raw = store.getString(key(source, baseUrl)) ?: return null
        return runCatching {
            val o = Json.parseToJsonElement(raw).jsonObject
            val models = (o["models"] as JsonArray).map { el ->
                val m = el as JsonObject
                ModelInfo(m.s("id")!!, m.s("label") ?: m.s("id")!!, m.s("note").orEmpty())
            }
            CachedModelList(
                ModelList(models, (o["total"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: models.size, o.s("filter").orEmpty()),
                (o["at"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        }.getOrNull()
    }

    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
}
