package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRooms
import java.util.UUID

/**
 * One group room's screen as the roster opens it (#225 S3): resolve the room the roster row
 * named through S1's `groups.list`, then open its own [BotRoomReader] over its own socket.
 *
 * iOS opens the room from the inbox's already-read [`BotGroupRoom`] (`BotInbox.selection.room`)
 * and the reader dials `groups.capabilities`/`groups.state` itself; the roster here forwards only
 * the id across navigation, so the room is resolved with the same read the roster made
 * ([BotRooms], `BotInbox.refreshRooms`) through [BotRoomEntry]. A room that vanished between the
 * row tap and this read goes back rather than inventing an empty screen, and a host that offers
 * no room socket (a webui) does the same instead of opening a reader that could never connect.
 *
 * The reader lives exactly as long as the route: `open` on entry, `leave` on dispose closes the
 * socket and cancels the poll, as iOS's `BotRoomView`/`BotRoomReader.close` pair does.
 *
 * [history] is the phone-local saved history the reader writes its pages into (#566 S2
 * residual, iOS `BotRoomReader.cache`): the Bots search reads the same store, so a message the
 * user scrolled past stays findable. [restore] is the same store read back: the room's saved
 * transcript replays into the timeline while the socket connects.
 */
@Composable
fun BotRoomRoute(
    roomId: String,
    rooms: BotRooms,
    hostFactory: () -> BotRoomHost?,
    onBack: () -> Unit,
    initialDraft: String? = null,
    history: BotHistoryRecorder? = null,
    restore: BotRoomRestorer? = null,
) {
    var room by remember(roomId) { mutableStateOf<BotGroupRoom?>(null) }
    var resolving by remember(roomId) { mutableStateOf(true) }
    LaunchedEffect(roomId) {
        resolving = true
        room = BotRoomEntry.resolve(rooms.read(), roomId)
        resolving = false
        if (room == null) onBack()
    }

    val current = room
    if (current == null) {
        if (resolving) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
        }
        return
    }

    val hasHost = remember(current.id) { hostFactory() != null }
    if (!hasHost) {
        LaunchedEffect(current.id) { onBack() }
        return
    }

    val scope = rememberCoroutineScope()
    val owner = remember(current.id) { UUID.randomUUID() }
    val reader = remember(current.id) {
        BotRoomReader(
            hostFactory = { requireNotNull(hostFactory()) { "no host socket for a group room" } },
            scope = scope,
            history = history,
            restore = restore,
        )
    }
    LaunchedEffect(reader, current.id) {
        reader.open(current, owner)
        if (!initialDraft.isNullOrBlank()) reader.setDraft(initialDraft)
    }
    DisposableEffect(reader, owner) {
        onDispose { reader.leave(owner) }
    }

    // A confirmed disband closes the room (iOS `onDisbanded`): leave for the roster.
    val readerState by reader.state.collectAsState()
    LaunchedEffect(readerState?.disbanded) {
        if (readerState?.disbanded == true) onBack()
    }

    BotRoomScreen(reader = reader, onBack = onBack)
}
