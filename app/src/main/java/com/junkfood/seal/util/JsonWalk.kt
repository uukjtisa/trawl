package com.junkfood.seal.util

// NEW FILE (Trawl project, 2026-12-22). Not inherited from upstream.

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Reading other people's JSON: every step may be missing, and missing is null, never a throw. */
internal object JsonWalk {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(body: String): JsonElement? = runCatching { json.parseToJsonElement(body) }.getOrNull()

    /** Every object in the tree, outer before inner. */
    fun objects(root: JsonElement?): Sequence<JsonObject> = sequence {
        val stack = ArrayDeque<JsonElement>()
        root?.let(stack::addLast)
        while (stack.isNotEmpty()) {
            when (val e = stack.removeLast()) {
                is JsonObject -> {
                    yield(e)
                    e.values.reversed().forEach(stack::addLast)
                }
                is JsonArray -> e.asReversed().forEach(stack::addLast)
                else -> {}
            }
        }
    }
}

internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

internal val JsonElement?.items: List<JsonElement>
    get() = (this as? JsonArray).orEmpty()

internal val JsonElement?.text: String?
    get() = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** Whole number, whether the site wrote it as 10, 10.4 or "10". */
internal val JsonElement?.int: Int
    get() = text?.toDoubleOrNull()?.toInt() ?: 0
