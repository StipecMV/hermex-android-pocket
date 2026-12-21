package com.uzairansar.hermex.ui.push

import com.uzairansar.hermex.push.PushPairingEvent
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPreferences
import com.uzairansar.hermex.push.PushPreferencesOutcome
import com.uzairansar.hermex.ui.push.HermesPushNotificationsPolicy.Dialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs one server's push row: the session's state in, a
 * [HermesPushNotificationsPolicy.Snapshot] out, and the policy's effect as the only action
 * handler. It owns no decision of its own — every label, sentence, button and step comes from
 * the policy — and it never writes storage: [HermesPushPairingSession] owns the registrar's
 * rules (ADR-18). A pairing's keys never reach Compose: the snapshot carries the relay host
 * and nothing from the pairing document (ADR-15).
 */
class HermesPushNotificationsController(
    private val session: HermesPushPairingSession,
    private val isSignedIn: () -> Boolean,
    private val notificationsPermissionGranted: () -> Boolean,
    private val scope: CoroutineScope,
    private val requestNotificationPermission: () -> Unit = {},
) {
    private var hostStatus = HermesPushNotificationsPolicy.HostStatus.Unchecked
    private var testStatus: HermesPushNotificationsPolicy.TestStatus? = null
    /** True while one preference write is in flight; a second toggle is dropped, not queued. */
    private var preferencesSaving = false
    private var preferencesFailure: HermesPushNotificationsPolicy.PreferencesFailure? = null
    private val _dialog = MutableStateFlow<Dialog?>(null)
    private val _snapshot = MutableStateFlow(
        HermesPushNotificationsPolicy.snapshot(session.state.value, settings()),
    )

    /** What the section renders. Recomputed on every state, permission or dialog change. */
    val snapshot: StateFlow<HermesPushNotificationsPolicy.Snapshot> = _snapshot.asStateFlow()

    /** The machine state the session owns, for tests and for the next slice. */
    val state: StateFlow<PushPairingState> = session.state

    /**
     * A registered token, a rotation or a teardown may land while the screen is open. The
     * session is the writer; the screen follows it by calling [refresh] when its state
     * changes, so this holder owns no coroutine that would outlive the screen.
     */
    fun refresh() = publish()

    /**
     * The screen appeared or the app came back to the foreground (iOS
     * `HermexPushProvisioner.reload()`): a pairing whose journal still owes the relay a
     * preference confirmation retries it with the stored values. A clear journal sends
     * nothing, so a resume costs no relay call.
     */
    fun onResume() {
        // iOS `reload()` starts from idle: a previous refusal is no longer on screen.
        if (preferencesSaving) return
        preferencesFailure = null
        refresh()
        val paired = session.state.value as? PushPairingState.Paired ?: return
        if (!paired.pairing.preferencesNeedSync) return
        preferencesSaving = true
        publish()
        scope.launch {
            val outcome = session.syncPendingPreferences()
            preferencesSaving = false
            if (outcome != null && outcome != PushPreferencesOutcome.Saved) {
                preferencesFailure = HermesPushNotificationsPolicy.PREFERENCES_FAILURE
            }
            publish()
        }
    }

    /**
     * One switch moved (iOS `preferenceToggle`'s binding): the whole preference set is sent,
     * with the subagent switch inverted back to `muteSubagents`. Dropped while a write is in
     * flight or when the server is not paired.
     */
    fun onPreferenceChanged(preference: HermesPushNotificationsPolicy.Preference, checked: Boolean) {
        if (preferencesSaving) return
        val paired = session.state.value as? PushPairingState.Paired ?: return
        val updated = HermesPushNotificationsPolicy.applyPreference(
            paired.pairing.preferences,
            preference,
            checked,
        )
        savePreferences(updated)
    }

    /** Feeds the OS permission answer back into the run that asked for it. */
    fun onPermissionResult(granted: Boolean) {
        if (session.state.value !is PushPairingState.Unpaired) return
        dispatch(PushPairingEvent.Begin)
        if (!granted) {
            dispatch(PushPairingEvent.PermissionDenied)
            return
        }
        dispatch(PushPairingEvent.PermissionGranted)
        run(HermesPushRun.Enable)
    }

    fun onAction(action: HermesPushNotificationsPolicy.Action) {
        // A confirmation dialog belongs to the tap that opened it: as soon as its own button
        // is used the popup closes, whether the run starts or `decide` refuses a stale tap.
        // Leaving it up would cover the progress it started and look like a stuck screen.
        if (action == HermesPushNotificationsPolicy.Action.ConfirmTurnOn ||
            action == HermesPushNotificationsPolicy.Action.ConfirmTurnOff
        ) {
            dismissDialog()
        }
        when (val effect = HermesPushNotificationsPolicy.decide(session.state.value, action, settings()).effect) {
            HermesPushNotificationsPolicy.Effect.None -> Unit
            HermesPushNotificationsPolicy.Effect.RequestNotificationPermission -> requestNotificationPermission()
            HermesPushNotificationsPolicy.Effect.ShowEnableDialog -> presentDialog(HermesPushNotificationsPolicy.ENABLE_DIALOG)
            HermesPushNotificationsPolicy.Effect.ShowDisableDialog -> presentDialog(
                HermesPushNotificationsPolicy.disableDialog(settings()),
            )
            HermesPushNotificationsPolicy.Effect.BeginEnable -> {
                // The OS dialog already granted permission; the machine's first two events are
                // this screen's, so the run resumes from the host read.
                dispatch(PushPairingEvent.Begin)
                dispatch(PushPairingEvent.PermissionGranted)
                run(HermesPushRun.Enable)
            }

            HermesPushNotificationsPolicy.Effect.BeginDisable -> {
                dispatch(PushPairingEvent.BeginDisable)
                run(HermesPushRun.Disable)
            }

            // Settings' test (iOS `sendTestNotification`): one request, no retry, and the
            // pairing machine never moves — the outcome is this screen's own status.
            HermesPushNotificationsPolicy.Effect.SendTestNotification -> sendTestNotification()

            // "Try again." on a journaled pairing (iOS `HermexPushSettingsPage.swift:87`):
            // re-sends the stored preferences to confirm them at the relay.
            HermesPushNotificationsPolicy.Effect.RetryPreferences -> {
                val paired = session.state.value as? PushPairingState.Paired
                if (paired != null) savePreferences(paired.pairing.preferences)
            }

            // A retry resumes the machine at the step that failed, so the work has to run
            // again: a failed enable reads the host first (the pairing may have changed since
            // the failure), a failed teardown redoes the plugin or the relay call.
            HermesPushNotificationsPolicy.Effect.Retry -> {
                dispatch(PushPairingEvent.Retry)
                // A permission failure re-enters `CheckingPermission`; the permission is
                // granted here — otherwise `decide` asks the OS again — so the machine needs
                // that answer before the host read can land.
                if (session.state.value is PushPairingState.CheckingPermission) {
                    dispatch(PushPairingEvent.PermissionGranted)
                }
                val resumed = session.state.value
                run(if (resumed is PushPairingState.Disabling) HermesPushRun.Disable else HermesPushRun.Enable)
            }
            HermesPushNotificationsPolicy.Effect.Dismiss -> dispatch(PushPairingEvent.Forget)
        }
    }

    fun dismissDialog() {
        _dialog.value = null
        publish()
    }

    /** Lets a provisioning run report the host problem it met, so "Off" can name it. */
    fun onHostStatus(status: HermesPushNotificationsPolicy.HostStatus) {
        hostStatus = status
        publish()
    }

    /**
     * Runs Settings' test notification on the screen's scope, showing "Sending…" while the
     * one request is in flight and the policy's mapped status when it answers. A second tap
     * while sending is dropped: one call is one request, and each costs relay quota.
     */
    private fun sendTestNotification() {
        if (testStatus == HermesPushNotificationsPolicy.TestStatus.Sending) return
        testStatus = HermesPushNotificationsPolicy.TestStatus.Sending
        publish()
        scope.launch {
            val outcome = session.sendTestNotification()
            testStatus = HermesPushNotificationsPolicy.testStatus(outcome)
            publish()
        }
    }

    /**
     * Runs one preference write on the screen's scope (iOS
     * `HermexPushProvisioner.updatePreferences`): the toggle is dropped while a write is
     * already in flight, and a refusal leaves the red row while the session's journal
     * decides whether a retry is offered.
     */
    private fun savePreferences(preferences: PushPreferences) {
        if (preferencesSaving) return
        preferencesSaving = true
        preferencesFailure = null
        publish()
        scope.launch {
            val outcome = session.updatePreferences(preferences)
            preferencesSaving = false
            if (outcome != PushPreferencesOutcome.Saved) {
                preferencesFailure = HermesPushNotificationsPolicy.PREFERENCES_FAILURE
            }
            publish()
        }
    }

    private fun run(kind: HermesPushRun) {
        // Enable needs a device token; a teardown only needs the token the document holds,
        // so it is not blocked by a build that cannot mint one.
        if (kind == HermesPushRun.Enable && !session.deviceRegistrationAvailable) return
        scope.launch {
            session.provision(kind) { event -> dispatch(event) }
        }
    }

    /** Forwards one machine event to the session, which is the only writer of the pairing. */
    private fun dispatch(event: PushPairingEvent) {
        session.dispatch(event)
        publish()
    }

    private fun presentDialog(dialog: Dialog) {
        _dialog.value = dialog
        publish()
    }

    private fun publish() {
        val state = session.state.value
        if (state !is PushPairingState.Paired) {
            // A failure or a test result belongs to the pairing that produced it; turning the
            // row off (or landing on a failure) leaves no stale red row behind for the next
            // enable to inherit.
            preferencesFailure = null
            testStatus = null
        }
        _snapshot.value = HermesPushNotificationsPolicy
            .snapshot(state, settings())
            .copy(
                dialog = _dialog.value,
                testStatus = testStatus,
                preferencesSaving = preferencesSaving,
                preferencesFailure = preferencesFailure,
            )
    }

    private fun settings() = HermesPushNotificationsPolicy.Settings(
        signedIn = isSignedIn(),
        notificationsPermissionGranted = notificationsPermissionGranted(),
        deviceRegistrationAvailable = session.deviceRegistrationAvailable,
        teardownAvailable = session.teardownAvailable,
        sharesHostPairing = session.sharesHostPairing,
        host = hostStatus,
    )
}
