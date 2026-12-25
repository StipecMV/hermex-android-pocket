package com.uzairansar.hermex.ui.bots

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.uzairansar.hermex.ui.sessions.SessionSearchExcerpt
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.HermesLiveStatus
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexCardShape
import com.uzairansar.hermex.ui.theme.HermexColors
import com.uzairansar.hermex.ui.theme.HermexIconButton

/**
 * The roster's row actions, as the caller draws them (iOS `organizeMenu` +
 * swipe actions, `BotsInboxView.swift:397-435,613-671`). [pending] names the
 * bots with a write in flight, so their rows offer nothing until the reply
 * lands — the Compose twin of iOS's `editing` set. [onWrite] carries a
 * [BotRosterWrite.Configure] to the caller's session;
 * [onDeleteRequest] fires only when the caller declares it can carry the
 * S4 delete.
 */
data class BotRowActionCallbacks(
    val onWrite: (BotRosterWrite.Configure) -> Unit = {},
    val onDeleteRequest: (String) -> Unit = {},
    val pending: Set<String> = emptySet(),
)

/**
 * The header's single "+" menu (iOS `BotsInboxView.newChatMenu`,
 * `BotsInboxView.swift:254-270`): "New Bot" when the caller offers the profile creator,
 * "New Group Chat" when the host offers `groups.create` and the socket factory. The
 * "+" itself shows only while at least one row is offered.
 */
object BotRosterNewChat {
    /** One menu row: its catalog label key and its test tag. */
    data class Entry(val label: String, val testTag: String)

    const val NEW_BOT = "New Bot"
    const val NEW_GROUP_CHAT = "New Group Chat"

    fun entries(hasNewBot: Boolean, canCreateRoom: Boolean): List<Entry> = buildList {
        if (hasNewBot) add(Entry(NEW_BOT, "bots_new_chat_menu_new_bot"))
        if (canCreateRoom) add(Entry(NEW_GROUP_CHAT, "bots_new_chat_menu_new_group_chat"))
    }
}

/**
 * The Bots roster (iOS `BotsInboxView`, commit `2edc8166`). Bot Mode shipped in #566 S8
 * (#614): the gate is default-on, so the screen opens from the Sessions/Bots switch (and a
 * `hermes-agent://bot` deep link) with nothing to enable, and Settings' Main Page toggle only
 * turns it off.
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
 * A long press opens the row's menu where iOS puts it (`organizeMenu`, `:613-671`):
 * Edit, Pin/Unpin, Hide/Unhide, Move to Section, Duplicate, and Delete where the
 * caller can carry it. Swipes mirror the menu's reversible writes (leading
 * Pin/Unpin; trailing Hide/Unhide then Delete), never full-swipe. The write
 * decisions are [BotRosterActions]'s; this screen only draws them.
 *
 * Edit is offered only when [canEditBots] — a host with no gateway has no
 * `profiles.configure` to carry the save, so the row shows no action it could not keep.
 *
 * The Delete confirmation is iOS's (`:698-706`): "Delete Bot", "Hide Instead",
 * "Cancel". Android has no delete endpoint yet (#224 S4), so [deleteAvailable]
 * is false at the only production call site and the menu hides Delete; the
 * copy and the Hide-Instead path still ship so S4 only flips the flag.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BotsPreviewScreen(
    bots: List<BotSummary>,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    /** The inbox link state (iOS `BotInbox.link`, #566 S2). */
    link: BotInboxLink = BotInboxLink.Idle,
    /** Route advice after repeated failures with no rows (iOS `BotInbox.routeAdvice`). */
    routeAdvice: String? = null,
    /** The host refused the sign-in; the banner offers Update sign-in. */
    needsSignIn: Boolean = false,
    /** The host needs its connection address fixed; the banner offers Hermes connection. */
    needsAddress: Boolean = false,
    /** Stale rows are on screen while the inbox retries. */
    isReconnecting: Boolean = false,
    onReconnect: () -> Unit = {},
    onUpdateSignIn: () -> Unit = {},
    /** Message hits across the bots' canonical chats (iOS `BotSearchView`, #566 S2). */
    messageHits: List<BotChatHit> = emptyList(),
    isSearchingMessages: Boolean = false,
    messageSearchError: String? = null,
    /** Message hits inside the rooms saved on this phone (iOS `BotHistoryCache.search`). */
    roomMessageHits: List<BotHistoryHit> = emptyList(),
    isSearchingRoomMessages: Boolean = false,
    roomMessageSearchError: Boolean = false,
    onSearchMessages: (String) -> Unit = {},
    onOpenBot: (BotSummary) -> Unit,
    modifier: Modifier = Modifier,
    avatars: Map<String, BotAvatarStore.Avatar> = emptyMap(),
    seen: Map<String, Double> = emptyMap(),
    /** Bot id → its canonical chat's live run status (iOS `inbox.liveStatuses`, `BotInbox.swift:143`). */
    liveStatuses: Map<String, HermesLiveStatus> = emptyMap(),
    /** True when the last live read failed after a good one: the label reads "Last known: …". */
    liveStatusesAreStale: Boolean = false,
    returnedFrom: String? = null,
    onBotReturn: (BotSummary) -> Unit = {},
    /** True when the host carries `profiles.describe`/`configure` (a dashboard's gateway). */
    canEditBots: Boolean = false,
    onEditBot: (BotSummary) -> Unit = {},
    /** The host's group rooms (#225 S2), from S1's `groups.list` read; empty hides the section. */
    rooms: List<BotGroupRoom> = emptyList(),
    onOpenRoom: (BotGroupRoom) -> Unit = {},
    /** Phone-local room pin/hide marks (iOS `BotRoomOrganizeStore.Flags`). */
    roomFlags: BotRosterRoomLayoutFlags = BotRosterRoomLayoutFlags(),
    onRoomPinnedChange: (BotGroupRoom, Boolean) -> Unit = { _, _ -> },
    onRoomHiddenChange: (BotGroupRoom, Boolean) -> Unit = { _, _ -> },
    /** Device-local order of Desktop's named sections, placed by this phone (#224). */
    sectionOrder: List<String> = emptyList(),
    onSectionOrderChange: (List<String>) -> Unit = {},
    /** The row actions' write/delete seams; see [BotRowActionCallbacks]. */
    rowActions: BotRowActionCallbacks = BotRowActionCallbacks(),
    /** True only when the caller can carry `DELETE /api/profiles/{name}` (S4). */
    deleteAvailable: Boolean = false,
    /** One-line notice after a roster write or a refused duplicate (iOS `notice`). */
    notice: String? = null,
    /** The bot the Duplicate sheet creates from; null when no sheet is open. */
    duplicateSource: BotSummary? = null,
    onDuplicateSheetOpen: (BotSummary) -> Unit = {},
    onDuplicateSheetDismiss: () -> Unit = {},
    onDuplicateConfirm: (BotDuplicatePrefill, String) -> Unit = { _, _ -> },
    /** True while a duplicate create is in flight. */
    isDuplicating: Boolean = false,
    /** The host offers group creation (iOS `inbox.roomCapabilities`, #390): `groups.create`. */
    canCreateRoom: Boolean = false,
    /** The host socket one create attempt dials; null keeps the New Group Chat entry hidden. */
    roomHostFactory: (() -> BotRoomHost?)? = null,
    /** The room a New Group Chat sheet made: open it (iOS `onCreated`). */
    onRoomCreated: (BotGroupRoom) -> Unit = {},
    /** A create attempt's reconcile read: replaces the roster's rooms (iOS `inbox.reconcileRooms`). */
    onRoomsReconciled: (List<BotGroupRoom>) -> Unit = {},
    /** Opens the "Connect to your dashboard" form (iOS `BotsInboxView`'s setup sheet, #486). */
    onOpenConnection: () -> Unit = {},
    /** Opens the New Bot creator (iOS `BotCreateView`, #566 S4); null hides the entry. */
    onNewBot: (() -> Unit)? = null,
) {
    LaunchedEffect(bots, returnedFrom) {
        if (returnedFrom == null) return@LaunchedEffect
        bots.firstOrNull { it.id == returnedFrom }?.let(onBotReturn)
    }
    // Session-only, like iOS's `showsHidden`: neither a reveal nor a search outlives the screen.
    var showsHidden by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchScope by rememberSaveable { mutableStateOf(BotSearchScope.All) }
    LaunchedEffect(query, searchScope) {
        onSearchMessages(if (searchScope.showsMessages) query else "")
    }
    // The bot whose row menu is open, and the bot the Delete confirmation
    // names (iOS `deleting`, BotsInboxView.swift:31).
    var menuBotId by remember { mutableStateOf<String?>(null) }
    var deletingBot by remember { mutableStateOf<BotSummary?>(null) }
    // The bot a "New Section" alert is filing, with the name being typed.
    var filingBot by remember { mutableStateOf<BotSummary?>(null) }
    var newSectionName by remember { mutableStateOf("") }
    val rows = remember(bots, query, showsHidden) { BotRosterLayout.rows(bots, query, showsHidden) }
    val sections = remember(bots, rooms, roomFlags, showsHidden, sectionOrder, liveStatuses, seen) {
        BotRosterLayout.sections(bots, rooms, roomFlags, showsHidden, sectionOrder, liveStatuses, seen)
    }
    val pinnedRooms = remember(rooms, roomFlags) { BotRosterLayout.pinnedRooms(bots, rooms, roomFlags) }
    val sectionNames = remember(bots, sectionOrder) { BotRosterLayout.sectionNames(bots, sectionOrder) }
    val reorderableSectionNames = remember(bots, sectionOrder) {
        BotRosterLayout.reorderableSectionNames(bots, sectionOrder)
    }
    var showingSectionOrder by remember { mutableStateOf(false) }
    var creatingRoom by remember { mutableStateOf(false) }
    val hiddenCount = remember(bots, rooms, roomFlags) { BotRosterLayout.hiddenCount(bots, rooms, roomFlags) }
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
            var newChatMenuOpen by remember { mutableStateOf(false) }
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
                HermexIconButton(
                    label = localizedString("Bot connection"),
                    symbol = "⚙",
                    onClick = onOpenConnection,
                    modifier = Modifier.testTag("bots_connection"),
                    tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                )
                if (bots.isNotEmpty()) {
                    Text(
                        bots.size.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // iOS's single new-chat menu (`BotsInboxView.newChatMenu`, `:254-270`): one "+"
                // offering "New Bot" (iOS `BotCreateView`, #566 S4) and "New Group Chat"
                // (`BotRoomCreateView`, #390, only while the host's `groups.create` is offered).
                val newChatEntries = BotRosterNewChat.entries(
                    hasNewBot = onNewBot != null,
                    canCreateRoom = canCreateRoom && roomHostFactory != null,
                )
                if (newChatEntries.isNotEmpty()) {
                    Box {
                        HermexIconButton(
                            label = localizedString("New chat"),
                            symbol = "+",
                            onClick = { newChatMenuOpen = true },
                            modifier = Modifier.testTag("bots_new_chat_menu"),
                            tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        )
                        DropdownMenu(
                            expanded = newChatMenuOpen,
                            onDismissRequest = { newChatMenuOpen = false },
                        ) {
                            newChatEntries.forEach { entry ->
                                DropdownMenuItem(
                                    text = { Text(localizedString(entry.label)) },
                                    onClick = {
                                        newChatMenuOpen = false
                                        when (entry.label) {
                                            BotRosterNewChat.NEW_BOT -> onNewBot?.invoke()
                                            BotRosterNewChat.NEW_GROUP_CHAT -> creatingRoom = true
                                        }
                                    },
                                    modifier = Modifier.testTag(entry.testTag),
                                )
                            }
                        }
                    }
                }
                // iOS's filter/new-chat menus carry "Reorder Sections…" (disabled below two
                // headed sections); the Android idiom for that menu is this header button,
                // drawn only when there is something to reorder.
                if (reorderableSectionNames.size >= 2) {
                    HermexIconButton(
                        label = localizedString("Reorder Sections…"),
                        symbol = "↕",
                        onClick = { showingSectionOrder = true },
                        modifier = Modifier.testTag("bots_reorder_sections"),
                        tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    )
                }
            }
        }
        item(key = "bots_search") {
            // iOS reaches this search from the inbox's toolbar ("Search bots and messages"),
            // with All/Bots/Messages scopes (iOS `BotSearchView.Scope`, #566 S2).
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BotSearchScope.entries.forEach { scope ->
                        FilterChip(
                            selected = searchScope == scope,
                            onClick = { searchScope = scope },
                            label = { Text(localizedString(scope.title)) },
                            modifier = Modifier.testTag("bots_search_scope_${scope.name.lowercase()}"),
                        )
                    }
                }
            }
        }
        val banner = error ?: routeAdvice
        if (banner != null) {
            item(key = "bots_link_banner") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp)
                        .testTag("bots_link_banner"),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        banner,
                        modifier = Modifier.testTag("bots_link_banner_message"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(
                        onClick = {
                            when {
                                needsSignIn -> onUpdateSignIn()
                                needsAddress -> onUpdateSignIn()
                                else -> onReconnect()
                            }
                        },
                        modifier = Modifier.testTag("bots_link_banner_action"),
                    ) {
                        Text(
                            when {
                                needsSignIn -> localizedString("Update sign-in")
                                needsAddress -> localizedString("Hermes connection")
                                else -> localizedString("Reconnect")
                            },
                        )
                    }
                }
            }
        } else if (isReconnecting || (link == BotInboxLink.Connecting && bots.isNotEmpty())) {
            item(key = "bots_reconnecting_banner") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 4.dp)
                        .testTag("bots_reconnecting_banner"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        localizedString("Reconnecting…"),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    TextButton(
                        onClick = onReconnect,
                        modifier = Modifier.testTag("bots_reconnect_action"),
                    ) {
                        Text(localizedString("Reconnect"))
                    }
                }
            }
        }
        if (isLoading && bots.isEmpty()) {
            item(key = "bots_loading") {
                Box(Modifier.fillMaxWidth().padding(top = 30.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }
            }
        } else if (bots.isEmpty() && rooms.isEmpty() && banner == null) {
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
            // All/Bots show the bot and room name matches; All/Messages show message hits.
            val botMatches = if (searchScope.showsBots) rows.all else emptyList()
            val roomMatches = if (searchScope.showsBots) BotSearch.rooms(rooms, query) else emptyList()
            val visibleHits = if (searchScope.showsMessages) messageHits else emptyList()
            if (searchScope == BotSearchScope.Bots && botMatches.isEmpty() && roomMatches.isEmpty()) {
                item(key = "bots_search_empty") {
                    Text(
                        localizedString("No bots found"),
                        modifier = Modifier.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            if (botMatches.isNotEmpty()) {
                items(items = botMatches, key = { it.id }) { bot ->
                    BotRow(
                        bot = bot,
                        avatar = avatars[bot.id],
                        isUnread = BotSeen.isUnread(bot, seen),
                        status = liveStatuses[bot.id],
                        statusIsStale = liveStatusesAreStale,
                        dimmed = bot.hidden,
                        onOpen = { onOpenBot(bot) },
                        canEdit = canEditBots,
                        onEdit = { onEditBot(bot) },
                        actions = BotRosterActions.actions(bot, rowActions.pending, live = canEditBots, sectionNames),
                        menuOpen = menuBotId == bot.id,
                        onMenuOpen = { menuBotId = bot.id },
                        onMenuDismiss = { menuBotId = null },
                        onWrite = rowActions.onWrite,
                        onDuplicate = { onDuplicateSheetOpen(bot) },
                        onDeleteRequest = { deletingBot = bot },
                        deleteAvailable = deleteAvailable,
                        onNewSection = { candidate ->
                            newSectionName = ""
                            filingBot = candidate
                        },
                    )
                }
            }
            if (roomMatches.isNotEmpty()) {
                items(items = roomMatches, key = { "room:${it.id}" }) { room ->
                    BotRoomRow(
                        room = room,
                        avatars = avatars,
                        bots = bots,
                        dimmed = roomFlags.isHidden(room),
                        pinned = roomFlags.isPinned(room),
                        hidden = roomFlags.isHidden(room),
                        onOpen = { onOpenRoom(room) },
                        onPinnedChange = { onRoomPinnedChange(room, it) },
                        onHiddenChange = { onRoomHiddenChange(room, it) },
                    )
                }
            }
            if (searchScope.showsMessages) {
                when {
                    isSearchingMessages -> item(key = "bots_searching_messages") {
                        Text(
                            localizedString("Searching…"),
                            modifier = Modifier.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    messageSearchError != null -> item(key = "bots_message_search_error") {
                        Text(
                            messageSearchError,
                            modifier = Modifier.padding(vertical = 12.dp).testTag("bots_message_search_error"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    visibleHits.isEmpty() -> Unit
                    else -> items(items = visibleHits, key = { "message:${it.profileId}" }) { hit ->
                        val bot = bots.firstOrNull { it.id == hit.profileId } ?: return@items
                        BotMessageHitRow(
                            bot = bot,
                            hit = hit,
                            avatar = avatars[bot.id],
                            query = query.trim(),
                            onOpen = { onOpenBot(bot) },
                        )
                    }
                }
                // The rooms saved on this phone (#566 S2 residual, iOS `BotSearchView` cached hits):
                // the header only appears with hits, the status line always speaks for the scope.
                if (roomMessageHits.isNotEmpty()) {
                    item(key = "bots_saved_messages_header") {
                        Text(
                            localizedString("Messages saved on this device"),
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(items = roomMessageHits, key = { "room-message:${it.id}" }) { hit ->
                        val room = rooms.firstOrNull { it.id == hit.snapshot.roomId } ?: hit.snapshot.cachedRoom
                        BotRoomMessageHitRow(
                            hit = hit,
                            room = room,
                            query = query.trim(),
                            onOpen = { onOpenRoom(room) },
                        )
                    }
                }
                val showsSavedStatus = isSearchingRoomMessages || roomMessageSearchError ||
                    roomMessageHits.isEmpty() || roomMessageHits.size == BotHistoryCache.MAXIMUM_HITS
                if (showsSavedStatus) {
                    item(key = "bots_saved_messages_status") {
                        val savedStatus = when {
                            isSearchingRoomMessages -> localizedString("Searching…")
                            roomMessageSearchError -> localizedString("Could not search saved messages.")
                            roomMessageHits.isEmpty() -> localizedString("No saved messages found.")
                            else -> localizedString("Showing the first 100 matches. Refine your search to find more.")
                        }
                        Text(
                            savedStatus,
                            modifier = Modifier.padding(bottom = 12.dp).testTag("bots_saved_messages_status"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }
        } else {
            if (rows.pinned.isNotEmpty() || pinnedRooms.isNotEmpty()) {
                item(key = "bots_pinned") {
                    PinnedBotTiles(
                        bots = BotLiveStatuses.order(rows.pinned, liveStatuses, seen),
                        pinnedRooms = pinnedRooms,
                        avatars = avatars,
                        seen = seen,
                        liveStatuses = liveStatuses,
                        liveStatusesAreStale = liveStatusesAreStale,
                        onOpen = onOpenBot,
                        onOpenRoom = onOpenRoom,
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
                items(
                    items = section.rows,
                    key = { it.id },
                ) { row ->
                    when (row) {
                        is BotRosterRow.Bot -> {
                            val bot = row.bot
                            BotRow(
                                bot = bot,
                                avatar = avatars[bot.id],
                                isUnread = BotSeen.isUnread(bot, seen),
                                status = liveStatuses[bot.id],
                                statusIsStale = liveStatusesAreStale,
                                dimmed = bot.hidden,
                                onOpen = { onOpenBot(bot) },
                                canEdit = canEditBots,
                                onEdit = { onEditBot(bot) },
                                actions = BotRosterActions.actions(bot, rowActions.pending, live = canEditBots, sectionNames),
                                menuOpen = menuBotId == bot.id,
                                onMenuOpen = { menuBotId = bot.id },
                                onMenuDismiss = { menuBotId = null },
                                onWrite = rowActions.onWrite,
                                onDuplicate = { onDuplicateSheetOpen(bot) },
                                onDeleteRequest = { deletingBot = bot },
                                deleteAvailable = deleteAvailable,
                                onNewSection = { candidate ->
                                    newSectionName = ""
                                    filingBot = candidate
                                },
                            )
                        }

                        is BotRosterRow.Room -> {
                            BotRoomRow(
                                room = row.room,
                                avatars = avatars,
                                bots = bots,
                                dimmed = roomFlags.isHidden(row.room),
                                pinned = roomFlags.isPinned(row.room),
                                hidden = roomFlags.isHidden(row.room),
                                onOpen = { onOpenRoom(row.room) },
                                onPinnedChange = { onRoomPinnedChange(row.room, it) },
                                onHiddenChange = { onRoomHiddenChange(row.room, it) },
                            )
                        }
                    }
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
    // "New Group Chat" (iOS `BotRoomCreateView`/`BotRoomCreator`, #390): each opening owns one
    // create attempt; a landed room goes to the caller, and a reconcile read replaces the rooms.
    if (creatingRoom) {
        val creator = remember {
            BotRoomCreator(
                roster = bots,
                hostFactory = { roomHostFactory?.invoke() },
                onReconciled = onRoomsReconciled,
            )
        }
        BotRoomCreateSheet(
            creator = creator,
            avatars = avatars,
            onCreated = { room ->
                onRoomCreated(room)
                creatingRoom = false
            },
            onDismiss = { creatingRoom = false },
        )
    }
    // "Reorder Sections…" (iOS `BotSectionOrderView`): every move saves the whole list at
    // once through the device-local placement; Reset to A–Z forgets it. The unfiled block
    // is not listed because it always stays last, nor is a section the list never heads.
    if (showingSectionOrder) {
        var sheetOrder by remember(reorderableSectionNames) {
            mutableStateOf(reorderableSectionNames.map { it.id })
        }
        ModalBottomSheet(
            onDismissRequest = { showingSectionOrder = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            modifier = Modifier.testTag("bots_section_order_sheet"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        localizedString("Reorder Sections"),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { showingSectionOrder = false }) {
                        Text(localizedString("Done"))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    reorderableSectionNames.forEachIndexed { index, section ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp)
                                .testTag("bots_section_order_${section.id}"),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // A Desktop name is the user's own text, never a catalog key.
                            Text(
                                section.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            HermexIconButton(
                                label = localizedString("Move Up"),
                                symbol = "↑",
                                enabled = index > 0,
                                onClick = {
                                    sheetOrder = sheetOrder.toMutableList().apply {
                                        val other = this[index - 1]
                                        this[index - 1] = this[index]
                                        this[index] = other
                                    }
                                    onSectionOrderChange(sheetOrder)
                                },
                                modifier = Modifier.testTag("bots_section_order_up_${section.id}"),
                                tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            )
                            HermexIconButton(
                                label = localizedString("Move Down"),
                                symbol = "↓",
                                enabled = index < reorderableSectionNames.lastIndex,
                                onClick = {
                                    sheetOrder = sheetOrder.toMutableList().apply {
                                        val other = this[index + 1]
                                        this[index + 1] = this[index]
                                        this[index] = other
                                    }
                                    onSectionOrderChange(sheetOrder)
                                },
                                modifier = Modifier.testTag("bots_section_order_down_${section.id}"),
                                tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            )
                        }
                    }
                }
                TextButton(
                    enabled = sectionOrder.isNotEmpty(),
                    onClick = { onSectionOrderChange(emptyList()) },
                    modifier = Modifier.testTag("bots_section_order_reset"),
                ) {
                    Text(localizedString("Reset to A–Z"))
                }
            }
        }
    }
    // The write's notice (iOS `notice`): one line under the list, dismissed by
    // tapping it. The caller sets it; this screen owns only drawing it.
    if (notice != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("bots_notice"),
        ) {
            Text(
                notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    // Delete's confirmation (iOS `:698-706`): Delete Bot, Hide Instead, Cancel.
    // Shown only when the caller can carry the delete; "Hide Instead" goes
    // through the same look write as the menu's Hide, so it works today.
    deletingBot?.let { victim ->
        AlertDialog(
            onDismissRequest = { deletingBot = null },
            title = { Text(localizedString("Delete “%@”?", victim.name)) },
            text = {
                Text(
                    localizedString(
                        "Deletes this bot’s Profile on %@: its instructions, settings, skills, saved keys and chat history. Drafts on this phone are removed too. This cannot be undone. Hiding keeps everything and only removes it from the list.",
                        localizedString("Hermes"),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingBot = null
                        rowActions.onDeleteRequest(victim.id)
                    },
                ) {
                    Text(localizedString("Delete Bot"))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            deletingBot = null
                            rowActions.onWrite(BotRosterActions.hideInstead(victim))
                        },
                    ) {
                        Text(localizedString("Hide Instead"))
                    }
                    TextButton(onClick = { deletingBot = null }) {
                        Text(localizedString("Cancel"))
                    }
                }
            },
        )
    }
    // "New Section" (iOS `:727-740`): a blank name writes nothing, an exact
    // match joins that section — both guards live in BotRosterActions.
    filingBot?.let { candidate ->
        AlertDialog(
            onDismissRequest = { filingBot = null },
            title = { Text(localizedString("New Section")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newSectionName,
                        onValueChange = { newSectionName = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bots_new_section_name"),
                        label = { Text(localizedString("Section name")) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newSectionName.isNotBlank(),
                    onClick = {
                        filingBot = null
                        BotRosterActions.moveToNewSection(
                            candidate,
                            newSectionName,
                            sectionNames,
                            newSectionId(),
                        )?.let(rowActions.onWrite)
                    },
                ) {
                    Text(localizedString("Move"))
                }
            },
            dismissButton = {
                TextButton(onClick = { filingBot = null }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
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
    pinnedRooms: List<BotRosterRow.Room> = emptyList(),
    avatars: Map<String, BotAvatarStore.Avatar>,
    seen: Map<String, Double>,
    liveStatuses: Map<String, HermesLiveStatus> = emptyMap(),
    liveStatusesAreStale: Boolean = false,
    onOpen: (BotSummary) -> Unit,
    onOpenRoom: (BotGroupRoom) -> Unit = {},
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
                        status = liveStatuses[bot.id],
                        statusIsStale = liveStatusesAreStale,
                        onOpen = { onOpen(bot) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(PinnedColumns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        // Rooms pinned on this phone tile after the bots, in the same grid (iOS `pinned`).
        pinnedRooms.chunked(PinnedColumns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                row.forEach { roomRow ->
                    BotRoomHeroTile(
                        room = roomRow.room,
                        onOpen = { onOpenRoom(roomRow.room) },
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

/** One pinned room: the members' faces over its name, the room twin of [BotHeroTile]. */
@Composable
private fun BotRoomHeroTile(
    room: BotGroupRoom,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clickable(onClick = onOpen)
            .padding(vertical = 4.dp)
            .testTag("bot_tile_room_${room.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BotRoomMemberStrip(room = room, size = HeroTileSize)
        Text(
            room.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One pinned bot: an 84dp avatar over its name, as iOS's `BotHeroTile` draws it. */
@Composable
private fun BotHeroTile(
    bot: BotSummary,
    avatar: BotAvatarStore.Avatar?,
    isUnread: Boolean,
    status: HermesLiveStatus? = null,
    statusIsStale: Boolean = false,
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
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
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
            // iOS `BotHeroTile` draws the live status under the name; a tile without one keeps
            // the same height there via a hidden label, Android's grid does not need the spacer.
            if (status != null) {
                BotLiveStatusLabel(status = status, isStale = statusIsStale)
            }
        }
    }
}

/**
 * One group-room row (iOS `BotRoomInboxRow` + `roomRow`, `BotRoomView.swift:563-576`,
 * `BotsInboxView.swift:475-501`): the first three members' faces over the room name and its
 * last-activity label. A tap opens the room; the long-press menu and the swipes carry the
 * phone-local Pin/Hide marks (`roomOrganizeMenu`), which need no host round trip. A hidden
 * room is dimmed to 50 %, as iOS draws it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotRoomRow(
    room: BotGroupRoom,
    avatars: Map<String, BotAvatarStore.Avatar>,
    bots: List<BotSummary>,
    dimmed: Boolean,
    pinned: Boolean,
    hidden: Boolean,
    onOpen: () -> Unit,
    onPinnedChange: (Boolean) -> Unit,
    onHiddenChange: (Boolean) -> Unit,
) {
    var menuOpen by remember(room.id) { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (dimmed) 0.5f else 1f)
                .combinedClickable(
                    onLongClickLabel = localizedString("Pin").takeIf { !pinned } ?: localizedString("Unpin"),
                    onLongClick = { menuOpen = true },
                    onClick = onOpen,
                )
                .padding(vertical = 10.dp)
                .testTag("bot_room_row_${room.id}"),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BotRoomMemberStrip(room = room, roster = bots, avatars = avatars, size = 32.dp)
            Text(
                room.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            room.updatedAt?.let { updatedAt ->
                Text(
                    botInboxDateLabel(updatedAt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (menuOpen) {
            BotRoomOrganizeMenu(
                pinned = pinned,
                hidden = hidden,
                onDismiss = { menuOpen = false },
                onPinToggle = {
                    menuOpen = false
                    onPinnedChange(!pinned)
                },
                onHideToggle = {
                    menuOpen = false
                    onHiddenChange(!hidden)
                },
            )
        }
    }
}

/** The room row's long-press menu (iOS `roomOrganizeMenu`): Pin/Unpin, Hide/Unhide only. */
@Composable
private fun BotRoomOrganizeMenu(
    pinned: Boolean,
    hidden: Boolean,
    onDismiss: () -> Unit,
    onPinToggle: () -> Unit,
    onHideToggle: () -> Unit,
) {
    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(if (pinned) localizedString("Unpin") else localizedString("Pin")) },
            onClick = onPinToggle,
        )
        DropdownMenuItem(
            text = { Text(if (hidden) localizedString("Unhide") else localizedString("Hide")) },
            onClick = onHideToggle,
        )
    }
}

/**
 * The room header strip: the first three members' avatar tiles, overlapping (iOS
 * `BotRoomAvatars`, size 32 in the inbox row, 84 on the pinned tile). A member the roster
 * names draws its Desktop avatar when the host has one, else its letter tile; an empty room
 * draws the unknown placeholder.
 */
@Composable
private fun BotRoomMemberStrip(
    room: BotGroupRoom,
    roster: List<BotSummary> = emptyList(),
    avatars: Map<String, BotAvatarStore.Avatar> = emptyMap(),
    size: androidx.compose.ui.unit.Dp,
) {
    val overlap = size * 0.4f
    Row(
        modifier = Modifier.width(size + overlap * 2),
        horizontalArrangement = Arrangement.spacedBy((-overlap.value).dp),
    ) {
        val shown = room.members.take(3)
        if (shown.isEmpty()) {
            BotAvatarTile(
                bot = BotSummary(
                    id = "unknown",
                    name = "unknown",
                    description = null,
                    model = null,
                    isActive = false,
                    isDefault = false,
                ),
                avatar = null,
                size = size,
            )
        } else {
            shown.forEach { member ->
                val bot = roster.firstOrNull { it.id == member.profile }
                if (bot != null) {
                    BotAvatarTile(bot = bot, avatar = avatars[bot.id], size = size)
                } else {
                    // A member the roster does not seat still reads by its own name.
                    Box(
                        modifier = Modifier
                            .size(size)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            member.name.take(1),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The inbox-row activity label (iOS `BotInboxDateLabel`, `BotsInboxView.swift:1078-1089`):
 * today's hour and minute, the weekday within the last six days, else the abbreviated month
 * and day. Locale-aware through the platform formatters, like the rest of the app.
 */
private fun botInboxDateLabel(epochSeconds: Double): String {
    val now = java.time.Instant.now()
    val date = java.time.Instant.ofEpochMilli((epochSeconds * 1000).toLong()).atZone(java.time.ZoneId.systemDefault())
    val today = now.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    return when {
        date.toLocalDate() == today ->
            date.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

        date.toLocalDate() in today.minusDays(6)..today.minusDays(1) ->
            date.format(java.time.format.DateTimeFormatter.ofPattern("EEEE"))

        else -> date.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
    }
}

/**
 * One roster row (iOS `BotInboxRow`, `492afe81`): the Desktop avatar when the host has one,
 * otherwise a letter tile; the server name; and the description, else the Profile name. An
 * unread row carries a dot the way the inbox does, keyed on the canonical chat's last activity;
 * a hidden row is dimmed to 50 %, as iOS draws it (`BotsInboxView.swift:381`).
 *
 * A tap opens the bot's chat. The row's actions (iOS `:397-435,613-671`):
 *
 *  - long press opens [BotRowActionsMenu] (Edit, Pin/Unpin, Hide/Unhide,
 *    Move to Section, Duplicate, Delete where carried). Edit is offered
 *    only when [canEdit] — a host with no gateway has no
 *    `profiles.configure` to carry it, so the row shows no action it could
 *    not keep;
 *  - swipes mirror the reversible writes: leading Pin/Unpin, trailing
 *    Hide/Unhide then Delete — never full-swipe, because Delete confirms
 *    and Pin is a server write, so nothing fires from a flick.
 *
 * While a write for this bot is in flight ([BotRowActions.mayEdit] false)
 * the menu items and swipe actions are inert, as iOS disables them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotRow(
    bot: BotSummary,
    avatar: BotAvatarStore.Avatar?,
    isUnread: Boolean,
    dimmed: Boolean,
    status: HermesLiveStatus? = null,
    statusIsStale: Boolean = false,
    onOpen: () -> Unit,
    canEdit: Boolean,
    onEdit: () -> Unit,
    actions: BotRowActions,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onWrite: (BotRosterWrite.Configure) -> Unit,
    onDuplicate: () -> Unit,
    onDeleteRequest: () -> Unit,
    deleteAvailable: Boolean,
    onNewSection: (BotSummary) -> Unit,
) {
    val unreadLabel = localizedString("Unread")
    BotRowSwipeContainer(
        bot = bot,
        actions = actions,
        canSwipe = canEdit,
        deleteAvailable = deleteAvailable,
        onPinToggle = { onWrite(BotRosterActions.setPinned(bot, pinned = !bot.pinned)) },
        onHideToggle = { onWrite(BotRosterActions.setHidden(bot, hidden = !bot.hidden)) },
        onDeleteRequest = onDeleteRequest,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (dimmed) 0.5f else 1f)
                    .combinedClickable(
                        onLongClickLabel = localizedString("Edit").takeIf { canEdit },
                        onLongClick = if (canEdit) onMenuOpen else null,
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
                // iOS's trailing slot: the live status while there is one, else the last
                // activity label; the unread dot sits with it on Android's narrower row.
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    when {
                        status != null -> BotLiveStatusLabel(status = status, isStale = statusIsStale)
                        bot.lastActiveAt != null -> Text(
                            botInboxDateLabel(bot.lastActiveAt),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isUnread) {
                        BotUnreadDot(unreadLabel)
                    }
                }
            }
            if (menuOpen) {
                BotRowActionsMenu(
                    bot = bot,
                    actions = actions,
                    canEdit = canEdit,
                    deleteAvailable = deleteAvailable,
                    onDismiss = onMenuDismiss,
                    onEdit = {
                        onMenuDismiss()
                        onEdit()
                    },
                    onWrite = { write ->
                        onMenuDismiss()
                        onWrite(write)
                    },
                    onDuplicate = {
                        onMenuDismiss()
                        onDuplicate()
                    },
                    onDelete = {
                        onMenuDismiss()
                        onDeleteRequest()
                    },
                    onNewSection = {
                        onMenuDismiss()
                        onNewSection(bot)
                    },
                )
            }
        }
    }
}

/**
 * The long-press menu (iOS `organizeMenu`, `BotsInboxView.swift:613-671`):
 * Edit, Pin/Unpin, Hide bot/Unhide, Move to Section (the bot's own section
 * inert, New Section..., Remove from Section only while filed), Duplicate,
 * and Delete where the caller can carry it. Screen is iOS's display entry
 * and has no Android counterpart in the roster, so it is not drawn.
 */
@Composable
private fun BotRowActionsMenu(
    bot: BotSummary,
    actions: BotRowActions,
    canEdit: Boolean,
    deleteAvailable: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onWrite: (BotRosterWrite.Configure) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onNewSection: () -> Unit,
) {
    var sectionMenuOpen by remember(bot.id) { mutableStateOf(false) }
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("bot_row_menu_${bot.id}"),
    ) {
        if (canEdit) {
            DropdownMenuItem(
                text = { Text(localizedString("Edit")) },
                enabled = actions.mayEdit,
                onClick = onEdit,
                modifier = Modifier.testTag("bot_row_menu_edit_${bot.id}"),
            )
        }
        DropdownMenuItem(
            text = { Text(localizedString(actions.pinVerb)) },
            enabled = actions.mayEdit,
            onClick = { onWrite(BotRosterActions.setPinned(bot, pinned = !bot.pinned)) },
            modifier = Modifier.testTag("bot_row_menu_pin_${bot.id}"),
        )
        DropdownMenuItem(
            text = { Text(localizedString(actions.hideVerb)) },
            enabled = actions.mayEdit,
            onClick = { onWrite(BotRosterActions.setHidden(bot, hidden = !bot.hidden)) },
            modifier = Modifier.testTag("bot_row_menu_hide_${bot.id}"),
        )
        // Move to Section: every named section (the bot's own inert), then
        // New Section..., and Remove only while filed (iOS `:645-671`).
        Box {
            DropdownMenuItem(
                text = { Text(localizedString("Move to Section")) },
                enabled = actions.mayEdit,
                onClick = { sectionMenuOpen = true },
                modifier = Modifier.testTag("bot_row_menu_section_${bot.id}"),
            )
            DropdownMenu(
                expanded = sectionMenuOpen,
                onDismissRequest = { sectionMenuOpen = false },
            ) {
                actions.sections.forEach { section ->
                    val own = section.id == bot.sectionId && bot.sectionName != null
                    DropdownMenuItem(
                        // A Desktop name is the user's own text, never a catalog key.
                        text = { Text(section.name) },
                        enabled = actions.mayEdit && !own,
                        onClick = {
                            sectionMenuOpen = false
                            BotRosterActions.moveToSection(bot, section)?.let(onWrite)
                        },
                        modifier = Modifier.testTag("bot_row_menu_section_${section.id}_${bot.id}"),
                    )
                }
                if (actions.sections.isNotEmpty()) {
                    HorizontalDivider()
                }
                DropdownMenuItem(
                    text = { Text(localizedString("New Section...")) },
                    enabled = actions.mayEdit,
                    onClick = {
                        sectionMenuOpen = false
                        onNewSection()
                    },
                    modifier = Modifier.testTag("bot_row_menu_new_section_${bot.id}"),
                )
                if (actions.filed) {
                    DropdownMenuItem(
                        text = { Text(localizedString("Remove from Section")) },
                        enabled = actions.mayEdit,
                        onClick = { onWrite(BotRosterActions.removeFromSection(bot)) },
                        modifier = Modifier.testTag("bot_row_menu_remove_section_${bot.id}"),
                    )
                }
            }
        }
        DropdownMenuItem(
            text = { Text(localizedString("Duplicate")) },
            enabled = actions.mayEdit,
            onClick = onDuplicate,
            modifier = Modifier.testTag("bot_row_menu_duplicate_${bot.id}"),
        )
        if (deleteAvailable && actions.mayDelete) {
            DropdownMenuItem(
                text = {
                    Text(
                        localizedString("Delete"),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = onDelete,
                modifier = Modifier.testTag("bot_row_menu_delete_${bot.id}"),
            )
        }
    }
}

/** Desktop's section id format (`BotInbox.swift:596-601`). */
private fun newSectionId(): String {
    val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
    val millis = System.currentTimeMillis().toString(36)
    val suffix = buildString(5) {
        repeat(5) { append(alphabet[kotlin.random.Random.nextInt(alphabet.length)]) }
    }
    return "sec-$millis-$suffix"
}

/**
 * The roster row's swipes (iOS `BotsInboxView.swift:397-435`): leading
 * Pin/Unpin, trailing Hide/Unhide then Delete — Hide sits at the edge and
 * Delete behind it, so the first thing a short swipe reaches is the
 * reversible one. Never full-swipe: Delete confirms and Pin is a server
 * write, so nothing fires from a flick. Android has no swipe-actions
 * primitive, so this is the same draggable-translation pattern
 * `SessionSwipeContainer` uses, extended to both edges.
 *
 * Disabled while the bot may not be edited (no gateway, or a write for it
 * is already in flight), exactly where iOS disables its buttons.
 */
@Composable
private fun BotRowSwipeContainer(
    bot: BotSummary,
    actions: BotRowActions,
    canSwipe: Boolean,
    deleteAvailable: Boolean,
    onPinToggle: () -> Unit,
    onHideToggle: () -> Unit,
    onDeleteRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    val enabled = canSwipe && actions.mayEdit
    val revealWidthPx = with(LocalDensity.current) { 168.dp.toPx() }
    val viewConfiguration = LocalViewConfiguration.current
    val swipeViewConfiguration = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            override val touchSlop: Float = viewConfiguration.touchSlop * 0.55f
        }
    }
    var offsetPx by remember(bot.id) { mutableFloatStateOf(0f) }

    LaunchedEffect(enabled) {
        if (!enabled) offsetPx = 0f
    }

    CompositionLocalProvider(LocalViewConfiguration provides swipeViewConfiguration) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (offsetPx > 0.5f) {
                Row(
                    modifier = Modifier.matchParentSize(),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BotSwipeAction(
                        label = localizedString(actions.pinVerb),
                        color = Color(0xFFFF9500),
                        testTag = "bot_swipe_pin_${bot.id}",
                        onClick = {
                            offsetPx = 0f
                            onPinToggle()
                        },
                    )
                }
            }
            if (offsetPx < -0.5f) {
                Row(
                    modifier = Modifier.matchParentSize(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (deleteAvailable && actions.mayDelete) {
                        BotSwipeAction(
                            label = localizedString("Delete"),
                            color = Color(0xFFFF3B30),
                            testTag = "bot_swipe_delete_${bot.id}",
                            onClick = {
                                offsetPx = 0f
                                onDeleteRequest()
                            },
                        )
                    }
                    BotSwipeAction(
                        label = if (bot.hidden) localizedString("Unhide") else localizedString("Hide"),
                        color = Color(0xFF8E8E93),
                        testTag = "bot_swipe_hide_${bot.id}",
                        onClick = {
                            offsetPx = 0f
                            onHideToggle()
                        },
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationX = offsetPx }
                    .draggable(
                        enabled = enabled,
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            offsetPx = (offsetPx + delta).coerceIn(-revealWidthPx, revealWidthPx)
                        },
                        onDragStopped = { velocity ->
                            val targetOffset = when {
                                velocity < -250f -> -revealWidthPx
                                velocity > 250f -> revealWidthPx
                                offsetPx <= -revealWidthPx * 0.18f -> -revealWidthPx
                                offsetPx >= revealWidthPx * 0.18f -> revealWidthPx
                                else -> 0f
                            }
                            animate(
                                initialValue = offsetPx,
                                targetValue = targetOffset,
                                initialVelocity = velocity,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            ) { value, _ ->
                                offsetPx = value
                            }
                        },
                    ),
            ) {
                content()
            }
        }
    }
}

/** One swipe-revealed action: a coloured circle over its label (iOS tinted button). */
@Composable
private fun BotSwipeAction(
    label: String,
    color: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(84.dp)
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(color)
                .testTag("${testTag}_circle"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label.take(1),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
        )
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

/**
 * One bot chat message hit in the Bots search (iOS `botChatResult`, `BotSearchView.swift:207-228`):
 * the bot's face, "You to X" or "X to you", the highlighted snippet and its trailing "Message"
 * role label. A tap opens that bot's chat.
 */
@Composable
private fun BotMessageHitRow(
    bot: BotSummary,
    hit: BotChatHit,
    avatar: BotAvatarStore.Avatar?,
    query: String,
    onOpen: () -> Unit,
) {
    val title = if (hit.isFromUser == true) {
        localizedString("You to %@", bot.name)
    } else {
        localizedString("%@ to you", bot.name)
    }
    val excerpt = hit.snippet?.let { SessionSearchExcerpt.fromHermesSnippet(it, query) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 10.dp)
            .testTag("bot_message_hit_${bot.id}"),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotAvatarTile(bot = bot, avatar = avatar)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    localizedString("Message"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (excerpt != null) {
                Text(
                    buildAnnotatedString {
                        excerpt.highlighted.forEach { span ->
                            if (span.isMatch) {
                                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) }
                            } else {
                                append(span.text)
                            }
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * One saved room message hit (iOS `BotSearchView.roomMessageResult`, `BotSearchView.swift:230-247`):
 * the room's name and the message's sender (or bot) as the title, the excerpt with the matched
 * query bolded, and the `Message` tag on the right. Tapping opens the room.
 */
@Composable
private fun BotRoomMessageHitRow(
    hit: BotHistoryHit,
    room: BotGroupRoom,
    query: String,
    onOpen: () -> Unit,
) {
    val title = listOfNotNull(room.name, hit.message.sender).joinToString(" · ")
    val excerpt = SessionSearchExcerpt.fromText(hit.excerpt, query)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 10.dp)
            .testTag("bot_room_message_hit_${hit.snapshot.roomId}_${hit.message.id}"),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    localizedString("Message"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                buildAnnotatedString {
                    excerpt.highlighted.forEach { span ->
                        if (span.isMatch) {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) }
                        } else {
                            append(span.text)
                        }
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The live run status on a row or tile (iOS `BotLiveStatusLabel`, `BotsInboxView.swift:893-905`):
 * "Working" in the working tint, "Waiting for you" in the approval tint, both greyed and read as
 * "Last known: …" once the last read failed after a good one.
 */
@Composable
private fun BotLiveStatusLabel(status: HermesLiveStatus, isStale: Boolean) {
    val word = when (status) {
        HermesLiveStatus.Working -> localizedString("Working")
        HermesLiveStatus.Waiting -> localizedString("Waiting for you")
    }
    val dark = isSystemInDarkTheme()
    val tint = when (status) {
        HermesLiveStatus.Working ->
            if (dark) HermexColors.AttentionWorkingDark else HermexColors.AttentionWorkingLight

        HermesLiveStatus.Waiting ->
            if (dark) HermexColors.AttentionApprovalDark else HermexColors.AttentionApprovalLight
    }
    val spoken = if (isStale) localizedString("Last known: %@", word) else word
    Text(
        word,
        modifier = Modifier.semantics { contentDescription = spoken },
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = if (isStale) MaterialTheme.colorScheme.onSurfaceVariant else tint,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** iOS pins up to three tiles per row so one or two sit centered and more wrap. */
private const val PinnedColumns = 3
private val HeroTileSize = 84.dp