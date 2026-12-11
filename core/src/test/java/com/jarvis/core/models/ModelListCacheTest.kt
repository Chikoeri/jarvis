package com.jarvis.core.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelListCacheTest {

    private class MapStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String) = map[key]
        override fun putString(key: String, value: String) { map[key] = value }
    }

    @Test fun roundTripPerSourceAndBaseUrl() {
        val store = MapStore()
        val cache = ModelListCache(store)
        val list = ModelList(listOf(ModelInfo("models/gemini-3.8-live", "Gemini 3.8 Live", "bidiGenerateContent")), 40, "Live")
        cache.put(ModelSource.GEMINI, "", list, 1234L)
        val back = cache.get(ModelSource.GEMINI)!!
        assertEquals(list, back.list)
        assertEquals(1234L, back.fetchedAtMillis)
        assertNull(cache.get(ModelSource.OPENAI))

        cache.put(ModelSource.CUSTOM, "https://a/v1/", ModelList(listOf(ModelInfo("m1")), 1), 1L)
        assertEquals("m1", cache.get(ModelSource.CUSTOM, "https://a/v1")!!.list.models.single().id)
        assertNull(cache.get(ModelSource.CUSTOM, "https://b/v1"))
        assertNotEquals(cache.key(ModelSource.CUSTOM, "https://a/v1"), cache.key(ModelSource.CUSTOM, "https://b/v1"))
        assertEquals(cache.key(ModelSource.GEMINI, "x"), cache.key(ModelSource.GEMINI, "y"))
    }

    @Test fun corruptEntryReadsAsMissing() {
        val store = MapStore()
        val cache = ModelListCache(store)
        store.map[cache.key(ModelSource.OPENAI)] = "{not json"
        assertNull(cache.get(ModelSource.OPENAI))
    }
}
