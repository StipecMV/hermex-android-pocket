package com.uzairansar.hermex.ui.hermes

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.uzairansar.hermex.data.connection.HermesAgentVersion
import com.uzairansar.hermex.ui.localization.localizedStringFormat

/**
 * One-line warning for a host running a release other than [HermesAgentVersion.TESTED_RELEASE]
 * (iOS `BotConnection.untestedVersionNote`, commit `f965bd96`). Nothing renders when the host
 * never reported a release or reported the tested one: the note informs, it never blocks.
 */
@Composable
fun UntestedHermesVersionNote(
    reportedRelease: String?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.secondary,
) {
    if (!HermesAgentVersion.isUntested(reportedRelease)) return
    Text(
        text = localizedStringFormat(
            HermesAgentVersion.UNTESTED_NOTE_TEMPLATE,
            reportedRelease.orEmpty().trim(),
            HermesAgentVersion.TESTED_RELEASE,
        ),
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}
