package com.uzairansar.hermex.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.uzairansar.hermex.data.screen.RfbFrame
import com.uzairansar.hermex.data.screen.ScreenEnvironment
import com.uzairansar.hermex.data.screen.ScreenSession
import com.uzairansar.hermex.data.screen.ScreenSource
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass
import com.uzairansar.hermex.ui.theme.hermexHairline
import kotlinx.coroutines.delay

/** How often the canvas looks for a new picture. One frame is at most 66 ms behind. */
private const val FRAME_POLL_MILLIS = 50L

/**
 * A bot's Screen: the picture, whose control it is, and the way out. Port of iOS
 * `ScreenView` (`Features/Screen/ScreenView.swift`).
 *
 * It stays dumb: [ScreenSession] owns the state, and the session streams only while this is on
 * screen and the app is in the foreground — iOS's `.onAppear`/`.onDisappear`/`scenePhase`
 * (`:52-64`) are the lifecycle events below.
 *
 * Take Over, Hand Back and the force Hand Back are here, and so are the stop and
 * remove-from-this-host actions (`:93-112`); the keyboard and the trackpad are the input
 * slice's, so the picture does not take touches yet.
 */
@Composable
internal fun ScreenRoute(
    environment: ScreenEnvironment,
    onBack: () -> Unit,
) {
    val viewModel: ScreenViewModel = viewModel(
        key = "screen:${environment.serverKey}:${environment.profile}",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ScreenViewModel(environment) as T
        },
    )
    val phase by viewModel.phase.collectAsStateWithLifecycle()
    val control by viewModel.control.collectAsStateWithLifecycle()
    val source by viewModel.source.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val isHostLocked by viewModel.isHostLocked.collectAsStateWithLifecycle()
    val canUnlockHost by viewModel.canUnlockHost.collectAsStateWithLifecycle()

    val frames = viewModel.frames
    var picture by remember { mutableStateOf<RfbFrame?>(null) }
    var isConfirmingForce by remember { mutableStateOf(false) }
    var isConfirmingStop by remember { mutableStateOf(false) }
    var isConfirmingRemove by remember { mutableStateOf(false) }

    // The frames are kept outside the flows so a frame never invalidates the whole screen
    // (`ScreenSession.ScreenFrames`); this is the one place that turns a new one into state.
    LaunchedEffect(frames) {
        while (true) {
            val latest = frames.latest
            if (latest !== picture) picture = latest
            delay(FRAME_POLL_MILLIS)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var wasStarted by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // The first ON_START is the appearance that opened the screen; a later one is the
                // app coming back, which re-reads the host (iOS's `.active`).
                Lifecycle.Event.ON_START ->
                    if (wasStarted) viewModel.returnToForeground() else wasStarted = true
                Lifecycle.Event.ON_STOP -> viewModel.suspend()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Closing while it holds control would hand back, so the route leaves as it goes.
            viewModel.leave()
        }
    }
    LaunchedEffect(viewModel) { viewModel.open() }

    val close = {
        viewModel.leave()
        onBack()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        ScreenHeader(
            title = environment.title,
            source = source,
            phase = phase,
            control = control,
            notice = notice,
            canRemovePlugin = viewModel.canRemovePlugin,
            onClose = close,
            onHandBack = viewModel::handBack,
            onStop = { isConfirmingStop = true },
            onRemove = { isConfirmingRemove = true },
        )
        val body = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
        // iOS draws the canvas for connecting, live and reconnecting, and shows a notice for every
        // settled state; a picture already on screen stays while a reconnect runs
        // (`ScreenView.swift:115-214`).
        val state = screenNoticeFor(phase)
        if (state == null || (phase == ScreenSession.Phase.Connecting && picture != null)) {
            LiveScreen(
                picture = picture,
                phase = phase,
                control = control,
                notice = notice,
                isHostLocked = isHostLocked,
                canUnlockHost = canUnlockHost,
                onTakeOver = viewModel::takeOver,
                onForceHandBack = { isConfirmingForce = true },
                modifier = body,
            )
        } else {
            ScreenNoticeBody(
                state = state,
                control = control,
                onCheckAgain = viewModel::open,
                onForceHandBack = { isConfirmingForce = true },
                modifier = body,
            )
        }
    }

    if (isConfirmingForce) {
        AlertDialog(
            onDismissRequest = { isConfirmingForce = false },
            title = { Text(localizedString("Hand back for whoever holds this screen?")) },
            text = { Text(localizedString("They lose control at once, and the bot carries on.")) },
            dismissButton = {
                TextButton(onClick = { isConfirmingForce = false }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingForce = false
                        viewModel.forceHandBack()
                    },
                ) {
                    Text(
                        localizedString("Hand Back (Force)"),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }

    if (isConfirmingStop) {
        AlertDialog(
            onDismissRequest = { isConfirmingStop = false },
            title = { Text(localizedString("Stop this screen?")) },
            text = {
                // iOS names who loses it, because a stop takes a person's control with it.
                Text(
                    localizedString(
                        if (control == ScreenSession.Control.Other) {
                            "Someone holds this screen. They lose it at once, and everything open on it closes."
                        } else {
                            "Everything open on it closes, and the bot's next action that needs it starts it again."
                        },
                    ),
                )
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingStop = false }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingStop = false
                        // A person's takeover is the one case a stop has to force through.
                        viewModel.stopScreen(force = control == ScreenSession.Control.Other)
                    },
                ) {
                    Text(
                        localizedString("Stop Screen"),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }

    if (isConfirmingRemove) {
        AlertDialog(
            onDismissRequest = { isConfirmingRemove = false },
            title = { Text(localizedString("Remove the plugin from this host?")) },
            text = {
                Text(
                    localizedString(
                        "This computer's screen stops being available in Hermex. You can install it again from here.",
                    ),
                )
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingRemove = false }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingRemove = false
                        viewModel.removePlugin()
                    },
                ) {
                    Text(
                        localizedString("Remove"),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun ScreenHeader(
    title: String,
    source: ScreenSource,
    phase: ScreenSession.Phase,
    control: ScreenSession.Control,
    notice: ScreenSession.Notice?,
    canRemovePlugin: Boolean,
    onClose: () -> Unit,
    onHandBack: () -> Unit,
    onStop: () -> Unit,
    onRemove: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        // iOS's cancellation slot: closing while holding would hand back, so the button says so.
        // A hand-back that failed offers the way out too, or a dead link would trap the user here
        // (`ScreenView.swift:67-78`).
        Box(Modifier.align(Alignment.CenterStart)) {
            if (control == ScreenSession.Control.Mine && notice != ScreenSession.Notice.HandBackFailed) {
                HermexPillButton(
                    label = localizedString("Hand Back"),
                    onClick = onHandBack,
                )
            } else {
                HermexIconButton(localizedString("Close"), "\u00d7", onClose)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = localizedString("Screen"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = localizedString(screenSubtitle(source)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
            )
            if (title.isNotBlank()) {
                // The Profile's own name, which is data rather than copy.
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                )
            }
        }
        // iOS's primary action (`ScreenView.swift:93-112`): a keyboard toggle while this phone
        // holds control, and otherwise the way to stop the screen or remove the plugin. The
        // removal is offered only with nobody's takeover on it, since removing would strand it.
        if (control != ScreenSession.Control.Mine &&
            (canRemovePlugin || (phase == ScreenSession.Phase.Live && source == ScreenSource.BotDesktop))
        ) {
            val showsRemove = source == ScreenSource.HostDesktop
            var menuExpanded by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.CenterEnd)) {
                HermexIconButton(
                    label = localizedString("More"),
                    symbol = "\u22ef",
                    onClick = { menuExpanded = true },
                    tonalContainerColor = Color.Transparent,
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                localizedString(if (showsRemove) "Remove from This Host" else "Stop Screen"),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            if (showsRemove) onRemove() else onStop()
                        },
                    )
                }
            }
        }
    }
}

/**
 * The picture with what is happening around it: iOS's `live` (`ScreenView.swift:219-255`). The
 * canvas keeps its place while a reconnect runs, dimmed, and the status pill says whose control
 * the screen reports.
 */
@Composable
private fun LiveScreen(
    picture: RfbFrame?,
    phase: ScreenSession.Phase,
    control: ScreenSession.Control,
    notice: ScreenSession.Notice?,
    isHostLocked: Boolean,
    canUnlockHost: Boolean,
    onTakeOver: () -> Unit,
    onForceHandBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ScreenPicture(
                frame = picture,
                dimmed = phase == ScreenSession.Phase.Reconnecting,
                modifier = Modifier.fillMaxSize(),
            )
            StatusPill(
                label = screenStatusLabel(phase, control),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            screenNoticeLine(notice)?.let { line ->
                Text(
                    text = localizedString(line),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (phase == ScreenSession.Phase.Reconnecting && control == ScreenSession.Control.Mine) {
                Text(
                    text = localizedString("You still have control. The bot stays paused."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (control == ScreenSession.Control.Other) {
                Text(
                    text = localizedString("The bot is blocked until someone hands back."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (isHostLocked) {
                Text(
                    text = if (canUnlockHost) {
                        localizedString("Screen is locked. Take over and type this computer's password to unlock it.")
                    } else {
                        localizedString("Screen is locked. Unlock it at the computer.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (control != ScreenSession.Control.Mine) {
                // iOS disables Take Over until the stream is live, or while a locked host can't be
                // unlocked from here (`ScreenView.swift:322-330`).
                HermexPillButton(
                    label = localizedString("Take Over"),
                    onClick = onTakeOver,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = phase == ScreenSession.Phase.Live && (!isHostLocked || canUnlockHost),
                    filled = true,
                )
                if (control == ScreenSession.Control.Other) {
                    HermexPillButton(
                        label = localizedString("Hand Back (Force)"),
                        onClick = onForceHandBack,
                        modifier = Modifier.fillMaxWidth(),
                        outlinedContentColor = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/** The picture itself: 32-bit BGRX pixels the decoder produced, drawn with its own aspect. */
@Composable
private fun ScreenPicture(
    frame: RfbFrame?,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    val image: ImageBitmap? = remember(frame) { frame?.asImageBitmap() }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
                contentScale = ContentScale.Fit,
                alpha = if (dimmed) 0.45f else 1f,
            )
        }
    }
}

@Composable
private fun StatusPill(label: String, modifier: Modifier = Modifier) {
    Text(
        text = localizedString(label),
        modifier = modifier
            .hermexGlass(shape = RoundedCornerShape(50), surfaceLevel = HermexSurfaceLevel.Raised)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
    )
}

/**
 * One state with no picture: what happened and what can be done. iOS `ScreenNotice`
 * (`ScreenView.swift:438-460`): static text, never a spinner.
 */
@Composable
private fun ScreenNoticeBody(
    state: ScreenNoticeState,
    control: ScreenSession.Control,
    onCheckAgain: () -> Unit,
    onForceHandBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Column(
        modifier = modifier.padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = localizedString(state.title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        state.message?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = localizedString(message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
        }
        state.detail?.let { detail ->
            Spacer(Modifier.height(8.dp))
            // The host's own words: never a catalogue key.
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
        }
        state.permissions.forEach { permission ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = localizedString(permission),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        state.command?.let { command ->
            Spacer(Modifier.height(12.dp))
            Text(
                text = command,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
            Spacer(Modifier.height(8.dp))
            HermexPillButton(
                label = localizedString("Copy Command"),
                onClick = { copyCommand(context, command) },
            )
        }
        state.footnote?.let { footnote ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = localizedString(footnote),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
        }
        if (state.canCheckAgain) {
            Spacer(Modifier.height(16.dp))
            HermexPillButton(
                label = localizedString("Check Again"),
                onClick = onCheckAgain,
                filled = true,
            )
        }
        // A takeover on a screen with no stream: the bot stays blocked until someone ends it
        // (`ScreenView.swift:345-356`).
        if (control == ScreenSession.Control.Other && state.allowsForceHandBack) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = localizedString("Another session holds control, so the bot is blocked until someone hands back."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            HermexPillButton(
                label = localizedString("Hand Back (Force)"),
                onClick = onForceHandBack,
                outlinedContentColor = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Copies a host's install command, exactly as the host wrote it. */
private fun copyCommand(context: Context, command: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(command, command))
}

/** The decoder's frame as a platform bitmap: its ints are already Android's `ARGB_8888` layout. */
private fun RfbFrame.asImageBitmap(): ImageBitmap =
    android.graphics.Bitmap
        .createBitmap(pixels, width, height, android.graphics.Bitmap.Config.ARGB_8888)
        .asImageBitmap()
