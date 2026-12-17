package com.uzairansar.hermex.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.uzairansar.hermex.MainActivity
import com.uzairansar.hermex.R
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.HermesUpdateWait
import com.uzairansar.hermex.core.model.HermesUpdateWork
import com.uzairansar.hermex.core.network.HermesUpdateHost
import com.uzairansar.hermex.ui.ShortcutDestination
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat

/**
 * Settings' update callout for a Hermes host (#211), ported from iOS
 * `Features/Settings/HermesUpdateCallout.swift`: one card under the server's Version row, with an
 * icon, a title, the host's message, a command to copy where the host needs one, and one action.
 * No spinner while the run moves: the card's icon carries the state. The card shows nothing until
 * the host's check answers, and the run it starts outlives this screen's visits.
 */

/**
 * One piece of copy as the iOS catalogue names it, resolved to this phone's language when the
 * card is drawn. Keeping the English key and its arguments apart from their translation is what
 * makes the card mapping testable without a Compose test host. A card's copy can be several
 * parts, joined the way iOS joins them with a space.
 */
data class HermesUpdateText(val parts: List<Part>) {
    constructor(english: String, arguments: List<Any> = emptyList()) : this(listOf(Part(english, arguments)))

    operator fun plus(other: HermesUpdateText): HermesUpdateText = HermesUpdateText(parts + other.parts)

    /** The English copy with its arguments filled in, for tests and assertions. */
    fun englishText(): String = parts.joinToString(" ") { it.englishText() }

    data class Part(val english: String, val arguments: List<Any> = emptyList()) {
        fun englishText(): String {
            var index = 0
            return ENGLISH_PLACEHOLDER.replace(english) { match ->
                arguments.getOrNull(index++)?.toString() ?: match.value
            }
        }

        private companion object {
            val ENGLISH_PLACEHOLDER = Regex("%(?:\\d+\\$)?(?:lld|ld|d|@)")
        }
    }
}

/** What the card's leading glyph says (iOS SF Symbol). */
internal enum class HermesUpdateCardIcon {
    /** `arrow.up.circle[.fill]`: a newer release, or the update waiting on the host. */
    ArrowUp,

    /** `checkmark.circle.fill`: current, or updated. */
    Check,

    /** `exclamationmark.triangle.fill`: something went wrong. */
    Warning,

    /** `arrow.uturn.backward.circle`: the only release on offer moves back. */
    TurnBack,

    /** `circle.dashed`: the host is working on it. */
    Progress,

    /** `hourglass`: the update waits for running work (#1910). */
    Hourglass,

    /** `xmark.circle`: the update was cancelled (#1910). */
    Xmark,
}

/** The card's tint (iOS `.blue`/secondary/`.green`/`.orange`/`.red`). */
internal enum class HermesUpdateCardTint { Accent, Secondary, Success, Warning, Danger }

/** The card's one action (iOS `HermesUpdateCallout.Action`). */
internal enum class HermesUpdateCardAction { Check, LookAgain, Update, MoveBack, Retry, CheckAgain, ShowWork }

/** One card's copy, unresolved until it is drawn. */
internal data class HermesUpdateCard(
    val icon: HermesUpdateCardIcon,
    val tint: HermesUpdateCardTint,
    val title: HermesUpdateText,
    val message: HermesUpdateText? = null,
    val command: String? = null,
    val action: HermesUpdateCardAction? = null,
    /** A wait request's refusal, shown in orange on the card (#1910). */
    val notice: HermesUpdateText? = null,
)

/** What the callout shows: the card, or nothing when the host has not answered its check. */
internal data class HermesUpdateCallout(
    val card: HermesUpdateCard?,
    /** Whether the confirmation says the update moves Hermes back. */
    val movesBack: Boolean,
    /** Whether the host pauses updates for running work, so the confirmation says so (#1910). */
    val waitsForWork: Boolean = false,
)

/**
 * What the callout shows for [state]: the update this phone started, else the host's check (iOS
 * `HermesUpdateCallout.card`). [checkedAtTime] renders the check's wall-clock time in the
 * platform's short time format.
 */
internal fun hermesUpdateCallout(
    state: HermesUpdateUiState,
    version: String?,
    checkedAtTime: (Long) -> String,
): HermesUpdateCallout {
    val baseCard = when (val run = state.run) {
        HermesUpdateRun.Starting -> updating(state)
        is HermesUpdateRun.Refused -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.ArrowUp,
            tint = HermesUpdateCardTint.Accent,
            title = HermesUpdateText("Update available"),
            message = run.message?.let(::HermesUpdateText),
            command = run.command,
        )
        is HermesUpdateRun.CouldNotStart -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Warning,
            tint = HermesUpdateCardTint.Danger,
            title = HermesUpdateText("Update failed"),
            message = failureText(run.failure),
            action = HermesUpdateCardAction.Retry,
        )
        is HermesUpdateRun.Following -> runCard(run.machine.state, state, version)
        null -> checkCard(state, version, checkedAtTime)
    }
    val card = if (state.run is HermesUpdateRun.Following && state.waitFailure != null) {
        baseCard?.copy(notice = state.waitFailure)
    } else {
        baseCard
    }
    return HermesUpdateCallout(card = card, movesBack = movesBack(state), waitsForWork = state.waitsForWork)
}

/** Whether what the host offers is an older release, so the confirmation says so. */
internal fun movesBack(state: HermesUpdateUiState): Boolean {
    val answered = state.check as? HermesUpdateCheckState.Answered ?: return false
    return answered.check.offer == HermesUpdateOffer.MoveBack
}

/** The action's label, with the "Checking…" the working states show (iOS `label(for:)`). */
internal fun hermesUpdateActionLabel(
    action: HermesUpdateCardAction,
    state: HermesUpdateUiState,
): HermesUpdateText = when (action) {
    HermesUpdateCardAction.Check ->
        if (state.isChecking) HermesUpdateText("Checking…") else HermesUpdateText("Check")
    HermesUpdateCardAction.LookAgain ->
        if (state.isChecking) HermesUpdateText("Checking…") else HermesUpdateText("Check again")
    HermesUpdateCardAction.Update -> HermesUpdateText("Update…")
    HermesUpdateCardAction.MoveBack -> HermesUpdateText("Move back…")
    HermesUpdateCardAction.Retry -> HermesUpdateText("Try again…")
    HermesUpdateCardAction.CheckAgain ->
        if (state.isWorking) HermesUpdateText("Checking…") else HermesUpdateText("Check again")
    HermesUpdateCardAction.ShowWork -> HermesUpdateText("")
}

/** The host's own advice when a manually started dashboard was stopped by the update. */
internal const val HERMES_DASHBOARD_COMMAND = "hermes dashboard"

private fun updating(state: HermesUpdateUiState): HermesUpdateCard {
    val behind = (state.check as? HermesUpdateCheckState.Answered)?.check?.behind?.takeIf { it > 0 }
    return HermesUpdateCard(
        icon = HermesUpdateCardIcon.Progress,
        tint = HermesUpdateCardTint.Secondary,
        title = HermesUpdateText("Updating…"),
        message = if (behind != null) {
            HermesUpdateText("Hermes is installing %lld commits on your host.", listOf(behind))
        } else {
            HermesUpdateText("Hermes is installing the update on your host.")
        },
    )
}

private fun runCard(
    machineState: HermesUpdateMachine.State,
    state: HermesUpdateUiState,
    version: String?,
): HermesUpdateCard {
    val warning = HermesUpdateCardIcon.Warning
    return when (machineState) {
        HermesUpdateMachine.State.Applying -> updating(state)
        is HermesUpdateMachine.State.Waiting -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Hourglass,
            tint = HermesUpdateCardTint.Warning,
            title = HermesUpdateText("Waiting for running work"),
            message = hermesUpdateWaitTimeLeft(machineState.wait),
            action = HermesUpdateCardAction.ShowWork,
        )
        HermesUpdateMachine.State.Cancelling -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Progress,
            tint = HermesUpdateCardTint.Secondary,
            title = HermesUpdateText("Cancelling…"),
        )
        HermesUpdateMachine.State.Cancelled -> {
            val behind = (state.check as? HermesUpdateCheckState.Answered)?.check?.behind?.takeIf { it > 0 }
            HermesUpdateCard(
                icon = HermesUpdateCardIcon.Xmark,
                tint = HermesUpdateCardTint.Secondary,
                title = HermesUpdateText("Update cancelled"),
                message = behind?.let { HermesUpdateText("%lld commits behind.", listOf(it)) },
                action = HermesUpdateCardAction.Update,
            )
        }
        HermesUpdateMachine.State.Recovering -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Progress,
            tint = HermesUpdateCardTint.Secondary,
            title = HermesUpdateText("Restarting Hermes…"),
            message = HermesUpdateText("Waiting for Hermes to come back"),
        )
        is HermesUpdateMachine.State.Done -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Check,
            tint = HermesUpdateCardTint.Success,
            title = HermesUpdateText("Updated to %@", listOf(machineState.version ?: version ?: "")),
            message = HermesUpdateText("Hermes is back and Hermex reconnected."),
        )
        is HermesUpdateMachine.State.Partial -> HermesUpdateCard(
            icon = warning,
            tint = HermesUpdateCardTint.Warning,
            title = HermesUpdateText("Partly updated"),
            message = machineState.summary?.let(::HermesUpdateText) ?: noSummary(),
            action = HermesUpdateCardAction.LookAgain,
        )
        is HermesUpdateMachine.State.Failed -> HermesUpdateCard(
            icon = warning,
            tint = HermesUpdateCardTint.Danger,
            title = HermesUpdateText("Update failed"),
            message = machineState.summary?.let(::HermesUpdateText) ?: noSummary(),
            action = HermesUpdateCardAction.Retry,
        )
        is HermesUpdateMachine.State.NeedsDashboardRestart -> HermesUpdateCard(
            icon = warning,
            tint = HermesUpdateCardTint.Danger,
            title = HermesUpdateText("Restart the dashboard on the host"),
            message = machineState.running?.let { running ->
                HermesUpdateText(
                    "The update finished, but Hermes still runs %@. Run this on your host, then check again.",
                    listOf(running),
                )
            } ?: HermesUpdateText(
                "The update finished, but Hermes hasn’t answered for 2 minutes. Run this on your host, then check again.",
            ),
            command = HERMES_DASHBOARD_COMMAND,
            action = HermesUpdateCardAction.CheckAgain,
        )
        HermesUpdateMachine.State.StillRunning -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Progress,
            tint = HermesUpdateCardTint.Secondary,
            title = HermesUpdateText("Updating…"),
            message = HermesUpdateText("Hermes is still updating after 10 minutes. Check again later."),
            action = HermesUpdateCardAction.CheckAgain,
        )
    }
}

private fun checkCard(
    state: HermesUpdateUiState,
    version: String?,
    checkedAtTime: (Long) -> String,
): HermesUpdateCard? {
    return when (val check = state.check) {
        null -> null
        is HermesUpdateCheckState.Failed -> HermesUpdateCard(
            icon = HermesUpdateCardIcon.Warning,
            tint = HermesUpdateCardTint.Warning,
            title = HermesUpdateText("Couldn't check for updates"),
            message = failureText(check.failure),
            action = HermesUpdateCardAction.LookAgain,
        )
        is HermesUpdateCheckState.Answered -> {
            val host = check.check
            // The host's own message says which release, and why, for both of these.
            val newer = HermesUpdateText("Newer than the latest release")
            when {
                host.offer == HermesUpdateOffer.Held -> HermesUpdateCard(
                    icon = HermesUpdateCardIcon.Check,
                    tint = HermesUpdateCardTint.Secondary,
                    title = newer,
                    message = host.message?.let(::HermesUpdateText),
                    action = HermesUpdateCardAction.Check,
                )
                host.offer == HermesUpdateOffer.MoveBack -> HermesUpdateCard(
                    icon = HermesUpdateCardIcon.TurnBack,
                    tint = HermesUpdateCardTint.Secondary,
                    title = newer,
                    message = host.message?.let(::HermesUpdateText),
                    command = if (host.canApply) null else host.hostCommand,
                    action = if (host.canApply) HermesUpdateCardAction.MoveBack else null,
                )
                host.updateAvailable -> {
                    val behind = host.behind?.takeIf { it > 0 }?.let { count ->
                        HermesUpdateText("%lld commits behind.", listOf(count))
                    } ?: HermesUpdateText("A newer Hermes is available.")
                    if (!host.canApply) {
                        HermesUpdateCard(
                            icon = HermesUpdateCardIcon.ArrowUp,
                            tint = HermesUpdateCardTint.Accent,
                            title = HermesUpdateText("Update available"),
                            message = behind + HermesUpdateText(
                                "This install updates on your host, not from Hermex. Run:",
                            ),
                            command = host.hostCommand,
                        )
                    } else {
                        HermesUpdateCard(
                            icon = HermesUpdateCardIcon.ArrowUp,
                            tint = HermesUpdateCardTint.Accent,
                            title = HermesUpdateText("Update available"),
                            message = behind,
                            action = HermesUpdateCardAction.Update,
                        )
                    }
                }
                host.behind == 0 -> HermesUpdateCard(
                    icon = HermesUpdateCardIcon.Check,
                    tint = HermesUpdateCardTint.Success,
                    title = HermesUpdateText("Up to date"),
                    message = HermesUpdateText(
                        "Hermes %@ is current. Checked today at %@.",
                        listOf(version ?: host.currentVersion ?: "", checkedAtTime(check.checkedAtEpochMillis)),
                    ),
                    action = HermesUpdateCardAction.Check,
                )
                // An install the dashboard can't update (Docker, a package manager, a managed
                // runtime) says how it updates, or a check that couldn't run says why.
                !host.canApply -> HermesUpdateCard(
                    icon = HermesUpdateCardIcon.ArrowUp,
                    tint = HermesUpdateCardTint.Secondary,
                    title = HermesUpdateText("Update Hermes on your host"),
                    message = host.message?.let(::HermesUpdateText),
                    command = host.hostCommand,
                    action = HermesUpdateCardAction.Check,
                )
                else -> HermesUpdateCard(
                    icon = HermesUpdateCardIcon.Warning,
                    tint = HermesUpdateCardTint.Warning,
                    title = HermesUpdateText("Couldn't check for updates"),
                    message = host.message?.let(::HermesUpdateText),
                    action = HermesUpdateCardAction.LookAgain,
                )
            }
        }
    }
}

private fun noSummary(): HermesUpdateText = HermesUpdateText(
    "Hermes didn’t say what went wrong. Its update log on the host has the details.",
)

/** A failed request in words for the card (iOS `HermesUpdateModel.message(for:)`). */
private fun failureText(failure: HermesUpdateFailure): HermesUpdateText = when (failure) {
    is HermesUpdateFailure.Refused -> HermesUpdateText(
        "This Hermes host refused the step (HTTP %lld). Check the host’s logs, then try again.",
        listOf(failure.statusCode),
    )
    is HermesUpdateFailure.Detail -> HermesUpdateText(failure.message.orEmpty())
    HermesUpdateFailure.NotConnected -> HermesUpdateText("Connect to this Hermes host first.")
}

/** The wait's minutes left in words, or null when the host named no time (#1910). */
internal fun hermesUpdateWaitTimeLeft(wait: HermesUpdateWait): HermesUpdateText? {
    val seconds = wait.secondsLeft ?: return null
    if (seconds <= 0) return null
    val left = hermesUpdateDuration(maxOf(60, ((seconds + 59) / 60) * 60))
    return HermesUpdateText("Updates when it finishes, or in about %@.", listOf(left))
}

/** A duration the way the wait sheet writes minutes (#1910, iOS `HermesUpdateWaitSheet.minutes`). */
internal fun hermesUpdateDuration(seconds: Int): String {
    val totalMinutes = maxOf(0, seconds) / 60
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "$hours hr $minutes min"
        hours > 0 -> "$hours hr"
        else -> "${maxOf(1, minutes)} min"
    }
}

/** One work row's title and detail copy, unresolved until drawn (iOS `HermesUpdateWaitSheet.row`). */
internal data class HermesUpdateWorkText(
    val title: HermesUpdateText,
    val detail: List<HermesUpdateText>,
)

private fun hermesUpdateWorkKind(work: HermesUpdateWork): String? = when (work.kind) {
    "chat", "managed", "session" -> "Chat"
    "cron" -> "Task"
    else -> null
}

internal fun hermesUpdateWorkText(work: HermesUpdateWork): HermesUpdateWorkText {
    val titled = work.title?.takeIf { it.isNotEmpty() }
    val kind = hermesUpdateWorkKind(work)
    val title = titled?.let(::HermesUpdateText) ?: HermesUpdateText(kind ?: "Running")
    val activity = if (work.waitsForUser) {
        HermesUpdateText("Waiting for your answer")
    } else {
        work.currentTool?.takeIf { it.isNotEmpty() }?.let(::HermesUpdateText)
    }
    val elapsed = work.elapsedSeconds?.takeIf { it >= 60 }?.let {
        HermesUpdateText(hermesUpdateDuration(it / 60 * 60))
    }
    val parts = listOfNotNull(titled?.let { kind?.let(::HermesUpdateText) }, activity, elapsed)
    return HermesUpdateWorkText(title, parts)
}

/** The chat link a waiting work row opens, when it waits for the user (#1910). */
internal fun hermesUpdateWorkLink(work: HermesUpdateWork): String? {
    if (!work.waitsForUser) return null
    val session = work.sessionID?.takeIf { it.isNotEmpty() } ?: return null
    return ShortcutDestination.sessionUri(session)
}

/**
 * The production entry point: creates the server's update model, drives `appear()`/`leaveSettings()`
 * the way iOS's server page does, and renders the card. Nothing is shown without [host].
 */
@Composable
internal fun HermesUpdateSection(
    host: HermesUpdateHost?,
    serverKey: String,
    version: String?,
    onUpdated: (String) -> Unit,
) {
    if (host == null) return
    val updateViewModel: HermesUpdateViewModel = viewModel(
        key = "hermes_update:$serverKey",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HermesUpdateViewModel(host) as T
        },
    )
    val state by updateViewModel.state.collectAsStateWithLifecycle()
    val latestOnUpdated by rememberUpdatedState(onUpdated)
    updateViewModel.onUpdated = { installed -> latestOnUpdated(installed) }

    LaunchedEffect(updateViewModel) { updateViewModel.appear() }
    // Settings closed: a finished update stops showing, so the next visit reads the check again.
    DisposableEffect(updateViewModel) { onDispose { updateViewModel.leaveSettings() } }

    val context = LocalContext.current
    val timeFormat = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    val checkedAtTime: (Long) -> String = remember(timeFormat) {
        { epochMillis -> timeFormat.format(java.util.Date(epochMillis)) }
    }
    val callout = hermesUpdateCallout(state, version, checkedAtTime)
    var isConfirmingUpdate by rememberSaveable { mutableStateOf(false) }
    var isShowingWork by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.wait == null) {
        if (state.wait == null) isShowingWork = false
    }
    val card = callout.card ?: return
    val disabled = card.action != HermesUpdateCardAction.ShowWork && (state.isWorking || state.isChecking)

    HermesUpdateCalloutCard(
        card = card,
        actionLabel = card.action?.let { hermesUpdateActionLabel(it, state) }?.localized(),
        disabled = disabled,
        onAction = { action ->
            when (action) {
                HermesUpdateCardAction.Check, HermesUpdateCardAction.LookAgain -> updateViewModel.checkNow()
                HermesUpdateCardAction.Update,
                HermesUpdateCardAction.MoveBack,
                HermesUpdateCardAction.Retry,
                -> isConfirmingUpdate = true
                HermesUpdateCardAction.CheckAgain -> updateViewModel.checkAgain()
                HermesUpdateCardAction.ShowWork -> isShowingWork = true
            }
        },
        onCopy = { command -> copyToClipboard(context, command) },
    )

    if (isConfirmingUpdate) {
        AlertDialog(
            onDismissRequest = { isConfirmingUpdate = false },
            title = {
                Text(if (callout.movesBack) localizedString("Move Hermes Back?") else localizedString("Update Hermes?"))
            },
            text = {
                Text(
                    when {
                        callout.movesBack && callout.waitsForWork ->
                            localizedString("Hermes moves back to an older release and restarts once running work finishes.")
                        !callout.movesBack && callout.waitsForWork ->
                            localizedString("Hermes restarts once running work finishes. This can’t be undone.")
                        callout.movesBack ->
                            localizedString("Hermes moves back to an older release. Running turns on this host stop and Hermes restarts. Hermex reconnects when it’s back.")
                        else ->
                            localizedString("Running turns on this host stop and Hermes restarts. Hermex reconnects when it’s back. This can’t be undone.")
                    },
                )
            },
            // Like push's restart, the run outlives Settings once the host has been asked.
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingUpdate = false
                        updateViewModel.apply()
                    },
                ) {
                    Text(if (callout.movesBack) localizedString("Move Back") else localizedString("Update"))
                }
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingUpdate = false }) { Text(localizedString("Cancel")) }
            },
        )
    }

    val wait = state.wait
    if (isShowingWork && wait != null) {
        HermesUpdateWaitSheet(
            wait = wait,
            waitRequest = state.waitRequest,
            waitFailure = state.waitFailure,
            onCancel = updateViewModel::cancelUpdate,
            onForce = updateViewModel::forceUpdate,
            onClose = { isShowingWork = false },
        )
    }
}

/**
 * The waiting update's work sheet (#1910, iOS `HermesUpdateWaitSheet`): the running work, a
 * Cancel that stays Cancelling until the host confirms, and a confirmed Force Update.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HermesUpdateWaitSheet(
    wait: HermesUpdateWait,
    waitRequest: HermesUpdateWaitRequest?,
    waitFailure: HermesUpdateText?,
    onCancel: () -> Unit,
    onForce: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var isConfirmingForce by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = localizedString("Update waiting"),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onClose) { Text(localizedString("Close")) }
            }
            Text(
                text = localizedString("Running"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
            )
            wait.work.forEach { work ->
                val text = hermesUpdateWorkText(work)
                val link = hermesUpdateWorkLink(work)
                val rowModifier = if (link != null) {
                    Modifier.fillMaxWidth().clickable {
                        onClose()
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java),
                        )
                    }
                } else {
                    Modifier.fillMaxWidth()
                }
                Row(
                    modifier = rowModifier.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = text.title.localized(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (text.detail.isNotEmpty()) {
                            val resolved = ArrayList<String>(text.detail.size)
                            for (part in text.detail) resolved += part.localized()
                            Text(
                                text = resolved.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                    if (link != null) {
                        Image(
                            painter = painterResource(R.drawable.ic_hermex_chevron_right),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)),
                        )
                    }
                }
            }
            hermesUpdateWaitTimeLeft(wait)?.let { left ->
                Text(
                    text = left.localized(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            TextButton(
                onClick = onCancel,
                enabled = wait.canCancel && waitRequest == null,
            ) {
                Text(
                    if (waitRequest == HermesUpdateWaitRequest.Cancel) {
                        localizedString("Cancelling…")
                    } else {
                        localizedString("Cancel Update")
                    },
                )
            }
            TextButton(
                onClick = { isConfirmingForce = true },
                enabled = waitRequest == null,
            ) {
                Text(
                    text = localizedString("Force Update…"),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            waitFailure?.let { failure ->
                Text(
                    text = failure.localized(),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFF9500),
                )
            }
        }
    }
    if (isConfirmingForce) {
        AlertDialog(
            onDismissRequest = { isConfirmingForce = false },
            title = { Text(localizedString("Force the update now?")) },
            text = { Text(localizedString("Running work stops now and Hermes restarts.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingForce = false
                        onForce()
                    },
                ) {
                    Text(localizedString("Force Update"))
                }
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingForce = false }) { Text(localizedString("Cancel")) }
            },
        )
    }
}

@Composable
private fun HermesUpdateText.localized(): String {
    val resolved = ArrayList<String>(parts.size)
    for (part in parts) {
        resolved += if (part.arguments.isEmpty()) {
            localizedString(part.english)
        } else {
            localizedStringFormat(part.english, *part.arguments.toTypedArray())
        }
    }
    return resolved.joinToString(" ")
}

@Composable
private fun HermesUpdateCalloutCard(
    card: HermesUpdateCard,
    actionLabel: String?,
    disabled: Boolean,
    onAction: (HermesUpdateCardAction) -> Unit,
    onCopy: (String) -> Unit,
) {
    val action = card.action
    val wholeCardActs = action != null && card.command == null
    val content: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier = modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("hermes_update_callout"),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            HermesUpdateIcon(card.icon, tintFor(card.tint))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = card.title.localized(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                card.message?.let { message ->
                    Text(
                        text = message.localized(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                card.notice?.let { notice ->
                    Text(
                        text = notice.localized(),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFF9500),
                    )
                }
                card.command?.let { command ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .background(
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                RoundedCornerShape(8.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = command,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        TextButton(onClick = { onCopy(command) }) { Text(localizedString("Copy")) }
                    }
                }
                if (action != null && actionLabel != null && action != HermesUpdateCardAction.ShowWork) {
                    if (card.command == null) {
                        Text(
                            text = actionLabel,
                            modifier = Modifier.padding(top = 2.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        TextButton(onClick = { onAction(action) }, enabled = !disabled) {
                            Text(actionLabel)
                        }
                    }
                }
            }
            if (action == HermesUpdateCardAction.ShowWork) {
                Image(
                    painter = painterResource(R.drawable.ic_hermex_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)),
                )
            }
        }
    }
    if (wholeCardActs) {
        content(Modifier.clickable(enabled = !disabled) { onAction(action) })
    } else {
        content(Modifier)
    }
}

@Composable
private fun HermesUpdateIcon(icon: HermesUpdateCardIcon, tint: Color) {
    if (icon == HermesUpdateCardIcon.Progress) {
        CircularProgressIndicator(strokeWidth = 2.dp, color = tint, modifier = Modifier.size(16.dp))
        return
    }
    val resource = when (icon) {
        HermesUpdateCardIcon.ArrowUp, HermesUpdateCardIcon.TurnBack -> R.drawable.ic_hermex_arrow_up
        HermesUpdateCardIcon.Check -> R.drawable.ic_hermex_check_circle
        HermesUpdateCardIcon.Warning -> R.drawable.ic_hermex_exclamation_triangle
        HermesUpdateCardIcon.Hourglass -> R.drawable.ic_hermex_clock
        HermesUpdateCardIcon.Xmark -> R.drawable.ic_hermex_xmark
        HermesUpdateCardIcon.Progress -> error("handled above")
    }
    Image(
        painter = painterResource(resource),
        contentDescription = null,
        modifier = Modifier
            .size(16.dp)
            .then(if (icon == HermesUpdateCardIcon.TurnBack) Modifier.rotate(180f) else Modifier),
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
private fun tintFor(tint: HermesUpdateCardTint): Color = when (tint) {
    HermesUpdateCardTint.Accent -> Color(0xFF007AFF)
    HermesUpdateCardTint.Secondary -> MaterialTheme.colorScheme.secondary
    HermesUpdateCardTint.Success -> Color(0xFF34C759)
    HermesUpdateCardTint.Warning -> Color(0xFFFF9500)
    HermesUpdateCardTint.Danger -> Color(0xFFFF3B30)
}

private fun copyToClipboard(context: Context, command: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(command, command))
}
