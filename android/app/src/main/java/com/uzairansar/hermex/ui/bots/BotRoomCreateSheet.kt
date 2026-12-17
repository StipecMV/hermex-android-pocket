package com.uzairansar.hermex.ui.bots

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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexIconButton
import kotlinx.coroutines.launch

/**
 * The New Group Chat sheet (iOS `BotRoomCreateView`, `BotRoomCreateView.swift`, #390): pick two to
 * six bots, then name the group and create it. iOS shows it as a navigation-stack sheet; Android
 * shows the same two steps in a full-screen dialog.
 *
 * The sheet owns the screen lifecycle around [BotRoomCreator]: a close or a background drops the
 * creator's socket (`creator.suspend()`), and a landed room goes straight to [onCreated].
 */
@Composable
fun BotRoomCreateSheet(
    creator: BotRoomCreator,
    avatars: Map<String, BotAvatarStore.Avatar>,
    onCreated: (BotGroupRoom) -> Unit,
    onDismiss: () -> Unit,
) {
    val state by creator.state.collectAsState()
    var naming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // iOS `.onChange(of: creator.created)`: hand the room back and close the sheet.
    LaunchedEffect(state.created) {
        val room = state.created ?: return@LaunchedEffect
        onCreated(room)
        onDismiss()
    }
    DisposableEffect(creator) {
        onDispose { creator.suspend() }
    }

    Dialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val backIcon = naming && !state.locked
                    HermexIconButton(
                        label = if (backIcon) localizedString("Back") else localizedString("Cancel"),
                        symbol = if (backIcon) "<" else "x",
                        onClick = { if (backIcon) naming = false else if (!state.busy) onDismiss() },
                        modifier = Modifier.testTag("room_create_cancel"),
                        tonalContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    )
                    Text(
                        localizedString("New Group Chat"),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!naming) {
                        TextButton(
                            onClick = { naming = true },
                            enabled = state.mayContinue,
                            modifier = Modifier.testTag("room_create_next"),
                        ) { Text(localizedString("Next")) }
                    }
                }
                if (naming) {
                    NameStep(
                        state = state,
                        avatars = avatars,
                        onNameChange = creator::setName,
                        onBack = { naming = false },
                        onCreate = { scope.launch { creator.create() } },
                    )
                } else {
                    MembersStep(
                        state = state,
                        avatars = avatars,
                        onQueryChange = creator::setQuery,
                        onSelect = creator::select,
                        onRemove = creator::remove,
                    )
                }
            }
        }
    }
}

@Composable
private fun MembersStep(
    state: BotRoomCreator.State,
    avatars: Map<String, BotAvatarStore.Avatar>,
    onQueryChange: (String) -> Unit,
    onSelect: (BotSummary) -> Unit,
    onRemove: (BotSummary) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("room_create_members"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "room_create_to") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    localizedString("To:"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.selected.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.selected.forEach { bot ->
                            SelectedBotChip(
                                bot = bot,
                                avatar = avatars[bot.id],
                                onRemove = { onRemove(bot) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth().testTag("room_create_query"),
                    label = { Text(localizedString("Find group members")) },
                    placeholder = { Text(localizedString("Add another")) },
                    singleLine = true,
                )
            }
        }
        item(key = "room_create_footer") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (state.selected.size == 6) {
                        localizedString("Groups can have up to six members.")
                    } else {
                        localizedString("Choose two to six bots.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.leavesOutBots) {
                    Text(
                        localizedString("Some bots can’t join group chats on this Hermes, so they aren’t listed."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.message?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        if (state.tooFewToSeat) {
            item(key = "room_create_too_few") {
                Text(
                    localizedString("Fewer than two bots can join group chats on this Hermes."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(items = state.remaining, key = { "room_create_bot_${it.id}" }) { bot ->
            TextButton(
                onClick = { onSelect(bot) },
                enabled = state.selected.size < 6,
                modifier = Modifier.fillMaxWidth().testTag("room_create_bot_${bot.id}"),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BotAvatarTile(bot = bot, avatar = avatars[bot.id], size = 36.dp)
                    Text(
                        bot.name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedBotChip(
    bot: BotSummary,
    avatar: BotAvatarStore.Avatar?,
    onRemove: () -> Unit,
) {
    val glyph = "\u2715"
    TextButton(
        onClick = onRemove,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        modifier = Modifier.testTag("room_create_selected_${bot.id}"),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BotAvatarTile(bot = bot, avatar = avatar, size = 24.dp)
            Text(bot.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Text(glyph, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NameStep(
    state: BotRoomCreator.State,
    avatars: Map<String, BotAvatarStore.Avatar>,
    onNameChange: (String) -> Unit,
    onBack: () -> Unit,
    onCreate: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("room_create_name_step"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "room_create_avatars") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.selected.take(6).forEach { bot ->
                    Box(Modifier.padding(horizontal = 2.dp)) {
                        BotAvatarTile(bot = bot, avatar = avatars[bot.id], size = 56.dp)
                    }
                }
            }
        }
        item(key = "room_create_name") {
            OutlinedTextField(
                value = state.name,
                onValueChange = onNameChange,
                enabled = !state.locked,
                singleLine = true,
                textStyle = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center),
                label = { Text(localizedString("Group name")) },
                modifier = Modifier.fillMaxWidth().testTag("room_create_name_field"),
            )
        }
        if (state.name.trim().isNotEmpty() && !BotRoomRPC.validName(state.name)) {
            item(key = "room_create_name_invalid") {
                Text(
                    localizedString("Enter a name of up to 200 characters."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state.message?.let { message ->
            item(key = "room_create_message") {
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item(key = "room_create_button") {
            Button(
                onClick = onCreate,
                enabled = state.mayCreate,
                modifier = Modifier.fillMaxWidth().testTag("room_create_submit"),
            ) {
                Text(
                    when {
                        state.busy -> localizedString("Creating…")
                        state.locked -> localizedString("Try Again")
                        else -> localizedString("Create")
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
