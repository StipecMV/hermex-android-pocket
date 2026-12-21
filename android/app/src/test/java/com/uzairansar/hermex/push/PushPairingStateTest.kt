package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ordering iOS enforces around a pairing: permission before the host is touched, the
 * relay before anything is stored, and a token rotation re-registers a live pairing.
 */
class PushPairingStateTest {
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "0123456789abcdef".repeat(4),
        previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
    )

    private fun next(state: PushPairingState, event: PushPairingEvent) =
        PushPairingMachine.transition(state, event)

    /** Runs the enable sequence up to (not including) the relay's answer. */
    private fun registered(): PushPairingState {
        var state: PushPairingState = PushPairingState.Unpaired
        state = next(state, PushPairingEvent.Begin)
        state = next(state, PushPairingEvent.PermissionGranted)
        state = next(state, PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)))
        return next(state, PushPairingEvent.DeviceTokenMinted("token-1"))
    }

    @Test
    fun aFreshEnableWalksPermissionThenHostThenTokenThenRelay() {
        var state: PushPairingState = PushPairingState.Unpaired
        state = next(state, PushPairingEvent.Begin)
        assertEquals(PushPairingState.CheckingPermission, state)
        state = next(state, PushPairingEvent.PermissionGranted)
        assertEquals(PushPairingState.ReadingHostState, state)
        state = next(state, PushPairingEvent.HostStateRead(PushHostState.Paired(pairing)))
        assertEquals(PushPairingState.AwaitingDeviceToken(pairing), state)
        state = next(state, PushPairingEvent.DeviceTokenMinted("token-1"))
        assertEquals(PushPairingState.Registering(pairing, "token-1"), state)
        state = next(state, PushPairingEvent.RelayAccepted)
        assertEquals(PushPairingState.Paired(pairing.withRegisteredToken("token-1")), state)
        assertTrue(PushPairingMachine.isStillPaired(state))
    }

    @Test
    fun aHostThatOnlyLacksItsRelayAddressGetsNoInstallAndNoRestart() {
        var state = next(PushPairingState.ReadingHostState, PushPairingEvent.HostStateRead(PushHostState.RelayUnset))
        assertEquals(PushPairingState.PreparingHost(PushHostStep.RelayAddress, PushHostPlan.RelayOnly), state)
        state = next(state, PushPairingEvent.RelayAddressSet)
        assertEquals(
            "the plugin re-reads the value, so the run goes straight back to the keys",
            PushPairingState.ReadingHostKeys,
            state,
        )
    }

    @Test
    fun aHostWithNoPluginWalksItsStepsInTheOnlyOrderItAccepts() {
        var state = next(PushPairingState.ReadingHostState, PushPairingEvent.HostStateRead(PushHostState.NotInstalled))
        assertEquals(PushPairingState.PreparingHost(PushHostStep.RelayAddress, PushHostPlan.Full), state)
        state = next(state, PushPairingEvent.RelayAddressSet)
        assertEquals(PushPairingState.PreparingHost(PushHostStep.Install, PushHostPlan.Full), state)
        state = next(state, PushPairingEvent.PluginInstalled)
        assertEquals(PushPairingState.PreparingHost(PushHostStep.Enable, PushHostPlan.Full), state)
        state = next(state, PushPairingEvent.PluginEnabled)
        assertEquals(PushPairingState.PreparingHost(PushHostStep.Restart, PushHostPlan.Full), state)
        state = next(state, PushPairingEvent.GatewayRestarted)
        assertEquals(PushPairingState.ReadingHostKeys, state)
        assertEquals(
            PushPairingState.AwaitingDeviceToken(pairing),
            next(state, PushPairingEvent.HostKeysRead(pairing)),
        )
    }

    @Test
    fun aHostWriteThatRefusesEndsTheRunAtItsOwnStep() {
        val preparing = next(
            next(PushPairingState.ReadingHostState, PushPairingEvent.HostStateRead(PushHostState.NotInstalled)),
            PushPairingEvent.RelayAddressSet,
        )
        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.Host,
                failure = PushPairingFailure.HostRefused(500),
                hostStep = PushHostStep.Install,
            ),
            next(preparing, PushPairingEvent.HostStepFailed(PushHostStep.Install, 500)),
        )
        assertEquals(
            "a late failure for a step this run already finished cannot undo it",
            preparing,
            next(preparing, PushPairingEvent.HostStepFailed(PushHostStep.RelayAddress, 500)),
        )
        assertEquals(
            "retrying a host failure asks the host what it needs now",
            PushPairingState.ReadingHostState,
            next(
                next(preparing, PushPairingEvent.HostStepFailed(PushHostStep.Install, 500)),
                PushPairingEvent.Retry,
            ),
        )
    }

    @Test
    fun aPluginOnDiskButNotMountedNeedsTheDashboardRestarted() {
        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.Host,
                failure = PushPairingFailure.HostNotReady(PushRouteMissing.NotMounted),
            ),
            next(
                PushPairingState.ReadingHostState,
                PushPairingEvent.HostStateRead(PushHostState.NeedsDashboardRestart),
            ),
        )
    }

    @Test
    fun aSharedPairingTurnsTheRelayOffWithoutThePluginWrite() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        var state = next(paired, PushPairingEvent.BeginDisable)
        assertEquals(
            PushPairingState.Disabling(pairing.withRegisteredToken("token-1"), PushDisableStep.Plugin),
            state,
        )
        state = next(state, PushPairingEvent.PluginDisableSkipped)
        assertEquals(
            PushPairingState.Disabling(pairing.withRegisteredToken("token-1"), PushDisableStep.Relay),
            state,
        )
        assertEquals(PushPairingState.Unpaired, next(state, PushPairingEvent.RelayRevoked))
    }

    @Test
    fun aRefusedPluginDisableKeepsThePhonePaired() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        val refusing = next(
            next(paired, PushPairingEvent.BeginDisable),
            PushPairingEvent.HostStepFailed(step = null, status = 500),
        )
        assertEquals(
            PushPairingState.Failed(
                stage = PushPairingStage.DisablePlugin,
                failure = PushPairingFailure.HostRefused(500),
                candidate = pairing.withRegisteredToken("token-1"),
            ),
            refusing,
        )
        assertTrue(PushPairingMachine.isStillPaired(refusing))
        assertEquals(
            "the retry goes back to the plugin write that stopped",
            PushPairingState.Disabling(pairing.withRegisteredToken("token-1"), PushDisableStep.Plugin),
            next(refusing, PushPairingEvent.Retry),
        )
    }

    @Test
    fun nothingIsPersistableUntilTheRelayAcceptedTheDevice() {
        assertNull(PushPairingMachine.persistable(next(PushPairingState.Unpaired, PushPairingEvent.Begin)))
        assertNull(
            PushPairingMachine.persistable(
                next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostKeysRead(pairing)),
            ),
        )
        assertNull(PushPairingMachine.persistable(registered()))
        assertNull(
            "a refused registration leaves no credentials behind",
            PushPairingMachine.persistable(next(registered(), PushPairingEvent.RelayRefused(400))),
        )
        assertEquals(
            "token-1",
            PushPairingMachine.persistable(next(registered(), PushPairingEvent.RelayAccepted))?.registeredToken,
        )
    }

    @Test
    fun deniedNotificationPermissionStopsBeforeTheHostIsTouched() {
        val denied = next(PushPairingState.CheckingPermission, PushPairingEvent.PermissionDenied)
        assertEquals(
            PushPairingState.Failed(PushPairingStage.Permission, PushPairingFailure.PermissionDenied),
            denied,
        )
        assertNull(PushPairingMachine.persistable(denied))
        assertEquals(
            "retry asks for permission again",
            PushPairingState.CheckingPermission,
            next(denied, PushPairingEvent.Retry),
        )
    }

    @Test
    fun keysTheRelayCouldNotUseFailAtTheHostStep() {
        val broken = pairing.copy(installKey = "A".repeat(64))
        assertEquals(
            PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.MalformedKeys),
            next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostKeysRead(broken)),
        )
    }

    @Test
    fun anAnswerWithNoUsableKeysAtAllIsAlsoAMalformedHost() {
        // `PushPairingRead.Unusable`: a 200 whose body never became a pairing (#141).
        assertEquals(
            PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.MalformedKeys),
            next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostKeysMalformed),
        )
    }

    @Test
    fun anOffOrUnmountedPluginIsReportedAsSuch() {
        assertEquals(
            PushPairingState.Failed(
                PushPairingStage.HostKeys,
                PushPairingFailure.HostNotReady(PushRouteMissing.NotMounted),
            ),
            next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostNotReady(PushRouteMissing.NotMounted)),
        )
        assertEquals(
            PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.HostRefused(401)),
            next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostRefused(401)),
        )
    }

    @Test
    fun aRefusedRegistrationKeepsItsKeysForARetryButStoresNothing() {
        val refused = next(registered(), PushPairingEvent.RelayRefused(503))
        assertEquals(
            PushPairingState.Failed(PushPairingStage.Relay, PushPairingFailure.RelayRefused(503), pairing),
            refused,
        )
        assertEquals(
            "a retry asks the host again, so keys or a relay the host changed are never reused",
            PushPairingState.ReadingHostState,
            next(refused, PushPairingEvent.Retry),
        )
    }

    @Test
    fun anUnavailableTokenCanBeRetriedAndReadsTheHostAgain() {
        val state = next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostKeysRead(pairing))
        val noToken = next(state, PushPairingEvent.DeviceTokenUnavailable)
        assertEquals(
            PushPairingState.Failed(PushPairingStage.DeviceToken, PushPairingFailure.TokenUnavailable, pairing),
            noToken,
        )
        assertEquals(
            PushPairingState.ReadingHostState,
            next(noToken, PushPairingEvent.Retry),
        )
    }

    @Test
    fun aConfirmedTeardownAfterAFailedTeardownResumesAtItsStep() {
        val live = pairing.withRegisteredToken("token-1")
        val failedPlugin = PushPairingState.Failed(
            stage = PushPairingStage.DisablePlugin,
            failure = PushPairingFailure.HostRefused(500),
            candidate = live,
        )
        assertEquals(
            PushPairingState.Disabling(live, PushDisableStep.Plugin),
            next(failedPlugin, PushPairingEvent.BeginDisable),
        )
        val failedRelay = PushPairingState.Failed(
            stage = PushPairingStage.DisableRelay,
            failure = PushPairingFailure.RelayRefused(503),
            candidate = live,
        )
        assertEquals(
            PushPairingState.Disabling(live, PushDisableStep.Relay),
            next(failedRelay, PushPairingEvent.BeginDisable),
        )
        assertEquals(
            "an enable failure is not a teardown to resume",
            PushPairingState.Failed(
                stage = PushPairingStage.Relay,
                failure = PushPairingFailure.RelayRefused(400),
                candidate = pairing,
            ),
            next(
                PushPairingState.Failed(
                    stage = PushPairingStage.Relay,
                    failure = PushPairingFailure.RelayRefused(400),
                    candidate = pairing,
                ),
                PushPairingEvent.BeginDisable,
            ),
        )
    }

    @Test
    fun aRotatedTokenReregistersTheLivePairing() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        val live = (paired as PushPairingState.Paired).pairing
        val rotated = next(paired, PushPairingEvent.DeviceTokenMinted("token-2"))
        assertEquals(PushPairingState.Registering(live, "token-2"), rotated)
        assertEquals(
            "the old token stays stored until the relay accepts the new one",
            null,
            PushPairingMachine.persistable(rotated),
        )
        val accepted = next(rotated, PushPairingEvent.RelayAccepted)
        assertEquals("token-2", PushPairingMachine.persistable(accepted)?.registeredToken)
    }

    @Test
    fun theSameTokenOnLaunchIsNotARotation() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        assertEquals(paired, next(paired, PushPairingEvent.DeviceTokenMinted("token-1")))
    }

    @Test
    fun outOfOrderEventsAreIgnoredRatherThanRevivingAPairing() {
        assertEquals(
            PushPairingState.Unpaired,
            next(PushPairingState.Unpaired, PushPairingEvent.PermissionGranted),
        )
        assertEquals(
            PushPairingState.CheckingPermission,
            next(PushPairingState.CheckingPermission, PushPairingEvent.HostKeysRead(pairing)),
        )
        val awaiting = next(PushPairingState.ReadingHostKeys, PushPairingEvent.HostKeysRead(pairing))
        assertEquals(awaiting, next(awaiting, PushPairingEvent.RelayAccepted))
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        assertEquals(paired, next(paired, PushPairingEvent.Begin))
        assertEquals(paired, next(paired, PushPairingEvent.RelayAccepted))
    }

    @Test
    fun disablingAsksTheRelayBeforeTheKeysGo() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        val disabling = next(paired, PushPairingEvent.BeginDisable)
        assertTrue(disabling is PushPairingState.Disabling)
        assertNull("keys are still recoverable while the relay call runs", PushPairingMachine.persistable(disabling))
        assertEquals(
            "the relay cannot be told before the host stops sending",
            disabling,
            next(disabling, PushPairingEvent.RelayRevoked),
        )
        assertEquals(
            PushPairingState.Unpaired,
            next(next(disabling, PushPairingEvent.PluginDisabled), PushPairingEvent.RelayRevoked),
        )
    }

    @Test
    fun aRefusedDisableChangesNothing() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        val refused = next(
            next(next(paired, PushPairingEvent.BeginDisable), PushPairingEvent.PluginDisabled),
            PushPairingEvent.RelayRevokeRefused(503),
        )
        assertEquals(
            PushPairingState.Failed(PushPairingStage.DisableRelay, PushPairingFailure.RelayRefused(503), pairing.withRegisteredToken("token-1")),
            refused,
        )
        assertTrue("the host is still sending for this server", PushPairingMachine.isStillPaired(refused))
        assertEquals(
            PushPairingState.Disabling(pairing.withRegisteredToken("token-1"), PushDisableStep.Relay),
            next(refused, PushPairingEvent.Retry),
        )
    }

    @Test
    fun forgettingAlwaysLeavesNothingBehind() {
        val paired = next(registered(), PushPairingEvent.RelayAccepted)
        assertEquals(PushPairingState.Unpaired, next(paired, PushPairingEvent.Forget))
        assertEquals(
            PushPairingState.Unpaired,
            next(next(paired, PushPairingEvent.BeginDisable), PushPairingEvent.Forget),
        )
        assertEquals(
            PushPairingState.Unpaired,
            next(PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.MalformedKeys), PushPairingEvent.Forget),
        )
    }

    @Test
    fun aPairedStateCannotExistWithoutAnAcceptedToken() {
        assertThrows(IllegalArgumentException::class.java) { PushPairingState.Paired(pairing) }
    }

    @Test
    fun anUnpairedServerIsNotPaired() {
        assertFalse(PushPairingMachine.isStillPaired(PushPairingState.Unpaired))
        assertFalse(
            PushPairingMachine.isStillPaired(
                PushPairingState.Failed(PushPairingStage.Relay, PushPairingFailure.RelayRefused(500), pairing),
            ),
        )
    }
}
