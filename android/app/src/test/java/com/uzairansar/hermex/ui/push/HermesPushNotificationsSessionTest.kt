package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.FakeRelay
import com.uzairansar.hermex.push.MemorySecrets
import com.uzairansar.hermex.push.PushDeviceIdentity
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushHostApi
import com.uzairansar.hermex.push.PushHostPreparing
import com.uzairansar.hermex.push.PushHostStep
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushPairingRead
import com.uzairansar.hermex.push.PushPreferences
import com.uzairansar.hermex.push.PushRelayCall
import com.uzairansar.hermex.push.PushRelayEnvironment
import com.uzairansar.hermex.push.PushRouteMissing
import com.uzairansar.hermex.push.RecordingPushHost
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preference
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preferences
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The section over the registrar that ships (#112): the pairing document already on disk is
 * the first thing the row draws, and a confirmed "turn off" goes through
 * `PushDeviceRegistrar.revoke` — relay first, keys after — so a refused teardown leaves the
 * user paired instead of stranded half-off.
 *
 * The registrar is the real one, against the recording relay the `push/` tests use, so these
 * assert the ordering the document's only writer guarantees rather than a fake's opinion.
 * What is faked is the *screen*: no Android, no Compose, no Keystore.
 */
class HermesPushNotificationsSessionTest {
    private val serverKey = "https://hermes.example.test"
    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="
    private val relayUrl = "https://relay.example.test"
    private val instance = "a".repeat(32)

    private fun pairing() = PushPairing(
        relayUrl = relayUrl,
        installKey = installKey,
        previewKey = previewKey,
    )

    private val pairedPairing = pairing().withRegisteredToken("token-1", instance)

    /** The document, the registrar that owns it, and the relay that answers. */
    private inner class Rig {
        val secrets = MemorySecrets()
        val relay = FakeRelay()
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

        fun session(
            token: (suspend () -> String?)? = null,
            host: PushHostPreparing? = null,
        ) = HermesPushPairingSession.Registrar(
            serverKey = serverKey,
            stored = { store.pairing(serverKey) },
            registrar = registrar,
            tokenProvider = token,
            host = host,
        )
    }

    private fun controller(
        session: HermesPushPairingSession,
        scope: kotlinx.coroutines.CoroutineScope,
        signedIn: Boolean = true,
        permission: Boolean = true,
    ) = HermesPushNotificationsController(
        session = session,
        isSignedIn = { signedIn },
        notificationsPermissionGranted = { permission },
        scope = scope,
    )

    @Test
    fun theRowDrawsThePersistedPairingOnTheFirstFrame() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)

        val snapshot = controller(rig.session(), scope = this).snapshot.value

        assertEquals("a paired phone starts on", "On", snapshot.statusKey)
        assertEquals("relay.example.test", snapshot.relayHost)
        assertEquals(
            "the way out stays reachable without a token this build could not mint",
            true,
            snapshot.action?.enabled,
        )
        assertEquals(Action.TurnOff, snapshot.action?.action)
    }

    @Test
    fun aDocumentWithoutATokenIsNotDrawnAsPaired() = runTest {
        val rig = Rig()
        // The store accepts a pairing the relay has not accepted a device for; the row must
        // not claim "On" for it, because nothing could revoke a device nobody registered.
        rig.store.save(serverKey, pairing())

        val session = rig.session()

        assertEquals(PushPairingState.Unpaired, session.state.value)
        assertEquals("Off", controller(session, scope = this).snapshot.value.statusKey)
    }

    @Test
    fun anEmptyDocumentOffersNoRunInThisBuild() = runTest {
        val rig = Rig()
        val snapshot = controller(rig.session(), scope = this).snapshot.value

        assertEquals("Off", snapshot.statusKey)
        assertEquals(false, snapshot.action?.enabled)
        assertTrue(snapshot.detail.key.contains("can’t receive push notifications"))
    }

    @Test
    fun onlyAConsideredTurnOffRemovesTheDeviceAndThenTheDocument() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        val subject = controller(rig.session(), scope = this)

        subject.onAction(Action.TurnOff)
        assertNotNull("the dialog has not been confirmed yet", rig.store.pairing(serverKey))
        assertTrue("nothing is revoked before the user confirms", rig.relay.deletions.isEmpty())

        subject.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        val deleted = rig.relay.deletions.single()
        assertEquals("the token the document was paired under is the one revoked", "token-1", deleted.token)
        assertNull("the keys go only after the relay dropped the device", rig.store.pairing(serverKey))
        assertEquals("Off", subject.snapshot.value.statusKey)
    }

    @Test
    fun aRefusedTurnOffKeepsThePhonePaired() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        rig.relay.deleteAnswer = PushRelayCall.Refused(503)
        val subject = controller(rig.session(), scope = this)

        subject.onAction(Action.TurnOff)
        subject.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        assertEquals("the relay was asked", 1, rig.relay.deletions.size)
        assertNotNull("a refusal changes nothing", rig.store.pairing(serverKey))
        assertEquals("On", subject.snapshot.value.statusKey)
        assertTrue(subject.snapshot.value.detail.key.contains("still paired"))
        val state = subject.state.value
        assertTrue("a refused teardown is still a failed teardown", state is PushPairingState.Failed)
        state as PushPairingState.Failed
        assertEquals(PushPairingStage.DisableRelay, state.stage)
        assertEquals(PushPairingFailure.RelayRefused(503), state.failure)
    }

    @Test
    fun anUnreachableRelayLeavesTheDocumentAndNamesTheConnection() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        rig.relay.deleteAnswer = PushRelayCall.Unreachable
        val subject = controller(rig.session(), scope = this)

        subject.onAction(Action.TurnOff)
        subject.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        assertNotNull("nothing was revoked, so nothing may be deleted", rig.store.pairing(serverKey))
        assertTrue(
            "the row names the connection, not an HTTP status",
            subject.snapshot.value.detail.key.contains("could not be reached"),
        )
    }

    @Test
    fun theSessionNeverWritesTheDocumentItself() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        val session = rig.session()
        val before = rig.store.pairing(serverKey)
        val writesBefore = rig.secrets.writtenKeys.size

        // Every event the machine can be handed outside a run: none of them is a registration
        // the registrar accepted, so none may persist (ADR-18).
        listOf(
            PushPairingEvent.Begin,
            PushPairingEvent.PermissionGranted,
            PushPairingEvent.HostKeysRead(pairing()),
            PushPairingEvent.DeviceTokenMinted("token-2"),
            PushPairingEvent.Forget,
            PushPairingEvent.Retry,
        ).forEach(session::dispatch)

        assertEquals("only the registrar writes this document", writesBefore, rig.secrets.writtenKeys.size)
        assertEquals(before, rig.store.pairing(serverKey))
    }

    // --- #159: enrollment prepares the host, then pairs ------------------------------------

    @Test
    fun anEnableRunReadsTheHostBeforeItMintsAToken() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(reads = listOf(PushPairingRead.Paired(pairing())))
        var callsWhenTokenAsked: List<String>? = null
        val subject = controller(
            rig.session(
                token = {
                    callsWhenTokenAsked = host.calls.toList()
                    "fcm-token-1"
                },
                host = host,
            ),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            "the host is asked what it needs before a token is minted",
            listOf(RecordingPushHost.PAIRING),
            callsWhenTokenAsked,
        )
        assertEquals(
            "a host that already answers with keys is neither installed nor restarted",
            listOf(RecordingPushHost.PAIRING),
            host.calls,
        )
        val state = subject.state.value
        assertTrue(state is PushPairingState.Paired)
        assertEquals("fcm-token-1", (state as PushPairingState.Paired).pairing.registeredToken)
        assertEquals("On", subject.snapshot.value.statusKey)
        assertEquals("relay.example.test", subject.snapshot.value.relayHost)
        assertEquals(
            "the document carries the token the relay accepted, for this app instance",
            pairing().withRegisteredToken("fcm-token-1", instance),
            rig.store.pairing(serverKey),
        )
        assertEquals("the relay was registered exactly once", 1, rig.relay.registrations.size)
        assertEquals("fcm-token-1", rig.relay.registrations.single().token)
    }

    @Test
    fun anOffPluginIsPreparedInTheHostsOrderThenPaired() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(
                PushPairingRead.RouteMissing(PushRouteMissing.PluginOff),
                PushPairingRead.Paired(pairing()),
            ),
        )
        val subject = controller(rig.session(token = { "fcm-token-1" }, host = host), scope = this)

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            "relay address, install, enable and a restart, then the keys",
            RecordingPushHost.FULL_SEQUENCE + RecordingPushHost.PAIRING,
            host.calls,
        )
        assertEquals(
            "the relay address the host is given is the relay Hermex runs",
            PushHostApi.DEFAULT_RELAY_URL,
            host.relayAddress,
        )
        assertEquals("the freshly installed plugin is enabled", true, host.pluginEnabled)
        assertEquals(
            "the hub is not read: a plugin that is off is not a route that is on but unmounted",
            0,
            host.hubReads,
        )
        assertTrue(subject.state.value is PushPairingState.Paired)
    }

    @Test
    fun aRunWithoutATokenNeverReachesTheRelay() = runTest {
        val rig = Rig()
        val subject = controller(
            rig.session(token = { null }, host = RecordingPushHost(reads = listOf(PushPairingRead.Paired(pairing())))),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.DeviceToken,
                failure = PushPairingFailure.TokenUnavailable,
                candidate = pairing(),
            ),
            subject.state.value,
        )
        assertTrue("no device is registered without a token", rig.relay.calls.isEmpty())
        assertNull("a half-finished enable writes nothing", rig.store.pairing(serverKey))
    }

    @Test
    fun aHostThatRefusesARelayAddressStopsTheRunAtThatStep() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(PushPairingRead.RouteMissing(PushRouteMissing.PluginOff)),
            statuses = mapOf(RecordingPushHost.RELAY to 500),
        )
        var tokensAsked = 0
        val subject = controller(
            rig.session(
                token = {
                    tokensAsked += 1
                    "fcm-token-1"
                },
                host = host,
            ),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals("nothing after the refused write is attempted", listOf(RecordingPushHost.PAIRING, RecordingPushHost.RELAY), host.calls)
        assertEquals("the host's refusal stops the run before the token", 0, tokensAsked)
        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.Host,
                failure = PushPairingFailure.HostRefused(500),
                hostStep = PushHostStep.RelayAddress,
            ),
            subject.state.value,
        )
        assertTrue(
            "the row names the host, not the step it failed on",
            subject.snapshot.value.detail.key.contains("refused the step"),
        )
        assertNull(rig.store.pairing(serverKey))
    }

    @Test
    fun aRouteThatIsOnButUnmountedIsReportedAsANeededDashboardRestart() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(PushPairingRead.RouteMissing(PushRouteMissing.NotMounted)),
            pluginOnDisk = true,
        )
        val subject = controller(rig.session(token = { "fcm-token-1" }, host = host), scope = this)

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            "the hub explains the 404, and nothing is written to a host this phone cannot fix",
            listOf(RecordingPushHost.PAIRING, RecordingPushHost.HUB),
            host.calls,
        )
        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.Host,
                failure = PushPairingFailure.HostNotReady(PushRouteMissing.NotMounted),
            ),
            subject.state.value,
        )
    }

    @Test
    fun unusableKeysFromA200AreAMalformedHost() = runTest {
        val rig = Rig()
        val subject = controller(
            rig.session(token = { "fcm-token-1" }, host = RecordingPushHost(reads = listOf(PushPairingRead.Unusable))),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.MalformedKeys),
            subject.state.value,
        )
        assertTrue(rig.relay.calls.isEmpty())
    }

    @Test
    fun theRowOffersARunOnlyWhenBothProvidersAreWired() = runTest {
        val rig = Rig()
        val token: suspend () -> String? = { "fcm-token-1" }
        val host = RecordingPushHost(reads = listOf(PushPairingRead.Paired(pairing())))

        assertFalse("no providers, no run", rig.session().deviceRegistrationAvailable)
        assertFalse("a token alone could not prepare the host", rig.session(token = token).deviceRegistrationAvailable)
        assertFalse("host routes alone could not mint a token", rig.session(host = host).deviceRegistrationAvailable)
        assertTrue(rig.session(token = token, host = host).deviceRegistrationAvailable)

        val snapshot = controller(rig.session(token = token, host = host), scope = this).snapshot.value
        assertEquals("the row can be turned on now", true, snapshot.action?.enabled)
        assertFalse(
            "the \"can’t receive push\" copy is gone",
            snapshot.detail.key.contains("can’t receive push notifications"),
        )
    }

    // --- #381: preference surface and the write path with the sync journal -----------------

    @Test
    fun aPreferenceToggleWritesTheStoredPairingAndUpdatesTheSwitches() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        val subject = controller(rig.session(), scope = this)

        subject.onPreferenceChanged(Preference.Previews, false)
        advanceUntilIdle()

        val stored = rig.store.pairing(serverKey)!!
        assertEquals(PushPreferences(previews = false), stored.preferences)
        assertFalse("a confirmed write leaves no journal marker", stored.preferencesNeedSync)
        assertEquals(
            "the relay received the same choices through the registration route",
            PushPreferences(previews = false),
            rig.relay.devices.values.single().preferences,
        )
        val editable = subject.snapshot.value.preferences as Preferences.Editable
        assertEquals(
            false,
            editable.toggles.single { it.preference == Preference.Previews }.checked,
        )
        assertNull(subject.snapshot.value.preferencesFailure)
    }

    @Test
    fun aRefusedPreferenceWriteShowsTheRedRowAndTryAgainConfirmsTheJournal() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        rig.relay.registerAnswer = PushRelayCall.Refused(503)
        val subject = controller(rig.session(), scope = this)

        subject.onPreferenceChanged(Preference.Replies, false)
        advanceUntilIdle()

        assertEquals(
            HermesPushNotificationsPolicy.PREFERENCES_FAILURE,
            subject.snapshot.value.preferencesFailure,
        )
        assertTrue(
            "both attempts were refused, so the journal stays pending",
            rig.store.pairing(serverKey)!!.preferencesNeedSync,
        )
        assertTrue(subject.snapshot.value.preferences is Preferences.PendingSync)

        rig.relay.registerAnswer = PushRelayCall.Ok
        subject.onAction(Action.RetryPreferences)
        advanceUntilIdle()

        assertNull(subject.snapshot.value.preferencesFailure)
        assertFalse(rig.store.pairing(serverKey)!!.preferencesNeedSync)
        assertTrue(subject.snapshot.value.preferences is Preferences.Editable)
    }

    @Test
    fun resumingWithAJournaledPairingConfirmsItAndAClearJournalSendsNothing() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing.copy(preferencesNeedSync = true))
        val subject = controller(rig.session(), scope = this)

        subject.onResume()
        advanceUntilIdle()

        assertEquals("the stored values are sent to confirm the journal", 1, rig.relay.registrations.size)
        assertFalse(rig.store.pairing(serverKey)!!.preferencesNeedSync)
        assertFalse(
            "the confirmed journal leaves the switches usable",
            subject.snapshot.value.preferences is Preferences.PendingSync,
        )

        subject.onResume()
        advanceUntilIdle()
        assertEquals("a clear journal costs no relay call", 1, rig.relay.registrations.size)
    }

    // --- #544: clean disable -> enable round trip and a retry that never reuses stale keys --

    @Test
    fun aTryAgainRegistersTheFreshPairingWhenTheHostRelayChanged() = runTest {
        val rig = Rig()
        val old = pairing()
        val fresh = PushPairing(
            relayUrl = "https://new-relay.example.test",
            installKey = "fedcba9876543210".repeat(4),
            previewKey = previewKey,
        )
        val host = RecordingPushHost(
            reads = listOf(PushPairingRead.Paired(old), PushPairingRead.Paired(fresh)),
        )
        val subject = controller(rig.session(token = { "fcm-token-1" }, host = host), scope = this)
        rig.relay.registerAnswer = PushRelayCall.Refused(400)

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals("Needs attention", subject.snapshot.value.statusKey)
        assertTrue(subject.snapshot.value.detail.key.contains("relay refused"))
        assertNull("a refused enable stores nothing", rig.store.pairing(serverKey))

        rig.relay.registerAnswer = PushRelayCall.Ok
        subject.onAction(Action.TryAgain)
        advanceUntilIdle()

        assertEquals(
            "the retry read the host again instead of reusing the refused pairing",
            listOf(RecordingPushHost.PAIRING, RecordingPushHost.PAIRING),
            host.calls,
        )
        assertEquals(
            "the relay sees the host's current install key, not the stale candidate",
            listOf(old.installKey, fresh.installKey),
            rig.relay.registrations.map { it.installKey },
        )
        assertEquals(fresh.relayUrl, rig.store.pairing(serverKey)?.relayUrl)
        assertEquals("fcm-token-1", rig.store.pairing(serverKey)?.registeredToken)
        assertEquals("On", subject.snapshot.value.statusKey)
        assertNull(subject.snapshot.value.dialog)
    }

    @Test
    fun turningOffAndOnAgainKeepsTheHostsRelayAndLeavesACleanRow() = runTest {
        val rig = Rig()
        rig.store.save(serverKey, pairedPairing)
        val fresh = PushPairing(
            relayUrl = "https://new-relay.example.test",
            installKey = "fedcba9876543210".repeat(4),
            previewKey = previewKey,
        )
        val host = RecordingPushHost(
            reads = listOf(
                PushPairingRead.RouteMissing(PushRouteMissing.PluginOff),
                PushPairingRead.Paired(fresh),
            ),
            relayConfigured = true,
        )
        val subject = controller(rig.session(token = { "fcm-token-2" }, host = host), scope = this)

        subject.onAction(Action.TurnOff)
        assertNotNull("turn off asks for confirmation", subject.snapshot.value.dialog)
        subject.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        assertNull("the turn-off dialog closes when the teardown ends", subject.snapshot.value.dialog)
        assertEquals("Off", subject.snapshot.value.statusKey)
        assertNull(rig.store.pairing(serverKey))
        assertEquals("the plugin was turned off on the host", false, host.pluginEnabled)

        subject.onAction(Action.TurnOn)
        assertNotNull("turn on asks for confirmation", subject.snapshot.value.dialog)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertNull("the setup dialog closes as soon as it is confirmed", subject.snapshot.value.dialog)
        assertNull(
            "a host that already names a relay keeps it: the default must not overwrite it",
            host.relayAddress,
        )
        assertEquals(
            "the host is reinstalled and restarted, then paired against its own relay",
            listOf(
                RecordingPushHost.ENABLED,
                RecordingPushHost.PAIRING,
                RecordingPushHost.INSTALL,
                RecordingPushHost.ENABLED,
                RecordingPushHost.RESTART,
                RecordingPushHost.PAIRING,
            ),
            host.calls,
        )
        assertEquals("On", subject.snapshot.value.statusKey)
        assertEquals("new-relay.example.test", subject.snapshot.value.relayHost)
        assertEquals(fresh.withRegisteredToken("fcm-token-2", instance), rig.store.pairing(serverKey))
        assertEquals(
            "the fresh install key was registered, not the old one",
            fresh.installKey,
            rig.relay.registrations.last().installKey,
        )
    }
}
