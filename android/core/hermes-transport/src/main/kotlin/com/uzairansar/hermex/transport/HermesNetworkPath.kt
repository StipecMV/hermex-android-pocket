package com.uzairansar.hermex.transport

/**
 * The parts of the device's network path an open chat reacts to (iOS `NetworkPathSnapshot`).
 *
 * `satisfied` is false only once the path is known to be unusable — a path that still
 * negotiates (an on-demand VPN) counts as satisfied, because waiting on it would never end.
 * `interfaces` are the carriers in preference order (`wifi`, `cellular`, …); an Android
 * mapping builds them from the network's transports.
 */
data class HermesNetworkPath(
    val satisfied: Boolean,
    val interfaces: List<String> = emptyList(),
) {
    /**
     * Whether this path is news after [previous]: reachability flipped, or the interfaces
     * changed while the path is satisfied. `null` is before the first update and counts as
     * satisfied, so only an offline first path is news.
     *
     * This is iOS `NetworkPathSnapshot.publishesChange`; it keeps identical platform updates
     * from waking the transport, while a Wi-Fi → cellular handover (same satisfied, new
     * carrier) still triggers the probe.
     */
    fun publishesChangeFrom(previous: HermesNetworkPath?): Boolean {
        val before = previous ?: return !satisfied
        if (before.satisfied != satisfied) return true
        return satisfied && before.interfaces != interfaces
    }
}
