package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.repository.HermesLiveStatus
import com.uzairansar.hermex.data.repository.HermesSessionActivity
import com.uzairansar.hermex.data.repository.HermesSessionActivityResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * #648: the turn card that outlives its chat screen.
 *
 * The chat surface's own monitor (`StreamStatusNotifier`) follows one `ChatUiState` and dies with
 * the chat route, so leaving a running chat used to clear the card and lose the completion
 * notification too. When the chat screen closes while a turn still runs (a canonical Hermes host
 * turn has no WebUI stream id for `StreamRecoveryService` to follow), the route hands the turn to
 * this watch: it polls the host's `session.active_list`, keeps the ongoing card updated with what
 * the run is doing, and when the session is no longer listed as working posts the response-complete
 * notification (under `ResponseCompletionNotificationPolicy`, so only while the app is away) and
 * clears the card. A chat that is opened again stops its watch and its own monitor resumes.
 */
internal data class TurnWatchEntry(
    val serverId: String,
    val serverUrl: String,
    val sessionId: String,
    val keys: Set<String>,
    val title: String?,
    val startedAtMillis: Long,
    val sawActive: Boolean = false,
    val misses: Int = 0,
)

internal data class TurnWatchCard(
    val serverId: String,
    val sessionId: String,
    val title: String?,
    val content: String,
)

internal enum class TurnWatchAction { Working, Waiting, Finished, Keep, Expire }

internal object TurnNotificationWatchPolicy {
    /** A watch that never saw the session go quiet gives up after this long. */
    const val TIMEOUT_MILLIS: Long = 30 * 60 * 1000L

    /** `session.active_list` keys look like `agent:<profile>:local:dm:<id>`; the chat knows its ids. */
    fun matches(key: String, keys: Set<String>, sessionId: String): Boolean =
        key in keys || (sessionId.isNotBlank() && key.endsWith(":$sessionId"))

    fun liveStatus(
        states: Map<String, HermesLiveStatus>,
        keys: Set<String>,
        sessionId: String,
    ): HermesLiveStatus? =
        states.entries.firstOrNull { (key, _) -> matches(key, keys, sessionId) }?.value

    /**
     * What one `session.active_list` read means for [entry]. A session that is not listed counts
     * as finished once it was seen active, or on the second consecutive miss (a fresh watch must
     * not take the host's first lagging read for the end of the turn). A failed read keeps the
     * card and tries again.
     */
    fun action(
        entry: TurnWatchEntry,
        result: HermesSessionActivityResult,
        nowMillis: Long,
    ): TurnWatchAction {
        if (nowMillis - entry.startedAtMillis > TIMEOUT_MILLIS) return TurnWatchAction.Expire
        val live = when (result) {
            is HermesSessionActivityResult.Ready -> liveStatus(result.states, entry.keys, entry.sessionId)
            else -> return TurnWatchAction.Keep
        }
        return when (live) {
            HermesLiveStatus.Working -> TurnWatchAction.Working
            HermesLiveStatus.Waiting -> TurnWatchAction.Waiting
            null -> if (entry.sawActive || entry.misses >= 1) TurnWatchAction.Finished else TurnWatchAction.Keep
        }
    }

    fun next(
        entry: TurnWatchEntry,
        action: TurnWatchAction,
        result: HermesSessionActivityResult,
    ): TurnWatchEntry? = when (action) {
        TurnWatchAction.Working, TurnWatchAction.Waiting -> entry.copy(sawActive = true, misses = 0)
        TurnWatchAction.Keep ->
            if (result is HermesSessionActivityResult.Ready) entry.copy(misses = entry.misses + 1) else entry
        TurnWatchAction.Finished, TurnWatchAction.Expire -> null
    }
}

internal class TurnNotificationWatch(
    private val showCard: (TurnWatchCard) -> Unit,
    private val clearCard: (serverId: String, sessionId: String) -> Unit,
    private val showComplete: (serverId: String, sessionId: String) -> Unit,
    private val activityFor: (serverUrl: String) -> HermesSessionActivity?,
    private val completionAllowed: suspend () -> Boolean,
    private val label: (template: String, argument: String?) -> String,
    private val pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /** The polling loop's scope; null runs no loop, so tests drive [tick] themselves. */
    private val scope: CoroutineScope? = watchScope,
) {
    private val entries = ConcurrentHashMap<String, TurnWatchEntry>()
    private var loop: Job? = null

    fun watch(
        serverId: String,
        serverUrl: String,
        sessionId: String,
        keys: Collection<String>,
        title: String?,
        startedAtMillis: Long?,
    ) {
        if (serverId.isBlank() || sessionId.isBlank()) return
        entries[key(serverId, sessionId)] = TurnWatchEntry(
            serverId = serverId,
            serverUrl = serverUrl,
            sessionId = sessionId,
            keys = keys.filterTo(mutableSetOf()) { it.isNotBlank() },
            title = title?.trim()?.takeIf { it.isNotEmpty() },
            startedAtMillis = startedAtMillis ?: nowMillis(),
        )
        if (scope != null && loop?.isActive != true) {
            loop = scope.launch { runLoop() }
        }
    }

    fun stop(serverId: String, sessionId: String) {
        entries.remove(key(serverId, sessionId))
    }

    /** Forget every watch; [clearCards] also removes the cards they kept on the shade. */
    fun stopAll(clearCards: Boolean = false) {
        if (clearCards) entries.values.forEach { clearCard(it.serverId, it.sessionId) }
        entries.clear()
    }

    fun isWatching(serverId: String, sessionId: String): Boolean = entries.containsKey(key(serverId, sessionId))

    private suspend fun runLoop() {
        while (entries.isNotEmpty()) {
            tick()
            delay(pollIntervalMillis)
        }
        loop = null
    }

    /** One pass over every watched turn (the loop's step, the unit tests' entry point). */
    internal suspend fun tick() {
        val readers = mutableMapOf<String, HermesSessionActivity?>()
        for (entry in entries.values.toList()) {
            val reader = readers.getOrPut(entry.serverUrl) { activityFor(entry.serverUrl) }
            val result = if (reader == null) {
                HermesSessionActivityResult.Failed
            } else {
                try {
                    reader.read()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    HermesSessionActivityResult.Failed
                }
            }
            apply(entry, result)
        }
    }

    private suspend fun apply(entry: TurnWatchEntry, result: HermesSessionActivityResult) {
        val entryKey = key(entry.serverId, entry.sessionId)
        if (entries[entryKey] != entry) return
        val now = nowMillis()
        val action = TurnNotificationWatchPolicy.action(entry, result, now)
        when (action) {
            TurnWatchAction.Working -> {
                TurnNotificationWatchPolicy.next(entry, action, result)?.let { entries[entryKey] = it }
                val elapsed = ChatWorkingElapsedFormatter.label(entry.startedAtMillis, now)
                showCard(TurnWatchCard(entry.serverId, entry.sessionId, entry.title, label(ChatWorkingRowLabel.workingKey, elapsed)))
            }
            TurnWatchAction.Waiting -> {
                TurnNotificationWatchPolicy.next(entry, action, result)?.let { entries[entryKey] = it }
                showCard(
                    TurnWatchCard(
                        serverId = entry.serverId,
                        sessionId = entry.sessionId,
                        title = entry.title,
                        content = label(ChatActiveRunStatusKind.WaitingForUser.labelKey, null),
                    ),
                )
            }
            TurnWatchAction.Keep -> {
                TurnNotificationWatchPolicy.next(entry, action, result)?.let { entries[entryKey] = it }
            }
            TurnWatchAction.Finished -> {
                entries.remove(entryKey)
                if (completionAllowed()) showComplete(entry.serverId, entry.sessionId)
                clearCard(entry.serverId, entry.sessionId)
            }
            TurnWatchAction.Expire -> {
                entries.remove(entryKey)
                clearCard(entry.serverId, entry.sessionId)
            }
        }
    }

    private fun key(serverId: String, sessionId: String): String = "$serverId\u0000$sessionId"

    companion object {
        const val DEFAULT_POLL_INTERVAL_MILLIS: Long = 4_000L

        /** Process-lifetime scope: the watch outlives every chat screen it is handed turns by. */
        private val watchScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    }
}

/** The application installs the one watch; `ChatRoute` hands turns to it and takes them back. */
internal object TurnNotificationWatchRegistry {
    @Volatile
    var watch: TurnNotificationWatch? = null
}
