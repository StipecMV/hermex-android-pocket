package com.uzairansar.hermex.widget

import com.uzairansar.hermex.providerlimits.ProviderLimitCard
import java.time.Instant

/**
 * Writes the Limits widget's snapshot (#1409/#433) from what a Hermes server's Usage screen
 * loaded, and clears it when its server stops being the one in use. Usage is the only refresh:
 * nothing here polls or reads the host.
 *
 * A load takes a [Ticket] before it awaits the host and hands it back with the cards. Only the
 * newest ticket writes, so a closed Usage screen's late load can't replace the Profile opened
 * after it. Every invalidation (a server switch, sign-out, the server's removal) also ends the
 * newest ticket before clearing the file, so a load that started earlier can never write its old
 * result back.
 *
 * The Kotlin twin of iOS `ProviderLimitsPublisher`; Android has no bot connection records, so a
 * [Scope] carries the server URL and Profile only.
 */
class ProviderLimitsPublisher(
    private val file: ProviderLimitsSnapshotFile?,
    private val reloadWidget: () -> Unit = {},
) {
    /** The Usage screen whose cards a load publishes. */
    data class Scope(val serverUrl: String, val profile: String)

    class Ticket internal constructor(val scope: Scope, internal val generation: Int)

    private var generation = 0
    /** The newest ticket's scope, while a load may still write it. */
    private var ticketScope: Scope? = null

    /** Taken by a Usage load before it reads the host; it supersedes every earlier ticket. */
    @Synchronized
    fun ticket(scope: Scope): Ticket {
        generation += 1
        ticketScope = scope
        return Ticket(scope, generation)
    }

    /**
     * Writes [cards] (the ones in [stale] kept from before a failed refresh) for [ticket]'s scope,
     * unless something invalidated it since. Only percentage windows go in, and each provider
     * keeps its own measurement time. An unchanged snapshot is not written again. Returns true
     * when the snapshot was written.
     */
    @Synchronized
    fun publish(
        cards: List<ProviderLimitCard>,
        stale: Set<String>,
        with: Ticket,
        now: Instant = Instant.now(),
    ): Boolean {
        if (with.generation != generation) return false
        val target = file ?: return false
        val providers = cards.take(ProviderLimitsSnapshot.MaxProviders).mapNotNull { card ->
            val windows = card.rows.mapNotNull { row ->
                row.remainingPercent?.let { percent ->
                    ProviderLimitsSnapshot.Window(
                        label = row.label,
                        remainingPercent = percent,
                        resetAt = row.resetAt?.toEpochSecondsDouble(),
                    )
                }
            }
            if (windows.isEmpty()) return@mapNotNull null
            ProviderLimitsSnapshot.Provider(
                id = card.id,
                title = card.title,
                updatedAt = card.updatedAt?.toEpochSecondsDouble(),
                isStale = stale.contains(card.id),
                windows = windows.take(ProviderLimitsSnapshot.MaxWindows),
            )
        }
        val publishedAt = now.toEpochSecondsDouble()
        val snapshot = ProviderLimitsSnapshot(
            serverKey = BotWidgetDestination.serverKey(with.scope.serverUrl),
            profile = with.scope.profile,
            publishedAt = publishedAt,
            providers = providers,
        )
        val current = target.read()
        if (current != null && current.published(at = publishedAt) == snapshot) return false
        if (!target.write(snapshot)) return false
        reloadWidget()
        return true
    }

    /** Ends every load in flight, then empties the widget. True when a snapshot was removed. */
    @Synchronized
    fun invalidate(): Boolean {
        generation += 1
        ticketScope = null
        val removed = file?.remove() == true
        if (removed) reloadWidget()
        return removed
    }

    /**
     * [invalidate] when the snapshot, or a load still in flight, is [serverUrl]'s and, given an
     * [unlessProfile], names another Profile. Removing or signing in to an unrelated server leaves
     * the widget as it is.
     */
    @Synchronized
    fun invalidate(serverUrl: String, unlessProfile: String? = null): Boolean {
        val key = BotWidgetDestination.serverKey(serverUrl)
        val written = file?.read()?.let { listOf(it.serverKey to it.profile) }.orEmpty()
        val loading = ticketScope?.let { scope -> listOf(BotWidgetDestination.serverKey(scope.serverUrl) to scope.profile) }.orEmpty()
        val matches = (written + loading).any { (scopeKey, profile) ->
            scopeKey == key && profile != unlessProfile
        }
        if (!matches) return false
        return invalidate()
    }
}
