package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.ui.bots.BotAvatarFetch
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
 * The three answers stay apart (#716): a reply the host answered without an asset
 * ([BotAvatarFetch.Missing], `found: false` for a shape-only bot) lets the store drop that row
 * and keep fetching the rest of the roster; a host that never becomes ready, refuses the call,
 * or answers after [timeoutMillis] is [BotAvatarFetch.Failed], which ends the pass.
 */
class HostAvatarSource(
    private val openTransport: () -> ChatHostTransport,
    private val timeoutMillis: Long = READ_TIMEOUT_MILLIS,
) : BotAvatarStore.Source {

    override suspend fun avatar(profile: String): BotAvatarFetch {
        val name = profile.trim()
        if (name.isEmpty()) return BotAvatarFetch.Missing
        val request = HermesProfileCalls.getAvatarRequest(name)
        return withTimeoutOrNull(timeoutMillis) {
            val session = HostProfileSession(openTransport())
            try {
                when (val reply = session.call(request)) {
                    is BotProfileReply.Answered -> HermesProfileCalls.decodeAvatarAsset(reply.result)
                        ?.let(BotAvatarFetch::Asset)
                        ?: BotAvatarFetch.Missing
                    is BotProfileReply.Refused -> BotAvatarFetch.Failed
                }
            } finally {
                session.close()
            }
        } ?: BotAvatarFetch.Failed
    }

    private companion object {
        /** A gateway that does not answer one asset read this soon is not usable for a face. */
        const val READ_TIMEOUT_MILLIS = 10_000L
    }
}
