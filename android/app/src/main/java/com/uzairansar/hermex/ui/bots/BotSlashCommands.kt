package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.ui.chat.SlashSkillFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A draft's opening `/name` with its argument (iOS `BotSlashInvocation`). */
data class BotSlashInvocation(
    val name: String,
    val argument: String,
)

/** One skill the host's `commands.catalog` offers as a `/slug` (iOS `SkillSlashSuggestion`). */
data class BotSlashSkill(
    val name: String,
    val slug: String,
    val category: String? = null,
    val description: String? = null,
)

/**
 * How a Bot connection's `commands.catalog` is read (iOS `BotSlashCommands.swift`):
 *
 *  - `skills` holds the skill entries keyed by `/name`; `pairs` carries each entry's one-line
 *    description, `origin` its category, and `canon` / `commands` the host commands that shadow
 *    a skill of the same name. A shadowed skill is never offered: `command.dispatch` resolves
 *    quick/plugin commands ahead of skills and a quick command can run a shell command.
 *  - `invocation` reads a draft's opening `/name` and its argument, or null when the draft is not
 *    a one-line slash invocation.
 */
object BotSlashCatalog {
    fun skills(reply: JsonObject): List<BotSlashSkill> {
        val entries = reply["skills"] as? JsonObject ?: return emptyList()
        if (entries.isEmpty()) return emptyList()

        val shadowed = mutableSetOf<String>()
        (reply["canon"] as? JsonObject)?.forEach { (alias, canonical) ->
            shadowed += alias.lowercase(Locale.ROOT)
            canonical.text()?.let { shadowed += it.lowercase(Locale.ROOT) }
        }
        (reply["commands"] as? JsonObject)?.keys?.forEach { key ->
            shadowed += key.lowercase(Locale.ROOT)
        }

        val descriptions = mutableMapOf<String, String>()
        (reply["pairs"] as? JsonArray)?.forEach { row ->
            val cells = row as? JsonArray ?: return@forEach
            val key = cells.firstOrNull()?.text() ?: return@forEach
            val description = cells.drop(1).firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@forEach
            descriptions[key] = description
        }

        val seen = mutableSetOf<String>()
        val skills = mutableListOf<BotSlashSkill>()
        for ((rawKey, info) in entries) {
            val key = rawKey.trim()
            if (!key.startsWith("/")) continue
            val name = key.drop(1)
            if (name.isEmpty() || name.any { it.isWhitespace() }) continue
            if (key.lowercase(Locale.ROOT) in shadowed || name.lowercase(Locale.ROOT) in shadowed) continue
            val slug = SlashSkillFormatter.slug(name)
            if (slug.isEmpty() || !seen.add(slug)) continue
            val origin = (info as? JsonObject)?.get("origin")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            skills += BotSlashSkill(
                name = name,
                slug = slug,
                category = origin,
                description = descriptions[key],
            )
        }
        return skills.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun invocation(draft: String): BotSlashInvocation? {
        val trimmed = draft.trim()
        if (!trimmed.startsWith("/")) return null
        val body = trimmed.drop(1)
        val space = body.indexOfFirst { it.isWhitespace() }
        if (space < 0) {
            return body.takeIf { it.isNotEmpty() }?.let { BotSlashInvocation(it, "") }
        }
        val name = body.substring(0, space)
        if (name.isEmpty()) return null
        return BotSlashInvocation(
            name = name,
            argument = body.substring(space).trim(),
        )
    }

    private fun Any?.text(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.contentOrNull
    }
}

/**
 * What a chat allows a slash command to do (iOS `HermesChatPolicy`): a bot keeps one canonical
 * chat, so commands that would start, fork, rename or rewind a session are refused with the
 * host's own copy; everything else runs as usual.
 */
enum class HermesChatPolicy {
    Session,
    BotChat,
    ;

    val offersHistoryActions: Boolean get() = this == Session
    val picksProfile: Boolean get() = this == Session
    val offersMentions: Boolean get() = this == BotChat

    /** The refusal template (with `%@` for the typed command name), or null when allowed. */
    fun refusalTemplate(canonicalName: String): String? {
        if (this != BotChat) return null
        return when (canonicalName.lowercase(Locale.ROOT)) {
            "new", "reset" -> "A bot keeps one chat, so /%@ can’t start another."
            "clear" -> "A bot keeps one chat, so /%@ can’t start another. Run /compress to free up its context."
            "resume", "sessions" -> "A bot keeps one chat, so /%@ can’t open another."
            "branch", "fork" -> "A bot’s chat can’t be forked."
            "title" -> "A bot’s chat keeps the bot’s name."
            "undo", "retry" -> "A bot’s chat can’t be rewound."
            else -> null
        }
    }

    /** The refusal copy for [typedName], or null when the policy allows it. */
    fun refusal(typedName: String, canonicalName: String = typedName): String? =
        refusalTemplate(canonicalName)?.replace("%@", typedName)

    companion object {
        /** A canonical host session is a bot chat; every other chat is a normal session. */
        fun forChat(canonicalHostSession: Boolean): HermesChatPolicy =
            if (canonicalHostSession) BotChat else Session
    }
}
