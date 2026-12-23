package com.uzairansar.hermex.data.connection

import com.uzairansar.hermex.core.model.HostStatusResponse

/**
 * The two public `/api/status` facts that decide a host socket's routing, as iOS
 * `HermesConnection.SocketShape` does (#1931): whether the host relays sessions (`session_relay`,
 * so each Profile needs its own `?profile=` socket) and whether it names its install publicly
 * (`install_id`, which separates a dashboard from a gateway Webapp). Both are only present on a
 * live host's status; a restart that swaps dashboard modes can change either without changing
 * the saved sign-in secret, so the socket re-check compares this shape rather than a credential.
 */
data class HermesSocketShape(
    val relays: Boolean,
    val namesInstall: Boolean,
) {
    companion object {
        fun of(status: HostStatusResponse): HermesSocketShape = HermesSocketShape(
            relays = status.sessionRelay != null,
            namesInstall = status.installId?.trim()?.isNotEmpty() == true,
        )
    }
}
