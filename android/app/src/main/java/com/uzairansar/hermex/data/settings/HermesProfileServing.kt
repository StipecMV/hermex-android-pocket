package com.uzairansar.hermex.data.settings

import kotlinx.serialization.json.JsonObject

/**
 * A bot credential two Profiles both hold, which keeps a gateway from serving every Profile
 * (iOS `HermesDuplicateBot`, `HermesProfileServing.swift:5-43`). Read from the prose of upstream's
 * `duplicate_credential_lines`, the one blocker Hermex fixes itself: names only, never a value.
 */
data class HermesDuplicateBot(
    /** The Profile that claims the bot first and answers on it today. */
    val keeper: String,
    val other: String,
    /** The platform id, such as `telegram`. */
    val platform: String,
    /**
     * The `.env` names that hold the credential; empty when the host names none, as for a token set
     * only in config.yaml, which Hermex can't remove.
     */
    val keys: List<String>,
) {
    val id: String get() = "$keeper\u001F$other\u001F$platform"

    /** The platform as people write it: `telegram` reads Telegram. */
    val platformName: String
        get() {
            val known = mapOf(
                "whatsapp" to "WhatsApp",
                "imessage" to "iMessage",
                "wecom" to "WeCom",
                "qq" to "QQ",
                "sms" to "SMS",
            )
            return known[platform] ?: platform.capitalizedWords()
        }

    companion object {
        private val PATTERN = Regex(
            "Profiles '([^']+)' and '([^']+)' both hold the same ([\\w-]+) credential \\(([^)]*)\\):.*?hermes gateway migrate --multiplex\\.",
            RegexOption.DOT_MATCHES_ALL,
        )

        /** Every duplicate bot in [text], and whatever else it says once they are taken out. */
        fun parse(text: String): Pair<List<HermesDuplicateBot>, String> {
            val matches = PATTERN.findAll(text).toList()
            var rest = text
            matches.reversed().forEach { match ->
                rest = rest.removeRange(match.range)
            }
            val bots = matches.map { match ->
                val names = match.groupValues[4].split('/').filter { it.isNotEmpty() }
                val removable = names.isNotEmpty() && names.all { name ->
                    name.all { it.isUpperCase() || it.isDigit() || it == '_' }
                }
                HermesDuplicateBot(
                    keeper = match.groupValues[1],
                    other = match.groupValues[2],
                    platform = match.groupValues[3],
                    keys = if (removable) names else emptyList(),
                )
            }
            return bots to rest
        }

        /** Whether [rest] from `parse` says nothing more: only the separators between blockers. */
        fun isEmpty(rest: String): Boolean = rest.all { it == ';' || it.isWhitespace() }
    }
}

/**
 * Why a gateway's Webapp serves only one Profile (iOS `HermesStandaloneReason`): the host's own
 * words, from the signed-in `/api/status`'s `multiplex_standalone_reason`, and a plain summary when
 * Hermex recognizes every blocker in them. The host gives blockers as prose only, so an
 * unrecognized one leaves [summary] nil and the host's words stand on their own.
 */
data class HermesStandaloneReason(val hostText: String, val summary: SettingText.Key?) {
    constructor(hostText: String) : this(hostText, summaryOf(hostText))

    companion object {
        /**
         * "dev and default use the same Telegram and Discord bots." when every blocker is a
         * duplicate bot shared by one pair of Profiles; nil for anything else.
         */
        private fun summaryOf(text: String): SettingText.Key? {
            val (bots, rest) = HermesDuplicateBot.parse(text)
            val first = bots.firstOrNull() ?: return null
            if (!HermesDuplicateBot.isEmpty(rest)) return null
            if (!bots.all { it.keeper == first.keeper && it.other == first.other }) return null
            val platforms = mutableListOf<String>()
            bots.forEach { bot -> if (bot.platformName !in platforms) platforms.add(bot.platformName) }
            if (platforms.size == 1) {
                return SettingText.Key("%@ and %@ use the same %@ bot.", listOf(first.other, first.keeper, platforms[0]))
            }
            return SettingText.Key("%@ and %@ use the same %@ bots.", listOf(first.other, first.keeper, formatAndList(platforms)))
        }

        /** Swift `formatted(.list(type: .and))` for English: `A`, `A and B`, `A, B, and C`. */
        private fun formatAndList(items: List<String>): String = when (items.size) {
            0 -> ""
            1 -> items[0]
            2 -> "${items[0]} and ${items[1]}"
            else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
        }
    }
}

/**
 * What the signed-in `/api/status` says about which Profiles a gateway serves (iOS
 * `HermesProfileServing`). Only a gateway's Webapp reads it: a dashboard serves every Profile itself.
 */
data class HermesProfileServing(
    /** Why the gateway serves only one Profile; nil when it serves every one, or when the host doesn't say. */
    val reason: HermesStandaloneReason?,
    /** The host's Profiles, parked ones left out: what serving every Profile would serve. */
    val profileCount: Int,
) {
    constructor(status: JsonObject) : this(
        reason = servingReason(status),
        profileCount = servedProfileCount(status),
    )

    private companion object {
        fun servingReason(status: JsonObject): HermesStandaloneReason? =
            status.text("multiplex_standalone_reason")?.takeIf { it.isNotEmpty() }?.let(::HermesStandaloneReason)

        fun servedProfileCount(status: JsonObject): Int {
            val parked = (status.list("parked_profiles") ?: emptyList()).mapNotNull { it.textValue() }.toSet()
            return (status.list("profiles") ?: emptyList()).mapNotNull { it.textValue() }.count { it !in parked }
        }
    }
}

/**
 * `GET /api/gateway/migrate/plan`, the preflight for serving every Profile from one gateway (iOS
 * `HermesMigrationPlan`). Never gate on its `eligible`: that is `hermes update`'s bar for migrating
 * on its own, false on a host where no Profile runs its own gateway even when the migrate command
 * works.
 */
class HermesMigrationPlan(private val plan: JsonObject, unhandled: Set<String> = emptySet()) {
    /** Duplicate bots Hermex can remove a credential for. */
    val duplicateBots: List<HermesDuplicateBot>
    /** Every other blocker, in the host's words, a duplicate bot `unhandling` names included. */
    val otherBlockers: List<String>
    /** The host's notices about a platform whose address moves under `/p/<profile>/`. */
    val movedListeners: List<String>
    /**
     * One gateway serves every Profile: upstream's `already_multiplexed`, which turns true as soon
     * as the migration writes the flag, and the live gateway's `live_served` naming more than one
     * Profile, which only the restarted multiplexer records.
     */
    val servesEveryProfile: Boolean

    init {
        val bots = mutableListOf<HermesDuplicateBot>()
        val others = mutableListOf<String>()
        (plan.list("blockers") ?: emptyList()).mapNotNull { it.textValue() }.forEach { blocker ->
            val (found, rest) = HermesDuplicateBot.parse(blocker)
            val bot = found.firstOrNull()
            if (found.size == 1 && bot != null && bot.keys.isNotEmpty() && HermesDuplicateBot.isEmpty(rest) && bot.id !in unhandled) {
                bots.add(bot)
            } else {
                others.add(blocker)
            }
        }
        duplicateBots = bots
        otherBlockers = others
        // Upstream's `_check_secondary_port_binders` notice; the others are about `hermes update`.
        movedListeners = (plan.list("notices") ?: emptyList())
            .mapNotNull { it.textValue() }
            .filter { it.contains("moves onto the default listener") }
        servesEveryProfile = plan.flag("already_multiplexed") == true && (plan.list("live_served")?.size ?: 0) > 1
    }

    val isBlocked: Boolean get() = duplicateBots.isNotEmpty() || otherBlockers.isNotEmpty()

    /**
     * This plan with [ids] among the blockers the fix doesn't handle: duplicates a removal didn't
     * clear, as when the token lives in config.yaml rather than the `.env`.
     */
    fun unhandling(ids: Set<String>): HermesMigrationPlan = HermesMigrationPlan(plan, unhandled = ids)
}

/** The gateway migration client's surface the Serve Every Profile screen drives. */
interface GatewayMigrationClient {
    suspend fun plan(): HermesMigrationPlan
    suspend fun remove(bot: HermesDuplicateBot, profile: String)
    suspend fun migrate()
    /** Whether [profile]'s chats open on this Webapp, joining its socket for a moment. */
    suspend fun opens(profile: String): Boolean
}
