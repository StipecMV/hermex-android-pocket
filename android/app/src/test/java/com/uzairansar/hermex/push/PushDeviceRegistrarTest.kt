package com.uzairansar.hermex.push

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Device registration and re-registration (iOS `PushRegistrar` in
 * `Push/PushRegistrar.swift`, 2.2.0 `a2d27584`), asserted against a host that records every
 * call. The headline property is idempotency: registering the same device twice leaves one
 * device at the relay, because the relay keys a device by `(install, token)`.
 */
class PushDeviceRegistrarTest {
    private val installKey = "0123456789abcdef".repeat(4)
    private val otherInstall = "b".repeat(64)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="
    private val relayUrl = "https://relay.example.test"
    private val appInstance = "a".repeat(32)

    private fun pairing(install: String = installKey, url: String = relayUrl) =
        PushPairing(relayUrl = url, installKey = install, previewKey = previewKey)

    private fun identity(instance: String = appInstance) = PushDeviceIdentity(
        applicationId = "sk.stipecmv.hermex.pocket",
        environment = PushRelayEnvironment.Production,
        appInstanceId = instance,
    )

    private class Rig(
        instance: String,
        val secrets: MemorySecrets = MemorySecrets(),
        val relay: FakeRelay = FakeRelay(),
    ) {
        val store = PushPairingStore(secrets)
        val registrar = PushDeviceRegistrar(
            store = store,
            relay = relay,
            identity = PushDeviceIdentity(
                applicationId = "sk.stipecmv.hermex.pocket",
                environment = PushRelayEnvironment.Production,
                appInstanceId = instance,
            ),
        )
    }

    private fun rig(instance: String = appInstance) = Rig(instance)

    @Test
    fun aSecondRegistrationOfTheSameDeviceDoesNotDuplicateIt() = runBlocking {
        val rig = rig()
        val first = rig.registrar.register("server", pairing(), "tok-1")
        val second = rig.registrar.register("server", pairing(), "tok-1")

        assertEquals(PushRegistrationOutcome.Registered("tok-1"), first)
        assertEquals(PushRegistrationOutcome.Registered("tok-1"), second)
        assertEquals("two calls reached the relay", 2, rig.relay.registrations.size)
        assertEquals("but the relay still holds one device", 1, rig.relay.devices.size)
        assertEquals(
            "the second call replaced the first, it did not add a device",
            2,
            rig.relay.devices.values.single().registrations,
        )
        assertEquals("tok-1", rig.store.pairing("server")?.registeredToken)
        assertEquals(appInstance, rig.store.pairing("server")?.registeredInstanceId)
    }

    @Test
    fun theRegistrationCarriesThisBuildAndThesePreferences() = runBlocking {
        val rig = rig()
        val preferences = PushPreferences(replies = false, previews = false)
        rig.registrar.register("server", pairing().copy(preferences = preferences), "tok-1")

        val call = rig.relay.registrations.single()
        assertEquals("sk.stipecmv.hermex.pocket", call.identity?.applicationId)
        assertEquals(PushRelayEnvironment.Production, call.identity?.environment)
        assertEquals(appInstance, call.identity?.appInstanceId)
        assertEquals(preferences, call.preferences)
    }

    @Test
    fun aRotatedTokenReplacesTheStoredOneAndRetiresTheOldDevice() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        val rotated = rig.registrar.register("server", pairing().withRegisteredToken("tok-1"), "tok-2")

        assertEquals(PushRegistrationOutcome.Registered("tok-2"), rotated)
        assertEquals("tok-2", rig.store.pairing("server")?.registeredToken)
        assertEquals(listOf("tok-2"), rig.relay.devices.values.map { it.token })
        assertEquals("the dead token is retired", listOf("tok-1"), rig.relay.deletions.map { it.token })
    }

    @Test
    fun aRefusedRegistrationStoresNothing() = runBlocking {
        val rig = rig()
        rig.relay.registerAnswer = PushRelayCall.Refused(409)

        val outcome = rig.registrar.register("server", pairing(), "tok-1")

        assertEquals(PushRegistrationOutcome.Refused(409), outcome)
        assertTrue("a half-finished enable leaves no keys", rig.store.all().isEmpty())
        assertTrue(rig.relay.devices.isEmpty())
    }

    @Test
    fun anUnreachableRefreshKeepsTheStoredPairing() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.relay.registerAnswer = PushRelayCall.Unreachable

        val outcomes = rig.registrar.refresh("tok-2")

        assertEquals(PushRegistrationOutcome.Unreachable, outcomes["server"])
        assertEquals(
            "a transient network error must not silently unpair the user",
            "tok-1",
            rig.store.pairing("server")?.registeredToken,
        )
    }

    @Test
    fun refreshRegistersEveryPairedServerUnderItsOwnInstall() = runBlocking {
        val rig = rig()
        rig.store.save("lan", pairing())
        rig.store.save("tunnel", pairing())
        rig.store.save("elsewhere", pairing(install = otherInstall))

        val outcomes = rig.registrar.refresh("tok-1")

        assertEquals(setOf("lan", "tunnel", "elsewhere"), outcomes.keys)
        assertTrue(rig.relay.registrations.all { it.token == "tok-1" })
        assertEquals(
            "one device per install, not per configured address",
            setOf(installKey, otherInstall),
            rig.relay.devices.values.map { it.installKey }.toSet(),
        )
        assertEquals(2, rig.relay.devices.size)
    }

    @Test
    fun aDeadTokenAnotherEntryStillHoldsIsNotRevoked() = runBlocking {
        val rig = rig()
        rig.registrar.register("lan", pairing(), "tok-1")
        rig.store.save("tunnel", pairing().withRegisteredToken("tok-1", appInstance))

        rig.registrar.register("lan", rig.store.pairing("lan")!!, "tok-2")

        assertEquals(
            "the tunnel entry still receives under tok-1, so it must stay registered",
            setOf("tok-1", "tok-2"),
            rig.relay.devices.values.map { it.token }.toSet(),
        )
        assertTrue(rig.relay.deletions.isEmpty())
    }

    @Test
    fun aTokenFromAnotherAppInstanceIsLeftAlone() = runBlocking {
        val rig = rig()
        val previousInstance = "b".repeat(32)
        rig.store.save("server", pairing().withRegisteredToken("tok-restored", previousInstance))

        rig.registrar.register("server", rig.store.pairing("server")!!, "tok-new")

        assertEquals("tok-new", rig.store.pairing("server")?.registeredToken)
        assertEquals(appInstance, rig.store.pairing("server")?.registeredInstanceId)
        assertTrue(
            "another install's device is not this install's to revoke",
            rig.relay.deletions.isEmpty(),
        )
    }

    @Test
    fun aReinstallRegistersTheSameInstallUnderANewInstance() = runBlocking {
        val firstRun = rig(instance = "a".repeat(32))
        firstRun.registrar.register("server", pairing(), "tok-1")

        // A reinstall wipes app data: new secret store, new instance id, and the transport
        // mints a new token. Nothing stored is read, and nothing is revoked.
        val afterReinstall = rig(instance = "c".repeat(32))
        val outcome = afterReinstall.registrar.register("server", pairing(), "tok-2")

        assertEquals(PushRegistrationOutcome.Registered("tok-2"), outcome)
        assertEquals("c".repeat(32), afterReinstall.store.pairing("server")?.registeredInstanceId)
        assertTrue(afterReinstall.relay.deletions.isEmpty())
    }

    @Test
    fun revokingDropsTheDeviceBeforeTheKeys() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")

        val outcome = rig.registrar.revoke("server")

        assertEquals(PushRevocationOutcome.Revoked, outcome)
        assertTrue(rig.store.all().isEmpty())
        assertTrue(rig.relay.devices.isEmpty())
    }

    @Test
    fun aRefusedRevokeKeepsTheKeys() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.relay.deleteAnswer = PushRelayCall.Refused(503)

        val outcome = rig.registrar.revoke("server")

        assertEquals(PushRevocationOutcome.Refused(503), outcome)
        assertEquals(
            "the phone must not keep buzzing with no capability left to address it",
            "tok-1",
            rig.store.pairing("server")?.registeredToken,
        )
    }

    @Test
    fun anUnreachableRevokeKeepsTheKeys() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.relay.deleteAnswer = PushRelayCall.Unreachable

        assertEquals(PushRevocationOutcome.Unreachable, rig.registrar.revoke("server"))
        assertTrue(rig.store.all().isNotEmpty())
    }

    @Test
    fun forgettingRemovesTheKeysEvenWhenTheRelayCannotBeReached() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.relay.deleteAnswer = PushRelayCall.Unreachable

        rig.registrar.forget("server")

        assertTrue(rig.store.all().isEmpty())
    }

    @Test
    fun aSaveFailureAfterTheRelayAcceptedDropsTheDeviceAgain() = runBlocking {
        val rig = rig()
        rig.secrets.failWrites = true

        try {
            rig.registrar.register("server", pairing(), "tok-1")
            fail("Secure storage is unavailable, so the enable must fail.")
        } catch (expected: IllegalStateException) {
            assertEquals("Secure storage is unavailable.", expected.message)
        }

        assertTrue(
            "with no keys on disk nothing could ever revoke the device, so it must not stay",
            rig.relay.devices.isEmpty(),
        )
    }

    @Test
    fun theInstallAndPreviewKeysAreNeverPrinted() {
        val pairing = pairing().withRegisteredToken("tok-1", appInstance)
        val printed = pairing.toString()

        assertFalse(printed.contains(installKey))
        assertFalse(printed.contains(previewKey))
        assertTrue(printed.contains("<redacted:true>"))
        assertTrue("the token is an identifier, not a capability", printed.contains("tok-1"))
    }

    @Test
    fun nothingButTheSecureStoreIsWritten() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")

        assertEquals(
            "the pairing document is the only push value written, and it is Keystore-encrypted",
            setOf(PushPairingStore.STORAGE_KEY),
            rig.secrets.writtenKeys.toSet(),
        )
    }

    @Test
    fun theProductionWiringMintsTheInstanceIdIntoTheSecureStore() {
        val secrets = MemorySecrets()

        PushDeviceRegistrar.create(secrets)

        assertEquals(
            setOf(PushAppInstanceStore.STORAGE_KEY),
            secrets.writtenKeys.toSet(),
        )
        assertTrue(
            "the app instance id is 32 lowercase hex characters",
            PushAppInstance.isWellFormed(secrets.values.getValue(PushAppInstanceStore.STORAGE_KEY)),
        )
    }

    @Test
    fun aDelayedRefreshCannotOverwriteANewerAcceptedToken() = runBlocking {
        val rig = rig()
        val slow = SlowRelay(rig.relay, blockedToken = "tok-refresh")
        val registrar = PushDeviceRegistrar(store = rig.store, relay = slow, identity = identity())
        registrar.register("server", pairing(), "tok-1")

        // The messaging path's refresh dies mid-call (a slow relay), exactly like a token
        // rotation arriving while the connection screen enables push.
        val refreshing = launch(start = CoroutineStart.UNDISPATCHED) { registrar.refresh("tok-refresh") }
        slow.awaitBlocked()
        val enabling = launch(start = CoroutineStart.UNDISPATCHED) {
            registrar.register("server", rig.store.pairing("server")!!, "tok-newer")
        }
        slow.release()
        joinAll(refreshing, enabling)

        assertEquals(
            "the newer token the user just enabled must be the one left stored",
            "tok-newer",
            rig.store.pairing("server")?.registeredToken,
        )
        assertEquals(
            "the delayed refresh ran first, so it cannot land after the newer accepted token",
            listOf("tok-refresh", "tok-newer"),
            rig.relay.registrations.map { it.token }.filter { it != "tok-1" },
        )
    }

    @Test
    fun aTeardownSeesTheTokenADelayedRefreshJustStored() = runBlocking {
        val rig = rig()
        val slow = SlowRelay(rig.relay, blockedToken = "tok-2")
        val registrar = PushDeviceRegistrar(store = rig.store, relay = slow, identity = identity())
        registrar.register("server", pairing(), "tok-1")

        val refreshing = launch(start = CoroutineStart.UNDISPATCHED) { registrar.refresh("tok-2") }
        slow.awaitBlocked()
        val forgetting = launch(start = CoroutineStart.UNDISPATCHED) { registrar.forget("server") }
        slow.release()
        joinAll(refreshing, forgetting)

        assertNull(
            "a teardown cannot be resurrected by the refresh it waited for",
            rig.store.pairing("server"),
        )
        assertTrue(
            "and the token that refresh stored is retired too, not left buzzing",
            rig.relay.devices.isEmpty(),
        )
        assertTrue(
            "the teardown deleted the token it saw after the refresh wrote it",
            rig.relay.deletions.any { it.token == "tok-2" },
        )
    }

    /**
     * A relay whose registration for [blockedToken] hangs until [release], so a test can hold
     * one registration mid-flight and start the competing write behind it.
     */
    private class SlowRelay(
        private val inner: FakeRelay,
        private val blockedToken: String,
    ) : PushRelayRegistering {
        private val blocked = CompletableDeferred<Unit>()
        private val gate = CompletableDeferred<Unit>()

        /** Returns once a registration for [blockedToken] is inside the relay, still hanging. */
        suspend fun awaitBlocked() = blocked.await()

        fun release() = gate.complete(Unit)

        override suspend fun registerDevice(
            token: String,
            identity: PushDeviceIdentity,
            pairing: PushPairing,
        ): PushRelayCall {
            if (token == blockedToken) {
                blocked.complete(Unit)
                gate.await()
            }
            return inner.registerDevice(token, identity, pairing)
        }

        override suspend fun deleteDevice(token: String, pairing: PushPairing): PushRelayCall =
            inner.deleteDevice(token, pairing)

        override suspend fun sendTestNotification(pairing: PushPairing): PushRelayTestOutcome =
            inner.sendTestNotification(pairing)
    }

    /**
     * Refuses the first registration and forwards the rest, so a test can watch a refusal
     * followed by the rollback registration it triggers.
     */
    private class RefuseOnceRelay(private val inner: FakeRelay) : PushRelayRegistering {
        val registerPreferences = mutableListOf<PushPreferences>()
        private var refused = false

        override suspend fun registerDevice(
            token: String,
            identity: PushDeviceIdentity,
            pairing: PushPairing,
        ): PushRelayCall {
            registerPreferences += pairing.preferences
            if (!refused) {
                refused = true
                return PushRelayCall.Refused(503)
            }
            return inner.registerDevice(token, identity, pairing)
        }

        override suspend fun deleteDevice(token: String, pairing: PushPairing): PushRelayCall =
            inner.deleteDevice(token, pairing)

        override suspend fun sendTestNotification(pairing: PushPairing): PushRelayTestOutcome =
            inner.sendTestNotification(pairing)
    }

    @Test
    fun anUnpairedServerIsAlreadyRevoked() = runBlocking {
        assertEquals(PushRevocationOutcome.Revoked, rig().registrar.revoke("unknown"))
    }

    @Test
    fun aPairingTheRelayCouldNotAddressIsRefusedWithoutACall() = runBlocking {
        val rig = rig()
        val broken = pairing(install = "A".repeat(64))

        assertEquals(
            PushRegistrationOutcome.Unusable,
            rig.registrar.register("server", broken, "tok-1"),
        )
        assertTrue(rig.relay.calls.isEmpty())
        assertNull(rig.store.pairing("server"))
    }

    // --- #381: preference writes with the durable sync journal -------------------------

    private fun pairedPairing(preferences: PushPreferences = PushPreferences()) =
        pairing().withRegisteredToken("tok-1", appInstance).copy(preferences = preferences)

    @Test
    fun aPreferenceChangeIsRegisteredAtTheRelayAndSavedWithoutTheJournalMarker() = runBlocking {
        val rig = rig()
        rig.store.save("server", pairedPairing())
        val updated = PushPreferences(
            replies = false,
            muteSubagents = false,
            previews = false,
            presenceSuppression = false,
        )

        val outcome = rig.registrar.updatePreferences("server", updated)

        assertEquals(PushPreferencesOutcome.Saved, outcome)
        assertEquals(
            "the relay is sent the new choices through the normal registration route",
            updated,
            rig.relay.devices.values.single().preferences,
        )
        assertEquals("the same device is replaced, not duplicated", 1, rig.relay.devices.size)
        val stored = rig.store.pairing("server")!!
        assertEquals(updated, stored.preferences)
        assertFalse("the marker clears only once relay and document agree", stored.preferencesNeedSync)
        assertEquals("tok-1", stored.registeredToken)
    }

    @Test
    fun aRefusedPreferenceChangeIsRolledBackAtTheRelayAndInStorage() = runBlocking {
        val rig = rig()
        val original = PushPreferences(replies = true, muteSubagents = true, previews = true, presenceSuppression = true)
        rig.store.save("server", pairedPairing(original))
        val relay = RefuseOnceRelay(rig.relay)
        val registrar = PushDeviceRegistrar(store = rig.store, relay = relay, identity = identity())
        val changed = original.copy(previews = false)

        val outcome = registrar.updatePreferences("server", changed)

        assertEquals(PushPreferencesOutcome.Failed, outcome)
        assertEquals(
            "the refusal is followed by a confirmation of the old values",
            listOf(changed, original),
            relay.registerPreferences,
        )
        val stored = rig.store.pairing("server")!!
        assertEquals(original, stored.preferences)
        assertFalse("a confirmed rollback leaves nothing pending", stored.preferencesNeedSync)
        assertEquals(
            "the device the relay still holds carries the old values again",
            original,
            rig.relay.devices.values.single().preferences,
        )
    }

    @Test
    fun anUnconfirmedRollbackLeavesTheJournalMarkerForTheNextRefresh() = runBlocking {
        val rig = rig()
        rig.store.save("server", pairedPairing())
        rig.relay.registerAnswer = PushRelayCall.Refused(500)

        val outcome = rig.registrar.updatePreferences("server", PushPreferences(replies = false))

        assertEquals(PushPreferencesOutcome.Unconfirmed, outcome)
        val pending = rig.store.pairing("server")!!
        assertTrue("an unconfirmed write must stay marked for retry", pending.preferencesNeedSync)
        assertEquals(
            "the document keeps the old values rather than pretending the new ones held",
            PushPreferences(),
            pending.preferences,
        )
        assertEquals("tok-1", pending.registeredToken)
        assertEquals("the stored journal still describes the pending confirmation", true, pending.preferencesNeedSync)

        rig.relay.registerAnswer = PushRelayCall.Ok
        rig.registrar.refresh("tok-2")

        val confirmed = rig.store.pairing("server")!!
        assertFalse("a successful re-registration confirms the stored values", confirmed.preferencesNeedSync)
        assertEquals("tok-2", confirmed.registeredToken)
    }

    @Test
    fun aPreferenceWriteWhosePairingChangedMidFlightDoesNotOverwriteTheNewInstall() = runBlocking {
        val rig = rig()
        rig.store.save("server", pairedPairing())
        val slow = SlowRelay(rig.relay, blockedToken = "tok-1")
        val registrar = PushDeviceRegistrar(store = rig.store, relay = slow, identity = identity())
        var outcome: PushPreferencesOutcome? = null

        val writing = launch(start = CoroutineStart.UNDISPATCHED) {
            outcome = registrar.updatePreferences("server", PushPreferences(replies = false))
        }
        slow.awaitBlocked()
        rig.store.remove("server")
        slow.release()
        writing.join()

        assertEquals(PushPreferencesOutcome.PairingChanged, outcome)
        assertNull("the removed pairing must not be written back", rig.store.pairing("server"))
        assertTrue(
            "the device the relay just accepted is retired with the removed pairing",
            rig.relay.deletions.any { it.token == "tok-1" },
        )
    }

    @Test
    fun aPreferenceWriteWithoutAStoredTokenSendsNothing() = runBlocking {
        val rig = rig()
        rig.store.save("server", pairing())
        assertTrue(
            "a pairing without a registered token has no device the relay could address",
            rig.relay.calls.isEmpty(),
        )

        val outcome = rig.registrar.updatePreferences("server", PushPreferences(replies = false))

        assertEquals(PushPreferencesOutcome.PairingChanged, outcome)
        assertTrue(rig.relay.calls.isEmpty())
    }

    // --- #383: the relay activity-token leg behind the foreground-service card ---------

    @Test
    fun aDeviceRefreshRepublishesTheCardsActivityRoute() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.registrar.activities.registerCard("card", "server", "session-1")
        assertEquals(
            "the card registers the pairing's FCM token as its activity token",
            listOf(FakeRelay.ActivityCall("put", installKey, "tok-1", "session-1", "tok-1")),
            rig.relay.activityCalls,
        )

        rig.registrar.refresh("tok-2")

        assertEquals(
            "a device refresh deletes the old route and republishes under the new token",
            listOf("put" to "tok-1", "delete" to "tok-1", "put" to "tok-2"),
            rig.relay.activityCalls.map { it.action to it.deviceToken },
        )
        assertEquals("tok-2", rig.relay.activityCalls.last().token)
        assertTrue(rig.registrar.activities.isRegistered("card"))
    }

    @Test
    fun revokingAServerDeletesItsCardsActivityRoute() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.registrar.activities.registerCard("card", "server", "session-1")
        rig.relay.activityCalls.clear()

        val outcome = rig.registrar.revoke("server")

        assertEquals(PushRevocationOutcome.Revoked, outcome)
        assertEquals(
            listOf(FakeRelay.ActivityCall("delete", installKey, "tok-1", "session-1")),
            rig.relay.activityCalls,
        )
        assertFalse(rig.registrar.activities.isRegistered("card"))
    }

    @Test
    fun forgettingAServerDeletesItsCardsActivityRoute() = runBlocking {
        val rig = rig()
        rig.registrar.register("server", pairing(), "tok-1")
        rig.registrar.activities.registerCard("card", "server", "session-1")
        rig.relay.activityCalls.clear()

        rig.registrar.forget("server")

        assertEquals(
            listOf(FakeRelay.ActivityCall("delete", installKey, "tok-1", "session-1")),
            rig.relay.activityCalls,
        )
        assertFalse(rig.registrar.activities.isRegistered("card"))
    }

    @Test
    fun aPreferenceChangeDoesNotRetireALiveCardRoute() = runBlocking {
        val rig = rig()
        rig.store.save("server", pairedPairing())
        rig.registrar.activities.registerCard("card", "server", "session-1")
        rig.relay.activityCalls.clear()

        val outcome = rig.registrar.updatePreferences("server", PushPreferences(previews = false))

        assertEquals(PushPreferencesOutcome.Saved, outcome)
        assertTrue("preferences do not move the card's route", rig.relay.activityCalls.isEmpty())
        assertTrue(rig.registrar.activities.isRegistered("card"))
    }
}
