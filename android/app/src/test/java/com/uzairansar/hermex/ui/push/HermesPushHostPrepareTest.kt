package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.FakeRelay
import com.uzairansar.hermex.push.MemorySecrets
import com.uzairansar.hermex.push.PushDeviceIdentity
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushHostApi
import com.uzairansar.hermex.push.PushHostState
import com.uzairansar.hermex.push.PushHostStep
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingRead
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.PushRelayEnvironment
import com.uzairansar.hermex.push.PushRouteMissing
import com.uzairansar.hermex.push.RecordingPushHost
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enrollment as a pre-flight, not a read (#159): the run asks the host what it needs, writes
 * only that in the order the host needs it, and reads the keys afterwards. iOS
 * `HermexPushProvisioner.setUp` is the contract — relay address, install, enable, gateway
 * restart, keys, token — and a step that refuses ends the run where it stands.
 */
class HermesPushHostPrepareTest {
    private val serverKey = "https://hermes.example.test"
    private val instance = "a".repeat(32)
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "0123456789abcdef".repeat(4),
        previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
    )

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

        fun session(host: RecordingPushHost, token: suspend () -> String? = { "fcm-token-1" }) =
            HermesPushPairingSession.Registrar(
                serverKey = serverKey,
                stored = { store.pairing(serverKey) },
                registrar = registrar,
                tokenProvider = token,
                host = host,
            )

        /**
         * Replays a run's events the way the screen does: the permission grants are this
         * side's, so the machine is walked to `ReadingHostState` before the run's own events
         * arrive. Without them every event would land on `Unpaired` and be ignored.
         */
        fun replay(session: HermesPushPairingSession, events: List<PushPairingEvent>) {
            session.dispatch(PushPairingEvent.Begin)
            session.dispatch(PushPairingEvent.PermissionGranted)
            events.forEach(session::dispatch)
        }
    }

    @Test
    fun theRunEmitsTheHostsStepsInOrderBeforeTheKeys() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(
                PushPairingRead.RouteMissing(PushRouteMissing.PluginOff),
                PushPairingRead.Paired(pairing),
            ),
        )
        val events = mutableListOf<PushPairingEvent>()

        rig.session(host).provision(HermesPushRun.Enable) { events += it }

        assertEquals(
            listOf(
                PushPairingEvent.HostStateRead(PushHostState.NotInstalled),
                PushPairingEvent.RelayAddressSet,
                PushPairingEvent.PluginInstalled,
                PushPairingEvent.PluginEnabled,
                PushPairingEvent.GatewayRestarted,
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("fcm-token-1"),
                PushPairingEvent.RelayAccepted,
            ),
            events,
        )
        assertEquals(RecordingPushHost.FULL_SEQUENCE + RecordingPushHost.PAIRING, host.calls)
        assertEquals(PushHostApi.DEFAULT_RELAY_URL, host.relayAddress)
        assertEquals(true, host.pluginEnabled)
    }

    @Test
    fun aHostThatOnlyLacksARelayAddressIsNotReinstalledOrRestarted() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(PushPairingRead.RelayUrlUnset, PushPairingRead.Paired(pairing)),
        )
        val events = mutableListOf<PushPairingEvent>()

        rig.session(host).provision(HermesPushRun.Enable) { events += it }

        assertEquals(
            "the plugin re-reads the value, so only the relay address is written",
            listOf(RecordingPushHost.PAIRING, RecordingPushHost.RELAY, RecordingPushHost.PAIRING),
            host.calls,
        )
        assertEquals(
            "no install, no enable and no restart interrupt work running on the host",
            listOf(
                PushPairingEvent.HostStateRead(PushHostState.RelayUnset),
                PushPairingEvent.RelayAddressSet,
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("fcm-token-1"),
                PushPairingEvent.RelayAccepted,
            ),
            events,
        )
    }

    @Test
    fun aFailingPrepareStepStopsTheRunWithATypedError() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(PushPairingRead.RouteMissing(PushRouteMissing.PluginOff)),
            statuses = mapOf(RecordingPushHost.INSTALL to 500),
        )
        val session = rig.session(host)
        var tokensAsked = 0
        val events = mutableListOf<PushPairingEvent>()

        // A token provider that records when it is asked: a host that is not ready must end
        // the run before this point.
        val counted = HermesPushPairingSession.Registrar(
            serverKey = serverKey,
            stored = { rig.store.pairing(serverKey) },
            registrar = rig.registrar,
            tokenProvider = {
                tokensAsked += 1
                "fcm-token-1"
            },
            host = host,
        )
        counted.provision(HermesPushRun.Enable) { events += it }

        assertEquals(
            "the run stops at the step that refused; nothing after it is attempted",
            listOf(RecordingPushHost.PAIRING, RecordingPushHost.RELAY, RecordingPushHost.INSTALL),
            host.calls,
        )
        assertEquals("no token is minted for a host that is not ready", 0, tokensAsked)
        assertEquals(
            PushPairingEvent.HostStepFailed(PushHostStep.Install, 500),
            events.last(),
        )
        assertNull("a half-prepared host leaves no pairing behind", rig.store.pairing(serverKey))
        assertTrue("the relay was never asked", rig.relay.calls.isEmpty())

        // The same events through the machine: the screen renders a typed failure at the step.
        rig.replay(session, events)
        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.Host,
                failure = PushPairingFailure.HostRefused(500),
                hostStep = PushHostStep.Install,
            ),
            session.state.value,
        )
    }

    @Test
    fun aHostThatNeverAnswersIsReportedAsUnreachableNotAsACode() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(PushPairingRead.RouteMissing(PushRouteMissing.PluginOff)),
            statuses = mapOf(RecordingPushHost.INSTALL to PushHostState.UNREACHED),
        )
        val events = mutableListOf<PushPairingEvent>()
        val session = rig.session(host)

        session.provision(HermesPushRun.Enable) { events += it }
        rig.replay(session, events)

        assertEquals(PushPairingEvent.HostStepFailed(PushHostStep.Install, PushHostState.UNREACHED), events.last())
        val state = session.state.value
        assertTrue(state is PushPairingState.Failed)
        state as PushPairingState.Failed
        assertEquals(PushHostStep.Install, state.hostStep)
        assertEquals(PushPairingFailure.HostRefused(PushHostState.UNREACHED), state.failure)
        val snapshot = HermesPushNotificationsPolicy.snapshot(state, eligible())
        assertTrue(
            "the row says the host could not be reached, never \"HTTP 0\"",
            snapshot.detail.key.contains("Could not reach this Hermes host"),
        )
    }

    @Test
    fun aSecondRunOverAPreparedHostWritesNothing() = runTest {
        val rig = Rig()
        val prepared = RecordingPushHost(reads = listOf(PushPairingRead.Paired(pairing)))

        rig.session(prepared).provision(HermesPushRun.Enable) { }

        assertEquals(
            "the first run pairs the host as it stands",
            listOf(RecordingPushHost.PAIRING),
            prepared.calls,
        )
        assertEquals(
            pairing.withRegisteredToken("fcm-token-1", instance),
            rig.store.pairing(serverKey),
        )

        // The second run is the same host, already set up: a relaunch, or the row turned on
        // again. It must not install, enable or restart anything.
        val again = RecordingPushHost(reads = listOf(PushPairingRead.Paired(pairing)))
        rig.session(again).provision(HermesPushRun.Enable) { }

        assertEquals(listOf(RecordingPushHost.PAIRING), again.calls)
        assertEquals("no host write on the second run", null, again.relayAddress)
        assertEquals(
            "the same device, registered again rather than twice",
            1,
            rig.relay.devices.size,
        )
        assertEquals("the second run asked the relay twice for one device", 2, rig.relay.registrations.size)
    }

    @Test
    fun aRetryAfterAFailedInstallReadsTheHostAgainInsteadOfRepeatingTheSequence() = runTest {
        val rig = Rig()
        val host = RecordingPushHost(
            reads = listOf(
                PushPairingRead.RouteMissing(PushRouteMissing.PluginOff),
                // Someone finished the install by hand between the attempts.
                PushPairingRead.Paired(pairing),
            ),
            statuses = mapOf(RecordingPushHost.INSTALL to 500),
        )
        val subject = HermesPushNotificationsController(
            session = rig.session(host),
            isSignedIn = { true },
            notificationsPermissionGranted = { true },
            scope = this,
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()
        assertEquals(
            "the failed run ends at the install",
            PushPairingState.Failed(
                stage = PushPairingStage.Host,
                failure = PushPairingFailure.HostRefused(500),
                hostStep = PushHostStep.Install,
            ),
            subject.state.value,
        )

        subject.onAction(Action.TryAgain)
        advanceUntilIdle()

        assertEquals(
            "the retry reads the host first, so no second install restarts a working gateway",
            listOf(
                RecordingPushHost.PAIRING,
                RecordingPushHost.RELAY,
                RecordingPushHost.INSTALL,
                RecordingPushHost.PAIRING,
            ),
            host.calls,
        )
        assertTrue(subject.state.value is PushPairingState.Paired)
        assertEquals("On", subject.snapshot.value.statusKey)
    }

    private fun eligible() = HermesPushNotificationsPolicy.Settings(
        signedIn = true,
        notificationsPermissionGranted = true,
        deviceRegistrationAvailable = true,
        teardownAvailable = true,
    )
}
