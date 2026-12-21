package com.uzairansar.hermex.push

import com.uzairansar.hermex.data.secure.SecretStore

/** A [SecretStore] that keeps values in memory and records every key written to it. */
internal class MemorySecrets : SecretStore {
    val values = mutableMapOf<String, String>()
    val writtenKeys = mutableListOf<String>()
    var failWrites = false

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        if (failWrites) throw IllegalStateException("Secure storage is unavailable.")
        writtenKeys += key
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }

    override fun clearPrefix(prefix: String) {
        values.keys.toList().filter { it.startsWith(prefix) }.forEach(values::remove)
    }

    override fun update(transform: (Map<String, String>) -> Map<String, String>) {
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}

/**
 * The host side of a provisioning run as a recorder (iOS `PushProvisioningTests`' stubs).
 *
 * [reads] is consumed one per `readPairing` call and the last one repeats, which is how a run
 * behaves: the first read decides the plan, and every read after a gateway restart is a new
 * answer about the same host. [statuses] answers the writes by step name; a step that is not
 * listed answers 202, the status a host that accepted the write sends.
 */
internal class RecordingPushHost(
    reads: List<PushPairingRead> = listOf(PushPairingRead.Refused(PushHostState.UNREACHED)),
    var pluginOnDisk: Boolean? = null,
    private val statuses: Map<String, Int> = emptyMap(),
    private val writes: Map<String, (RecordingPushHost) -> Unit> = emptyMap(),
    /** What `GET api/env` answers for `HERMEX_PUSH_RELAY_URL`; null is "the host did not say". */
    var relayConfigured: Boolean? = null,
) : PushHostPreparing {
    private val pending = reads.ifEmpty { listOf(PushPairingRead.Refused(PushHostState.UNREACHED)) }
        .toMutableList()

    /** Every call, in order, by its route name — what the run asked for and when. */
    val calls = mutableListOf<String>()

    /** The relay address the host was last written, or null when none was. */
    var relayAddress: String? = null

    /** The value [setPluginEnabled] was last called with, or null when the plugin was never touched. */
    var pluginEnabled: Boolean? = null

    /** How many times the hub was read: a plan that does not need it must not ask. */
    var hubReads = 0

    /** How many times the host's relay env was checked before a write. */
    var relayReads = 0

    override suspend fun readPairing(): PushPairingRead {
        calls += PAIRING
        return if (pending.size == 1) pending.first() else pending.removeAt(0)
    }

    override suspend fun pluginOnDisk(): Boolean? {
        calls += HUB
        hubReads += 1
        return pluginOnDisk
    }

    override suspend fun setRelayAddress(value: String): Int {
        calls += RELAY
        val status = status(RELAY)
        if (status in 200..299) relayAddress = value
        return status
    }

    override suspend fun hasRelayAddress(): Boolean? {
        relayReads += 1
        return relayConfigured
    }

    override suspend fun installPlugin(): Int {
        calls += INSTALL
        writes[INSTALL]?.invoke(this)
        return status(INSTALL)
    }

    override suspend fun setPluginEnabled(enabled: Boolean): Int {
        calls += ENABLED
        val status = status(ENABLED)
        if (status in 200..299) pluginEnabled = enabled
        return status
    }

    override suspend fun restartGateway(): Int {
        calls += RESTART
        writes[RESTART]?.invoke(this)
        return status(RESTART)
    }

    private fun status(step: String): Int =
        if (statuses[step] == PushHostState.UNREACHED) throw java.io.IOException("unreachable") else
            statuses[step] ?: ACCEPTED

    companion object {
        const val PAIRING = "pairing"
        const val HUB = "hub"
        const val RELAY = "env"
        const val INSTALL = "install"
        const val ENABLED = "enable"
        const val RESTART = "restart"

        /** What a host answers to a write it accepted. */
        const val ACCEPTED = 202

        /** The full sequence, in the order the host needs it. */
        val FULL_SEQUENCE = listOf(PAIRING, RELAY, INSTALL, ENABLED, RESTART)
    }
}

/**
 * The relay contract as a host that records what it was asked (iOS `PushRegistrationTests`'
 * stubs). A device is keyed exactly the way the relay keys it — by install and token — so a
 * second registration of the same token replaces the first instead of adding one, and the
 * test can tell "nobody called" from "called twice, kept one".
 */
internal class FakeRelay : PushRelayRegistering, PushActivityRelaying {
    data class Call(
        val action: String,
        val installKey: String,
        val token: String,
        val identity: PushDeviceIdentity? = null,
        val preferences: PushPreferences? = null,
    )

    /** One activity-route call: `put` carries a token, `delete` retires the route. */
    data class ActivityCall(
        val action: String,
        val installKey: String,
        val deviceToken: String,
        val sessionID: String,
        val token: String = "",
    )

    data class Device(
        val installKey: String,
        val token: String,
        val applicationId: String,
        val environment: PushRelayEnvironment,
        val preferences: PushPreferences,
        /** How many times this (install, token) was registered; > 1 is a refresh, not a new device. */
        val registrations: Int,
    )

    val calls = mutableListOf<Call>()
    val devices = linkedMapOf<String, Device>()

    /** What the next register/delete answers. [PushRelayCall.Ok] unless a test says otherwise. */
    var registerAnswer: PushRelayCall = PushRelayCall.Ok
    var deleteAnswer: PushRelayCall = PushRelayCall.Ok

    /** What the next test notification answers. [PushRelayTestOutcome.Delivered] by default. */
    var testAnswer: PushRelayTestOutcome = PushRelayTestOutcome.Delivered

    /** Every test notification sent, by install key — the key itself never leaves the relay. */
    val testCalls = mutableListOf<String>()

    /** Every activity PUT/DELETE, in the order the relay saw them. */
    val activityCalls = mutableListOf<ActivityCall>()

    /** What the next activity PUT/DELETE answers. [PushRelayCall.Ok] unless a test says otherwise. */
    var activityAnswer: PushRelayCall = PushRelayCall.Ok

    val registrations: List<Call> get() = calls.filter { it.action == "register" }
    val deletions: List<Call> get() = calls.filter { it.action == "delete" }

    override suspend fun registerDevice(
        token: String,
        identity: PushDeviceIdentity,
        pairing: PushPairing,
    ): PushRelayCall {
        calls += Call("register", pairing.installKey, token, identity, pairing.preferences)
        if (registerAnswer != PushRelayCall.Ok) return registerAnswer

        val key = "${pairing.installKey}/$token"
        val previous = devices[key]
        devices[key] = Device(
            installKey = pairing.installKey,
            token = token,
            applicationId = identity.applicationId,
            environment = identity.environment,
            preferences = pairing.preferences,
            registrations = (previous?.registrations ?: 0) + 1,
        )
        return PushRelayCall.Ok
    }

    override suspend fun deleteDevice(token: String, pairing: PushPairing): PushRelayCall {
        calls += Call("delete", pairing.installKey, token)
        if (deleteAnswer != PushRelayCall.Ok) return deleteAnswer
        devices.remove("${pairing.installKey}/$token")
        return PushRelayCall.Ok
    }

    override suspend fun sendTestNotification(pairing: PushPairing): PushRelayTestOutcome {
        testCalls += pairing.installKey
        calls += Call("test", pairing.installKey, token = "")
        return testAnswer
    }

    override suspend fun registerActivity(
        token: String,
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall {
        activityCalls += ActivityCall("put", pairing.installKey, deviceToken, sessionID, token)
        return activityAnswer
    }

    override suspend fun deleteActivity(
        sessionID: String,
        deviceToken: String,
        pairing: PushPairing,
    ): PushRelayCall {
        activityCalls += ActivityCall("delete", pairing.installKey, deviceToken, sessionID)
        return activityAnswer
    }
}
