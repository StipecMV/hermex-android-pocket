package com.uzairansar.hermex.data.settings

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * One variable a Profile's `.env` can hold, as `GET /api/env` lists it (iOS `HermesEnvKey`,
 * `HermesEnvironmentClient.swift:5-98`): a key the host's catalog knows, or a custom one the
 * `.env` carries. [preview] is the host's mask, never the value.
 */
data class HermesEnvKey(
    val name: String,
    val category: EnvCategory,
    /** The provider's label, or the variable name when the host has none. */
    val title: String,
    val description: String?,
    val isSet: Boolean,
    /** The masked value, `sk-o…7890` or `•••` for a short one; null when unset. */
    val preview: String?,
    /** Listed in the Add Key picker only while searching. */
    val isAdvanced: Boolean,
) {
    val id: String get() = name
    /** Whether the title is a label, so the variable name shows under it. */
    val hasLabel: Boolean get() = title != name

    /** The host's `category`, in the order the screens list them; any other is kept after them. */
    sealed class EnvCategory : Comparable<EnvCategory> {
        data object Provider : EnvCategory()
        data object Tool : EnvCategory()
        data object Skill : EnvCategory()
        data object Setting : EnvCategory()
        data object Messaging : EnvCategory()
        data object Custom : EnvCategory()
        data class Other(val raw: String) : EnvCategory()

        /** The catalogue key for the section header; null for an `other` category the host named. */
        val titleKey: String?
            get() = when (this) {
                Provider -> "Providers"
                Tool -> "Tools"
                Skill -> "Skills"
                Setting -> "Settings"
                Messaging -> "Messaging"
                Custom -> "Custom"
                is Other -> null
            }

        /** What the section header shows: the localized key, or the host's raw name capitalized. */
        val title: String
            get() = titleKey ?: (this as Other).let { if (it.raw.isEmpty()) "Other" else it.raw.capitalizedWords() }

        private val rank: Int
            get() = when (this) {
                Provider -> 0
                Tool -> 1
                Skill -> 2
                Setting -> 3
                Messaging -> 4
                Custom -> 5
                is Other -> 6
            }

        override fun compareTo(other: EnvCategory): Int = when {
            this is Other && other is Other -> raw.compareTo(other.raw)
            else -> rank.compareTo(other.rank)
        }

        companion object {
            fun from(raw: String): EnvCategory = when (raw) {
                "provider" -> Provider
                "tool" -> Tool
                "skill" -> Skill
                "setting" -> Setting
                "messaging" -> Messaging
                "custom" -> Custom
                else -> Other(raw)
            }
        }
    }

    /** One category's keys, as the screens list them. */
    data class Section(val category: EnvCategory, val keys: List<HermesEnvKey>)

    companion object {
        /**
         * `keys` by category in display order, each sorted by title, then name (iOS
         * `HermesEnvKey.sections`). The standard compare is case-insensitive, the closest pure-JVM
         * reading of Swift's `localizedStandardCompare` without the device's collator.
         */
        fun sections(keys: List<HermesEnvKey>): List<Section> =
            keys.groupBy { it.category }
                .toSortedMap()
                .map { (category, group) ->
                    Section(
                        category = category,
                        keys = group.sortedWith(
                            compareBy<HermesEnvKey> { it.title.lowercase() }.thenBy { it.name },
                        ),
                    )
                }

        /**
         * The host's mask without its `«redacted:…»` wrapper, with `...` as `…` and a short value's
         * `***` as `•••`. Anything else is shown as the host sent it (iOS
         * `HermesEnvKey.preview(_:)`).
         */
        fun preview(redacted: String?): String? {
            if (redacted.isNullOrEmpty()) return null
            var value = redacted
            if (value.startsWith("«redacted:") && value.endsWith("»")) {
                value = value.removePrefix("«redacted:").dropLast(1)
            }
            return if (value == "***") "•••" else value.replace("...", "…")
        }

        /**
         * `GET /api/env`'s object as keys, leaving out the messaging credentials the host's
         * Channels page owns (`channel_managed`), as iOS `HermesEnvironmentClient.keys(_:)` does.
         */
        fun parse(rows: JsonObject): List<HermesEnvKey> = rows.mapNotNull { (name, element) ->
            val row = element as? JsonObject ?: return@mapNotNull null
            if (name.isEmpty() || row.flag("channel_managed") == true) return@mapNotNull null
            val label = row.text("provider_label").orEmpty()
            val description = row.text("description").orEmpty()
            HermesEnvKey(
                name = name,
                category = EnvCategory.from(row.text("category").orEmpty()),
                title = if (label.isEmpty()) name else label,
                description = if (description.isEmpty()) null else description,
                isSet = row.flag("is_set") == true,
                preview = preview(row.text("redacted_value")),
                isAdvanced = row.flag("advanced") == true,
            )
        }
    }
}

/** An empty JSON object helper for callers that need to read an absent row. */
internal val EMPTY_JSON_OBJECT: JsonObject = JsonObject(emptyMap())

internal fun JsonElement?.asObjectOrEmpty(): JsonObject = this as? JsonObject ?: EMPTY_JSON_OBJECT
