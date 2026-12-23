package com.oleroma.gyrophone.core.model

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The items of a saved list that this build can't read (a newer build's action or input, after
 * going back to an older one): kept as they are in the file when the list is saved, for the build that can.
 */
internal object UnreadItems {
    /**
     * [encoded] (a list, whose items have [ids]) with the items of [old] that [item] can't read
     * added; one whose id is taken by now gets a [newId]. [old] that is no list adds nothing.
     */
    fun join(json: Json, encoded: String, old: String, item: DeserializationStrategy<*>, ids: List<String>, newId: (Collection<String>) -> String): String {
        val unread = (runCatching { json.parseToJsonElement(old) }.getOrNull() as? JsonArray).orEmpty()
            .filter { runCatching { json.decodeFromJsonElement(item, it) }.isFailure }
        if (unread.isEmpty()) return encoded
        val taken = ids.toMutableSet()
        val kept = unread.map { e ->
            val id = ((e as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: return@map e
            if (taken.add(id)) return@map e
            val free = newId(taken).also(taken::add)
            JsonObject(e + ("id" to JsonPrimitive(free)))
        }
        return json.encodeToString(JsonElement.serializer(), JsonArray(json.parseToJsonElement(encoded) as JsonArray + kept))
    }
}
