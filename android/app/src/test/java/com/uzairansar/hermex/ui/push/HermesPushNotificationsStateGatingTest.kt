package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushDisableStep
import com.uzairansar.hermex.push.PushHostPlan
import com.uzairansar.hermex.push.PushHostState
import com.uzairansar.hermex.push.PushHostStep
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingMachine
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushRouteMissing
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Effect
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.HostStatus
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Settings
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.StepState
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Tone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression cover for the connection screen's notifications row (PR #100, issue #51): what a
 * pairing state is allowed to claim, and what a tap is allowed to start.
 *
 * The policy is the only place that decides, so the properties below are stated over the states
 * `PushPairingMachine` can actually reach rather than over hand-written examples: a row may only
 * say "On" while the machine says a pairing is live, it may only offer a button that is enabled,
 * and no effect may be produced for something the snapshot did not put on screen. Those are the
 * "half present" shapes — a status that outruns the state behind it, or an action that outruns
 * the button in front of it — and they are cheap to assert and expensive to notice by hand.
 */
class HermesPushNotificationsStateGatingTest {
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "0123456789abcdef".repeat(4),
        previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
    )
    private val pairedPairing = pairing.withRegisteredToken("token-1")

    /** Keys the host should never have produced; the machine rejects them instead of pairing. */
    private val malformedPairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "short",
        previewKey = "short",
    )

    private fun ready(
        signedIn: Boolean = true,
        permission: Boolean = true,
        deviceRegistrationAvailable: Boolean = true,
        host: HostStatus = HostStatus.Ready,
    ) = Settings(
        signedIn = signedIn,
        notificationsPermissionGranted = permission,
        deviceRegistrationAvailable = deviceRegistrationAvailable,
        host = host,
    )

    /** The platform facts that matter for gating, without the host-probe dimension. */
    private fun settingsMatrix(): List<Settings> = buildList {
        for (signedIn in listOf(true, false)) {
            for (permission in listOf(true, false)) {
                for (device in listOf(true, false)) {
                    add(ready(signedIn = signedIn, permission = permission, deviceRegistrationAvailable = device))
                }
            }
        }
    }

    /**
     * Everything the machine can be in from a fresh install: enable, every failure stage and the
     * teardown. This is the set the screen has to have copy for, so the invariants are stated
     * over it instead of over a list someone has to remember to extend.
     */
    private fun reachableStates(): Set<PushPairingState> {
        val events = listOf(
            PushPairingEvent.Begin,
            PushPairingEvent.PermissionGranted,
            PushPairingEvent.PermissionDenied,
            // Every host answer a run can start from (`PushHostState.classify`).
            PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)),
            PushPairingEvent.HostStateRead(PushHostState.RelayUnset),
            PushPairingEvent.HostStateRead(PushHostState.NotInstalled),
            PushPairingEvent.HostStateRead(PushHostState.NeedsDashboardRestart),
            PushPairingEvent.HostStateRead(PushHostState.Unusable),
            PushPairingEvent.HostStateRead(PushHostState.Refused(500)),
            // The enable run's host writes, in the order the machine allows them.
            PushPairingEvent.RelayAddressSet,
            PushPairingEvent.PluginInstalled,
            PushPairingEvent.PluginEnabled,
            PushPairingEvent.GatewayRestarted,
            PushPairingEvent.HostStepFailed(PushHostStep.RelayAddress, 500),
            PushPairingEvent.HostStepFailed(PushHostStep.Install, PushHostState.UNREACHED),
            PushPairingEvent.HostStepFailed(step = null, status = 500),
            PushPairingEvent.HostKeysRead(pairing),
            PushPairingEvent.HostKeysRead(malformedPairing),
            PushPairingEvent.HostKeysMalformed,
            PushPairingEvent.HostNotReady(PushRouteMissing.PluginOff),
            PushPairingEvent.HostNotReady(PushRouteMissing.NotMounted),
            PushPairingEvent.HostRefused(401),
            PushPairingEvent.HostRefused(500),
            PushPairingEvent.DeviceTokenMinted("token-1"),
            PushPairingEvent.DeviceTokenUnavailable,
            PushPairingEvent.RelayAccepted,
            PushPairingEvent.RelayRefused(400),
            PushPairingEvent.Retry,
            PushPairingEvent.BeginDisable,
            PushPairingEvent.PluginDisabled,
            PushPairingEvent.PluginDisableSkipped,
            PushPairingEvent.RelayRevoked,
            PushPairingEvent.RelayRevokeRefused(503),
            PushPairingEvent.Forget,
        )
        val seen = linkedSetOf<PushPairingState>(PushPairingState.Unpaired)
        val queue = ArrayDeque<PushPairingState>().apply { add(PushPairingState.Unpaired) }
        while (queue.isNotEmpty()) {
            val state = queue.removeFirst()
            for (event in events) {
                val next = PushPairingMachine.transition(state, event)
                if (seen.add(next)) queue.add(next)
            }
        }
        return seen
    }

    @Test
    fun everyPairingStateNamesItsStatusAndTone() {
        val expected: Map<PushPairingState, Pair<String, Tone>> = mapOf(
            PushPairingState.Unpaired to ("Off" to Tone.Neutral),
            PushPairingState.CheckingPermission to ("Setting up…" to Tone.Neutral),
            PushPairingState.ReadingHostKeys to ("Setting up…" to Tone.Neutral),
            PushPairingState.AwaitingDeviceToken(pairing) to ("Setting up…" to Tone.Neutral),
            PushPairingState.Registering(pairing, "token-1") to ("Setting up…" to Tone.Neutral),
            PushPairingState.Paired(pairedPairing) to ("On" to Tone.On),
            PushPairingState.Disabling(pairedPairing, PushDisableStep.Relay) to ("Turning off…" to Tone.Warning),
            PushPairingState.ReadingHostState to ("Setting up…" to Tone.Neutral),
            PushPairingState.PreparingHost(PushHostStep.Install, PushHostPlan.Full) to
                ("Setting up…" to Tone.Neutral),
            PushPairingState.Failed(PushPairingStage.Permission, PushPairingFailure.PermissionDenied) to
                ("Needs attention" to Tone.Error),
            PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.MalformedKeys) to
                ("Needs attention" to Tone.Error),
            PushPairingState.Failed(
                PushPairingStage.DisableRelay,
                PushPairingFailure.RelayRefused(503),
                candidate = pairedPairing,
            ) to ("On" to Tone.Warning),
        )
        for ((state, status) in expected) {
            val snapshot = HermesPushNotificationsPolicy.snapshot(state, ready())
            assertEquals("status for $state", status.first, snapshot.statusKey)
            assertEquals("tone for $state", status.second, snapshot.tone)
            assertTrue("every state has a sentence: $state", snapshot.detail.key.isNotBlank())
        }
        // A state the machine can reach but the table forgot still has to land on one of the
        // five statuses the section knows how to draw — never on a blank or a sixth label.
        val known = setOf("Off", "On", "Needs attention", "Setting up…", "Turning off…")
        for (state in reachableStates()) {
            val snapshot = HermesPushNotificationsPolicy.snapshot(state, ready())
            assertTrue("$state has an unknown status: ${snapshot.statusKey}", snapshot.statusKey in known)
        }
    }

    @Test
    fun aWorkingStateOffersNothingToTap() {
        val working = reachableStates().filter {
            it is PushPairingState.CheckingPermission ||
                it is PushPairingState.ReadingHostState ||
                it is PushPairingState.PreparingHost ||
                it is PushPairingState.ReadingHostKeys ||
                it is PushPairingState.AwaitingDeviceToken ||
                it is PushPairingState.Registering ||
                it is PushPairingState.Disabling
        }
        assertTrue("the machine must have working states", working.isNotEmpty())
        for (state in working) {
            for (settings in settingsMatrix()) {
                val snapshot = HermesPushNotificationsPolicy.snapshot(state, settings)
                assertNull("$state must not offer a button", snapshot.action)
                for (action in Action.entries) {
                    assertEquals(
                        "$state must ignore $action",
                        Effect.None,
                        HermesPushNotificationsPolicy.decide(state, action, settings).effect,
                    )
                }
            }
        }
    }

    @Test
    fun onlyALivePairingEverShowsOn() {
        var onStates = 0
        for (state in reachableStates()) {
            for (settings in settingsMatrix()) {
                val snapshot = HermesPushNotificationsPolicy.snapshot(state, settings)
                if (snapshot.statusKey == "On") {
                    onStates++
                    assertTrue(
                        "$state showed On while the machine has no live pairing",
                        HermesPushNotificationsPolicy.isStillPaired(state),
                    )
                    assertNotNull("$state showed On without naming the relay", snapshot.relayHost)
                }
                if (snapshot.statusKey == "Off") {
                    assertFalse("$state showed Off with a live pairing", HermesPushNotificationsPolicy.isStillPaired(state))
                    assertNull("Off must not name a relay", snapshot.relayHost)
                    assertTrue("Off keeps the steps hidden", snapshot.steps.isEmpty())
                }
            }
        }
        assertTrue("the matrix must exercise the On row", onStates > 0)
    }

    @Test
    fun everyEffectComesFromAnEnabledVisibleButton() {
        val buttonEffects = mapOf(
            Effect.ShowEnableDialog to Action.TurnOn,
            Effect.BeginEnable to Action.TurnOn,
            Effect.ShowDisableDialog to Action.TurnOff,
            Effect.BeginDisable to Action.TurnOff,
            Effect.Retry to Action.TryAgain,
        )
        for (state in reachableStates()) {
            for (action in Action.entries) {
                for (settings in settingsMatrix()) {
                    val decision = HermesPushNotificationsPolicy.decide(state, action, settings)
                    val required = buttonEffects[decision.effect] ?: continue
                    val button = decision.snapshot.action
                    assertNotNull("$state/$action produced ${decision.effect} with no button", button)
                    assertEquals(
                        "$state/$action produced ${decision.effect} for a different control",
                        required,
                        button!!.action,
                    )
                    assertTrue(
                        "$state/$action produced ${decision.effect} from a disabled button",
                        button.enabled,
                    )
                }
            }
        }
    }

    @Test
    fun noEffectEscapesTheStateThatCanServeIt() {
        for (state in reachableStates()) {
            for (action in Action.entries) {
                for (settings in settingsMatrix()) {
                    val effect = HermesPushNotificationsPolicy.decide(state, action, settings).effect
                    when (effect) {
                        Effect.RequestNotificationPermission -> assertTrue(
                            "$state asked for permission from a state that never asks",
                            state is PushPairingState.Unpaired ||
                                (state is PushPairingState.Failed && state.stage == PushPairingStage.Permission),
                        )

                        Effect.ShowDisableDialog, Effect.BeginDisable -> assertTrue(
                            "$state started a teardown without a live pairing",
                            HermesPushNotificationsPolicy.isStillPaired(state),
                        )

                        Effect.Dismiss -> {
                            assertTrue("$state dismissed a live pairing", !HermesPushNotificationsPolicy.isStillPaired(state))
                            assertTrue("$state dismissed something that is not a failure", state is PushPairingState.Failed)
                        }

                        Effect.BeginEnable -> {
                            assertEquals("only an unpaired host may start an enable", PushPairingState.Unpaired, state)
                            assertTrue("an enable needs a login", settings.signedIn)
                            assertTrue("an enable needs a device token", settings.deviceRegistrationAvailable)
                            assertTrue("an enable needs permission", settings.notificationsPermissionGranted)
                        }

                        else -> Unit
                    }
                }
            }
        }
    }

    @Test
    fun theProgressListNeverShowsTwoStepsAtOnce() {
        for (state in reachableStates()) {
            val steps = HermesPushNotificationsPolicy.snapshot(state, ready()).steps
            if (steps.isEmpty()) continue
            val running = steps.count { it.state == StepState.Running }
            val failed = steps.count { it.state == StepState.Failed }
            assertTrue("$state has $running running steps", running <= 1)
            assertTrue("$state has $failed failed steps", failed <= 1)
            assertTrue("a list may not be running and failed at once", running == 0 || failed == 0)
            for (step in steps) assertTrue("a step needs copy", step.titleKey.isNotBlank())
            // The enable run is the host's five steps; the teardown is the two it can fail in.
            assertTrue("$state has an unexpected step list: $steps", steps.size == 5 || steps.size == 2)
        }
    }

    @Test
    fun aPairedHostWithoutDeviceRegistrationCannotStartATeardown() {
        // Half-present guard: the state says On, so the only control is the way out — and it must
        // stay disabled when this build cannot re-register a device for the removal.
        val noRegistration = ready(deviceRegistrationAvailable = false)
        val state = PushPairingState.Paired(pairedPairing)
        val snapshot = HermesPushNotificationsPolicy.snapshot(state, noRegistration)
        assertEquals("On", snapshot.statusKey)
        assertEquals(Action.TurnOff, snapshot.action?.action)
        assertEquals("the way out must be disabled, not silently absent", false, snapshot.action?.enabled)
        for (action in listOf(Action.TurnOff, Action.ConfirmTurnOff)) {
            assertEquals(
                "no teardown may start without a device token",
                Effect.None,
                HermesPushNotificationsPolicy.decide(state, action, noRegistration).effect,
            )
        }
    }

    @Test
    fun anEnableNeverStartsWithAHostProblemStillUnproven() {
        // The host probe is a hint, not a gate: an unchecked or "ready" host is the only pair the
        // screen offers, and a named host problem explains itself without starting a run.
        for (host in HostStatus.entries) {
            val settings = ready(host = host)
            val unpaired = PushPairingState.Unpaired
            assertEquals(
                "a $host host must still offer the run: the probe cannot prove it",
                Effect.ShowEnableDialog,
                HermesPushNotificationsPolicy.decide(unpaired, Action.TurnOn, settings).effect,
            )
            // The probe is never a veto: it is renamed on the Off row and the run itself is
            // what finds out, so a stale "plugin off" answer cannot block a host that was fixed.
            assertEquals(
                "a $host host must still be able to start the run",
                Effect.BeginEnable,
                HermesPushNotificationsPolicy.decide(unpaired, Action.ConfirmTurnOn, settings).effect,
            )
            // Whatever the probe says, the Off row always carries a sentence about it.
            assertTrue(
                "a $host host must be named in plain words",
                HermesPushNotificationsPolicy.snapshot(unpaired, settings).detail.key.length > 20,
            )
        }
    }

    @Test
    fun theUnavailableSessionStaysInertForEveryEvent() = runTest {
        // The #50 stand-in: no token, no store. If its dispatch ever transitioned, the row would
        // sit on "Setting up…" forever, so this asserts it never leaves Unpaired.
        val session = HermesPushPairingSession.Unavailable()
        assertFalse(session.deviceRegistrationAvailable)
        val events = listOf(
            PushPairingEvent.Begin,
            PushPairingEvent.PermissionGranted,
            PushPairingEvent.HostKeysRead(pairing),
            PushPairingEvent.DeviceTokenMinted("token-1"),
            PushPairingEvent.RelayAccepted,
            PushPairingEvent.BeginDisable,
            PushPairingEvent.RelayRevoked,
        )
        for (event in events) {
            session.dispatch(event)
            assertEquals("$event moved the unavailable session", PushPairingState.Unpaired, session.state.value)
        }
        var emissions = 0
        session.provision(HermesPushRun.Enable) { emissions++ }
        session.provision(HermesPushRun.Disable) { emissions++ }
        assertEquals("the unavailable session must not emit progress", 0, emissions)
        assertEquals(PushPairingState.Unpaired, session.state.value)
    }

    @Test
    fun theControllerOverTheUnavailableSessionNeverAsksForPermissionOrRuns() = runTest {
        // The production wiring today: the row is Off, the button is disabled, and neither a tap
        // nor a stray permission answer can start an enable against a build without a token.
        var permissionRequests = 0
        val session = HermesPushPairingSession.Unavailable()
        val controller = HermesPushNotificationsController(
            session = session,
            isSignedIn = { true },
            notificationsPermissionGranted = { true },
            scope = this,
            requestNotificationPermission = { permissionRequests++ },
        )
        val snapshot = controller.snapshot.value
        assertEquals("Off", snapshot.statusKey)
        assertEquals(false, snapshot.action?.enabled)
        assertTrue(snapshot.detail.key.contains("can’t receive push notifications"))

        for (action in Action.entries) controller.onAction(action)
        controller.onPermissionResult(true)
        assertEquals("nothing may ask for permission here", 0, permissionRequests)
        assertEquals(PushPairingState.Unpaired, controller.state.value)
    }

    @Test
    fun aStalePermissionAnswerCannotRestartARun() = runTest {
        // A permission result that arrives after the screen left the idle state belongs to no
        // run: the controller must drop it instead of replaying Begin on a live pairing.
        val session = FakeSession(PushPairingState.Registering(pairedPairing, "token-1"))
        val controller = HermesPushNotificationsController(
            session = session,
            isSignedIn = { true },
            notificationsPermissionGranted = { true },
            scope = this,
        )
        controller.onPermissionResult(true)
        controller.onPermissionResult(false)
        assertTrue("a late permission answer must not dispatch: ${session.dispatched}", session.dispatched.isEmpty())
        assertEquals("Setting up…", controller.snapshot.value.statusKey)

        session.publish(PushPairingState.Paired(pairedPairing))
        controller.refresh()
        controller.onPermissionResult(true)
        assertTrue(session.dispatched.isEmpty())
        assertEquals("On", controller.snapshot.value.statusKey)
    }

    private class FakeSession(initial: PushPairingState) : HermesPushPairingSession {
        private val _state = MutableStateFlow(initial)
        override val state = _state.asStateFlow()
        override val deviceRegistrationAvailable: Boolean = true
        val dispatched = mutableListOf<PushPairingEvent>()

        override fun dispatch(event: PushPairingEvent) {
            dispatched += event
            _state.value = PushPairingMachine.transition(_state.value, event)
        }

        override suspend fun provision(run: HermesPushRun, emit: (PushPairingEvent) -> Unit) = Unit

        override suspend fun sendTestNotification(): com.uzairansar.hermex.push.PushRelayTestOutcome =
            com.uzairansar.hermex.push.PushRelayTestOutcome.Delivered

        fun publish(next: PushPairingState) {
            _state.value = next
        }
    }
}
