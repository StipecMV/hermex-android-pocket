package com.uzairansar.hermex.data.screen

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hands back holds from outside a Screen view: the Bot Screen switch, a server switch or
 * sign-out (#376). Port of iOS `ScreenHolds` (`Features/Screen/ScreenControl.swift:108-185`).
 */
internal object ScreenHolds {
    /** The most any hand-back waits for a host, so a sign-out never hangs on one that's gone. */
    const val DEADLINE_MILLIS = 4_000L

    /**
     * Releases every hold on [serverKey], and forgets each the host answers for. One it can't
     * reach stays saved, so it is offered again next time, as iOS's `handBackAll` does
     * (`ScreenControl.swift:117-125,156-160`).
     *
     * [clientFor] builds one host client per Profile, closed after that Profile's hand-back. Null
     * for a server with no saved connection: nothing is released and every hold stays.
     */
    suspend fun handBackAll(
        serverKey: String,
        holds: ScreenHoldStore,
        clientFor: (profile: String) -> ScreenHostCalls?,
        deadlineMillis: Long = DEADLINE_MILLIS,
    ) {
        val saved = holds.holds(serverKey)
        if (saved.isEmpty()) return
        withTimeoutOrNull(deadlineMillis) {
            for ((profile, hold) in saved) {
                val client = clientFor(profile) ?: continue
                try {
                    client.release(hold.source, hold.viewerIds)
                    holds.forget(hold.viewerIds, serverKey, profile)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    // The host couldn't be reached: the hold stays saved for the next hand-back.
                } finally {
                    runCatching { client.close() }
                }
            }
        }
    }
}
