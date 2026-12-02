package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton

/**
 * The Bot Mode preview (iOS `BotsInboxView`, commit `2edc8166`). The gate is default-off, so
 * this screen is reachable only from Settings' Preview card. Android's first bot slice ported
 * the roster mapping (`BotRoster`) but no canonical chat yet, so the preview lists the roster
 * and says so; it never invents a chat the host did not create.
 */
@Composable
fun BotsPreviewScreen(
    bots: List<BotSummary>,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    avatars: Map<String, BotAvatarStore.Avatar> = emptyMap(),
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("bots_inbox"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 36.dp),
    ) {
        item(key = "bots_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HermexIconButton(
                    label = localizedString("Back"),
                    symbol = "<",
                    onClick = onBack,
                    tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                )
                Text(
                    localizedString("Bots"),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                if (bots.isNotEmpty()) {
                    Text(
                        bots.size.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item(key = "bots_preview_note") {
            Text(
                localizedString(
                    "Bot Mode is a preview. Bots are the host's Profiles; opening one in chat comes in a later slice.",
                ),
                modifier = Modifier.padding(top = 10.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (isLoading && bots.isEmpty()) {
            item(key = "bots_loading") {
                Box(Modifier.fillMaxWidth().padding(top = 30.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }
            }
        } else if (error != null && bots.isEmpty()) {
            item(key = "bots_error") {
                Text(
                    error,
                    modifier = Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        } else if (bots.isEmpty()) {
            item(key = "bots_empty") {
                Text(
                    localizedString("No bots yet."),
                    modifier = Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        } else {
            items(items = bots, key = { it.id }) { bot ->
                BotRow(bot, avatars[bot.id])
            }
        }
    }
}

/**
 * One roster row (iOS `BotInboxRow`, `492afe81`): the Desktop avatar when the host has one,
 * otherwise a letter tile; the server name; and the description, else the Profile name. The
 * REST roster carries no canonical preview or last-active time, so those two iOS lines are
 * absent here (see `docs/porting/android-notes.md`).
 */
@Composable
private fun BotRow(bot: BotSummary, avatar: BotAvatarStore.Avatar?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotAvatarTile(bot = bot, avatar = avatar)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                bot.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                bot.description ?: bot.id,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
