package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushDisableStep
import com.uzairansar.hermex.push.PushHostPlan
import com.uzairansar.hermex.push.PushHostStep
import com.uzairansar.hermex.push.PushPairing
import com.uzairansar.hermex.push.PushPairingFailure
import com.uzairansar.hermex.push.PushPairingStage
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPreferences
import com.uzairansar.hermex.push.PushRouteMissing
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Action
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Effect
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.HostStatus
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preference
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Preferences
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Settings
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Snapshot
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.StepState
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The connection screen's push row, exercised as a router: every state, every tap and every
 * platform fact, with no Android involved. These tests are what keeps the Compose view free
 * of branching — if a combination is not covered here, the view cannot answer it.
 */
class HermesPushNotificationsPolicyTest {
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "0123456789abcdef".repeat(4),
        previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
    )
    private val pairedPairing = pairing.withRegisteredToken("token-1")

    private val states: List<PushPairingState> = listOf(
        PushPairingState.Unpaired,
        PushPairingState.CheckingPermission,
        PushPairingState.ReadingHostKeys,
        PushPairingState.AwaitingDeviceToken(pairing),
        PushPairingState.Registering(pairing, "token-1"),
        PushPairingState.Paired(pairedPairing),
        PushPairingState.Disabling(pairedPairing, PushDisableStep.Relay),
        PushPairingState.ReadingHostState,
        PushPairingState.PreparingHost(PushHostStep.Install, PushHostPlan.Full),
        PushPairingState.Failed(PushPairingStage.Permission, PushPairingFailure.PermissionDenied),
        PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.MalformedKeys),
        PushPairingState.Failed(
            PushPairingStage.HostKeys,
            PushPairingFailure.HostNotReady(PushRouteMissing.PluginOff),
        ),
        PushPairingState.Failed(
            PushPairingStage.HostKeys,
            PushPairingFailure.HostNotReady(PushRouteMissing.NotMounted),
        ),
        PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.HostRefused(409)),
        PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.HostRefused(401)),
        PushPairingState.Failed(PushPairingStage.HostKeys, PushPairingFailure.HostRefused(500)),
        PushPairingState.Failed(
            PushPairingStage.DeviceToken,
            PushPairingFailure.TokenUnavailable,
            candidate = pairing,
        ),
        PushPairingState.Failed(
            PushPairingStage.Relay,
            PushPairingFailure.RelayRefused(400),
            candidate = pairing,
        ),
        PushPairingState.Failed(
            PushPairingStage.DisableRelay,
            PushPairingFailure.RelayRefused(503),
            candidate = pairedPairing,
        ),
    )

    private val actions = Action.entries.toList()

    private val settings: List<Settings> = buildList {
        add(Settings(signedIn = false, notificationsPermissionGranted = false, deviceRegistrationAvailable = false))
        add(Settings(signedIn = false, notificationsPermissionGranted = true, deviceRegistrationAvailable = true))
        add(Settings(signedIn = true, notificationsPermissionGranted = false, deviceRegistrationAvailable = false))
        add(Settings(signedIn = true, notificationsPermissionGranted = false, deviceRegistrationAvailable = true))
        add(Settings(signedIn = true, notificationsPermissionGranted = true, deviceRegistrationAvailable = false))
        HostStatus.entries.forEach { host ->
            add(
                Settings(
                    signedIn = true,
                    notificationsPermissionGranted = true,
                    deviceRegistrationAvailable = true,
                    host = host,
                ),
            )
        }
    }

    private fun decide(state: PushPairingState, action: Action, fact: Settings = ready()) =
        HermesPushNotificationsPolicy.decide(state, action, fact)

    private fun ready(host: HostStatus = HostStatus.Ready) = Settings(
        signedIn = true,
        notificationsPermissionGranted = true,
        deviceRegistrationAvailable = true,
        host = host,
    )

    private fun isWorking(state: PushPairingState): Boolean = when (state) {
        PushPairingState.CheckingPermission, PushPairingState.ReadingHostKeys,
        is PushPairingState.AwaitingDeviceToken, is PushPairingState.Registering,
        is PushPairingState.Disabling -> true

        else -> false
    }

    @Test
    fun everyCombinationAnswersWithCopyInsteadOfSilence() {
        var examined = 0
        for (state in states) {
            for (action in actions) {
                for (fact in settings) {
                    val decision = decide(state, action, fact)
                    val snapshot = decision.snapshot
                    assertTrue("status must be copy", snapshot.statusKey.isNotBlank())
                    assertTrue("detail must be copy, not silence", snapshot.detail.key.isNotBlank())
                    examined++
                }
            }
        }
        assertEquals(states.size * actions.size * settings.size, examined)
    }

    @Test
    fun anEnableRunNeverStartsWithoutLoginPermissionAndADeviceToken() {
        for (state in states) {
            for (action in actions) {
                for (fact in settings) {
                    if (decide(state, action, fact).effect != Effect.BeginEnable) continue
                    assertEquals(PushPairingState.Unpaired, state)
                    assertTrue(fact.signedIn)
                    assertTrue(fact.deviceRegistrationAvailable)
                    assertTrue(fact.notificationsPermissionGranted)
                }
            }
        }
    }

    @Test
    fun permissionIsAskedBeforeTheHostIsTouched() {
        val unpaired = PushPairingState.Unpaired
        val noPermission = ready().copy(notificationsPermissionGranted = false)
        assertEquals(
            Effect.RequestNotificationPermission,
            decide(unpaired, Action.ConfirmTurnOn, noPermission).effect,
        )
        assertEquals(Effect.BeginEnable, decide(unpaired, Action.ConfirmTurnOn, ready()).effect)
        // Asking twice in a row must not skip the OS dialog into a host run.
        assertEquals(
            Effect.RequestNotificationPermission,
            decide(unpaired, Action.TurnOn, noPermission).let {
                decide(unpaired, Action.ConfirmTurnOn, noPermission).effect
            },
        )
    }

    @Test
    fun onlyTheConfirmationStartsTheRun() {
        val unpaired = PushPairingState.Unpaired
        assertEquals(Effect.ShowEnableDialog, decide(unpaired, Action.TurnOn).effect)
        assertEquals(Effect.None, decide(unpaired, Action.ConfirmTurnOff).effect)
        assertEquals(Effect.None, decide(unpaired, Action.TryAgain).effect)
        assertEquals(Effect.None, decide(unpaired, Action.Dismiss).effect)
    }

    @Test
    fun noTapDoesAnythingWhileARunIsWorking() {
        for (state in states.filter(::isWorking)) {
            for (action in actions) {
                assertEquals(
                    "a working state must ignore $action",
                    Effect.None,
                    decide(state, action).effect,
                )
                assertNull("no button while working", decide(state, action).snapshot.action)
            }
        }
    }

    @Test
    fun turnOffExistsOnlyWhileThePairingIsStillLive() {
        val turnOffAction = Action.TurnOff
        for (state in states) {
            for (action in listOf(Action.TurnOff, Action.ConfirmTurnOff)) {
                if (decide(state, action).effect == Effect.None) continue
                assertTrue(
                    "$action started from $state without a live pairing",
                    HermesPushNotificationsPolicy.isStillPaired(state),
                )
            }
            if (decide(state, turnOffAction).snapshot.action?.action != Action.TurnOff) continue
            assertTrue(HermesPushNotificationsPolicy.isStillPaired(state))
        }
    }

    @Test
    fun aPairedHostShowsTheRelayAndOffersOnlyTheWayOut() {
        val snapshot = decide(PushPairingState.Paired(pairedPairing), Action.TurnOn).snapshot
        assertEquals("On", snapshot.statusKey)
        assertEquals(Tone.On, snapshot.tone)
        assertEquals("relay.example.test", snapshot.relayHost)
        assertEquals(Action.TurnOff, snapshot.action?.action)
        assertTrue(snapshot.action?.enabled == true)
        assertTrue(snapshot.steps.isEmpty())
    }

    @Test
    fun thePairingObjectNeverLeaksItsKeysIntoTheScreen() {
        val snapshot = decide(PushPairingState.Paired(pairedPairing), Action.TurnOn).snapshot
        val rendered = listOf(snapshot.statusKey, snapshot.detail.key, snapshot.relayHost)
            .joinToString("|")
        assertFalse(rendered.contains(pairing.installKey))
        assertFalse(rendered.contains(pairing.previewKey))
        // The relay host is shown; the full relay URL with its path is not the label.
        assertNotEquals(pairing.relayUrl, snapshot.relayHost)
    }

    @Test
    fun aBuildWithoutDeviceRegistrationExplainsAndOffersNoRun() {
        val noDevice = ready().copy(deviceRegistrationAvailable = false)
        val snapshot = decide(PushPairingState.Unpaired, Action.TurnOn, noDevice).snapshot
        assertEquals("Off", snapshot.statusKey)
        assertEquals(
            "This build of Hermex can’t receive push notifications.",
            snapshot.detail.key,
        )
        assertEquals(false, snapshot.action?.enabled)
        for (action in actions) {
            assertEquals(
                "nothing may start from $action without a device token",
                Effect.None,
                decide(PushPairingState.Unpaired, action, noDevice).effect,
            )
        }
    }

    @Test
    fun aSignedOutHostIsToldToConnectFirst() {
        val signedOut = ready().copy(signedIn = false)
        val snapshot = decide(PushPairingState.Unpaired, Action.TurnOn, signedOut).snapshot
        assertEquals("Connect to this Hermes host first.", snapshot.detail.key)
        assertEquals(false, snapshot.action?.enabled)
        assertEquals(Effect.None, decide(PushPairingState.Unpaired, Action.ConfirmTurnOn, signedOut).effect)
    }

    @Test
    fun anUnsupportedPluginIsNamedInPlainWords() {
        val expected = mapOf(
            HostStatus.PluginOff to "The hermex-push plugin is not enabled on this Hermes host. " +
                "Turn it on in Settings → Plugins, then try again.",
            HostStatus.PluginNotLoaded to "The hermex-push plugin is installed, but this host has " +
                "not loaded it yet. Restart Hermes, then try again.",
            HostStatus.RelayAddressMissing to "The hermex-push plugin is loaded but has no relay " +
                "address. Set HERMEX_PUSH_RELAY_URL on the host, then try again.",
            HostStatus.Unreachable to "Could not reach this Hermes host. Check the connection, then try again.",
        )
        for ((host, copy) in expected) {
            val snapshot = decide(PushPairingState.Unpaired, Action.TurnOn, ready(host)).snapshot
            assertEquals(copy, snapshot.detail.key)
            // The copy is a sentence about the host, not a hidden state: it is never blank.
            assertTrue(snapshot.detail.key.length > 20)
        }
        // A ready or unchecked host gets the neutral invitation instead.
        assertEquals(
            "Turn on notifications to get this server’s replies and approvals on this phone.",
            decide(PushPairingState.Unpaired, Action.TurnOn, ready()).snapshot.detail.key,
        )
    }

    @Test
    fun aDeniedPermissionIsExplainedAndCanBeAskedAgain() {
        val failed = PushPairingState.Failed(PushPairingStage.Permission, PushPairingFailure.PermissionDenied)
        val noPermission = ready().copy(notificationsPermissionGranted = false)
        val decision = decide(failed, Action.TryAgain, noPermission)
        assertEquals("Needs attention", decision.snapshot.statusKey)
        assertEquals(Tone.Error, decision.snapshot.tone)
        assertTrue(decision.snapshot.detail.key.contains("Allow notifications"))
        assertEquals(Effect.RequestNotificationPermission, decision.effect)
        assertEquals(Effect.Retry, decide(failed, Action.TryAgain, ready()).effect)
    }

    @Test
    fun aFailedHostReadNamesWhatTheHostAnswered() {
        assertEquals(
            "This Hermes host returned pairing keys Hermex cannot use. Update the hermex-push plugin.",
            decide(states.first { it is PushPairingState.Failed && it.failure == PushPairingFailure.MalformedKeys }, Action.TryAgain)
                .snapshot.detail.key,
        )
        val notMounted = PushPairingState.Failed(
            PushPairingStage.HostKeys,
            PushPairingFailure.HostNotReady(PushRouteMissing.NotMounted),
        )
        assertTrue(
            decide(notMounted, Action.TryAgain).snapshot.detail.key.contains("has not loaded it"),
        )
        val unauthorised = PushPairingState.Failed(
            PushPairingStage.HostKeys,
            PushPairingFailure.HostRefused(403),
        )
        assertTrue(
            decide(unauthorised, Action.TryAgain).snapshot.detail.key.contains("rejected the saved sign-in"),
        )
        val relayFailure = PushPairingState.Failed(
            PushPairingStage.Relay,
            PushPairingFailure.RelayRefused(400),
            candidate = pairing,
        )
        val relayText = decide(relayFailure, Action.TryAgain).snapshot.detail
        assertEquals(listOf<Any>(400), relayText.arguments)
        assertTrue(relayText.key.contains("relay refused"))
    }

    @Test
    fun aFailedTeardownKeepsShowingTheHostAsOn() {
        val failed = PushPairingState.Failed(
            PushPairingStage.DisableRelay,
            PushPairingFailure.RelayRefused(503),
            candidate = pairedPairing,
        )
        assertTrue(HermesPushNotificationsPolicy.isStillPaired(failed))
        val snapshot = decide(failed, Action.TryAgain).snapshot
        assertEquals("On", snapshot.statusKey)
        assertEquals(Tone.Warning, snapshot.tone)
        assertEquals("relay.example.test", snapshot.relayHost)
        assertEquals(Action.TurnOff, snapshot.action?.action)
        assertTrue(snapshot.detail.key.contains("still paired"))
        assertEquals(Effect.None, decide(failed, Action.TryAgain).effect)
        assertEquals(Effect.ShowDisableDialog, decide(failed, Action.TurnOff).effect)
        assertEquals(Effect.BeginDisable, decide(failed, Action.ConfirmTurnOff).effect)
    }

    @Test
    fun dismissalIsOnlyAllowedWhenNothingIsPaired() {
        val failed = PushPairingState.Failed(
            PushPairingStage.HostKeys,
            PushPairingFailure.MalformedKeys,
        )
        assertEquals(Effect.Dismiss, decide(failed, Action.Dismiss).effect)
        val failedDisable = PushPairingState.Failed(
            PushPairingStage.DisableRelay,
            PushPairingFailure.RelayRefused(503),
            candidate = pairedPairing,
        )
        assertEquals(Effect.None, decide(failedDisable, Action.Dismiss).effect)
        assertEquals(Effect.None, decide(PushPairingState.Paired(pairedPairing), Action.Dismiss).effect)
    }

    @Test
    fun theRunShowsItsStepsInTheHostsOrder() {
        val reading = decide(PushPairingState.ReadingHostKeys, Action.TurnOn).snapshot
        assertEquals(5, reading.steps.size)
        assertEquals(StepState.Running, reading.steps[3].state)

        val awaiting = decide(PushPairingState.AwaitingDeviceToken(pairing), Action.TurnOn).snapshot
        assertEquals(StepState.Done, awaiting.steps[3].state)
        assertEquals(StepState.Waiting, awaiting.steps[4].state)

        val registering = decide(PushPairingState.Registering(pairing, "token-1"), Action.TurnOn).snapshot
        assertEquals(StepState.Running, registering.steps[4].state)

        val refused = decide(
            PushPairingState.Failed(
                PushPairingStage.Relay,
                PushPairingFailure.RelayRefused(400),
                candidate = pairing,
            ),
            Action.TurnOn,
        ).snapshot
        assertEquals(StepState.Failed, refused.steps[4].state)

        val off = decide(PushPairingState.Unpaired, Action.TurnOn).snapshot
        assertTrue(off.steps.isEmpty())
    }

    @Test
    fun theEnableDialogWarnsBeforeTouchingTheHost() {
        val unpaired = PushPairingState.Unpaired
        val dialog = HermesPushNotificationsPolicy.ENABLE_DIALOG
        assertEquals(Action.ConfirmTurnOn, dialog.confirmAction)
        assertTrue(dialog.messageKey.contains("installs the hermex-push plugin"))
        assertNotNull(decide(unpaired, Action.TurnOn).snapshot)
        val disableDialog = HermesPushNotificationsPolicy.DISABLE_DIALOG
        assertEquals(Action.ConfirmTurnOff, disableDialog.confirmAction)
        assertTrue(disableDialog.destructive)
    }

    @Test
    fun theRelayHostIsReadWithoutItsPath() {
        assertEquals("relay.example.test", HermesPushNotificationsPolicy.relayHost("https://relay.example.test/"))
        assertEquals("127.0.0.1", HermesPushNotificationsPolicy.relayHost("http://127.0.0.1:8787"))
        assertNull(HermesPushNotificationsPolicy.relayHost("   "))
    }

    // --- #381: the four device preferences and the sync journal -------------------------

    @Test
    fun thePairedRowDrawsTheFourPreferenceSwitchesInIosOrder() {
        val snapshot = decide(PushPairingState.Paired(pairedPairing), Action.TurnOn).snapshot
        val editable = snapshot.preferences as Preferences.Editable

        assertEquals(
            listOf(
                "Reply Notifications",
                "Subagent Notifications",
                "Show Previews",
                "Quiet the Open Chat",
            ),
            editable.toggles.map { it.titleKey },
        )
        assertEquals(
            listOf(
                Preference.Replies,
                Preference.Subagents,
                Preference.Previews,
                Preference.PresenceSuppression,
            ),
            editable.toggles.map { it.preference },
        )
        assertEquals(
            "defaults: replies, previews and quiet-the-open-chat on; the subagent switch is inverted",
            listOf(true, false, true, true),
            editable.toggles.map { it.checked },
        )
        assertEquals("Previews include message text.", editable.footnoteKey)
    }

    @Test
    fun aJournaledPairingOffersTryAgainInsteadOfTheSwitches() {
        val pending = pairedPairing.copy(
            preferencesNeedSync = true,
            preferences = PushPreferences(previews = false),
        )

        val decision = decide(PushPairingState.Paired(pending), Action.RetryPreferences)
        val preferences = decision.snapshot.preferences as Preferences.PendingSync

        assertEquals("Not synced with the relay yet.", preferences.messageKey)
        assertEquals("Try again.", preferences.retry.labelKey)
        assertEquals(Action.RetryPreferences, preferences.retry.action)
        assertEquals(Effect.RetryPreferences, decision.effect)
        assertEquals(
            "a stale tap without the journal marker sends nothing",
            Effect.None,
            decide(PushPairingState.Paired(pairedPairing), Action.RetryPreferences).effect,
        )
    }

    @Test
    fun oneSwitchMovedChangesOnlyItsPreferenceAndInvertsTheSubagentKey() {
        val defaults = PushPreferences()
        fun apply(preference: Preference, checked: Boolean) =
            HermesPushNotificationsPolicy.applyPreference(defaults, preference, checked)

        assertEquals(defaults.copy(replies = false), apply(Preference.Replies, false))
        assertEquals(
            "turning the Subagent Notifications switch on writes muteSubagents = false",
            defaults.copy(muteSubagents = false),
            apply(Preference.Subagents, true),
        )
        assertEquals(defaults.copy(previews = false), apply(Preference.Previews, false))
        assertEquals(defaults.copy(presenceSuppression = false), apply(Preference.PresenceSuppression, false))
    }
}
