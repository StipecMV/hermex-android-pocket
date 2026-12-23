package com.uzairansar.hermex.ui.bots

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.HapticFeedbackConstants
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexCardShape
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.LocalHermexHapticsEnabled
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/**
 * A group room's screen (iOS `BotRoomView` + `BotRoomComposerView`, 2.5.0 #1870): one flat
 * chronological timeline, the member strip in the header, Reply on any eligible message,
 * the composer with its reply chip and Send/Stop action, the status pill and one card per
 * pending action. A foreign-authority room is read-only — the "Managed by another Hermes"
 * line replaces the composer exactly as iOS's `showsComposer` false does (`BotRoomReader:241`).
 *
 * The pill follows `BotComposerPill.room` (`BotRoomComposerView.swift:164-181`): an error
 * first, then Update sign-in, Reconnect, Retry send, then Waiting for your answer / Waiting
 * on Hermes Desktop while blocked. Errors dismiss by tap and clear when the reader goes busy.
 * Scrolling keeps iOS's follow-latest policy in its simplest faithful form: new content
 * scrolls to the bottom unless the user has scrolled up and away (the `FollowsLatest` latch).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BotRoomScreen(
    reader: BotRoomReader,
    onBack: () -> Unit,
) {
    val state by reader.state.collectAsState()
    val current = state ?: return
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var dismissedErrors by remember { mutableStateOf(emptySet<String>()) }
    var confirmingDiscard by remember { mutableStateOf<BotRoomAction?>(null) }
    var showsGroupOptions by remember { mutableStateOf(false) }
    var confirmingDisband by remember { mutableStateOf(false) }

    LaunchedEffect(current.events.size, current.status.actions.size) {
        // Follow the latest while the user is at (or near) the bottom; iOS's latch keeps
        // a scrolled-up reader where they are.
        val lastIndex = listState.layoutInfo.totalItemsCount - 1
        if (lastIndex >= 0 && (listState.firstVisibleItemIndex >= lastIndex - 2)) {
            listState.animateScrollToItem(lastIndex)
        }
    }
    LaunchedEffect(current.busy) {
        if (current.busy) dismissedErrors = emptySet()
    }
    LaunchedEffect(current.commandMessage, current.errorMessage) {
        val texts = listOfNotNull(current.commandMessage, current.errorMessage)
        dismissedErrors = dismissedErrors.intersect(texts.toSet())
    }

    val errorText = listOfNotNull(current.commandMessage, current.errorMessage)
        .firstOrNull { it !in dismissedErrors }
    val pill = BotRoomPill.of(
        link = current.link,
        blocked = current.status.blocked,
        hasActions = current.status.actions.isNotEmpty(),
        mayRetry = current.mayResend,
        needsSignIn = current.needsSignIn,
        errorText = errorText,
    )

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().testTag("bot_room_screen")) {
        // Header: back, member strip + room name (iOS toolbar, `BotRoomView.swift:164-179`).
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            HermexIconButton(
                label = localizedString("Back"),
                symbol = "<",
                onClick = onBack,
            )
            BotRoomMemberStrip(room = current.room)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    current.room.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // The room's profile options (iOS `BotRoomProfileView`): rename and disband for the
            // room's owner, gated by the host's `groups.rename` / `groups.disband` methods.
            if (current.showsRename || current.showsDisband) {
                HermexIconButton(
                    label = localizedString("Group options"),
                    symbol = "\u22ef",
                    onClick = { showsGroupOptions = true },
                    modifier = Modifier.testTag("room_group_options"),
                    tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                )
            }
        }
        if (showsGroupOptions) {
            GroupOptionsDialog(
                state = current,
                onRename = { name ->
                    showsGroupOptions = false
                    scope.launch { reader.rename(name) }
                },
                onRequestDisband = {
                    showsGroupOptions = false
                    confirmingDisband = true
                },
                onDismiss = { showsGroupOptions = false },
            )
        }
        if (confirmingDisband) {
            AlertDialog(
                onDismissRequest = { confirmingDisband = false },
                title = { Text(localizedString("Disband this group?")) },
                text = {
                    Text(
                        localizedString(
                            "The room and its history will be removed from every device. All bots in it will stop. The room cannot be restored.",
                        ),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmingDisband = false
                            scope.launch { reader.disband() }
                        },
                        enabled = current.mayDisband,
                        modifier = Modifier.testTag("room_disband_confirm"),
                    ) { Text(localizedString("Disband Group"), color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingDisband = false }) { Text(localizedString("Cancel")) }
                },
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (current.hasEarlier || current.loadingEarlier) {
                item(key = "room_load_earlier_top") {
                    TextButton(
                        onClick = { scope.launch { reader.loadEarlier() } },
                        enabled = current.link == BotRoomReader.Link.Live && !current.loadingEarlier,
                        modifier = Modifier.testTag("room_load_earlier"),
                    ) { Text(localizedString("Load earlier")) }
                }
            }
            if (current.foreignAuthority) {
                item(key = "room_foreign") {
                    Text(
                        localizedString("Managed by another Hermes"),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(current.events, key = { "room_event_${it.seq}" }) { event ->
                BotRoomEventRow(
                    event = event,
                    room = current.room,
                    offersReply = reader.offersReply(event),
                    onReply = { reader.reply(event) },
                )
            }
            if (current.showsWelcome) {
                item(key = "room_welcome") {
                    BotRoomWelcome(room = current.room, showsPrompt = current.showsComposer)
                }
            }
            items(current.status.actions, key = { "room_action_${it.hashCode()}" }) { action ->
                BotRoomActionCard(
                    reader = reader,
                    state = current,
                    action = action,
                    onConfirmDiscard = { confirmingDiscard = it },
                )
            }
        }

        if (pill != null) {
            BotRoomPillView(
                pill = pill,
                onReconnect = { scope.launch { reader.open(current.room, java.util.UUID.randomUUID()) } },
                onDismissError = { errorText?.let { dismissedErrors = dismissedErrors + it } },
                onRetrySend = { scope.launch { reader.send(retry = true) } },
                onShowRequest = {
                    scope.launch {
                        val last = listState.layoutInfo.totalItemsCount - 1
                        if (last >= 0) listState.animateScrollToItem(last)
                    }
                },
            )
        }

        if (current.showsComposer) {
            BotRoomComposer(
                reader = reader,
                state = current,
                onSend = { scope.launch { reader.send() } },
                onStop = { scope.launch { reader.stop() } },
            )
        }
    }

    confirmingDiscard?.let { confirmed ->
        AlertDialog(
            onDismissRequest = { confirmingDiscard = null },
            title = { Text(localizedString("Discard this reply?")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDiscard = null
                        scope.launch { reader.act(confirmed) }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text(localizedString("Discard")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDiscard = null }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }

}

/** The pill above a room's composer, highest priority first (`BotComposerPill.room`). */
internal sealed interface BotRoomPill {
    data class Request(val text: String) : BotRoomPill
    data class Notice(val text: String) : BotRoomPill
    data class Error(val text: String) : BotRoomPill
    data object Reconnect : BotRoomPill
    data object UpdateSignIn : BotRoomPill
    data object RetrySend : BotRoomPill

    companion object {
        fun of(
            link: BotRoomReader.Link,
            blocked: Boolean,
            hasActions: Boolean,
            mayRetry: Boolean,
            needsSignIn: Boolean = false,
            errorText: String?,
        ): BotRoomPill? {
            if (errorText != null) return Error(errorText)
            if (needsSignIn) return UpdateSignIn
            if (link == BotRoomReader.Link.Stopped) return Reconnect
            if (mayRetry) return RetrySend
            if (link == BotRoomReader.Link.Live && blocked) {
                return if (hasActions) {
                    Request("Waiting for your answer")
                } else {
                    Notice("Waiting on Hermes Desktop")
                }
            }
            return null
        }
    }
}

@Composable
private fun BotRoomPillView(
    pill: BotRoomPill,
    onReconnect: () -> Unit,
    onDismissError: () -> Unit,
    onRetrySend: () -> Unit,
    onShowRequest: () -> Unit,
) {
    val (label, phrasing) = when (pill) {
        is BotRoomPill.Request -> pill.text to "request"
        is BotRoomPill.Notice -> pill.text to "notice"
        is BotRoomPill.Error -> pill.text to "error"
        BotRoomPill.Reconnect -> "Reconnect" to "reconnect"
        BotRoomPill.UpdateSignIn -> "Update sign-in" to "update_sign_in"
        BotRoomPill.RetrySend -> "Retry send" to "retry_send"
    }
    Surface(
        modifier = Modifier
            .padding(horizontal = 24.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clickable(enabled = pill is BotRoomPill.Error || pill is BotRoomPill.Request) {
                when (pill) {
                    is BotRoomPill.Error -> onDismissError()
                    is BotRoomPill.Request -> onShowRequest()
                    else -> Unit
                }
            }
            .testTag("room_pill_$phrasing"),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                localizedString(label),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 3,
            )
            if (pill is BotRoomPill.Reconnect) {
                TextButton(onClick = onReconnect, modifier = Modifier.testTag("room_pill_reconnect_button")) {
                    Text(localizedString("Reconnect"))
                }
            }
            if (pill is BotRoomPill.RetrySend) {
                TextButton(onClick = onRetrySend, modifier = Modifier.testTag("room_pill_retry_button")) {
                    Text(localizedString("Retry send"))
                }
            }
        }
    }
}

/** The header strip: the first three members' initial tiles, overlapping (`BotRoomAvatars`). */
@Composable
private fun BotRoomMemberStrip(room: BotGroupRoom) {
    Row(
        modifier = Modifier.testTag("room_member_strip"),
        horizontalArrangement = Arrangement.spacedBy((-10).dp),
    ) {
        val shown = room.members.take(3)
        if (shown.isEmpty()) {
            MemberInitialTile(name = "?", size = 30)
        } else {
            shown.forEach { member -> MemberInitialTile(name = member.name, size = 30) }
        }
    }
}

@Composable
private fun MemberInitialTile(name: String, size: Int) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.firstOrNull()?.uppercaseChar()?.toString().orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A new room opens on its members (`BotRoomWelcomeView`): every face and name, then the invitation. */
@Composable
private fun BotRoomWelcome(room: BotGroupRoom, showsPrompt: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("room_welcome"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        room.members.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { member ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MemberInitialTile(name = member.name, size = 44)
                        Text(
                            member.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        if (showsPrompt) {
            Text(
                localizedString("Say something to the group"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun BotRoomEventRow(
    event: BotRoomEvent,
    room: BotGroupRoom,
    offersReply: Boolean,
    onReply: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val hapticsEnabled = LocalHermexHapticsEnabled.current
    var replyMenuOpen by remember { mutableStateOf(false) }
    val messageText = event.payload.text("text").orEmpty()
    val menuActions = BotMessageActions.items(messageText, offersReply)
    val openReplyMenu: (() -> Unit)? = if (menuActions.isNotEmpty()) {
        { replyMenuOpen = true }
    } else {
        null
    }
    val longClickLabel: String? = when {
        offersReply -> localizedString("Reply")
        menuActions.isNotEmpty() -> localizedString("Copy")
        else -> null
    }
    val copyMessage: () -> Unit = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Hermex message", messageText))
        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    Box {
        when (event.kind) {
            BotRoomEvent.KIND_MESSAGE_USER -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        modifier = Modifier.combinedClickable(
                            onClick = {},
                            onLongClickLabel = longClickLabel,
                            onLongClick = openReplyMenu,
                        ),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            event.payload.text("text").orEmpty(),
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    event.timestamp?.let { ts ->
                        if (ts > 0) {
                            Text(
                                shortTime(ts),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            BotRoomEvent.KIND_MESSAGE_MEMBER -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        MemberInitialTile(
                            name = event.memberIn(room)?.name ?: event.sender(room) ?: localizedString("Bot"),
                            size = 26,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                event.sender(room) ?: localizedString("Bot"),
                                modifier = Modifier.combinedClickable(
                                    onClick = {},
                                    onLongClickLabel = longClickLabel,
                                    onLongClick = openReplyMenu,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Surface(
                                modifier = Modifier.combinedClickable(
                                    onClick = {},
                                    onLongClickLabel = longClickLabel,
                                    onLongClick = openReplyMenu,
                                ),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                            ) {
                                Text(
                                    event.payload.text("text").orEmpty(),
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    event.timestamp?.let { ts ->
                        if (ts > 0) {
                            Text(
                                shortTime(ts),
                                modifier = Modifier.padding(start = 34.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            else -> {
                val system = event.systemText()
                if (system != null) {
                    Text(
                        if (system.argument != null) {
                            localizedStringFormat(system.template, system.argument)
                        } else {
                            localizedString(system.template)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (menuActions.isNotEmpty()) {
            DropdownMenu(expanded = replyMenuOpen, onDismissRequest = { replyMenuOpen = false }) {
                menuActions.forEach { action ->
                    DropdownMenuItem(
                        text = { Text(localizedString(action.title)) },
                        onClick = {
                            replyMenuOpen = false
                            when (action.kind) {
                                BotMessageActionKind.Reply -> onReply()
                                BotMessageActionKind.Copy -> copyMessage()
                            }
                        },
                        modifier = Modifier.testTag(
                            when (action.kind) {
                                BotMessageActionKind.Reply -> "room_reply_menu_item"
                                BotMessageActionKind.Copy -> "room_copy_menu_item"
                            },
                        ),
                    )
                }
            }
        }
    }
}

/**
 * One pending action (`BotRoomActionCard`): an approval reuses [BotPendingRequestCard]
 * exactly as iOS does; retry is a button; discard explains itself and asks at the screen
 * level (the confirmed action is kept apart from this card, which a poll may re-key).
 */
@Composable
private fun BotRoomActionCard(
    reader: BotRoomReader,
    state: BotRoomReader.State,
    action: BotRoomAction,
    onConfirmDiscard: (BotRoomAction) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val member = state.room.members.firstOrNull { it.id == action.id.member }
    val identity = listOfNotNull(member?.name, state.room.name).joinToString(" · ")
    val approval = action.approval
    if (approval != null) {
        BotPendingRequestCard(
            request = BotPendingRequest.Approval(approval),
            identity = identity,
            isEnabled = state.mayAct(action),
            canStop = state.mayStop,
            isAnswering = state.busy && action.id in state.inactiveActions,
            resolution = null,
            onApprove = { choice -> scope.launch { reader.act(action, choice) } },
            onAnswer = {},
            onSkip = {},
            onCredential = {},
            onStop = { scope.launch { reader.stop() } },
        )
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("room_action_card"),
            shape = HermexCardShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    identity,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    action.isRetry -> {
                        Button(
                            onClick = { scope.launch { reader.act(action) } },
                            enabled = state.mayAct(action),
                            modifier = Modifier.testTag("room_action_retry"),
                        ) { Text(localizedString("Retry")) }
                    }
                    action.isDiscard -> {
                        Text(
                            localizedString("Hermes restarted while this bot was replying, so its reply is lost."),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedButton(
                            onClick = { onConfirmDiscard(action) },
                            enabled = state.mayAct(action),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            modifier = Modifier.testTag("room_action_discard"),
                        ) { Text(localizedString("Discard")) }
                    }
                    else -> {
                        Text(
                            localizedString("Needs attention. Answer the request in Hermes Desktop on this same connection."),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The room composer (`BotRoomComposerView`): the member editor and, in the action slot,
 * Send or Stop. While any bot works the action is Stop ("Stop every bot in this room");
 * while stopping it reads Stopping...; otherwise Send. Caret `@` mentions complete seated
 * member handles plus `@all`/`@everyone` (`BotRoomMentions`), while the draft itself stays
 * plain text: room sends never append the Bot Chat identification note (iOS
 * `BotRoomMentions`), so the draft goes verbatim.
 */
@Composable
private fun BotRoomComposer(
    reader: BotRoomReader,
    state: BotRoomReader.State,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val stop = state.showsStop
    val enabled = if (stop) state.mayStop else state.maySend
    val draft = state.draft
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(state.replyRequest) {
        if (state.replyRequest > 0) runCatching { focusRequester.requestFocus() }
    }
    // The room composer's caret `@` completion (iOS `BotRoomComposerView`): a seated member's
    // handle or `@all`/`@everyone` replaces the typed trigger, and the draft stays verbatim text
    // — a room send must never append the Bot Chat identification note.
    var field by remember { mutableStateOf(TextFieldValue(draft)) }
    LaunchedEffect(draft) {
        if (field.text != draft) {
            field = field.copy(text = draft, selection = TextRange(draft.length))
        }
    }
    val selection = field.selection
    val mentionTrigger = remember(field.text, selection, state.mayEditDraft) {
        if (!state.mayEditDraft) {
            null
        } else {
            BotMentionTrigger.detect(
                text = field.text,
                caret = selection.start,
                selectionLength = (selection.end - selection.start).coerceAtLeast(0),
            )
        }
    }
    val everyoneName = localizedString("Everyone")
    val mentionCompletions = remember(mentionTrigger?.query, state.room.members, everyoneName) {
        mentionTrigger?.let { trigger ->
            BotRoomMentions.completions(state.room, trigger.query, everyoneName)
        }.orEmpty()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("room_composer"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (mentionTrigger != null && mentionCompletions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("room_mention_autocomplete"),
            ) {
                mentionCompletions.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val completed = mentionTrigger.applying(item.tag, field.text)
                                field = TextFieldValue(completed.draft, TextRange(completed.caret))
                                reader.setDraft(completed.draft)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("room_mention_${item.tag}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "@${item.tag}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = item.profile.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        state.reply?.let { reply ->
            BotRoomReplyChip(
                reply = reply,
                canCancel = state.mayEditDraft,
                onCancel = reader::cancelReply,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = field,
                onValueChange = { next ->
                    field = next
                    reader.setDraft(next.text)
                },
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                enabled = state.mayEditDraft,
                placeholder = {
                    Text(localizedStringFormat("Message %@", state.room.name))
                },
                shape = HermexCardShape,
            )
            if (stop) {
                if (state.awaitingStop || state.status.stopping > 0) {
                    Text(
                        localizedString("Stopping..."),
                        modifier = Modifier.padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Button(
                        onClick = onStop,
                        enabled = enabled,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("room_composer_stop"),
                    ) {
                        Text(localizedString("Stop every bot in this room"))
                    }
                }
            } else {
                Button(
                    onClick = onSend,
                    enabled = enabled,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("room_composer_send"),
                ) {
                    Text(localizedString("Send"))
                }
            }
        }
    }
}

/** The "Replying to" chip above the composer (iOS `BotRoomReplyChip`, #1870). */
@Composable
private fun BotRoomReplyChip(
    reply: BotRoomReader.Reply,
    canCancel: Boolean,
    onCancel: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("room_reply_chip"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(28.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    localizedStringFormat("Replying to %@", reply.name),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    reply.quote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HermexIconButton(
                label = localizedString("Cancel reply"),
                symbol = "\u00d7",
                onClick = onCancel,
                enabled = canCancel,
                tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

private fun shortTime(epochSeconds: Double): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli((epochSeconds * 1000).toLong()))


/**
 * The room's profile options (iOS `BotRoomProfileView`'s rename field and Disband menu, #390):
 * a Group name field with Save name while the host offers `groups.rename`, Disband Group while it
 * offers `groups.disband`, and the room's own refusal text.
 */
@Composable
private fun GroupOptionsDialog(
    state: BotRoomReader.State,
    onRename: (String) -> Unit,
    onRequestDisband: () -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(state.room.name) { mutableStateOf(state.room.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Group options")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.showsRename) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        enabled = state.mayRename,
                        singleLine = true,
                        label = { Text(localizedString("Group name")) },
                        modifier = Modifier.fillMaxWidth().testTag("room_rename_field"),
                    )
                    if (name.trim().isNotEmpty() && !BotRoomRPC.validName(name)) {
                        Text(
                            localizedString("Enter a name of up to 200 characters."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (name != state.room.name) {
                        Button(
                            onClick = { onRename(name) },
                            enabled = state.mayRename && BotRoomRPC.validName(name),
                            modifier = Modifier.testTag("room_rename_save"),
                        ) { Text(localizedString("Save name")) }
                    }
                    state.commandMessage?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (state.finishingStop) {
                    Text(
                        localizedString("Finishing stop\u2026"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.showsDisband) {
                    TextButton(
                        onClick = onRequestDisband,
                        enabled = state.mayDisband,
                        modifier = Modifier.testTag("room_disband"),
                    ) { Text(localizedString("Disband Group"), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(localizedString("Done")) }
        },
    )
}
