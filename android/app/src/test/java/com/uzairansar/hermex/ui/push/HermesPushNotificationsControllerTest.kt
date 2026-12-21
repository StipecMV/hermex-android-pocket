package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.push.PushHostState
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The holder behind the section: a permission answer, a confirmation and a provisioning run
 * become machine events handed to the session, and the screen never writes the pairing itself
 * (ADR-18). The fake session below stands in for #50's registrar, including its rule that only
 * `Paired` is ever written.
 */
class HermesPushNotificationsControllerTest {
    private val serverKey = "https://hermes.example.test"

    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "0123456789abcdef".repeat(4),
        previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
    )

    private class MemorySecretStore : SecretStore {
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun clearPrefix(prefix: String) {
            values.keys.filter { it.startsWith(prefix) }.forEach(values::remove)
        }

        override fun update(transform: (Map<String, String>) -> Map<String, String>) {
            val updated = transform(values.toMap())
            values.clear()
            values.putAll(updated)
        }
    }

    /** The registrar's half, in memory: machine + its persistence rule, plus what it saw. */
    private class FakeSession(
        initial: PushPairingState = PushPairingState.Unpaired,
        override val deviceRegistrationAvailable: Boolean = true,
        var script: List<PushPairingEvent> = emptyList(),
        val store: PushPairingStore = PushPairingStore(MemorySecretStore()),
    ) : HermesPushPairingSession {
        private val _state = MutableStateFlow(initial)
        override val state = _state.asStateFlow()
        val dispatched = mutableListOf<PushPairingEvent>()
        val runs = mutableListOf<HermesPushRun>()

        override fun dispatch(event: PushPairingEvent) {
            dispatched += event
            val next = PushPairingMachine.transition(_state.value, event)
            _state.value = next
            val pairing = PushPairingMachine.persistable(next)
            if (pairing != null) {
                store.save("https://hermes.example.test", pairing)
            } else if (next is PushPairingState.Unpaired) {
                store.remove("https://hermes.example.test")
            }
        }

        override suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit) {
            runs += run
            script.forEach(emit)
        }

        /** What the controller's test sends; a test can make it fail to assert the mapping. */
        var testOutcome: com.uzairansar.hermex.push.PushRelayTestOutcome =
            com.uzairansar.hermex.push.PushRelayTestOutcome.Delivered
        var testSends = 0

        override suspend fun sendTestNotification(): com.uzairansar.hermex.push.PushRelayTestOutcome {
            testSends += 1
            return testOutcome
        }
    }

    private fun controller(
        session: HermesPushPairingSession,
        permission: Boolean = true,
        scope: CoroutineScope,
        onPermissionRequest: () -> Unit = {},
    ) = HermesPushNotificationsController(
        session = session,
        isSignedIn = { true },
        notificationsPermissionGranted = { permission },
        scope = scope,
        requestNotificationPermission = onPermissionRequest,
    )

    private fun acceptedScript() = listOf(
        PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
        PushPairingEvent.HostKeysRead(pairing),
        PushPairingEvent.DeviceTokenMinted("token-1"),
        PushPairingEvent.RelayAccepted,
    )

    @Test
    fun aSessionStateIsDrawnAsIs() = runTest {
        val session = FakeSession(
            initial = PushPairingState.Paired(pairing.withRegisteredToken("token-1")),
        )
        val snapshot = controller(session, scope = this).snapshot.value
        assertEquals("On", snapshot.statusKey)
        assertEquals("relay.example.test", snapshot.relayHost)
    }

    @Test
    fun aConfirmedEnableHandsTheMachineThePermissionThenTheRun() = runTest {
        val session = FakeSession(script = acceptedScript())
        val subject = controller(session, scope = this)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertEquals(
            listOf(
                PushPairingEvent.Begin,
                PushPairingEvent.PermissionGranted,
                PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("token-1"),
                PushPairingEvent.RelayAccepted,
            ),
            session.dispatched,
        )
        assertEquals(listOf(HermesPushRun.Enable), session.runs)
        assertEquals("token-1", session.store.pairing(serverKey)?.registeredToken)
        assertEquals("On", subject.snapshot.value.statusKey)
    }

    @Test
    fun aRefusedRelayLeavesTheSessionStoringNothing() = runTest {
        val session = FakeSession(
            script = listOf(
                PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("token-1"),
                PushPairingEvent.RelayRefused(400),
            ),
        )
        val subject = controller(session, scope = this)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()

        assertNull("a failed enable must leave no credentials", session.store.pairing(serverKey))
        assertEquals("Needs attention", subject.snapshot.value.statusKey)
    }

    @Test
    fun aDeniedPermissionNeverReachesTheRun() = runTest {
        val session = FakeSession(script = acceptedScript())
        var permissionRequests = 0
        val subject = controller(
            session,
            permission = false,
            scope = this,
            onPermissionRequest = { permissionRequests++ },
        )
        subject.onAction(Action.ConfirmTurnOn)
        assertEquals(1, permissionRequests)
        assertTrue(session.runs.isEmpty())

        subject.onPermissionResult(false)
        advanceUntilIdle()
        assertTrue("a denied permission never starts a run", session.runs.isEmpty())
        assertEquals(
            listOf(PushPairingEvent.Begin, PushPairingEvent.PermissionDenied),
            session.dispatched,
        )
        assertEquals("Needs attention", subject.snapshot.value.statusKey)
    }

    @Test
    fun aGrantedPermissionResumesTheSameRun() = runTest {
        val session = FakeSession(script = acceptedScript())
        val subject = controller(session, permission = false, scope = this)
        subject.onAction(Action.ConfirmTurnOn)
        subject.onPermissionResult(true)
        advanceUntilIdle()

        assertEquals(listOf(HermesPushRun.Enable), session.runs)
        assertEquals("token-1", session.store.pairing(serverKey)?.registeredToken)
        assertEquals("On", subject.snapshot.value.statusKey)
    }

    @Test
    fun turningOffAsksTheSessionToRevoke() = runTest {
        val store = PushPairingStore(MemorySecretStore()).apply {
            save(serverKey, pairing.withRegisteredToken("token-1"))
        }
        val session = FakeSession(
            initial = PushPairingState.Paired(pairing.withRegisteredToken("token-1")),
            script = listOf(PushPairingEvent.PluginDisabled, PushPairingEvent.RelayRevoked),
            store = store,
        )
        val subject = controller(session, scope = this)
        subject.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        assertEquals(listOf(HermesPushRun.Disable), session.runs)
        assertEquals(
            listOf(
                PushPairingEvent.BeginDisable,
                PushPairingEvent.PluginDisabled,
                PushPairingEvent.RelayRevoked,
            ),
            session.dispatched,
        )
        assertNull(store.pairing(serverKey))
        assertEquals("Off", subject.snapshot.value.statusKey)
    }

    @Test
    fun aSessionWithoutRegistrationExplainsAndStartsNothing() = runTest {
        val session = FakeSession(deviceRegistrationAvailable = false)
        val subject = controller(session, scope = this)

        val snapshot = subject.snapshot.value
        assertEquals(false, snapshot.action?.enabled)
        assertTrue(snapshot.detail.key.contains("can’t receive push notifications"))

        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()
        assertTrue(session.runs.isEmpty())
        assertEquals("Off", subject.snapshot.value.statusKey)
    }

    @Test
    fun aDismissedFailureClearsTheScreenWithoutARun() = runTest {
        val session = FakeSession(
            script = listOf(
                PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("token-1"),
                PushPairingEvent.RelayRefused(400),
            ),
        )
        val subject = controller(session, scope = this)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()
        assertEquals("Needs attention", subject.snapshot.value.statusKey)

        subject.onAction(Action.Dismiss)
        assertEquals("Off", subject.snapshot.value.statusKey)
        assertEquals(PushPairingEvent.Forget, session.dispatched.last())
        assertNull(session.store.pairing(serverKey))
    }

    @Test
    fun theSectionFollowsASessionThatChangesUnderIt() = runTest {
        val session = FakeSession()
        val subject = controller(session, scope = this)
        assertEquals("Off", subject.snapshot.value.statusKey)

        session.dispatch(PushPairingEvent.Begin)
        subject.refresh()
        assertEquals("Setting up…", subject.snapshot.value.statusKey)
    }

    // --- #544: neither dialog stays over the run that its button started ------------------

    @Test
    fun theEnableDialogClosesAsSoonAsItsButtonIsUsed() = runTest {
        val session = FakeSession(script = acceptedScript())
        val subject = controller(session, scope = this)

        subject.onAction(Action.TurnOn)
        assertEquals("Set up push", subject.snapshot.value.dialog?.confirmKey)
        subject.onAction(Action.ConfirmTurnOn)

        assertNull("the setup popup must not sit over the run it started", subject.snapshot.value.dialog)
        advanceUntilIdle()
        assertNull(subject.snapshot.value.dialog)
        assertEquals("On", subject.snapshot.value.statusKey)
    }

    @Test
    fun theEnableDialogClosesWhenTheConfirmAsksForNotificationPermission() = runTest {
        val session = FakeSession(script = acceptedScript())
        var permissionRequests = 0
        val subject = controller(
            session,
            permission = false,
            scope = this,
            onPermissionRequest = { permissionRequests++ },
        )

        subject.onAction(Action.TurnOn)
        subject.onAction(Action.ConfirmTurnOn)

        assertEquals(1, permissionRequests)
        assertNull("the popup closes before the OS permission prompt", subject.snapshot.value.dialog)
        subject.onPermissionResult(true)
        advanceUntilIdle()
        assertEquals("On", subject.snapshot.value.statusKey)
    }

    @Test
    fun theDisableDialogClosesAsSoonAsItsButtonIsUsed() = runTest {
        val store = PushPairingStore(MemorySecretStore()).apply {
            save(serverKey, pairing.withRegisteredToken("token-1"))
        }
        val session = FakeSession(
            initial = PushPairingState.Paired(pairing.withRegisteredToken("token-1")),
            script = listOf(PushPairingEvent.PluginDisabled, PushPairingEvent.RelayRevoked),
            store = store,
        )
        val subject = controller(session, scope = this)

        subject.onAction(Action.TurnOff)
        assertEquals("Turn off notifications", subject.snapshot.value.dialog?.confirmKey)
        subject.onAction(Action.ConfirmTurnOff)

        assertNull("the teardown popup must not sit over the run it started", subject.snapshot.value.dialog)
        advanceUntilIdle()
        assertNull(subject.snapshot.value.dialog)
        assertEquals("Off", subject.snapshot.value.statusKey)
        assertEquals("after turning off, the row can be turned on again", true, subject.snapshot.value.action?.enabled)
    }

    @Test
    fun cancellingEitherDialogLeavesThePairingAlone() = runTest {
        val session = FakeSession()
        val subject = controller(session, scope = this)

        subject.onAction(Action.TurnOn)
        subject.dismissDialog()
        assertNull(subject.snapshot.value.dialog)
        assertTrue(session.runs.isEmpty())
        assertEquals("Off", subject.snapshot.value.statusKey)
    }

    @Test
    fun aTryAgainAfterARelayRefusalReadsTheHostPairingAgain() = runTest {
        val fresh = PushPairing(
            relayUrl = "https://new-relay.example.test",
            installKey = "fedcba9876543210".repeat(4),
            previewKey = pairing.previewKey,
        )
        val session = FakeSession(
            script = listOf(
                PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("token-1"),
                PushPairingEvent.RelayRefused(400),
            ),
        )
        val subject = controller(session, scope = this)
        subject.onAction(Action.ConfirmTurnOn)
        advanceUntilIdle()
        assertEquals("Needs attention", subject.snapshot.value.statusKey)

        // The host now answers with a new relay address and fresh keys.
        session.script = listOf(
            PushPairingEvent.HostStateRead(PushHostState.Paired(fresh)),
            PushPairingEvent.HostKeysRead(fresh),
            PushPairingEvent.DeviceTokenMinted("token-1"),
            PushPairingEvent.RelayAccepted,
        )
        subject.onAction(Action.TryAgain)
        advanceUntilIdle()

        assertEquals(listOf(HermesPushRun.Enable, HermesPushRun.Enable), session.runs)
        assertEquals(
            "the retry registers the host's current pairing, not the stale candidate",
            fresh.withRegisteredToken("token-1"),
            (subject.state.value as PushPairingState.Paired).pairing,
        )
        assertEquals("On", subject.snapshot.value.statusKey)
        assertEquals("the old relay is not shown any more", "new-relay.example.test", subject.snapshot.value.relayHost)
        assertEquals("the host's current pairing is what gets stored", "https://new-relay.example.test", session.store.pairing(serverKey)?.relayUrl)
    }

    @Test
    fun aGrantedPermissionRetryResumesInsteadOfStayingOnCheckingPermission() = runTest {
        val session = FakeSession(
            initial = PushPairingState.Failed(PushPairingStage.Permission, PushPairingFailure.PermissionDenied),
            script = acceptedScript(),
        )
        val subject = controller(session, permission = true, scope = this)

        subject.onAction(Action.TryAgain)
        advanceUntilIdle()

        assertEquals(
            listOf(
                PushPairingEvent.Retry,
                PushPairingEvent.PermissionGranted,
                PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
                PushPairingEvent.HostKeysRead(pairing),
                PushPairingEvent.DeviceTokenMinted("token-1"),
                PushPairingEvent.RelayAccepted,
            ),
            session.dispatched,
        )
        assertEquals("On", subject.snapshot.value.statusKey)
    }

    @Test
    fun aConfirmedTeardownAfterAFailedTeardownRunsItAgain() = runTest {
        val live = pairing.withRegisteredToken("token-1")
        val store = PushPairingStore(MemorySecretStore()).apply { save(serverKey, live) }
        val session = FakeSession(
            initial = PushPairingState.Failed(
                stage = PushPairingStage.DisableRelay,
                failure = PushPairingFailure.RelayRefused(503),
                candidate = live,
            ),
            script = listOf(PushPairingEvent.PluginDisabled, PushPairingEvent.RelayRevoked),
            store = store,
        )
        val subject = controller(session, scope = this)

        subject.onAction(Action.TurnOff)
        assertTrue(subject.snapshot.value.dialog != null)
        subject.onAction(Action.ConfirmTurnOff)
        advanceUntilIdle()

        assertNull(subject.snapshot.value.dialog)
        assertEquals(listOf(HermesPushRun.Disable), session.runs)
        assertNull("the teardown finished and removed the document", store.pairing(serverKey))
        assertEquals("Off", subject.snapshot.value.statusKey)
    }
}
