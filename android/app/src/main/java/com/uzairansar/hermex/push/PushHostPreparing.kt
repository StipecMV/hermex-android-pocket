package com.uzairansar.hermex.push

/**
 * What a host still needs before it can hand out pairing keys, as its own answers say (iOS
 * `HermexPushProvisioner.HostState`, 2.2.0).
 *
 * The pairing route is asked first because it is the only answer that says "this host is
 * already sending": a 200 pairs as it stands, with no install and no restart interrupting
 * work running there. A 409 means the plugin is loaded and only lacks a relay address — the
 * plugin re-reads that value, so it needs no reinstall and no restart either. Only a plugin
 * that is off or missing gets the full sequence.
 */
sealed interface PushHostState {
    /** The host already answers with usable keys; pairing is all that is left. */
    data class Paired(val pairing: PushPairing) : PushHostState

    /** 409: the plugin is loaded but names no relay, so `HERMEX_PUSH_RELAY_URL` goes first. */
    data object RelayUnset : PushHostState

    /** Off or absent from disk: the whole sequence — relay, install, enable, restart. */
    data object NotInstalled : PushHostState

    /**
     * On disk but not mounted: it was installed after the dashboard started, and only
     * restarting `hermes dashboard` on the host loads it (iOS #1178). A gateway restart is
     * not enough, and this build cannot restart the dashboard, so the run says so.
     */
    data object NeedsDashboardRestart : PushHostState

    /** 200 with keys nothing could use: the plugin is older than this build expects. */
    data object Unusable : PushHostState

    /** Any other refusal, or none at all: [status] is 0 when the host never answered. */
    data class Refused(val status: Int) : PushHostState

    companion object {
        /** The status a host that never answered is reported with. */
        const val UNREACHED = 0

        /**
         * The host's state, from its pairing answer and — only for a route that is on but
         * unmounted — whether the hub lists the plugin on disk. A hub reply without a
         * plugins list leaves the 404 unexplained, exactly as iOS does.
         */
        fun classify(read: PushPairingRead, pluginOnDisk: Boolean? = null): PushHostState = when (read) {
            is PushPairingRead.Paired -> Paired(read.pairing)
            PushPairingRead.RelayUrlUnset -> RelayUnset
            PushPairingRead.Unusable -> Unusable
            is PushPairingRead.RouteMissing -> when (read.reason) {
                PushRouteMissing.PluginOff -> NotInstalled
                PushRouteMissing.NotMounted -> when (pluginOnDisk) {
                    true -> NeedsDashboardRestart
                    false -> NotInstalled
                    null -> Refused(404)
                }
            }
            is PushPairingRead.Refused -> Refused(read.status)
        }
    }
}

/**
 * The host side of a provisioning run: the dashboard's own plugin, environment and gateway
 * routes (iOS `BotDashboardClient`), on a signed-in session this app already holds.
 *
 * Every write changes the user's server. Nothing here is called on its own: only a confirmed
 * Enable or Disable reaches it, and only in the order the machine allows
 * ([PushPairingMachine]). A write answers with the HTTP status it got, or
 * [PushHostState.UNREACHED] when the request never got an answer, which the screen renders as
 * "could not be reached" rather than as a refusal code.
 */
interface PushHostPreparing {
    /** `GET api/plugins/hermex-push/pairing`, classified by [PushPairingHostApi.readPairing]. */
    suspend fun readPairing(): PushPairingRead

    /** `GET api/dashboard/plugins/hub`: whether `hermex-push` is on the host's disk. */
    suspend fun pluginOnDisk(): Boolean?

    /** `PUT api/env`: one relay address, under the plugin's own key. */
    suspend fun setRelayAddress(value: String): Int

    /**
     * Whether `HERMEX_PUSH_RELAY_URL` already has a value on the host (`GET api/env`), or
     * null when the host did not say. Used before writing the default relay, so a host that
     * already names its own relay — e.g. after the plugin was disabled during a teardown and
     * its env kept the value — is not pointed at a different relay on the next enable.
     */
    suspend fun hasRelayAddress(): Boolean? = null

    /** `POST api/dashboard/agent-plugins/install`, over any existing copy. */
    suspend fun installPlugin(): Int

    /**
     * `POST api/dashboard/agent-plugins/hermex-push/{enable|disable}`. Disabling is never a
     * delete: the plugin's folder is where the host's key pair lives.
     */
    suspend fun setPluginEnabled(enabled: Boolean): Int

    /** `POST api/gateway/restart`, so a newly installed or enabled plugin is loaded. */
    suspend fun restartGateway(): Int

    /** `plugin_version` from `GET api/plugins/hermex-push/capabilities`, or null. */
    suspend fun loadedPluginVersion(): PushPluginVersion? = null

    /** The `plugin.yaml` version from the hub listing, or null. */
    suspend fun installedPluginVersion(): PushPluginVersion? = null
}
