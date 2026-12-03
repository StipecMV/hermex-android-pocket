package com.uzairansar.hermex.push

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One Profile as the host's `profiles.list` reports it (iOS `HermesSessionLookup.profiles`).
 * Only the two fields a link needs: the name to read under, and whether it is the default.
 */
data class RelayPushProfile(val name: String, val isDefault: Boolean = false)

/**
 * One stored session row, reduced to what a subagent's push needs (iOS `HermesSessionLookup`'s
 * `BotJSON` reads of `model_config`, `parent_session_id` and `end_reason`).
 */
data class RelayPushSessionRow(
    /** The row's stored key; the host prefixes an unknown key onto the one session it answers, so this is checked. */
    val id: String?,
    val parentSessionId: String?,
    /** `model_config["_delegate_from"]`, the session that delegated to this one. */
    val delegateFrom: String?,
    val endReason: String?,
)

/**
 * The host reads a tap's parent lookup makes. An interface so the walk is asserted without a
 * network, an OkHttp client or Android, and so production can hand in
 * [HostRelayPushSessionSource].
 */
interface RelayPushSessionSource {
    /** Every Profile the host lists; empty when it lists none. */
    suspend fun profiles(): List<RelayPushProfile>

    /** [key]'s stored row under [profile], or null when that Profile has no session with it. */
    suspend fun row(key: String, profile: String): RelayPushSessionRow?
}

/** What a tapped session link opens, decided before any navigation (iOS `HermesSessionLookup.Outcome`). */
sealed interface RelayPushOpenTarget {
    /** The conversation to show: the child itself, or the session that delegated to it. */
    data class Session(val sessionId: String) : RelayPushOpenTarget

    /**
     * Nothing this link can prove how to open: no Profile has its key (iOS `.gone`), more than
     * one does and the link didn't say which (iOS `.ambiguous`), or the only parent it names
     * ended in compression, so whether it is the delegator is unproven.
     */
    data object Unresolved : RelayPushOpenTarget
}

/**
 * Finds the conversation a tapped session link opens (iOS `HermesSessionLookup.resolve`,
 * `HermesSessionLookup.swift:77-119`).
 *
 * A named Profile (`""` is the host's default, which `profiles.list` marks `is_default`) is one
 * read; with none, every Profile is read and only a key exactly one of them has opens. The host
 * answers an unknown key with the one session it prefixes, so a row whose `id` isn't the link's
 * key is no match — never a guess.
 *
 * A subagent's push names the child; the user follows the session that delegated to it
 * (`delegate_task` stamps `_delegate_from` on the child, so a marked row names its delegator
 * outright). A row without the mark goes one hop up through `parent_session_id`, unless that
 * parent ended in compression: it could be the subagent's own earlier segment or a delegator
 * that compressed, so the boundary is unproven and nothing opens. A child naming no parent
 * opens itself. Any failed read propagates and leaves the link unproven.
 */
class RelayPushConversationResolver(
    private val source: RelayPushSessionSource,
) {
    suspend fun resolve(
        sessionId: String,
        profile: String? = null,
        opensParent: Boolean = false,
    ): RelayPushOpenTarget {
        val key = sessionId.trim()
        if (key.isEmpty()) return RelayPushOpenTarget.Unresolved
        val hits = hits(key, profile)
        if (hits.size != 1) return RelayPushOpenTarget.Unresolved
        val (hitProfile, child) = hits.single()
        if (!opensParent) return RelayPushOpenTarget.Session(key)

        val delegator = child.delegateFrom?.trim()?.takeIf { it.isNotEmpty() }
        if (delegator != null) {
            val row = source.row(delegator, hitProfile) ?: return RelayPushOpenTarget.Unresolved
            return RelayPushOpenTarget.Session(row.id ?: delegator)
        }
        val parent = child.parentSessionId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return RelayPushOpenTarget.Session(key)
        val row = source.row(parent, hitProfile) ?: return RelayPushOpenTarget.Unresolved
        if (row.endReason == END_REASON_COMPRESSION) return RelayPushOpenTarget.Unresolved
        return RelayPushOpenTarget.Session(row.id ?: parent)
    }

    /** The Profiles [key] is stored under, as `(profile, row)`; an empty list is `.gone`. */
    private suspend fun hits(key: String, profile: String?): List<Pair<String, RelayPushSessionRow>> =
        profilesToRead(profile).mapNotNull { name ->
            source.row(key, name)
                ?.takeIf { row -> row.id == key }
                ?.let { row -> name to row }
        }

    private suspend fun profilesToRead(profile: String?): List<String> = when {
        profile == null -> source.profiles()
            .map { it.name.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        // `""` is the default Profile, named by the host rather than guessed.
        profile.isEmpty() -> listOfNotNull(
            source.profiles()
                .firstOrNull { it.isDefault }
                ?.name
                ?.trim()
                ?.takeIf { it.isNotEmpty() },
        )
        else -> listOf(profile)
    }

    private companion object {
        const val END_REASON_COMPRESSION = "compression"
    }
}

/**
 * `model_config["_delegate_from"]` from a session row (iOS `BotJSON.modelConfigText`): the value
 * is an object on current hosts and a JSON string on older ones, so a string is decoded first.
 * Blank, absent and malformed all read as "no delegator".
 */
internal fun relayPushDelegateFrom(modelConfig: JsonElement?): String? {
    val element = when (val raw = modelConfig) {
        null -> return null
        is JsonPrimitive -> raw.takeIf { it.isString }
            ?.content
            ?.let { text -> runCatching { HermesJson.parseToJsonElement(text) }.getOrNull() }
            ?: return null
        else -> raw
    }
    val value = (element as? JsonObject)?.get(DELEGATE_FROM_KEY) as? JsonPrimitive
    return value?.contentOrNull?.takeIf { it.isNotBlank() }
}

private const val DELEGATE_FROM_KEY = "_delegate_from"

/**
 * The host reads a tap's parent lookup takes, over the saved connection's client (iOS
 * `BotClient.sessionRow` → `GET /api/sessions/{key}?profile=`, the same row the Move reconcile
 * reads).
 */
class HostRelayPushSessionSource(
    private val client: HermesApiClient,
) : RelayPushSessionSource {
    override suspend fun profiles(): List<RelayPushProfile> = client.profiles().profiles.orEmpty().map { profile ->
        RelayPushProfile(name = profile.name.orEmpty(), isDefault = profile.isDefault == true)
    }

    override suspend fun row(key: String, profile: String): RelayPushSessionRow? {
        val row = client.sessionRow(profile, key) ?: return null
        return RelayPushSessionRow(
            id = row.id,
            parentSessionId = row.parentSessionId,
            delegateFrom = relayPushDelegateFrom(row.modelConfig),
            endReason = row.endReason,
        )
    }
}
