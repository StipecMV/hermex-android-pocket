package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.secure.SecretStore
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * A takeover this phone made and hasn't handed back. Saved before the acquire goes out, because a
 * phone that suspends before the reply could otherwise hold a lease with no record of its id. So
 * [viewerIds] names every id that may hold it: one once things settle, two while a return moves it
 * to a new socket's id. Each is a capability on the host, so this lives in encrypted storage.
 *
 * [lastInputEpochMillis] is saved when the app leaves the foreground and at takeover, so a killed
 * app's deadline errs early.
 *
 * Port of iOS `ScreenHold` (`Features/Screen/ScreenControl.swift:29-47`).
 */
data class ScreenHold(
    val viewerIds: List<String>,
    /** The host has answered for it. An unconfirmed hold the host doesn't show never landed. */
    val isConfirmed: Boolean,
    /** When this phone last sent input on it, in epoch milliseconds. */
    val lastInputEpochMillis: Long,
    /** Which kind of screen it's on, so a hand-back from Bots home goes the right way. */
    val source: ScreenSource,
) {
    /** The id that holds [lease], if any of [viewerIds] still does. */
    fun holder(lease: ScreenLease): String? = viewerIds.firstOrNull { lease.isHeldBy(it) }
}

/**
 * The holds on each configured server, by Profile, in one encrypted entry per server, so a hold
 * never shows under another server and server removal drops them together.
 *
 * iOS keeps these in the Keychain (`ScreenControl.swift:49-95`): one item per server, keyed by the
 * server's address. [SecretStore] is this app's Keychain — an AES-GCM payload under the Android
 * keystore — and it looks values up by key, so the same shape is one key per server here too.
 *
 * [revision] lets the Bots home follow a hand-back that finishes after its Screen has closed.
 */
class ScreenHoldStore(private val secrets: SecretStore) {
    private var revisionCounter = 0

    /** Bumped by every save or removal, so a caller can tell the store changed under it. */
    val revision: Int get() = revisionCounter

    /**
     * Every hold on [serverKey]. A document that doesn't decode reads as empty, as iOS's
     * `(try? JSONDecoder().decode(...)) ?? [:]` does (`:64-67`); a hold whose source this build
     * doesn't know is dropped rather than acted on with the wrong route.
     */
    fun holds(serverKey: String): Map<String, ScreenHold> {
        val stored = secrets.getString(storageKey(serverKey)) ?: return emptyMap()
        val decoded = runCatching { HermesJson.decodeFromString<Map<String, ScreenHoldWire>>(stored) }
            .getOrNull() ?: return emptyMap()
        return decoded.mapNotNull { (profile, wire) -> wire.toHold()?.let { profile to it } }.toMap()
    }

    fun hold(serverKey: String, profile: String): ScreenHold? = holds(serverKey)[profile]

    /**
     * Saves [hold] under [profile], or removes the entry for a null. Removing the last hold removes
     * the server's whole entry, as iOS deletes the Keychain item (`:73-82`).
     */
    fun save(hold: ScreenHold?, serverKey: String, profile: String) {
        val all = holds(serverKey).toMutableMap()
        if (hold == null) all.remove(profile) else all[profile] = hold
        if (all.isEmpty()) {
            secrets.remove(storageKey(serverKey))
        } else {
            val document = all.mapValues { (_, stored) -> ScreenHoldWire.from(stored) }
            secrets.putString(storageKey(serverKey), HermesJson.encodeToString(document))
        }
        revisionCounter += 1
    }

    /**
     * Forgets the hold only if it still names [viewerIds]. A reply about an old hold must not erase
     * one retaken since, by a quick switch away and back (`:84-89`).
     */
    fun forget(viewerIds: List<String>, serverKey: String, profile: String) {
        if (hold(serverKey, profile)?.viewerIds != viewerIds) return
        save(null, serverKey, profile)
    }

    /** Drops every hold on [serverKey]: server removal, or sign-out from it (`:91-94`). */
    fun removeAll(serverKey: String) {
        secrets.remove(storageKey(serverKey))
        revisionCounter += 1
    }

    /** The one key a server's holds live under; iOS scopes its Keychain item by the same address. */
    private fun storageKey(serverKey: String): String = "$STORAGE_KEY_PREFIX$serverKey"

    /**
     * The stored document's shape. Its own keys, so the write is this app's: iOS encodes
     * `ScreenHold`'s property names, and nothing here reads an iOS Keychain item.
     */
    @Serializable
    private data class ScreenHoldWire(
        @SerialName("viewer_ids") val viewerIds: List<String>,
        @SerialName("is_confirmed") val isConfirmed: Boolean,
        @SerialName("last_input") val lastInput: Long,
        @SerialName("source") val source: String,
    ) {
        fun toHold(): ScreenHold? {
            val kind = ScreenSource.entries.firstOrNull { it.wireName == source } ?: return null
            return ScreenHold(viewerIds, isConfirmed, lastInput, kind)
        }

        companion object {
            fun from(hold: ScreenHold): ScreenHoldWire = ScreenHoldWire(
                viewerIds = hold.viewerIds,
                isConfirmed = hold.isConfirmed,
                lastInput = hold.lastInputEpochMillis,
                source = hold.source.wireName,
            )
        }
    }

    companion object {
        /** One entry per server, as iOS's `keychain.load(.screenHolds, scope: server)` (`:64-66`). */
        const val STORAGE_KEY_PREFIX = "screen.holds|"
    }
}
