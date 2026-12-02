package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.FakeRelay
import com.uzairansar.hermex.push.MemorySecrets
import com.uzairansar.hermex.push.PushDeviceIdentity
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushPairingRead
import com.uzairansar.hermex.push.PushRelayCall
import com.uzairansar.hermex.push.PushRelayEnvironment
import com.uzairansar.hermex.push.PushRouteMissing
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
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
            host: (suspend () -> PushPairingRead)? = null,
        ) = HermesPushPairingSession.Registrar(
            serverKey = serverKey,
            stored = { store.pairing(serverKey) },
            registrar = registrar,
            tokenProvider = token,
            hostPairing = host,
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
        assertEquals(PushPairingStage.Disable, state.stage)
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

    // --- #141: the enable run the row could not offer before ------------------------------

    @Test
    fun anEnableRunPairsThePhoneInHostTokenRelayOrder() = runTest {
        val rig = Rig()
        val order = mutableListOf<String>()
        val subject = controller(
            rig.session(
                token = {
                    order += "token"
                    "fcm-token-1"
                },
                host = {
                    order += "host"
                    PushPairingRead.Paired(pairing())
                },
            ),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals("the host keys are read before a token is asked for", listOf("host", "token"), order)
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
    fun aRunWithoutATokenNeverReachesTheRelay() = runTest {
        val rig = Rig()
        val subject = controller(
            rig.session(token = { null }, host = { PushPairingRead.Paired(pairing()) }),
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
    fun aHostWithoutARelayAddressFailsBeforeATokenIsMinted() = runTest {
        val rig = Rig()
        var tokensAsked = 0
        val subject = controller(
            rig.session(
                token = {
                    tokensAsked += 1
                    "fcm-token-1"
                },
                host = { PushPairingRead.RelayUrlUnset },
            ),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals("the host's own 409 stops the run before the token", 0, tokensAsked)
        assertEquals(
            PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.HostRefused(409)),
            subject.state.value,
        )
        assertTrue(
            "the row names the host's setting, not an HTTP code",
            subject.snapshot.value.detail.key.contains("HERMEX_PUSH_RELAY_URL"),
        )
        assertNull(rig.store.pairing(serverKey))
    }

    @Test
    fun aPluginThatIsOffIsNotReportedAsARefusal() = runTest {
        val rig = Rig()
        val subject = controller(
            rig.session(
                token = { "fcm-token-1" },
                host = { PushPairingRead.RouteMissing(PushRouteMissing.PluginOff) },
            ),
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.HostKeys,
                failure = PushPairingFailure.HostNotReady(PushRouteMissing.PluginOff),
            ),
            subject.state.value,
        )
        assertTrue(
            "the plugin, not the sign-in, is named",
            subject.snapshot.value.detail.key.contains("not enabled"),
        )
    }

    @Test
    fun unusableKeysFromA200AreAMalformedHost() = runTest {
        val rig = Rig()
        val subject = controller(
            rig.session(token = { "fcm-token-1" }, host = { PushPairingRead.Unusable }),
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
        val host: suspend () -> PushPairingRead = { PushPairingRead.Paired(pairing()) }

        assertFalse("no providers, no run", rig.session().deviceRegistrationAvailable)
        assertFalse("a token alone could not read the host's keys", rig.session(token = token).deviceRegistrationAvailable)
        assertFalse("host keys alone could not mint a token", rig.session(host = host).deviceRegistrationAvailable)
        assertTrue(rig.session(token = token, host = host).deviceRegistrationAvailable)

        val snapshot = controller(rig.session(token = token, host = host), scope = this).snapshot.value
        assertEquals("the row can be turned on now", true, snapshot.action?.enabled)
        assertFalse(
            "the \"can’t receive push\" copy is gone",
            snapshot.detail.key.contains("can’t receive push notifications"),
        )
    }
}
