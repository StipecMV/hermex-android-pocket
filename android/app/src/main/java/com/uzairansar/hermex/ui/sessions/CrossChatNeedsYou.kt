package com.uzairansar.hermex.ui.sessions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uzairansar.hermex.R
import com.uzairansar.hermex.core.model.HermesReferences
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.ui.localization.localizedStringFormat

/**
 * The compact cross-chat banner while a chat covers the list (iOS `SessionNeedsYouBanner`,
 * `HermesSessionListView.swift:1456-1489`, #1874): names another listed chat on this server
 * that needs input or an approval and opens it on tap.
 *
 * The chat route owns the covered state: entering calls `coverHermes`, leaving clears it, so
 * polling stops the moment no chat covers the list.
 *
 * #693: the overlay sits in the full-screen chat Box, so it carries `statusBarsPadding()` — it
 * used to draw at y=0 under the status bar (the clock drawn over its text) and was barely
 * readable. It also carries the iOS label's bell icon (`ic_hermex_bell`).
 */
@Composable
fun CrossChatNeedsYouBanner(
    viewModel: SessionListViewModel?,
    currentChatId: String?,
    onOpenChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (viewModel == null || currentChatId.isNullOrBlank()) return
    val keys = remember(currentChatId) { setOf(currentChatId) }
    DisposableEffect(viewModel, keys) {
        viewModel.resumeCoveredHermes(byChat = keys)
        onDispose { viewModel.clearCoveredHermes() }
    }
    val needing by viewModel.sessionNeedingYou.collectAsStateWithLifecycle()
    val session = needing ?: return
    val title = HermesReferences.title(session.title) ?: "Untitled Session"
    val openId = session.sessionId?.takeIf { it.isNotBlank() } ?: return
    Box(
        modifier = modifier
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable { onOpenChat(openId) }
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("needs_you_banner"),
    ) {
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_hermex_bell),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = localizedStringFormat("%@ needs you", title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 2,
            )
        }
    }
}
