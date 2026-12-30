package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.model.UpdatesApplyResponse
import com.uzairansar.hermex.core.model.UpdatesCheckResponse

/**
 * Whether the webui-style update row ("Up to date" / "Check for updates" and its forced-check
 * dialog) belongs on this server (#700). A Hermes host has its own update card above
 * (`HermesUpdateSection`, iOS `SettingsServerPage.swift:141`); showing both put two independent
 * checks on one screen and they contradicted each other. `WebuiServerSettings` is the webui page.
 */
fun showsServerUpdateControls(kind: ServerKind?): Boolean = kind == ServerKind.Webui

sealed interface WebUiUpdateState {
    data object UpToDate : WebUiUpdateState
    /** [behind] is the host's commit count; null when the host didn't know it (#564). */
    data class UpdateAvailable(val behind: Int?) : WebUiUpdateState
    data object Unavailable : WebUiUpdateState
}

sealed interface ForcedUpdateCheckOutcome {
    data object UpToDate : ForcedUpdateCheckOutcome
    /** [behind] is the host's commit count; null when the host didn't know it (#564). */
    data class UpdateAvailable(val behind: Int?) : ForcedUpdateCheckOutcome
    data object Disabled : ForcedUpdateCheckOutcome
    data object Error : ForcedUpdateCheckOutcome
}

enum class ServerUpdateApplyPhase {
    Idle,
    Applying,
    Recovering,
    Blocked,
    Failed,
}

enum class ServerUpdateApplyOutcome {
    Applying,
    RestartBlocked,
    Failed,
}

fun UpdatesCheckResponse.forcedCheckOutcome(): ForcedUpdateCheckOutcome {
    if (disabled == true) return ForcedUpdateCheckOutcome.Disabled
    val info = webui ?: return ForcedUpdateCheckOutcome.Error
    if (info.error != null || info.staleCheck == true) return ForcedUpdateCheckOutcome.Error
    val behind = info.behind
    return when {
        behind != null && behind > 0 -> ForcedUpdateCheckOutcome.UpdateAvailable(behind)
        // #564: a host that says an update exists without a count (behind -1 or omitted)
        // still offers the update; the count stays unknown rather than invented.
        info.updateAvailable == true -> ForcedUpdateCheckOutcome.UpdateAvailable(null)
        else -> ForcedUpdateCheckOutcome.UpToDate
    }
}

fun HermesUpdateCheck.forcedCheckOutcome(): ForcedUpdateCheckOutcome =
    if (offer == HermesUpdateOffer.MoveBack || updateAvailable) {
        // #564: behind -1 is the host's unknown-count sentinel; never invent a count.
        ForcedUpdateCheckOutcome.UpdateAvailable(behind?.takeIf { it > 0 })
    } else {
        ForcedUpdateCheckOutcome.UpToDate
    }

fun HermesUpdateCheck.webUiUpdateState(): WebUiUpdateState =
    when (val outcome = forcedCheckOutcome()) {
        is ForcedUpdateCheckOutcome.UpdateAvailable -> WebUiUpdateState.UpdateAvailable(outcome.behind)
        ForcedUpdateCheckOutcome.UpToDate -> WebUiUpdateState.UpToDate
        ForcedUpdateCheckOutcome.Disabled,
        ForcedUpdateCheckOutcome.Error,
        -> WebUiUpdateState.Unavailable
    }

fun UpdatesCheckResponse.webUiUpdateState(): WebUiUpdateState =
    when (val outcome = forcedCheckOutcome()) {
        is ForcedUpdateCheckOutcome.UpdateAvailable -> WebUiUpdateState.UpdateAvailable(outcome.behind)
        ForcedUpdateCheckOutcome.UpToDate -> WebUiUpdateState.UpToDate
        ForcedUpdateCheckOutcome.Disabled,
        ForcedUpdateCheckOutcome.Error,
        -> WebUiUpdateState.Unavailable
    }

fun UpdatesApplyResponse.applyOutcome(): ServerUpdateApplyOutcome =
    when {
        restartBlocked == true -> ServerUpdateApplyOutcome.RestartBlocked
        ok == true -> ServerUpdateApplyOutcome.Applying
        else -> ServerUpdateApplyOutcome.Failed
    }

fun UpdatesApplyResponse.displayMessage(fallback: String): String =
    message?.trim()?.takeIf { it.isNotBlank() } ?: fallback
