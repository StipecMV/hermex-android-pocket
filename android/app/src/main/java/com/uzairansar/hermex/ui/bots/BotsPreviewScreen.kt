package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton

/**
 * The Bot Mode roster (iOS `BotsInboxView`, commit `2edc8166`). The gate is default-off, so
 * this screen is reachable only from Settings' Preview card and the Sessions/Bots switch.
 *
 * A row opens that bot's chat (`BotsInboxView.swift:397-401,447-459`): the route resolves the
 * host's canonical root and marks the row seen before navigating, so the roster never shows
 * activity the user has just read. [returnedFrom] names the bot the user opened last; the
 * refreshed roster marks its activity seen once and the route clears the latch.
 *
 * A long press is the roster's other action, exactly where iOS puts its row menu: `Edit` opens
 * that bot's persona editor (`BotsInboxView.swift:622-628`). It is offered only when
 * [canEditBots] — a host with no gateway has no `profiles.configure` to carry the save, so the
 * row shows no action it could not keep.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BotsPreviewScreen(
    bots: List<BotSummary>,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onOpenBot: (BotSummary) -> Unit,
    modifier: Modifier = Modifier,
    avatars: Map<String, BotAvatarStore.Avatar> = emptyMap(),
    seen: Map<String, Double> = emptyMap(),
    returnedFrom: String? = null,
    onBotReturn: (BotSummary) -> Unit = {},
    /** True when the host carries `profiles.describe`/`configure` (a dashboard's gateway). */
    canEditBots: Boolean = false,
    onEditBot: (BotSummary) -> Unit = {},
) {
    LaunchedEffect(bots, returnedFrom) {
        if (returnedFrom == null) return@LaunchedEffect
        bots.firstOrNull { it.id == returnedFrom }?.let(onBotReturn)
    }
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
                localizedString("Bot Mode is a preview. Bots are the host's Profiles; tap one to open its chat."),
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
                BotRow(
                    bot = bot,
                    avatar = avatars[bot.id],
                    isUnread = BotSeen.isUnread(bot, seen),
                    onOpen = { onOpenBot(bot) },
                    canEdit = canEditBots,
                    onEdit = { onEditBot(bot) },
                )
            }
        }
    }
}

/**
 * One roster row (iOS `BotInboxRow`, `492afe81`): the Desktop avatar when the host has one,
 * otherwise a letter tile; the server name; and the description, else the Profile name. An
 * unread row carries a dot the way the inbox does, keyed on the canonical chat's last activity.
 *
 * A tap opens the bot's chat; a long press is `Edit` (iOS's `organizeMenu` Edit item), offered
 * only when the host can carry the persona write.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotRow(
    bot: BotSummary,
    avatar: BotAvatarStore.Avatar?,
    isUnread: Boolean,
    onOpen: () -> Unit,
    canEdit: Boolean,
    onEdit: () -> Unit,
) {
    val unreadLabel = localizedString("Unread")
    val editLabel = localizedString("Edit")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onLongClickLabel = editLabel.takeIf { canEdit },
                onLongClick = if (canEdit) onEdit else null,
                onClick = onOpen,
            )
            .padding(vertical = 10.dp)
            .testTag("bot_row_${bot.id}"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotAvatarTile(bot = bot, avatar = avatar)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                bot.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                bot.description ?: bot.id,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isUnread) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .semantics { contentDescription = unreadLabel },
            )
        }
    }
}
