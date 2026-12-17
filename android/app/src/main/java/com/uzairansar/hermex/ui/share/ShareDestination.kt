package com.uzairansar.hermex.ui.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.R
import com.uzairansar.hermex.core.model.HermesReferences
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.data.share.SharedDraft
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.ui.bots.BotGroupRoom
import com.uzairansar.hermex.ui.bots.BotRoomCapabilities
import com.uzairansar.hermex.ui.bots.BotSummary
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat

/** Where a pending share can land (iOS `HermesShareDestination`). */
internal sealed interface ShareDestination {
    data object NewSession : ShareDestination
    data class Session(val session: SessionSummary) : ShareDestination
    data class BotChat(val bot: BotSummary) : ShareDestination
    data class Room(val room: BotGroupRoom) : ShareDestination
}

/**
 * The pure half of the Share To sheet (iOS `HermesShareDestinationSheet`): which rows are
 * offered, how search narrows them, and when a room can take the share. Sessions and Bot Chats
 * reuse the draft handoff; rooms carry text only because `groups.send` has no files.
 */
internal object ShareDestinationPolicy {
    const val INITIAL_SESSION_LIMIT = 5
    const val SESSION_PAGE_SIZE = 10

    fun hermesTitle(title: String?): String? = HermesReferences.title(title)

    fun matches(title: String?, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        val candidate = title?.trim().orEmpty()
        return candidate.contains(trimmed, ignoreCase = true)
    }

    fun eligibleSessions(sessions: List<SessionSummary>): List<SessionSummary> =
        sessions
            .filter { session ->
                val hermes = session.hermes ?: return@filter false
                !hermes.isBotChat &&
                    session.archived != true &&
                    !session.sessionId.isNullOrBlank() &&
                    !session.isCronSession &&
                    !session.isSessionReadOnly
            }
            .sortedWith(
                compareByDescending<SessionSummary> {
                    it.lastMessageAt ?: it.updatedAt ?: it.createdAt ?: 0.0
                }.thenBy { it.sessionId.orEmpty() },
            )

    fun matchingSessions(sessions: List<SessionSummary>, query: String): List<SessionSummary> =
        sessions.filter { matches(hermesTitle(it.title), query) }

    fun visibleSessions(
        matching: List<SessionSummary>,
        query: String,
        limit: Int,
    ): List<SessionSummary> =
        if (query.trim().isEmpty()) matching.take(limit.coerceAtLeast(0)) else matching

    fun matchingBots(bots: List<BotSummary>, query: String): List<BotSummary> =
        bots.filter { !it.hidden && matches(it.name, query) }

    fun matchingRooms(
        rooms: List<BotGroupRoom>,
        capabilities: BotRoomCapabilities,
        query: String,
    ): List<BotGroupRoom> {
        if (!capabilities.enabled || !capabilities.methods.contains(HermesMethod.GroupsSend)) {
            return emptyList()
        }
        return rooms.filter { room ->
            !room.disbanded &&
                !room.isForeign(capabilities.authority) &&
                matches(room.name, query)
        }
    }

    fun roomsTakeShare(hasAttachments: Boolean): Boolean = !hasAttachments

    fun roomText(draftText: String): String = draftText.trim()
}

private val SessionSummary.isCronSession: Boolean
    get() {
        if (sessionId?.trim()?.startsWith("cron_", ignoreCase = true) == true) return true
        return listOfNotNull(sessionSource, sourceTag, rawSource, sourceLabel)
            .map(String::trim)
            .any { source -> source.contains("cron", ignoreCase = true) }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareDestinationSheet(
    draft: SharedDraft,
    sessions: List<SessionSummary>,
    bots: List<BotSummary>,
    rooms: List<BotGroupRoom>,
    roomCapabilities: BotRoomCapabilities,
    onPick: (ShareDestination) -> Unit,
    onCancel: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var query by rememberSaveable { mutableStateOf("") }
    var sessionLimit by rememberSaveable { mutableIntStateOf(ShareDestinationPolicy.INITIAL_SESSION_LIMIT) }
    val matchingSessions = ShareDestinationPolicy.matchingSessions(sessions, query)
    val shownSessions = ShareDestinationPolicy.visibleSessions(matchingSessions, query, sessionLimit)
    val matchingBots = ShareDestinationPolicy.matchingBots(bots, query)
    val matchingRooms = ShareDestinationPolicy.matchingRooms(rooms, roomCapabilities, query)
    val roomsTakeShare = ShareDestinationPolicy.roomsTakeShare(draft.attachments.isNotEmpty())

    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState,
        modifier = Modifier.testTag("share_destination_sheet"),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = localizedString("Share To"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancel) { Text(localizedString("Cancel")) }
                }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text(localizedString("Search")) },
                )
            }
            if (query.isEmpty()) {
                item(key = "preview") {
                    SharePreview(draft)
                }
                item(key = "new_session") {
                    ShareDestinationRow(
                        title = localizedString("New Session"),
                        iconRes = R.drawable.ic_hermex_square_and_pencil,
                        iconTint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("share_destination_new_session"),
                        onClick = { onPick(ShareDestination.NewSession) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (matchingSessions.isNotEmpty()) {
                item(key = "sessions_header") {
                    ShareSectionHeader(localizedString("Sessions"))
                }
                items(shownSessions, key = { "session_${it.stableId}" }) { session ->
                    ShareDestinationRow(
                        title = ShareDestinationPolicy.hermesTitle(session.title)
                            ?: localizedString("Untitled Session"),
                        iconRes = R.drawable.ic_hermex_chat_bubbles,
                        modifier = Modifier.testTag("share_destination_session_${session.stableId}"),
                        onClick = { onPick(ShareDestination.Session(session)) },
                    )
                }
                if (shownSessions.size < matchingSessions.size) {
                    item(key = "show_more") {
                        TextButton(
                            onClick = {
                                sessionLimit += ShareDestinationPolicy.SESSION_PAGE_SIZE
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(localizedString("Show more"))
                        }
                    }
                }
            }
            if (matchingBots.isNotEmpty()) {
                item(key = "bots_header") {
                    ShareSectionHeader(localizedString("Bots"))
                }
                items(matchingBots, key = { "bot_${it.id}" }) { bot ->
                    ShareDestinationRow(
                        title = bot.name,
                        iconRes = R.drawable.ic_hermex_user,
                        modifier = Modifier.testTag("share_destination_bot_${bot.id}"),
                        onClick = { onPick(ShareDestination.BotChat(bot)) },
                    )
                }
            }
            if (matchingRooms.isNotEmpty()) {
                item(key = "rooms_header") {
                    ShareSectionHeader(localizedString("Groups"))
                }
                items(matchingRooms, key = { "room_${it.id}" }) { room ->
                    ShareDestinationRow(
                        title = room.name,
                        detail = if (roomsTakeShare) null else localizedString("Text only"),
                        iconRes = R.drawable.ic_hermex_people,
                        enabled = roomsTakeShare,
                        modifier = Modifier.testTag("share_destination_room_${room.id}"),
                        onClick = { onPick(ShareDestination.Room(room)) },
                    )
                }
            }
            item(key = "bottom_space") {
                androidx.compose.foundation.layout.Spacer(Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
private fun SharePreview(draft: SharedDraft) {
    val firstLine = draft.text.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
    val count = draft.attachments.size
    if (firstLine == null && count == 0) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (firstLine != null) {
            Text(
                text = firstLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (count > 0) {
            Text(
                text = localizedStringFormat("%@ added", count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ShareSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun ShareDestinationRow(
    title: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = if (enabled) iconTint else iconTint.copy(alpha = 0.45f),
            modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
