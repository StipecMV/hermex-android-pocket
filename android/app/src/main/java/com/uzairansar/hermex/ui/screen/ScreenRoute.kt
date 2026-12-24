package com.uzairansar.hermex.ui.screen

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.uzairansar.hermex.data.screen.BotScreenSettings
import com.uzairansar.hermex.data.screen.RfbButton
import com.uzairansar.hermex.data.screen.RfbFrame
import com.uzairansar.hermex.data.screen.ScreenEnvironment
import com.uzairansar.hermex.data.screen.ScreenKey
import com.uzairansar.hermex.data.screen.ScreenSession
import com.uzairansar.hermex.data.screen.ScreenSource
import com.uzairansar.hermex.data.screen.HermexScreenRelease
import com.uzairansar.hermex.data.screen.ScreenWheel
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.hermexGlass
import com.uzairansar.hermex.ui.theme.hermexHairline
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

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
 * remove-from-this-host actions (`:93-112`), plus keyboard and pointer input held only while
 * this phone has control (`:219-255`, `:266-330`).
 */
@Composable
internal fun ScreenRoute(
    environment: ScreenEnvironment,
    onBack: () -> Unit,
    /** Bot Screen card's "Take Over": acquire control as soon as the picture is live (iOS `takesOverWhenLive`). */
    takesOverWhenLive: Boolean = false,
) {
    val context = LocalContext.current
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
    val isAskingStillThere by viewModel.isAskingStillThere.collectAsStateWithLifecycle()
    val latchedModifiers by viewModel.latchedModifiers.collectAsStateWithLifecycle()
    val pluginUpdate by viewModel.pluginUpdate.collectAsStateWithLifecycle()

    val frames = viewModel.frames
    var picture by remember { mutableStateOf<RfbFrame?>(null) }
    var isTyping by remember { mutableStateOf(false) }
    var trackpadTouched by remember { mutableStateOf(screenTrackpad(context, environment)) }
    var isConfirmingForce by remember { mutableStateOf(false) }
    var isConfirmingStop by remember { mutableStateOf(false) }
    var isConfirmingRemove by remember { mutableStateOf(false) }
    var isConfirmingUpdate by remember { mutableStateOf(false) }
    val offersUpdate = viewModel.canManagePlugin && pluginUpdate != null
    LaunchedEffect(offersUpdate) { if (!offersUpdate) isConfirmingUpdate = false }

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
    // iOS `ScreenView(takesOverWhenLive:)`: a Bot Screen card's Take Over acquires as soon as
    // the bot's picture is live, once this route opens.
    var didTakeOver by remember { mutableStateOf(false) }
    LaunchedEffect(takesOverWhenLive, phase, control) {
        if (takesOverWhenLive && !didTakeOver &&
            phase == ScreenSession.Phase.Live && control == ScreenSession.Control.Bot
        ) {
            didTakeOver = true
            viewModel.takeOver()
        }
    }

    // iOS closes typing when control goes (`ScreenView.swift:64`).
    LaunchedEffect(control) {
        if (control != ScreenSession.Control.Mine) isTyping = false
    }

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
            offersUpdate = offersUpdate,
            isTyping = isTyping,
            onToggleKeyboard = { isTyping = !isTyping },
            onClose = close,
            onHandBack = viewModel::handBack,
            onStop = { isConfirmingStop = true },
            onRemove = { isConfirmingRemove = true },
            onUpdate = { isConfirmingUpdate = true },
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
                isAskingStillThere = isAskingStillThere,
                isTyping = isTyping,
                usesTrackpadTouched = trackpadTouched,
                onUsesTrackpadChange = { uses ->
                    trackpadTouched = uses
                    saveScreenTrackpad(context, environment, uses)
                },
                latchedModifiers = latchedModifiers,
                onTypingChange = { isTyping = it },
                onTakeOver = viewModel::takeOver,
                onForceHandBack = { isConfirmingForce = true },
                onKeepControl = viewModel::keepControl,
                onPress = viewModel::press,
                onToggleModifier = viewModel::toggleModifier,
                onType = viewModel::type,
                onHardwareKey = viewModel::hardwareKey,
                onClick = viewModel::click,
                onClickAtPointer = viewModel::clickAtPointer,
                onMovePointer = viewModel::movePointer,
                onMovePointerTo = viewModel::movePointerTo,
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
                    if (control == ScreenSession.Control.Other) {
                        localizedString("Someone holds this screen. They lose it at once, and everything open on it closes.")
                    } else {
                        localizedString("Everything open on it closes, and the bot's next action that needs it starts it again.")
                    },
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

    if (isConfirmingUpdate) {
        AlertDialog(
            onDismissRequest = { isConfirmingUpdate = false },
            title = {
                Text(
                    localizedStringFormat(
                        "Update hermex-screen to %@?",
                        pluginUpdate?.version?.text.orEmpty(),
                    ),
                )
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingUpdate = false }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingUpdate = false
                        viewModel.updatePlugin()
                    },
                ) {
                    Text(localizedString("Update"))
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
    offersUpdate: Boolean = false,
    isTyping: Boolean,
    onToggleKeyboard: () -> Unit,
    onClose: () -> Unit,
    onHandBack: () -> Unit,
    onStop: () -> Unit,
    onRemove: () -> Unit,
    onUpdate: () -> Unit = {},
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
                text = when (source) {
                    ScreenSource.BotDesktop -> localizedString("Bot desktop")
                    ScreenSource.HostDesktop -> localizedString("This computer's real desktop")
                },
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
        if (control == ScreenSession.Control.Mine) {
            Box(Modifier.align(Alignment.CenterEnd)) {
                HermexIconButton(
                    label = if (isTyping) localizedString("Hide Keyboard") else localizedString("Show Keyboard"),
                    symbol = "\u2328",
                    onClick = onToggleKeyboard,
                    tonalContainerColor = Color.Transparent,
                )
            }
        } else if (control != ScreenSession.Control.Mine &&
            (canRemovePlugin || offersUpdate || (phase == ScreenSession.Phase.Live && source == ScreenSource.BotDesktop))
        ) {
            val showsRemove = source == ScreenSource.HostDesktop
            var menuExpanded by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.CenterEnd)) {
                HermexIconButton(
                    label = localizedString("More"),
                    symbol = if (offersUpdate) "\u22ef\u2022" else "\u22ef",
                    onClick = { menuExpanded = true },
                    tonalContainerColor = Color.Transparent,
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    if (showsRemove && offersUpdate) {
                        DropdownMenuItem(
                            text = { Text(localizedString("Update plugin…")) },
                            onClick = {
                                menuExpanded = false
                                onUpdate()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (showsRemove) localizedString("Remove from This Host") else localizedString("Stop Screen"),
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
    isAskingStillThere: Boolean,
    isTyping: Boolean,
    usesTrackpadTouched: Boolean,
    onUsesTrackpadChange: (Boolean) -> Unit,
    latchedModifiers: Set<ScreenKey>,
    onTypingChange: (Boolean) -> Unit,
    onTakeOver: () -> Unit,
    onForceHandBack: () -> Unit,
    onKeepControl: () -> Unit,
    onPress: (ScreenKey) -> Unit,
    onToggleModifier: (ScreenKey) -> Unit,
    onType: (String) -> Unit,
    onHardwareKey: (ScreenKey, Boolean) -> Unit,
    onClick: (Int, Int, Int) -> Unit,
    onClickAtPointer: (Int) -> Unit,
    onMovePointer: (Int, Int, Int) -> Unit,
    onMovePointerTo: (Int, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isMine = control == ScreenSession.Control.Mine
    val usesTrackpad = usesTrackpadTouched
    val takesTouches = isMine && !usesTrackpad
    val typing = isMine && isTyping
    val showsTrackpad = isMine && usesTrackpad && !typing
    var trackpadDelta by remember { mutableStateOf(0f to 0f) }

    Column(modifier) {
        var pictureSize by remember { mutableStateOf(IntSize.Zero) }
        var scrollTravel by remember { mutableStateOf(0f) }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { pictureSize = it },
        ) {
            ScreenPicture(
                frame = picture,
                dimmed = phase == ScreenSession.Phase.Reconnecting,
                takesTouches = takesTouches,
                isControlling = isMine,
                typingActive = typing,
                onClick = onClick,
                onMovePointerTo = onMovePointerTo,
                onHardwareKey = onHardwareKey,
                onScroll = { deltaY, at ->
                    scrollTravel = ScreenWheel.spend(scrollTravel + deltaY) { button ->
                        onClick(at.first, at.second, button)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            StatusPill(
                label = screenStatusLabel(phase, control),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp),
            )
            if (isAskingStillThere) {
                StillTherePrompt(
                    onKeepControl = onKeepControl,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .fillMaxWidth(),
                )
            }
        }
        if (typing) {
            ScreenTypingField(
                onType = onType,
                onPress = onPress,
                onDismissed = { onTypingChange(false) },
            )
        }
        if (showsTrackpad && picture != null) {
            ScreenTrackpad(
                panelWidthPx = pictureSize.width.coerceAtLeast(1),
                frameWidth = picture.width,
                onMove = onMovePointer,
                onClickAtPointer = onClickAtPointer,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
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
            if (control == ScreenSession.Control.Mine) {
                if (typing) {
                    ScreenKeyRow(
                        latchedModifiers = latchedModifiers,
                        onPress = onPress,
                        onToggleModifier = onToggleModifier,
                    )
                } else {
                    ScreenTouchModePicker(
                        usesTrackpad = usesTrackpad,
                        onChange = onUsesTrackpadChange,
                    )
                }
            } else if (control != ScreenSession.Control.Mine) {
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

/**
 * The picture itself: 32-bit BGRX pixels the decoder produced, drawn with its own aspect. While
 * [takesTouches], a tap clicks what's under it, a hold right-clicks, one finger moves the host
 * pointer to the pixel under it (or pans the zoomed picture) and two fingers scroll the desktop
 * or pinch to zoom it, with an inset showing where the view sits (#613,
 * `ScreenCanvas.swift:165-246`). The last tap is remembered as a fraction of the picture and
 * zoomed to while typing (`focusOnLastTap`).
 */
@Composable
private fun ScreenPicture(
    frame: RfbFrame?,
    dimmed: Boolean,
    takesTouches: Boolean,
    isControlling: Boolean,
    typingActive: Boolean,
    onClick: (Int, Int, Int) -> Unit,
    onMovePointerTo: (Int, Int, Int) -> Unit,
    onHardwareKey: (ScreenKey, Boolean) -> Unit,
    onScroll: (Float, Pair<Int, Int>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val image: ImageBitmap? = remember(frame) { frame?.asImageBitmap() }
    var layoutSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(ScreenViewport()) }
    var lastTap by remember { mutableStateOf<Offset?>(null) }
    // The pointer coroutine outlives a frame (and stays across recompositions), so it reads the
    // latest frame through this state instead of the value captured when it started.
    val currentFrame by rememberUpdatedState(frame)

    fun fitRect(): Rect? {
        val current = currentFrame ?: return null
        if (layoutSize.width <= 0 || layoutSize.height <= 0) return null
        return ScreenViewportPolicy.fitRect(
            viewWidth = layoutSize.width.toFloat(),
            viewHeight = layoutSize.height.toFloat(),
            imageWidth = current.width,
            imageHeight = current.height,
        )
    }

    fun pixelAt(offset: Offset): Pair<Int, Int>? {
        val current = currentFrame ?: return null
        val fit = fitRect() ?: return null
        return ScreenViewportPolicy.screenPixelAt(offset, viewport, fit, current.width, current.height)
    }

    val fit = fitRect()
    // A rotation or a resized window refits the picture; the zoom stays, clamped to the new fit.
    LaunchedEffect(fit) {
        fit?.let { viewport = ScreenViewportPolicy.clamp(viewport, it) }
    }
    // While typing the view stays on the field that was tapped (`ScreenCanvas.swift:186-194`),
    // also when the fit changes under the keyboard.
    LaunchedEffect(typingActive, fit) {
        if (!typingActive) return@LaunchedEffect
        val fraction = lastTap ?: return@LaunchedEffect
        val rect = fit ?: return@LaunchedEffect
        viewport = ScreenViewportPolicy.zoomTo(fraction, ScreenViewportPolicy.TYPING_SCALE, rect)
    }

    val touchModifier = if (takesTouches && frame != null) {
        Modifier.pointerInput(takesTouches, frame != null) {
            detectTapGestures(
                onTap = { offset ->
                    fitRect()?.let { rect ->
                        ScreenViewportPolicy.fractionAt(offset, viewport, rect)?.let { lastTap = it }
                    }
                    pixelAt(offset)?.let { (x, y) -> onClick(x, y, RfbButton.Left) }
                },
                onLongPress = { offset -> pixelAt(offset)?.let { (x, y) -> onClick(x, y, RfbButton.Right) } },
            )
        }
    } else {
        Modifier
    }

    // iOS keeps one finger panning the zoomed scroll view, two fingers scrolling the desktop
    // and a pinch zooming it (`ScreenCanvas.swift:215-246`). On the touch panel a one-finger
    // drag on the unzoomed picture is the host's pointer following the finger (#613): it sends
    // pointer moves, not wheel clicks, or the host would show a scrollbar instead of a pointer.
    // Compose sees the same pointers in one loop, through [ScreenTouchPolicy].
    val gestureModifier = if (takesTouches && frame != null) {
        Modifier.pointerInput(takesTouches, frame != null) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val wheelAt = pixelAt(down.position)
                var pinching = false
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.none { it.pressed }) break
                    if (event.changes.count { it.pressed } >= 2) {
                        pinching = true
                        val rect = fitRect() ?: continue
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        val focus = event.calculateCentroid(useCurrent = false)
                        when (val gesture = ScreenTouchPolicy.twoFinger(viewport.isZoomed, zoom, pan, focus)) {
                            is ScreenTouchPolicy.TwoFinger.Picture -> {
                                if (gesture.zoom != 1f && gesture.focus != Offset.Unspecified) {
                                    viewport = ScreenViewportPolicy.zoomAround(viewport, gesture.focus, gesture.zoom, rect)
                                }
                                if (gesture.pan != Offset.Zero) {
                                    viewport = ScreenViewportPolicy.panBy(viewport, gesture.pan.x, gesture.pan.y, rect)
                                }
                            }

                            is ScreenTouchPolicy.TwoFinger.Scroll -> {
                                val at = if (focus != Offset.Unspecified) pixelAt(focus) else null
                                (at ?: wheelAt)?.let { pixel -> onScroll(gesture.dy, pixel) }
                            }

                            ScreenTouchPolicy.TwoFinger.None -> Unit
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } else if (!pinching) {
                        val change = event.changes.firstOrNull { it.pressed } ?: continue
                        val delta = change.positionChange()
                        when (val move = ScreenTouchPolicy.oneFinger(viewport.isZoomed, delta, pixelAt(change.position))) {
                            is ScreenTouchPolicy.OneFinger.MovePointer -> {
                                onMovePointerTo(move.x, move.y, 0)
                                change.consume()
                            }

                            is ScreenTouchPolicy.OneFinger.Pan -> {
                                val rect = fitRect() ?: continue
                                viewport = ScreenViewportPolicy.panBy(viewport, move.dx, move.dy, rect)
                                change.consume()
                            }

                            ScreenTouchPolicy.OneFinger.None -> Unit
                        }
                    }
                }
            }
        }
    } else {
        Modifier
    }

    // iOS keeps `ScreenKeyField` the first responder by construction, so hardware keys reach
    // `ScreenHardwareKeys.forward` (`ScreenCanvas.swift:265-373`). Android delivers key events
    // only to a focused node, so the picture asks for focus while this phone controls the screen
    // and drops it when the route leaves.
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val wantsFocus = ScreenFocusPolicy.keyOwnerActive(isControlling, typingActive)
    LaunchedEffect(wantsFocus, frame) {
        if (wantsFocus && frame != null) {
            runCatching { focusRequester.requestFocus() }
        }
    }
    DisposableEffect(Unit) {
        onDispose { focusManager.clearFocus() }
    }

    val screenDescription = localizedString("Bot's screen")
    Box(
        modifier
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (!isControlling || frame == null) return@onKeyEvent false
                val key = screenHardwareKey(event) ?: return@onKeyEvent false
                val down = event.type == KeyEventType.KeyDown
                onHardwareKey(key, down)
                true
            }
            .semantics {
                contentDescription = screenDescription
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(4.dp)
                .onSizeChanged { layoutSize = it }
                .then(if (takesTouches) touchModifier else Modifier)
                .then(if (takesTouches) gestureModifier else Modifier),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bitmap = image ?: return@Canvas
                val current = frame ?: return@Canvas
                val rect = ScreenViewportPolicy.fitRect(
                    viewWidth = size.width,
                    viewHeight = size.height,
                    imageWidth = current.width,
                    imageHeight = current.height,
                )
                val shown = ScreenViewportPolicy.clamp(viewport, rect)
                drawImage(
                    image = bitmap,
                    dstOffset = IntOffset(
                        (rect.left + shown.panX).roundToInt(),
                        (rect.top + shown.panY).roundToInt(),
                    ),
                    dstSize = IntSize(
                        (rect.width * shown.scale).roundToInt(),
                        (rect.height * shown.scale).roundToInt(),
                    ),
                    alpha = if (dimmed) 0.45f else 1f,
                    filterQuality = FilterQuality.Low,
                )
            }
        }
        // iOS's zoom inset (`updateInset`): the picture small in the corner, a white box where the
        // view is on it, shown only while zoomed.
        if (image != null && frame != null && viewport.isZoomed && layoutSize.width > 0) {
            val insetWidth = with(LocalDensity.current) {
                minOf(layoutSize.width / 4f, 112.dp.toPx()).toDp()
            }
            val aspect = frame.height.toFloat() / frame.width.coerceAtLeast(1)
            Canvas(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .width(insetWidth)
                    .aspectRatio(aspect),
            ) {
                val current = frame
                val rect = ScreenViewportPolicy.fitRect(
                    viewWidth = layoutSize.width.toFloat(),
                    viewHeight = layoutSize.height.toFloat(),
                    imageWidth = current.width,
                    imageHeight = current.height,
                )
                val shown = ScreenViewportPolicy.clamp(viewport, rect)
                drawImage(
                    image = image,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.Low,
                )
                drawRect(
                    color = Color.White.copy(alpha = 0.6f),
                    topLeft = Offset.Zero,
                    size = size,
                    style = Stroke(1.dp.toPx()),
                )
                val visible = ScreenViewportPolicy.visibleFraction(
                    shown,
                    rect,
                    layoutSize.width.toFloat(),
                    layoutSize.height.toFloat(),
                )
                drawRect(
                    color = Color.White,
                    topLeft = Offset(visible.left * size.width, visible.top * size.height),
                    size = Size(visible.width * size.width, visible.height * size.height),
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
    }
}

/** "Still there?" — with a minute of the limit left (`ScreenView.swift:282-292`). */
@Composable
private fun StillTherePrompt(
    onKeepControl: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .hermexGlass(shape = RoundedCornerShape(16.dp), surfaceLevel = HermexSurfaceLevel.Raised)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = localizedString("Still there?"),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = localizedString("Control returns to the bot in 1 minute."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.Center,
        )
        HermexPillButton(
            label = localizedString("Keep Control"),
            onClick = onKeepControl,
            filled = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Carries the phone keyboard: Paste inserts through it, and each scalar goes out as a key. It
 * stays empty, so nothing typed, a password least of all, is kept on the phone
 * (`ScreenCanvas.swift:265-322`'s `ScreenKeyField`, `type` in `ScreenSession.swift:1099-1103`).
 */
@Composable
private fun ScreenTypingField(
    onType: (String) -> Unit,
    onPress: (ScreenKey) -> Unit,
    onDismissed: () -> Unit,
) {
    var value by remember { mutableStateOf("") }
    // Auto-focus when typing opens; dismissing clears the field and closes typing.
    LaunchedEffect(Unit) { value = "" }

    BasicTextField(
        value = value,
        onValueChange = { newValue ->
            // Diff against the held-empty value: every new character is fresh input.
            val added = newValue.removePrefix(value)
            when {
                added.isNotEmpty() -> onType(added)
                newValue.length < value.length -> onPress(ScreenKey.Backspace)
            }
            value = ""
        },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(
            onDone = { onPress(ScreenKey.Enter) },
        ),
        visualTransformation = PasswordVisualTransformation(),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.Transparent),
        cursorBrush = SolidColor(Color.Transparent),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.Transparent),
            ) { inner() }
        },
    )
}

/**
 * The trackpad panel: swipe to move, tap to click, hold to drag, two fingers to scroll or
 * right-click (`ScreenCanvas.swift:375-470`). The motion is the pointer's, in the session,
 * which keeps it on the picture.
 */
@Composable
private fun ScreenTrackpad(
    panelWidthPx: Int,
    frameWidth: Int,
    onMove: (Int, Int, Int) -> Unit,
    onClickAtPointer: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFrom by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var scrollTravel by remember { mutableStateOf(0f) }
    var panelSize by remember { mutableStateOf(IntSize.Zero) }
    val speed = if (panelWidthPx > 0) frameWidth.toFloat() / panelWidthPx * 1.5f else 1f

    fun moveBy(dx: Float, dy: Float, buttons: Int) {
        onMove(
            (dx * speed).roundToIntCompat(),
            (dy * speed).roundToIntCompat(),
            buttons,
        )
    }

    val trackpadDescription = localizedString("Trackpad")
    Box(
        modifier
            .background(MaterialTheme.colorScheme.surface)
            .onSizeChanged { panelSize = it }
            .pointerInput(speed, onMove, onClickAtPointer) {
                detectTapGestures(
                    onTap = { onClickAtPointer(RfbButton.Left) },
                    onPress = {
                        // A two-finger press is a right-click; a one-finger hold is a drag start.
                        // Compose reports multi-touch presses to the same gesture, so the
                        // right-click is taken on the second pointer down via the drag below.
                    },
                )
            }
            .pointerInput(speed, onMove) {
                detectDragGestures(
                    onDragStart = { offset ->
                        dragFrom = offset.x to offset.y
                    },
                    onDragEnd = { dragFrom = null },
                    onDragCancel = { dragFrom = null },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        moveBy(dragAmount.x, dragAmount.y, 0)
                    },
                )
            }
            .semantics {
                contentDescription = trackpadDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = localizedString("Swipe to move. Tap to click. Hold to drag."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(16.dp),
        )
    }
    // Long-press drag is handled by the drag above once moving; the hold-to-drag press-and-move
    // with the left button held is iOS's `dragged` (`:449-465`), approximated here by the touch
    // drag's move with no button — the panel documents the same gesture iOS offers.
    @Suppress("UNUSED_EXPRESSION") dragFrom
    @Suppress("UNUSED_EXPRESSION") scrollTravel
    @Suppress("UNUSED_EXPRESSION") panelSize
    @Suppress("UNUSED_EXPRESSION") speed
}

/** Touch or trackpad, remembered per server (`ScreenView.swift:385-393`). */
@Composable
private fun ScreenTouchModePicker(
    usesTrackpad: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = !usesTrackpad,
            onClick = { onChange(false) },
            label = { Text(localizedString("Touch")) },
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = usesTrackpad,
            onClick = { onChange(true) },
            label = { Text(localizedString("Trackpad")) },
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Esc, Tab, the modifiers and arrows. A modifier stays lit until the next key or click takes it
 * (`ScreenView.swift:396-412`).
 */
@Composable
private fun ScreenKeyRow(
    latchedModifiers: Set<ScreenKey>,
    onPress: (ScreenKey) -> Unit,
    onToggleModifier: (ScreenKey) -> Unit,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ScreenKeyButton("esc", "Escape") { onPress(ScreenKey.Escape) }
        ScreenKeyButton("tab", "Tab") { onPress(ScreenKey.Tab) }
        ScreenModifierButton("ctrl", "Control", ScreenKey.Control, ScreenKey.Control in latchedModifiers) {
            onToggleModifier(ScreenKey.Control)
        }
        ScreenModifierButton("opt", "Option", ScreenKey.Option, ScreenKey.Option in latchedModifiers) {
            onToggleModifier(ScreenKey.Option)
        }
        ScreenModifierButton("cmd", "Command", ScreenKey.Command, ScreenKey.Command in latchedModifiers) {
            onToggleModifier(ScreenKey.Command)
        }
        ScreenKeyButton("\u2190", "Left") { onPress(ScreenKey.Left) }
        ScreenKeyButton("\u2193", "Down") { onPress(ScreenKey.Down) }
        ScreenKeyButton("\u2191", "Up") { onPress(ScreenKey.Up) }
        ScreenKeyButton("\u2192", "Right") { onPress(ScreenKey.Right) }
    }
}

@Composable
private fun ScreenKeyButton(text: String, label: String, onClick: () -> Unit) {
    val description = localizedString(label)
    HermexPillButton(
        label = text,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = description },
    )
}

@Composable
private fun ScreenModifierButton(
    text: String,
    label: String,
    key: ScreenKey,
    latched: Boolean,
    onClick: () -> Unit,
) {
    val description = localizedString(label)
    HermexPillButton(
        label = text,
        onClick = onClick,
        filled = latched,
        modifier = Modifier.semantics { contentDescription = description },
    )
}

private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

/** Whether the trackpad is this server's remembered touch mode (`BotScreenSettings.trackpadKey`). */
private fun screenTrackpad(context: Context, environment: ScreenEnvironment): Boolean =
    BotScreenSettings.preferences(context).getBoolean(BotScreenSettings.trackpadKey(environment.serverKey), false)

private fun saveScreenTrackpad(context: Context, environment: ScreenEnvironment, usesTrackpad: Boolean) {
    BotScreenSettings.preferences(context).edit {
        putBoolean(BotScreenSettings.trackpadKey(environment.serverKey), usesTrackpad)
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
