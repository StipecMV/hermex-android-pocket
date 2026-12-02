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
}
