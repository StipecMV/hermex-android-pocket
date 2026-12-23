package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.ui.chat.ComposerCompletion
import com.uzairansar.hermex.ui.chat.ComposerFileTrigger
import java.util.Locale

/**
 * `@mentions` of the Bot Mode roster in a Bot Chat (iOS `BotMentions`,
 * `HermesMobile/Features/Bots/BotMentions.swift`, #566 S7).
 *
 * A Bot Chat's host turns an `@name` the user typed into an agent reference only when the prompt
 * carries Desktop's identification note ([annotation]); [displayText] hides that note again in
 * the transcript, and [BotMentionTrigger] is the caret completion the composer opens for it.
 * Ambiguous friendly names are dropped so a mention never resolves to the wrong bot.
 */
class BotMentions(
    roster: List<BotSummary>,
    excluding: String,
) {
    data class Completion(
        val profile: BotSummary,
        val tag: String,
    ) {
        val id: String get() = profile.id
    }

    private val candidates: List<Completion>

    /** Friendly forms (lowercased) to the one bot they name, ambiguous forms removed. */
    private val byForm: Map<String, BotSummary>

    init {
        val candidates = mutableListOf<Completion>()
        val byForm = mutableMapOf<String, BotSummary>()
        val ambiguous = mutableSetOf<String>()
        val seen = mutableSetOf<String>()
        for (bot in roster) {
            if (bot.id == excluding || !seen.add(bot.id)) continue
            val friendlyForms = listOfNotNull(bot.title, bot.displayName).flatMap { nameForms(it) }
            candidates.add(Completion(profile = bot, tag = friendlyForms.firstOrNull() ?: handle(bot)))
            val forms = (friendlyForms + handle(bot).lowercase(Locale.ROOT) + bot.id.lowercase(Locale.ROOT))
                .toSet()
            for (form in forms) {
                val previous = byForm[form]
                if (previous != null && previous.id != bot.id) ambiguous.add(form)
                byForm[form] = bot
            }
        }
        for (form in ambiguous) byForm.remove(form)
        this.byForm = byForm
        this.candidates = candidates.mapNotNull { candidate ->
            val bot = candidate.profile
            val forms = listOf(candidate.tag, handle(bot), bot.id)
            val tag = forms.firstOrNull { form ->
                byForm[form.lowercase(Locale.ROOT)]?.id == bot.id
            } ?: return@mapNotNull null
            Completion(profile = bot, tag = tag)
        }
    }

    /** The bots whose tag, handle or name starts with [query], in roster order, capped at eight. */
    fun completions(query: String): List<Completion> {
        val lowered = query.lowercase(Locale.ROOT)
        return candidates.filter { completion ->
            lowered.isEmpty() || listOf(completion.tag, handle(completion.profile), completion.profile.name)
                .any { it.lowercase(Locale.ROOT).startsWith(lowered) }
        }.take(8)
    }

    /** The bots [text] mentions in prose, in the order first mentioned, without repeats. */
    fun resolve(text: String): List<BotSummary> {
        val seen = mutableSetOf<String>()
        return proseMentions(text).mapNotNull { (_, form) ->
            val bot = byForm[form] ?: return@mapNotNull null
            if (!seen.add(bot.id)) null else bot
        }
    }

    /**
     * Desktop's identification note for the mentions in [text], or empty when it names none.
     * The bytes match iOS exactly — the host's Bot Mode tool reads this suffix.
     */
    fun annotation(text: String): String {
        val bots = resolve(text)
        if (bots.isEmpty()) return ""
        val lines = bots.joinToString("; ") { bot ->
            "@${handle(bot)} = agent profile \"${bot.id}\"" +
                (bot.title?.let { " (\"$it\")" } ?: "")
        }
        return NOTE_PREFIX + lines + NOTE_SUFFIX
    }

    /** The friendly form each known mention names, lowercased — what a chip catalog keys on. */
    fun chipReferences(): Map<String, BotSummary> = byForm

    companion object {
        private val RESERVED = setOf("all", "everyone", "user", "default", "hermes")

        private val TOKENS = Regex(
            "(^|\\s)@([a-z0-9][a-z0-9_-]*+)(?![/\\\\]|\\.[a-z0-9_-])",
            RegexOption.IGNORE_CASE,
        )
        private val FENCES = Regex("```[\\s\\S]*?```")
        private val INLINE_CODE = Regex("`[^`\\n]*`")
        private val NOTE_LINES = Regex(
            "\\A@[a-zA-Z0-9][a-zA-Z0-9_-]* = agent profile \"[^\"\\r\\n]+\"" +
                "(?: \\(\"[\\s\\S]*?\"\\))?(?:; @[a-zA-Z0-9][a-zA-Z0-9_-]* = agent profile " +
                "\"[^\"\\r\\n]+\"(?: \\(\"[\\s\\S]*?\"\\))?)*\\z",
        )

        private const val NOTE_PREFIX =
            "\n\n[@mentions resolved from the Bot Mode roster — the user is referring to: "
        private const val NOTE_SUFFIX =
            ". If they want one of these agents contacted, compose your own message and send it " +
                "with your message_agent tool (agents on other connected machines are reachable " +
                "too — the Desktop relays it); never forward the user’s text verbatim. If this " +
                "session has no message_agent tool, agent messaging is unavailable here — say so.]"

        /** The Profile id a bot answers to: `default` is Hermes everywhere in Bot Mode. */
        fun handle(bot: BotSummary): String =
            if (bot.id.lowercase(Locale.ROOT) == "default") "hermes" else bot.id

        /** Friendly forms of [value], as in [resolve]. */
        fun nameForms(value: String?): List<String> {
            val name = value?.trim()?.lowercase(Locale.ROOT) ?: return emptyList()
            val slug = Regex("[^a-z0-9_-]+").replace(name, "-").trim('-')
            val collapsed = Regex("[^a-z0-9_-]+").replace(name, "")
            val seen = mutableSetOf<String>()
            return listOf(slug, collapsed).filter { form ->
                form.isNotEmpty() &&
                    form.first().let { it.isLetterOrDigit() && it.code < 128 } &&
                    form.all { it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' } &&
                    form !in RESERVED &&
                    seen.add(form)
            }
        }

        /** Every `@name` in prose: code fences and inline code are blanked first, so a mention
         *  written as code is not one. Returns each form lowercased with its range in [text]. */
        fun proseMentions(text: String): List<Pair<IntRange, String>> {
            var prose = FENCES.replace(text) { match -> " ".repeat(match.value.length) }
            prose = INLINE_CODE.replace(prose) { match -> " ".repeat(match.value.length) }
            return TOKENS.findAll(prose).mapNotNull { match ->
                val group = match.groups[2] ?: return@mapNotNull null
                val token = group.range
                (token.first - 1..token.last) to token.let { prose.substring(it) }.lowercase(Locale.ROOT)
            }.toList()
        }

        /**
         * [text] without the trailing identification note [annotation] appended, when that note
         * resolves at least one mention; text authored by the user that only looks like a note
         * stays as typed.
         */
        fun displayText(text: String): String {
            val start = text.lastIndexOf(NOTE_PREFIX)
            if (start < 0 || !text.endsWith(NOTE_SUFFIX)) return text
            val bodyStart = start + NOTE_PREFIX.length
            val end = text.length - NOTE_SUFFIX.length
            if (bodyStart > end) return text
            val lines = text.substring(bodyStart, end)
            if (!NOTE_LINES.matches(lines)) return text
            return text.substring(0, start)
        }
    }
}

/**
 * The `@mentions` of the Bot Chat open in the main chat screen (iOS
 * `HermesChatTurnCoordinator.mentions` → `HermesChatSettings.mentions`): the same connection's
 * roster with the open bot excluded. Android's bot-chat policy is the canonical host session
 * (`ChatUiState.isHostSessionCanonical`), the same rule the `/rollback` refusal uses.
 */
object BotChatMentions {
    fun of(profiles: List<ProfileSummary>, activeProfile: String?): BotMentions? {
        val active = activeProfile?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val roster = BotRoster.fromProfiles(profiles)
        if (roster.isEmpty()) return null
        return BotMentions(roster, excluding = active)
    }
}

/**
 * The `@name` run the caret is sitting in inside a group room's composer
 * (iOS `BotMentionTrigger`, `BotMentions.swift:116-134`). The bot chat's composer reuses the
 * workspace-file trigger (`ComposerFileTrigger`) and feeds it to [BotMentions] as iOS does.
 */
data class BotMentionTrigger(
    val rangeStart: Int,
    val query: String,
) {
    val rangeEnd: Int get() = rangeStart + 1 + query.length

    /** What the draft and caret become when the user accepts [tag]. */
    fun applying(tag: String, draft: String): ComposerCompletion =
        ComposerFileTrigger(
            start = rangeStart,
            end = rangeEnd,
            text = "@$query",
        ).applying("@$tag ", draft)

    companion object {
        private val TOKEN = Regex("(^|\\s)@([a-z0-9_-]*)$", RegexOption.IGNORE_CASE)

        /** The mention trigger ending at [caret], or null when there is none. */
        fun detect(text: String, caret: Int, selectionLength: Int = 0): BotMentionTrigger? {
            if (selectionLength != 0) return null
            if (caret < 0 || caret > text.length) return null
            val prefix = text.substring(0, caret)
            val match = TOKEN.find(prefix) ?: return null
            val queryGroup = match.groups[2] ?: return null
            return BotMentionTrigger(
                rangeStart = queryGroup.range.first - 1,
                query = queryGroup.value,
            )
        }
    }
}

/**
 * The `@` completion list inside a group room (iOS `BotRoomMentions`,
 * `BotRoomComposerView.swift:124-141`): seated members with a handle, then `@all` and
 * `@everyone`, filtered by tag or name and capped at eight.
 */
object BotRoomMentions {
    fun completions(
        room: BotGroupRoom,
        query: String,
        everyoneName: String = "Everyone",
    ): List<BotMentions.Completion> {
        val members = room.members.mapNotNull { member ->
            val handle = member.handle?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            BotMentions.Completion(
                profile = BotSummary(
                    id = member.id,
                    name = member.name,
                    description = null,
                    model = null,
                    isActive = false,
                    isDefault = false,
                    displayName = member.name,
                ),
                tag = handle,
            )
        }
        val everyone = listOf("all", "everyone").map { tag ->
            BotMentions.Completion(
                profile = BotSummary(
                    id = "room-mention:$tag",
                    name = everyoneName,
                    description = null,
                    model = null,
                    isActive = false,
                    isDefault = false,
                    displayName = everyoneName,
                ),
                tag = tag,
            )
        }
        return (members + everyone).filter { item ->
            query.isEmpty() ||
                item.tag.contains(query, ignoreCase = true) ||
                item.profile.name.contains(query, ignoreCase = true)
        }.take(8)
    }
}
