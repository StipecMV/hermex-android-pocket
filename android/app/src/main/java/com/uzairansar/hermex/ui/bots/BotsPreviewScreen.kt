package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexCardShape
import com.uzairansar.hermex.ui.theme.HermexIconButton

/**
 * The Bot Mode roster (iOS `BotsInboxView`, commit `2edc8166`). The gate is default-off, so
 * this screen is reachable only from Settings' Preview card and the Sessions/Bots switch.
 *
 * The roster draws Desktop's organization (`BotsInboxView.swift:229-256,360-384`): pinned bots
 * as large tiles above the list, named sections in [BotRosterLayout.sectionNames] order with the
 * unfiled block last, and hidden bots behind "Show hidden (N)" and dimmed once revealed. A search
 * reveals hidden matches and reads as one flat list, as iOS's search sheet does. The split itself
 * is [BotRosterLayout]'s; this screen only draws it.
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
    /** The host's group rooms (#225 S2), from S1's `groups.list` read; empty hides the section. */
    rooms: List<BotGroupRoom> = emptyList(),
    onOpenRoom: (BotGroupRoom) -> Unit = {},
) {
    LaunchedEffect(bots, returnedFrom) {
        if (returnedFrom == null) return@LaunchedEffect
        bots.firstOrNull { it.id == returnedFrom }?.let(onBotReturn)
    }
    // Session-only, like iOS's `showsHidden`: neither a reveal nor a search outlives the screen.
    var showsHidden by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val rows = remember(bots, query, showsHidden) { BotRosterLayout.rows(bots, query, showsHidden) }
    val sections = remember(bots, showsHidden) { BotRosterLayout.sections(bots, showsHidden) }
    val hiddenCount = remember(bots) { BotRosterLayout.hiddenCount(bots) }
    val isSearching = query.isNotEmpty()
    val headed = sections.any { it.name != null }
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
        item(key = "bots_search") {
            // iOS reaches this search from the inbox's toolbar ("Search bots and messages").
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .testTag("bots_search_field"),
                placeholder = { Text(localizedString("Search bots and messages")) },
                singleLine = true,
                shape = HermexCardShape,
            )
        }
        if (!isSearching) {
            item(key = "bots_preview_note") {
                Text(
                    localizedString("Bot Mode is a preview. Bots are the host's Profiles; tap one to open its chat."),
                    modifier = Modifier.padding(top = 10.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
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
        } else if (isSearching) {
            // A search reads flat, hidden matches included, the way iOS's search sheet does.
            if (rows.all.isEmpty()) {
                item(key = "bots_search_empty") {
                    Text(
                        localizedString("No bots found"),
                        modifier = Modifier.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            } else {
                items(items = rows.all, key = { it.id }) { bot ->
                    BotRow(
                        bot = bot,
                        avatar = avatars[bot.id],
                        isUnread = BotSeen.isUnread(bot, seen),
                        dimmed = bot.hidden,
                        onOpen = { onOpenBot(bot) },
                        canEdit = canEditBots,
                        onEdit = { onEditBot(bot) },
                    )
                }
            }
        } else {
            if (rows.pinned.isNotEmpty()) {
                item(key = "bots_pinned") {
                    PinnedBotTiles(
                        bots = rows.pinned,
                        avatars = avatars,
                        seen = seen,
                        onOpen = onOpenBot,
                    )
                }
            }
            sections.forEach { section ->
                if (headed) {
                    item(key = "bots_section_header_${section.id}") {
                        // A Desktop name is the user's own text, never a catalog key.
                        Text(
                            section.name ?: localizedString("Other chats"),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 18.dp, bottom = 4.dp)
                                .semantics { heading() },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                items(items = section.bots, key = { it.id }) { bot ->
                    BotRow(
                        bot = bot,
                        avatar = avatars[bot.id],
                        isUnread = BotSeen.isUnread(bot, seen),
                        dimmed = bot.hidden,
                        onOpen = { onOpenBot(bot) },
                        canEdit = canEditBots,
                        onEdit = { onEditBot(bot) },
                    )
                }
            }
            if (hiddenCount > 0) {
                // The toggle speaks for the whole roster, so it sits under every section.
                item(key = "bots_hidden_toggle") {
                    TextButton(
                        onClick = { showsHidden = !showsHidden },
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .testTag("bots_hidden_toggle"),
                    ) {
                        Text(
                            if (showsHidden) {
                                localizedString("Hide hidden")
                            } else {
                                localizedString("Show hidden (%lld)", hiddenCount)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Desktop's pinned bots as large tiles above the list (iOS `BotHeroTile`,
 * `BotsInboxView.swift:912-943`): the avatar, the name and the unread dot, up to three across,
 * wrapping for more.
 */
@Composable
private fun PinnedBotTiles(
    bots: List<BotSummary>,
    avatars: Map<String, BotAvatarStore.Avatar>,
    seen: Map<String, Double>,
    onOpen: (BotSummary) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        bots.chunked(PinnedColumns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                row.forEach { bot ->
                    BotHeroTile(
                        bot = bot,
                        avatar = avatars[bot.id],
                        isUnread = BotSeen.isUnread(bot, seen),
                        onOpen = { onOpen(bot) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(PinnedColumns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** One pinned bot: an 84dp avatar over its name, as iOS's `BotHeroTile` draws it. */
@Composable
private fun BotHeroTile(
    bot: BotSummary,
    avatar: BotAvatarStore.Avatar?,
    isUnread: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unreadLabel = localizedString("Unread")
    Column(
        modifier = modifier
            .clickable(onClick = onOpen)
            .padding(vertical = 4.dp)
            .testTag("bot_tile_${bot.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BotAvatarTile(bot = bot, avatar = avatar, size = HeroTileSize)
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                bot.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isUnread) {
                BotUnreadDot(unreadLabel)
            }
        }
    }
}

/**
 * One roster row (iOS `BotInboxRow`, `492afe81`): the Desktop avatar when the host has one,
 * otherwise a letter tile; the server name; and the description, else the Profile name. An
 * unread row carries a dot the way the inbox does, keyed on the canonical chat's last activity;
 * a hidden row is dimmed to 50 %, as iOS draws it (`BotsInboxView.swift:381`).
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
    dimmed: Boolean,
    onOpen: () -> Unit,
    canEdit: Boolean,
    onEdit: () -> Unit,
) {
    val unreadLabel = localizedString("Unread")
    val editLabel = localizedString("Edit")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.5f else 1f)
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
            BotUnreadDot(unreadLabel)
        }
    }
}

/** The inbox's unread mark, shared by a row and a pinned tile. */
@Composable
private fun BotUnreadDot(label: String) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .semantics { contentDescription = label },
    )
}

/** iOS pins up to three tiles per row so one or two sit centered and more wrap. */
private const val PinnedColumns = 3
private val HeroTileSize = 84.dp
