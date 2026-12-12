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
internal class FakeRelay : PushRelayRegistering {
    data class Call(
        val action: String,
        val installKey: String,
        val token: String,
        val identity: PushDeviceIdentity? = null,
        val preferences: PushPreferences? = null,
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
}
