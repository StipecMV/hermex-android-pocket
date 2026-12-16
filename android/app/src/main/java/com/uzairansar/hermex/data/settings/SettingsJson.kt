package com.uzairansar.hermex.data.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The tolerant readers iOS `BotJSON` gives its screens (`BotProtocol.swift:31-35`): a value counts
 * only when it has that exact JSON type, never coerced. They keep the no-invention rule for host
 * shapes: an unexpected type reads as absent, the way iOS reads it.
 */
internal fun JsonObject.text(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.flag(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.list(name: String): List<JsonElement>? =
    (this[name] as? JsonArray)?.toList()

internal fun JsonObject.fields(name: String): JsonObject? =
    this[name] as? JsonObject

internal fun JsonObject.integer(name: String): Int? {
    val number = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()
        ?: return null
    return if (number.isFinite() && number == number.toLong().toDouble()) number.toInt() else null
}

internal fun JsonElement?.isJsonNull(): Boolean = this == null || this is JsonNull

internal fun JsonElement?.textValue(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonElement?.fieldsValue(): JsonObject? = this as? JsonObject

internal fun JsonElement?.listValue(): List<JsonElement>? = (this as? JsonArray)?.toList()

/** `String.capitalized` as iOS spells a category the host adds: each word's first letter up. */
internal fun String.capitalizedWords(): String =
    split(' ').joinToString(" ") { word ->
        if (word.isEmpty()) word else word.substring(0, 1).uppercase() + word.substring(1)
    }

/** `localizedStandardContains` for the client-side search boxes: case-insensitive substring. */
internal fun String.containsSearch(needle: String): Boolean = contains(needle, ignoreCase = true)
