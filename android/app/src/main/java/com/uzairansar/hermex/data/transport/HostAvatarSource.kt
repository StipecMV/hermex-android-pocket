package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.ui.bots.BotAvatarStore
import com.uzairansar.hermex.ui.bots.BotProfileReply
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [BotAvatarStore.Source] over the host's `/api/ws` gateway: one `profiles.get_asset` for one
 * Profile's avatar, the read iOS makes through `BotAvatarStore.refresh` (`HermesCall
 * .profilesGetAsset`). A fresh [HostProfileSession] per avatar dials the socket, waits for
 * `gateway.ready`, sends the request and closes the socket as soon as the answer lands — the
 * roster's avatars are snapshots, not subscriptions.
 *
 * A host that never becomes ready, refuses the call, or answers after [timeoutMillis] yields
 * null rather than an error: the row keeps its letter tile, and the next refresh retries.
 */
class HostAvatarSource(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : BotAvatarStore.Source {

    override suspend fun avatar(profile: String): String? {
        val name = profile.trim()
        if (name.isEmpty()) return null
        val request = HermesProfileCalls.getAvatarRequest(name)
        return withTimeoutOrNull(timeoutMillis) {
            val session = HostProfileSession(openTransport())
            try {
                when (val reply = session.call(request)) {
                    is BotProfileReply.Answered -> HermesProfileCalls.decodeAvatarAsset(reply.result)
                    is BotProfileReply.Refused -> null
                }
            } finally {
                session.close()
            }
        }
    }

    private companion object {
        /** A gateway that does not answer one asset read this soon is not usable for a face. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
