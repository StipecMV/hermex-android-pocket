package com.uzairansar.hermex.push

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The relay activity-token leg behind the foreground-service card (iOS
 * `PushActivityRegistrar`, `Push/PushRegistrar.swift:520-614`, v2.2.0). Ported case by case
 * from `PushRegistrationTests.swift:863-1301`: the route is `(relay, install, device token,
 * session)`, calls serialize, a device refresh republishes and a teardown deletes.
 *
 * Android's difference is the token's source: iOS registers ActivityKit's per-card
 * `pushToken`; Android has no such token, so `registerCard` registers the pairing's FCM
 * registration token (`registeredToken`). Everything on the wire is the iOS shape.
 */
class PushActivityRegistrarTest {
    private val relayUrl = "https://relay.example.test"
    private val installA = "a".repeat(64)
    private val installB = "b".repeat(64)
    private val serverA = "https://a.example.test"
    private val serverB = "https://b.example.test"

    private fun pairing(install: String, token: String? = "device") =
        PushPairing(relayUrl = relayUrl, installKey = install, previewKey = "k", registeredToken = token)

    private class ActivityRelaySpy : PushActivityRelaying {
        data class Call(
            val action: String,
            val installKey: String,
            val sessionID: String,
            val deviceToken: String,
            val token: String = "",
        ) {
            val label: String get() = if (action == "put") "put:$token" else "delete"
        }

        val calls = mutableListOf<Call>()
        var failure = false
        var putEntered: CompletableDeferred<Unit>? = null
        var putGate: CompletableDeferred<Unit>? = null

        override suspend fun registerActivity(
            token: String,
            sessionID: String,
            deviceToken: String,
            pairing: PushPairing,
        ): PushRelayCall {
            calls += Call("put", pairing.installKey, sessionID, deviceToken, token)
            putEntered?.complete(Unit)
            putGate?.await()
            return if (failure) PushRelayCall.Refused(503) else PushRelayCall.Ok
        }

        override suspend fun deleteActivity(
            sessionID: String,
            deviceToken: String,
            pairing: PushPairing,
        ): PushRelayCall {
            calls += Call("delete", pairing.installKey, sessionID, deviceToken)
            return if (failure) PushRelayCall.Refused(503) else PushRelayCall.Ok
        }
    }

    @Test
    fun tokenRotationAndServersStayScoped() = runBlocking {
        val wire = ActivityRelaySpy()
        val a = pairing(installA, "device-a")
        val b = pairing(installB, "device-b")
        val registrar = PushActivityRegistrar(wire) { server -> if (server == serverA) a else b }
        registrar.register("a", serverA, "runtime", "first")
        registrar.register("b", serverB, "runtime", "other")
        registrar.register("a", serverA, "runtime", "rotated")
        registrar.retire("a")

        assertEquals(listOf("put:first", "put:other", "delete", "put:rotated", "delete"), wire.calls.map { it.label })
        assertEquals(listOf(installA, installB, installA, installA, installA), wire.calls.map { it.installKey })
        assertFalse(registrar.isRegistered("a"))
        assertTrue(registrar.isRegistered("b"))
    }

    @Test
    fun unpairedAndFailedRegistrationNeverClaimARegisteredRoute() = runBlocking {
        val wire = ActivityRelaySpy()
        var keys: PushPairing? = null
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.register("a", serverA, "runtime", "token")
        assertTrue(wire.calls.isEmpty())
        assertFalse(registrar.isRegistered("a"))
        keys = pairing(installA, "device")
        wire.failure = true
        registrar.refresh()
        assertFalse(registrar.isRegistered("a"))
        wire.failure = false
        registrar.refresh()
        assertTrue(registrar.isRegistered("a"))
        keys = null
        assertFalse(registrar.isRegistered("a"))
        registrar.refresh()
        assertEquals("delete", wire.calls.last().label)
    }

    @Test
    fun retiringDuringPutDeletesBeforeTheReplacementRegisters() = runBlocking {
        val wire = ActivityRelaySpy()
        val keys = pairing(installA, "device")
        val registrar = PushActivityRegistrar(wire) { keys }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        wire.putEntered = entered
        wire.putGate = release
        val first = launch { registrar.register("old", serverA, "runtime", "old") }
        entered.await()
        val retiring = launch { registrar.retire("old") }
        yield()
        wire.putEntered = null
        wire.putGate = null
        val replacement = launch { registrar.register("new", serverA, "runtime", "new") }
        yield()
        release.complete(Unit)
        first.join()
        retiring.join()
        replacement.join()

        assertEquals(listOf("put:old", "delete", "put:new"), wire.calls.map { it.label })
        assertFalse(registrar.isRegistered("old"))
        assertTrue(registrar.isRegistered("new"))
    }

    @Test
    fun deviceRefreshRepublishesActivitiesAndForgetCannotReviveThem() = runBlocking {
        val wire = ActivityRelaySpy()
        var keys = pairing(installA, "old-device")
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.register("a", serverA, "runtime", "activity")
        keys = keys.copy(registeredToken = "new-device")
        registrar.refresh(republish = true)
        assertEquals(listOf("put:activity", "delete", "put:activity"), wire.calls.map { it.label })
        assertEquals("old-device", wire.calls[1].deviceToken)
        assertEquals("new-device", wire.calls[2].deviceToken)
        wire.failure = true
        registrar.refresh(republish = true)
        assertFalse(registrar.isRegistered("a"))
        wire.failure = false
        registrar.refresh()
        assertTrue(registrar.isRegistered("a"))
        registrar.forget(serverA)
        val count = wire.calls.size
        registrar.refresh(republish = true)
        assertEquals(count, wire.calls.size)
        assertFalse(registrar.isRegistered("a"))
    }

    @Test
    fun failedRetirementBlocksReplacementUntilCleanupSucceeds() = runBlocking {
        val wire = ActivityRelaySpy()
        val keys = pairing(installA, "device")
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.register("old", serverA, "runtime", "old")
        wire.failure = true
        registrar.retire("old")
        registrar.register("new", serverA, "runtime", "new")
        assertFalse(wire.calls.any { it.label == "put:new" })
        wire.failure = false
        registrar.refresh()
        assertEquals("put:new", wire.calls.last().label)
        assertTrue(registrar.isRegistered("new"))
    }

    @Test
    fun relaunchedActivityCanDeleteItsRegistrationWithoutSeeingAToken() = runBlocking {
        val wire = ActivityRelaySpy()
        val keys = pairing(installA, "device")
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.retire("persisted", serverA, "runtime")
        assertEquals(listOf("delete"), wire.calls.map { it.label })
        assertEquals("runtime", wire.calls.single().sessionID)
    }

    @Test
    fun anActivityMovedToANewKeyRetiresItsOldRoute() = runBlocking {
        val wire = ActivityRelaySpy()
        val keys = pairing(installA, "device")
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.register("a", serverA, "tip", "token")
        registrar.register("a", serverA, "tip-2", "token")
        assertEquals(listOf("put:token", "delete", "put:token"), wire.calls.map { it.label })
        assertEquals(listOf("tip", "tip", "tip-2"), wire.calls.map { it.sessionID })
        assertTrue(registrar.isRegistered("a"))
    }

    @Test
    fun cleanupOnASharedEntrySparesTheRouteTheOtherEntryReplaced() = runBlocking {
        val wire = ActivityRelaySpy()
        val keys = pairing(installA, "device")
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.register("a", serverA, "runtime", "a")
        registrar.register("b", serverB, "runtime", "b")
        registrar.retire("a")
        registrar.retire("persisted", serverA, "runtime")
        registrar.forget(serverA)
        assertEquals(listOf("put:a", "put:b"), wire.calls.map { it.label })
        assertTrue(registrar.isRegistered("b"))
    }

    @Test
    fun aCardRegistersThePairingsFcmTokenAsItsActivityToken() = runBlocking {
        val wire = ActivityRelaySpy()
        val keys = pairing(installA, "fcm-device-token")
        val registrar = PushActivityRegistrar(wire) { keys }

        registrar.registerCard("card", serverA, "session-1")

        val call = wire.calls.single()
        assertEquals("put", call.action)
        assertEquals("fcm-device-token", call.token)
        assertEquals("fcm-device-token", call.deviceToken)
        assertEquals("session-1", call.sessionID)
        assertTrue(registrar.isRegistered("card"))
    }

    @Test
    fun anUnpairedCardRegistersNothing() = runBlocking {
        val wire = ActivityRelaySpy()
        val registrar = PushActivityRegistrar(wire) { null }

        registrar.registerCard("card", serverA, "session-1")

        assertTrue(wire.calls.isEmpty())
        assertFalse(registrar.isRegistered("card"))
    }

    @Test
    fun aPreferenceChangeDoesNotRetireALiveCard() = runBlocking {
        val wire = ActivityRelaySpy()
        var keys = pairing(installA, "device")
        val registrar = PushActivityRegistrar(wire) { keys }
        registrar.registerCard("a", serverA, "runtime")
        keys = keys.copy(preferences = PushPreferences(previews = false))
        assertTrue(registrar.isRegistered("a"))
        registrar.refresh()
        assertEquals(listOf("put:device"), wire.calls.map { it.label })
    }
}
