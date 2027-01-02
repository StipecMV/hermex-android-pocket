package com.uzairansar.hermex.ui.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.view.HapticFeedbackConstants
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.uzairansar.hermex.ui.workspace.WorkspaceFilePreviewPolicy
import com.uzairansar.hermex.ui.workspace.WorkspacePdfPreview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.core.model.ApprovalChoice
import com.uzairansar.hermex.core.model.ChatMessage
import com.uzairansar.hermex.core.model.CompressionReferenceCard
import com.uzairansar.hermex.core.model.ContextWindowSnapshot
import com.uzairansar.hermex.core.model.HermesContextBreakdown
import com.uzairansar.hermex.core.model.FileResponse
import com.uzairansar.hermex.core.model.GitDiffResponse
import com.uzairansar.hermex.core.model.GitFileChange
import com.uzairansar.hermex.core.model.MessageAttachment
import com.uzairansar.hermex.core.model.MessageActionContext
import com.uzairansar.hermex.core.model.MessageActionContextResolver
import com.uzairansar.hermex.core.model.MessageActionRole
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.model.PendingApproval
import com.uzairansar.hermex.core.model.PendingClarification
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.ToolCall
import com.uzairansar.hermex.core.model.ToolCallGroup
import com.uzairansar.hermex.core.model.TranscriptMediaParser
import com.uzairansar.hermex.core.model.TranscriptMediaDataClassifier
import com.uzairansar.hermex.core.model.TranscriptMediaKind
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.core.model.TranscriptMediaSource
import com.uzairansar.hermex.core.model.TranscriptMediaSegment
import com.uzairansar.hermex.core.model.TurnFileChange
import com.uzairansar.hermex.core.model.TurnFileChangeAggregator
import com.uzairansar.hermex.core.model.TurnFileChangeSummary
import com.uzairansar.hermex.core.network.HermesMediaFile
import com.uzairansar.hermex.core.model.UploadResponse
import com.uzairansar.hermex.core.model.WorkspaceRoot
import com.uzairansar.hermex.core.model.shouldRenderTranscriptItem
import com.uzairansar.hermex.data.preferences.ChatDisplaySettings
import com.uzairansar.hermex.data.preferences.CompletionPosition
import com.uzairansar.hermex.data.preferences.ComposerPreferences
import com.uzairansar.hermex.data.preferences.DictationProviderPreference
import com.uzairansar.hermex.data.preferences.LocalSettingsRepository
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.preferences.ResolvedSavedCustomModel
import com.uzairansar.hermex.data.preferences.SavedCustomModelResolver
import com.uzairansar.hermex.data.preferences.canonicalProviderIdOrNull
import com.uzairansar.hermex.data.preferences.SharedPreferencesModelPresetStore
import com.uzairansar.hermex.data.preferences.StreamingSendBehavior
import com.uzairansar.hermex.data.repository.WorkspaceRepository
import com.uzairansar.hermex.data.preferences.displayModelTitle
import com.uzairansar.hermex.data.preferences.fallbackModel
import com.uzairansar.hermex.data.preferences.favoriteKeyOrNull
import com.uzairansar.hermex.data.preferences.matchesSelection
import com.uzairansar.hermex.data.preferences.savedFavoriteKeyAliases
import com.uzairansar.hermex.data.preferences.modelIdentifier
import com.uzairansar.hermex.data.preferences.normalizedProvider
import com.uzairansar.hermex.data.preferences.visibleFavoriteModels
import com.uzairansar.hermex.data.preferences.visibleRecentModels
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.GitRepository
import com.uzairansar.hermex.data.share.SharedDraftPolicy
import com.uzairansar.hermex.data.share.SharedDraftStore
import com.uzairansar.hermex.data.usage.UsageReports
import com.uzairansar.hermex.push.AndroidBotTurnNotificationSink
import com.uzairansar.hermex.push.BotTurnNotificationRelay
import com.uzairansar.hermex.push.PushPairingState
import com.uzairansar.hermex.push.PushPresence
import com.uzairansar.hermex.data.secure.ServerRegistry
import com.uzairansar.hermex.ui.notifications.AndroidNotificationPermissionPolicy
import com.uzairansar.hermex.ui.push.HermesPushNotificationGate
import com.uzairansar.hermex.ui.push.HermesPushPairingSession
import com.uzairansar.hermex.ui.push.NotificationOffer
import com.uzairansar.hermex.ui.theme.HermexCardShape
import com.uzairansar.hermex.ui.theme.HermexGlassShape
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.HermexSelectorPill
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.LocalHermexHapticsEnabled
import com.uzairansar.hermex.ui.git.HermexGitDiffContent
import com.uzairansar.hermex.ui.theme.hermexColorFromHex
import com.uzairansar.hermex.ui.theme.hermexGlass
import com.uzairansar.hermex.ui.theme.hermexHazeSource
import com.uzairansar.hermex.ui.theme.hermexPrimaryActionContainerColor
import com.uzairansar.hermex.ui.theme.hermexPrimaryActionContentColor
import com.uzairansar.hermex.ui.theme.primaryActionTintApplies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.uzairansar.hermex.ui.bots.ApprovalScope
import com.uzairansar.hermex.ui.bots.ApprovalTargetDetails
import com.uzairansar.hermex.data.screen.BotScreenSettings
import com.uzairansar.hermex.ui.bots.BotApprovalRequest
import com.uzairansar.hermex.ui.bots.BotMentions
import com.uzairansar.hermex.ui.bots.BotPendingRequest
import com.uzairansar.hermex.ui.bots.BotPendingRequestCard
import com.uzairansar.hermex.ui.bots.BotQuestionAnswer
import com.uzairansar.hermex.ui.bots.BotScreenCard
import com.uzairansar.hermex.ui.bots.HermesChatPolicy
import com.uzairansar.hermex.ui.localization.localizedPluralString
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.shared.ModelPickerSelection
import com.uzairansar.hermex.ui.shared.pickerRowKey
import com.uzairansar.hermex.ui.git.ReviewProgressStore
import com.uzairansar.hermex.ui.shared.SharedModelPickerGroup
import com.uzairansar.hermex.ui.shared.SharedModelPickerSurface
import com.uzairansar.hermex.ui.workspace.WorkspaceManagerDialog
import com.uzairansar.hermex.ui.localization.localizedStringFormat

private data class TurnDiffPresentation(
    val files: List<GitFileChange>,
    val initialPath: String? = null,
)

private enum class VoicePermissionAction {
    Dictation,
    VoiceNote,
}

@Composable
fun ChatRoute(
    sessionId: String,
    serverId: String = "",
    /**
     * The working folder a session the host has not named yet starts in (#1683): the lane's
     * folder New Session was opened from. Null (the default) is the Profile's default folder,
     * which keys exactly as a draft saved before the folder was recorded did.
     */
    startingFolder: String? = null,
    /**
     * The Profile the chat was opened under (#715): a bot's own chat carries the bot's Profile.
     * A Hermes host scopes its transcript read to a Profile, so the active Profile would answer
     * 404 ("Session not found") for another Profile's session.
     */
    initialProfile: String? = null,
    viewModelKey: String = "chat:$sessionId",
    repository: ChatRepository,
    gitRepository: GitRepository? = null,
    workspaceRepository: WorkspaceRepository? = null,
    localSettingsRepository: LocalSettingsRepository? = null,
    activeHeaderColorHex: String? = null,
    sharedDraftStore: SharedDraftStore? = null,
    /** Counts completed turns for the weekly usage report (#373); null in tests keeps it inert. */
    usageReports: UsageReports? = null,
    /** The chat's review progress, pruned on each complete status read (iOS `ReviewProgressStore`). */
    reviewProgressStore: ReviewProgressStore? = null,
    consumeSharedDraft: Boolean = false,
    autoStartVoice: Boolean = false,
    /** True while the app lock covers the app, so dictation never starts or runs behind it. */
    appLocked: Boolean = false,
    /**
     * The push session for the chat's server, from `AppContainer`. Null (the default) keeps
     * this route without push: the gate then reads an inert `Unavailable` session, so no
     * turn card is ever drawn. The one production caller passes `container::pushSession`.
     */
    pushSessionFor: ((String) -> HermesPushPairingSession)? = null,
    /** Opens Settings at its Notifications section (iOS `openNotificationSettings`, #863). */
    onOpenNotificationSettings: () -> Unit = {},
    onOpenChat: (String) -> Unit = {},
    onBack: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenGit: () -> Unit,
    /**
     * Opens the bot's Screen from the transcript's Screen card (`profile`, `takesOver`). Null keeps
     * the card hidden; the route still checks the per-server Bot Screen setting.
     */
    onOpenBotScreen: ((profile: String, takesOver: Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val viewModel: ChatViewModel = viewModel(key = viewModelKey, factory = object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            @Suppress("UNCHECKED_CAST")
            return ChatViewModel(
                sessionId,
                repository,
                ChatPendingStateStore(
                    context.applicationContext,
                    ChatPendingStateKeys.forSession(serverId, sessionId, cwd = startingFolder),
                    legacyKeyForSession = { tip ->
                        ChatPendingStateKeys.forSession(serverId, tip, sessionIsNamed = true)
                    },
                ),
                draftAttachmentStore = ComposerDraftAttachmentStore(
                    File(context.applicationContext.filesDir, ComposerDraftAttachmentStore.DIRECTORY_NAME),
                ),
                // Approval and clarify answers go back on the same socket the events came on
                // (#158); the repository refuses them when no session is attached.
                hostPromptSender = HostPromptSender { method, params ->
                    repository.sendOnHostSocket(method, params)
                },
                startingFolder = startingFolder,
                initialProfile = initialProfile,
                appearanceStore = localSettingsRepository,
                usageReports = usageReports,
                modelPresets = SharedPreferencesModelPresetStore(context.applicationContext),
            ) as T
        }
    })
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Only a Hermes chat publishes an HTML report loader (iOS `transcriptHTMLReports`); a webui
    // reply keeps its file card. The loader's key changes when the host attaches so a report
    // that waited for the attach loads again.
    val htmlReportLoadKey = if (state.hostAttached) state.hostSessionGeneration else null
    val htmlReportLoader = remember(viewModel, htmlReportLoadKey) {
        if (viewModel.canLoadHTMLReports) {
            TranscriptHTMLReportLoader(loadKey = htmlReportLoadKey) { reference ->
                viewModel.transcriptHTMLReportData(reference)
            }
        } else {
            null
        }
    }
    val chatWorkspaceRoot = state.sessionWorkspacePath?.takeIf { it.isNotBlank() }
        ?: state.selectedWorkspacePath?.takeIf { it.isNotBlank() }
        ?: state.sessionCwd?.takeIf { it.isNotBlank() }
    var externalHTMLReport by remember { mutableStateOf<TranscriptMediaReference?>(null) }
    // The expanded tool row's image opens full screen through the same pager (iOS
    // `presentTranscriptMediaPreview`, #1934).
    val toolCallImageGallery = remember { mutableStateOf<ImageLightboxGallery?>(null) }
    val isHermesSession = viewModel.canLoadHTMLReports || state.hostSessionId != null
    val toolCallImageContext = remember(viewModel, isHermesSession, serverId, sessionId) {
        if (!isHermesSession) {
            null
        } else {
            ToolCallImageContext(
                cacheNamespace = "$serverId|$sessionId",
                loadImage = { reference -> viewModel.transcriptMediaThumbnail(reference) },
                preview = { reference ->
                    toolCallImageGallery.value = ImageLightboxGallery.of(reference, listOf(reference))
                },
            )
        }
    }
    // The conversation on screen, so a relay push about it draws no banner while it is the one
    // being read (iOS `pushPresence(_:)` modifier and `ChatViewModel.pushPresence`, #378):
    // the session pushes report under — a Hermes host session's stored key, or the route's own
    // session id — and the chat's normalized server key, which is how pairings are stored.
    val pushPresenceOwner = remember { Any() }
    val pushPresenceViewer = remember(state.hostSessionId, sessionId, serverId) {
        val serverKey = serverId.toHttpUrlOrNull()?.let(ServerRegistry::normalizedId)
        val sessionKey = state.hostSessionId ?: sessionId
        if (serverKey != null && sessionKey.isNotBlank()) {
            PushPresence.Viewer(serverKey = serverKey, sessionId = sessionKey)
        } else {
            null
        }
    }
    DisposableEffect(pushPresenceViewer) {
        if (pushPresenceViewer != null) {
            PushPresence.shared.enter(pushPresenceViewer, pushPresenceOwner)
        } else {
            PushPresence.shared.leave(pushPresenceOwner)
        }
        onDispose { PushPresence.shared.leave(pushPresenceOwner) }
    }
    val gitViewModel: ChatGitViewModel? = gitRepository?.let { repo ->
        viewModel(
            key = "$viewModelKey:git",
            factory = object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return ChatGitViewModel(sessionId, repo, reviewProgressStore) as T
                }
            },
        )
    }
    val gitState by remember(gitViewModel) {
        gitViewModel?.state ?: flowOf(ChatGitUiState())
    }.collectAsStateWithLifecycle(initialValue = ChatGitUiState())
    val turnChangesSummary = remember(
        state.messages,
        state.completedToolCallGroups,
        gitState.files,
        gitState.hasRepository,
        gitState.repositoryRoot,
        state.sessionWorkspacePath,
        state.isStreaming,
    ) {
        if (!gitState.hasRepository || state.isStreaming) {
            TurnFileChangeSummary()
        } else {
            val root = gitState.repositoryRoot
            val folder = state.sessionWorkspacePath?.takeIf { it.isNotBlank() } ?: root
            TurnFileChangeAggregator.summarize(
                toolCalls = TurnFileChangeAggregator.latestTurnToolCalls(
                    messages = state.messages,
                    completedGroups = state.completedToolCallGroups,
                ),
                statusFiles = gitState.files,
                rowPath = { path ->
                    if (root != null && folder != null) {
                        com.uzairansar.hermex.ui.git.GitRowPathPolicy.rowPath(path, folder, root)
                    } else {
                        path
                    }
                },
            )
        }
    }
    val turnChangesAnchorIndex = remember(state.messages, turnChangesSummary) {
        TurnFileChangeAggregator.latestAssistantIndex(state.messages)
            ?.takeIf { turnChangesSummary.hasChanges }
    }
    val chatDisplaySettings by remember(localSettingsRepository) {
        localSettingsRepository?.chatDisplaySettings ?: flowOf(ChatDisplaySettings())
    }.collectAsStateWithLifecycle(initialValue = ChatDisplaySettings())
    LaunchedEffect(chatDisplaySettings.explainsApprovals) {
        viewModel.setExplainApprovals(chatDisplaySettings.explainsApprovals)
    }
    // Every transcript git surface follows one visibility rule: the Settings toggle plus the
    // workspace and turn conditions. See ChatGitControlsVisibilityPolicy.
    val showsTurnChangesRecap = ChatGitControlsVisibilityPolicy.showsTurnChangesRecap(
        showsGitControls = chatDisplaySettings.showsChatGitControls,
        hasRepository = gitState.hasRepository,
        isStreaming = state.isStreaming,
        latestMessageRole = state.messages.lastOrNull()?.role,
    )
    val showsInlineCommit = ChatGitControlsVisibilityPolicy.showsInlineCommitButton(
        showsGitControls = chatDisplaySettings.showsChatGitControls,
        hasRepository = gitState.hasRepository,
        isStreaming = state.isStreaming,
        latestMessageRole = state.messages.lastOrNull()?.role,
        hasCommittableChanges = gitState.hasChanges,
        isCommitting = gitState.isMutating,
    )
    val streamingSendBehavior by remember(localSettingsRepository) {
        localSettingsRepository?.streamingSendBehavior ?: flowOf(StreamingSendBehavior.Steer)
    }.collectAsStateWithLifecycle(initialValue = StreamingSendBehavior.Steer)
    val dictationProviderPreference by remember(localSettingsRepository) {
        localSettingsRepository?.dictationProviderPreference ?: flowOf(DictationProviderPreference.ServerFirst)
    }.collectAsStateWithLifecycle(initialValue = DictationProviderPreference.ServerFirst)
    val composerPreferences by remember(localSettingsRepository) {
        localSettingsRepository?.composerPreferences ?: flowOf(ComposerPreferences())
    }.collectAsStateWithLifecycle(initialValue = ComposerPreferences())
    val tintPrimaryActionsWithThemeColor by remember(localSettingsRepository) {
        localSettingsRepository?.tintPrimaryActionsWithThemeColor ?: flowOf(false)
    }.collectAsStateWithLifecycle(initialValue = false)
    val responseCompletionNotificationsEnabled by remember(localSettingsRepository) {
        localSettingsRepository?.responseCompletionNotificationsEnabled ?: flowOf(false)
    }.collectAsStateWithLifecycle(initialValue = false)
    val hasRequestedResponseCompletionNotificationPermission by remember(localSettingsRepository) {
        localSettingsRepository?.hasRequestedResponseCompletionNotificationPermission ?: flowOf(false)
    }.collectAsStateWithLifecycle(initialValue = false)
    val favoriteModelKeys by remember(localSettingsRepository) {
        localSettingsRepository?.favoriteModelKeys ?: flowOf(emptyList<ModelFavoriteKey>())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentModelKeys by remember(localSettingsRepository) {
        localSettingsRepository?.recentModelKeys ?: flowOf(emptyList<ModelFavoriteKey>())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val systemLayoutDirection = LocalLayoutDirection.current
    val chatLayoutDirection = if (chatDisplaySettings.rtlChatLayoutEnabled) {
        LayoutDirection.Rtl
    } else {
        systemLayoutDirection
    }
    val hasSendableContent =
        ComposerSendAvailabilityPolicy.hasSendableContent(
            state.draft,
            state.pendingAttachments.size,
            state.quotes.size,
        )
    val sendButtonEnabled = if (state.isStreaming) {
        true
    } else {
        hasSendableContent && (
            !state.isViewingCachedData ||
                ChatWaitingSendPolicy.offersWaitingSend(
                    isViewingCachedData = state.isViewingCachedData,
                    isStreaming = state.isStreaming,
                    hasAttachments = state.pendingAttachments.isNotEmpty(),
                    hasWaitingSend = state.waitingSend != null,
                )
            )
    }
    val primaryActionTintColor = remember(tintPrimaryActionsWithThemeColor, activeHeaderColorHex, sendButtonEnabled) {
        if (primaryActionTintApplies(tintPrimaryActionsWithThemeColor, sendButtonEnabled)) {
            hermexColorFromHex(activeHeaderColorHex)
        } else {
            null
        }
    }
    val hapticView = LocalView.current
    val hapticsEnabled = LocalHermexHapticsEnabled.current
    val streamingPulseEnabled by remember(localSettingsRepository) {
        localSettingsRepository?.streamingPulseEnabled ?: flowOf(false)
    }.collectAsStateWithLifecycle(initialValue = false)
    val latestResponseCompletionNotificationsEnabled by rememberUpdatedState(responseCompletionNotificationsEnabled)
    val latestShowResponseExcerpts by rememberUpdatedState(chatDisplaySettings.showsStatusNotificationResponseExcerpts)
    val recorder = remember(context) { VoiceNoteRecorder(context) }
    val dictationRecorder = remember(context) { VoiceNoteRecorder(context) }
    val dictationController = remember(context) { VoiceDictationController(context) }
    val streamNotifier = remember(context) { StreamStatusNotifier(context.applicationContext) }
    // The one production construction site of the bot-turn relay (#123): the sink is wrapped
    // in the push gate, so a turn is drawn only while this phone is paired with this server.
    // The session comes from the container, over the same pairing document the settings screen
    // reads, so turning push off takes effect on the turn's next update.
    val botTurnScope = rememberCoroutineScope()
    val chatPushSession = remember(pushSessionFor, serverId) {
        pushSessionFor?.invoke(serverId) ?: HermesPushPairingSession.Unavailable()
    }
    val botTurnNotifications = remember(botTurnScope, chatPushSession, serverId, sessionId) {
        BotTurnNotifications(
            serverId = serverId,
            sessionId = sessionId,
            relay = BotTurnNotificationRelay(
                sink = HermesPushNotificationGate.of(
                    session = chatPushSession,
                    delegate = AndroidBotTurnNotificationSink(context.applicationContext),
                ),
                scope = botTurnScope,
            ),
            scope = botTurnScope,
            // #623: StreamStatusNotifier is the one ongoing card on the chat surface (it also
            // owns StreamRecoveryService), so the bot-turn relay must not post a second one.
            streamCardActive = { true },
        )
    }
    val listenPlaybackController = remember(context) { ListenPlaybackController(context) }
    val listenPlaybackState by listenPlaybackController.state.collectAsStateWithLifecycle()
    var speechJob by remember { mutableStateOf<Job?>(null) }
    var dictationJob by remember { mutableStateOf<Job?>(null) }
    val speechScope = rememberCoroutineScope()
    val modelPickerScope = rememberCoroutineScope()

    LaunchedEffect(state.openSessionId) {
        val openSessionId = state.openSessionId ?: return@LaunchedEffect
        onOpenChat(openSessionId)
        viewModel.consumeOpenSession()
    }

    // `/sessions`, and a `/resume` that found no single title match (iOS openedHermesSessionList):
    // leave this chat for the Sessions list.
    LaunchedEffect(state.openSessionsList) {
        if (!state.openSessionsList) return@LaunchedEffect
        viewModel.consumeOpenSessionsList()
        onBack()
    }

    // Leaving the chat flushes the composer draft now rather than after the debounce, so a
    // prompt typed just before going back survives under its folder's key (#1683).
    DisposableEffect(viewModel) {
        onDispose { viewModel.flushPendingState() }
    }

    DisposableEffect(context) {
        onDispose {
            speechJob?.cancel()
            speechJob = null
            dictationJob?.cancel()
            dictationJob = null
            if (recorder.isRecording) viewModel.cancelVoiceNote(recorder)
            dictationRecorder.stop(delete = true)
            dictationController.cancel()
            listenPlaybackController.close()
        }
    }

    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val availableSlots = viewModel.remainingAttachmentSlots()
        if (uris.size > availableSlots) {
            Toast.makeText(context, "Attach up to ${SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_COUNT} files per message.", Toast.LENGTH_LONG).show()
        }
        uris.take(availableSlots).forEach { uri -> viewModel.attach(context, uri) }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_COUNT),
    ) { uris ->
        val availableSlots = viewModel.remainingAttachmentSlots()
        if (uris.size > availableSlots) {
            Toast.makeText(context, "Attach up to ${SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_COUNT} photos per message.", Toast.LENGTH_LONG).show()
        }
        uris.take(availableSlots).forEach { uri -> viewModel.attach(context, uri) }
    }
    var pendingVoicePermissionAction by rememberSaveable { mutableStateOf<VoicePermissionAction?>(null) }
    var isVoiceDictating by remember { mutableStateOf(false) }
    var isVoiceDictationTranscribing by remember { mutableStateOf(false) }
    var voiceDictationError by rememberSaveable { mutableStateOf<String?>(null) }
    val dictationDraftSession = remember { ComposerVoiceDraftUpdateSession() }
    lateinit var finishServerDictation: () -> Unit
    finishServerDictation = {
        if (!dictationRecorder.isRecording || isVoiceDictationTranscribing) {
            Unit
        } else {
            val file = dictationRecorder.stop()
            if (file == null) {
                isVoiceDictating = false
                voiceDictationError = dictationRecorder.lastErrorMessage ?: "Voice dictation was empty."
            } else {
                isVoiceDictationTranscribing = true
                isVoiceDictating = true
                dictationJob = speechScope.launch {
                    try {
                        val response = repository.transcribe(file)
                        val transcript = response.transcript?.trim().orEmpty()
                        require(response.error.isNullOrBlank() && transcript.isNotEmpty()) {
                            response.error ?: "The server did not return a transcript."
                        }
                        // iOS #1812: the first host transcript lands even when the draft changed
                        // while the user waited (or an empty draft reports a stale caret), so
                        // the words are never dropped; later edits still end the dictation.
                        dictationDraftSession.update(
                            transcript = transcript,
                            currentDraft = viewModel.state.value.draft,
                        )?.let(viewModel::updateDraft)
                        voiceDictationError = null
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        voiceDictationError = error.message ?: "Could not transcribe voice input."
                    } finally {
                        runCatching { file.delete() }
                        isVoiceDictationTranscribing = false
                        isVoiceDictating = false
                        dictationJob = null
                    }
                }
            }
        }
    }
    val beginVoiceDictation: () -> Unit = {
        when {
            isVoiceDictationTranscribing -> Unit
            isVoiceDictating && dictationRecorder.isRecording -> finishServerDictation()
            isVoiceDictating -> dictationController.stop()
            else -> {
                dictationDraftSession.begin(state.draft)
                voiceDictationError = null
                when (
                    DictationProviderPolicy.primaryProvider(
                        preference = dictationProviderPreference,
                        serverConfigured = true,
                        onDeviceSupported = dictationController.isOnDeviceRecognitionAvailable,
                    )
                ) {
                    DictationProvider.Server -> runCatching {
                        dictationRecorder.start { speechScope.launch { finishServerDictation() } }
                    }.onSuccess {
                        isVoiceDictating = true
                    }.onFailure { error ->
                        voiceDictationError = error.message ?: "Could not start server dictation."
                    }
                    DictationProvider.OnDevice -> dictationController.start(
                        onDeviceOnly = true,
                        onText = { transcript, _ ->
                            dictationDraftSession.update(
                                transcript = transcript,
                                currentDraft = viewModel.state.value.draft,
                            )?.let(viewModel::updateDraft)
                        },
                        onListeningChanged = { isVoiceDictating = it },
                        onError = { voiceDictationError = it },
                    )
                    null -> voiceDictationError = "On-device dictation is not available on this device."
                }
            }
        }
    }
    val beginVoiceNote: () -> Unit = {
        if (isVoiceDictating) dictationController.cancel { isVoiceDictating = it }
        if (dictationRecorder.isRecording) dictationRecorder.stop(delete = true)
        dictationJob?.cancel()
        dictationJob = null
        isVoiceDictating = false
        isVoiceDictationTranscribing = false
        voiceDictationError = null
        viewModel.startVoiceNote(recorder)
    }
    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingVoicePermissionAction
        pendingVoicePermissionAction = null
        if (granted) {
            when (action) {
                VoicePermissionAction.Dictation -> beginVoiceDictation()
                VoicePermissionAction.VoiceNote -> beginVoiceNote()
                null -> Unit
            }
        } else {
            voiceDictationError = "Microphone permission is required for voice input."
        }
    }
    val requestVoiceDictation: () -> Unit = {
        if (appLocked) {
            Unit
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginVoiceDictation()
        } else {
            pendingVoicePermissionAction = VoicePermissionAction.Dictation
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val requestVoiceNote: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginVoiceNote()
        } else {
            pendingVoicePermissionAction = VoicePermissionAction.VoiceNote
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    var showsModelPicker by rememberSaveable { mutableStateOf(false) }
    var modelPickerPendingModel by remember { mutableStateOf<ModelSummary?>(null) }
    var modelPickerError by remember { mutableStateOf<String?>(null) }
    var showsProfilePicker by rememberSaveable { mutableStateOf(false) }
    var showsReasoningPicker by rememberSaveable { mutableStateOf(false) }
    var showsWorkspacePicker by rememberSaveable { mutableStateOf(false) }
    var showsWorkspaceManager by rememberSaveable { mutableStateOf(false) }
    var showsAttachmentOptions by rememberSaveable { mutableStateOf(false) }
    var showsCameraCapture by rememberSaveable { mutableStateOf(false) }
    var selectedTextContext by remember { mutableStateOf<MessageActionContext?>(null) }
    var editingMessageContext by remember { mutableStateOf<MessageActionContext?>(null) }
    var editDiscardContext by remember { mutableStateOf<MessageActionContext?>(null) }
    var regenerateDiscardContext by remember { mutableStateOf<MessageActionContext?>(null) }
    var editMessageDraft by remember { mutableStateOf("") }
    var editingQueuedPrompt by remember { mutableStateOf<QueuedPrompt?>(null) }
    var queuedPromptDraft by remember { mutableStateOf("") }
    var showsClearConversationConfirmation by rememberSaveable { mutableStateOf(false) }
    var showsStopConfirmation by rememberSaveable { mutableStateOf(false) }
    var pendingNotificationOffer by remember { mutableStateOf<NotificationOffer.Offer?>(null) }
    var enableAlertsAfterPermission by remember { mutableStateOf(false) }
    val notificationOfferScope = rememberCoroutineScope()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (enableAlertsAfterPermission) {
            enableAlertsAfterPermission = false
            notificationOfferScope.launch {
                localSettingsRepository?.setResponseCompletionNotificationsEnabled(granted)
            }
        }
    }
    val enableLocalAlerts: () -> Unit = {
        val repository = localSettingsRepository
        if (repository != null) {
            when {
                canPostAndroidNotifications(context) -> {
                    notificationOfferScope.launch {
                        repository.setResponseCompletionNotificationsEnabled(true)
                    }
                }
                hasPostNotificationPermission(context) ||
                    hasRequestedResponseCompletionNotificationPermission -> {
                    notificationOfferScope.launch {
                        repository.setResponseCompletionNotificationsEnabled(false)
                    }
                    openAndroidAppSettings(context)
                }
                else -> {
                    enableAlertsAfterPermission = true
                    notificationOfferScope.launch {
                        repository.setHasRequestedResponseCompletionNotificationPermission(true)
                    }
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }
    var showsBtwFullScreen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.btw?.id) {
        if (state.btw == null) showsBtwFullScreen = false
    }
    var showsDelegatedWorkSheet by rememberSaveable { mutableStateOf(false) }
    val showsDelegatedWork = !state.isViewingCachedData && state.delegatedWork.activeCount > 0
    val openDelegatedWork: () -> Unit = {
        showsDelegatedWorkSheet = true
        viewModel.refreshDelegatedWork()
    }
    val requestStop: () -> Unit = {
        // iOS `ChatView.cancelStream` asks first only when the stop would discard a queued
        // prompt or deny an open request; any other Stop cancels at once.
        if (state.stopNeedsConfirmation) showsStopConfirmation = true else viewModel.cancel()
    }
    var turnDiffPresentation by remember { mutableStateOf<TurnDiffPresentation?>(null) }
    var autoVoiceConsumed by rememberSaveable(sessionId, autoStartVoice) { mutableStateOf(false) }
    var topBarHeightPx by remember(sessionId) { mutableIntStateOf(0) }
    var composerHeightPx by remember(sessionId) { mutableIntStateOf(0) }
    var statusStackHeightPx by remember(sessionId) { mutableIntStateOf(0) }
    // iOS #1941: a focused composer collapses request cards so they cannot cover queued prompts.
    var isComposerFocused by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val topBarHeight = with(density) { topBarHeightPx.toDp() }.takeIf { it > 0.dp } ?: 82.dp
    val statusBarHeight = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val statusStackHeight = with(density) { statusStackHeightPx.toDp() }
    val transcriptTopPadding =
        (topBarHeight - statusBarHeight).coerceAtLeast(0.dp) + statusStackHeight + 8.dp
    val composerHeight = with(density) { composerHeightPx.toDp() }.takeIf { it > 0.dp } ?: 160.dp
    val transcriptListState = rememberLazyListState()
    val isTranscriptDragged by transcriptListState.interactionSource.collectIsDraggedAsState()
    var followsTranscriptBottom by remember(sessionId) { mutableStateOf(true) }
    var transcriptScrollCooldownActive by remember(sessionId) { mutableStateOf(false) }
    var isReadingOlderTranscript by remember(sessionId) { mutableStateOf(false) }
    // One-shot completion scroll (`ChatCompletionScrollPolicy`, iOS `ChatScrollPolicy.swift:371`):
    // per run, the reader taking ownership blocks a jump to the completed response's beginning.
    val completionScrollPolicy = remember(sessionId) { ChatCompletionScrollPolicy() }
    var completionRunId by remember(sessionId) { mutableStateOf<String?>(null) }
    var completionRunCounter by remember(sessionId) { mutableIntStateOf(0) }
    var wasStreamingForCompletion by remember(sessionId) { mutableStateOf(false) }
    LaunchedEffect(state.isStreaming, sessionId) {
        if (state.isStreaming && !wasStreamingForCompletion) {
            completionRunCounter += 1
            val runId = state.activeStreamId ?: "run-$completionRunCounter"
            completionRunId = runId
            completionScrollPolicy.begin(runId, isFollowing = followsTranscriptBottom)
        }
        wasStreamingForCompletion = state.isStreaming
    }
    // iOS `da70c38d` (#1514/#415): a rewrap — rotation, a narrower window, a text-size change —
    // moves every row under the reader. Compose keeps the first visible row's pixel offset; this
    // puts back the same share of the row under the reading line, as iOS does.
    val reflowHold = remember(sessionId) { ChatReflowHold() }
    val readingLinePx = with(density) { transcriptTopPadding.roundToPx() }.toFloat()
    val reflowFollows by rememberUpdatedState(followsTranscriptBottom)
    val reflowDragged by rememberUpdatedState(isTranscriptDragged)
    LaunchedEffect(transcriptListState, sessionId, readingLinePx) {
        snapshotFlow {
            val layout = transcriptListState.layoutInfo
            Triple(
                layout.viewportSize.width,
                density.fontScale,
                layout.visibleItemsInfo.map { item ->
                    ChatReflowRow(item.index, item.offset.toFloat(), item.size.toFloat())
                },
            )
        }.collect { (width, fontScale, rows) ->
            val isAtTop = transcriptListState.firstVisibleItemIndex == 0 &&
                transcriptListState.firstVisibleItemScrollOffset <= 0
            val anchor = reflowHold.onLayout(
                width = width,
                fontScale = fontScale,
                rows = rows,
                readingLinePx = readingLinePx,
                isAtTop = isAtTop,
                isFollowing = reflowFollows,
                isDragged = reflowDragged,
            ) ?: return@collect
            val row = rows.firstOrNull { it.index == anchor.itemIndex } ?: return@collect
            val delta = ChatReflowPolicy.deltaPx(anchor, row, readingLinePx)
            if (delta != 0f) transcriptListState.dispatchRawDelta(delta)
        }
    }
    val nearBottomTolerancePx = with(density) {
        (if (state.isStreaming) 160.dp else 80.dp).roundToPx()
    }
    val readingOlderHysteresisPx = with(density) { 64.dp.roundToPx() }
    val isTranscriptAtBottom by remember(sessionId, transcriptListState) {
        derivedStateOf {
            val layout = transcriptListState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()
            isTranscriptBottomVisible(
                totalItemsCount = layout.totalItemsCount,
                lastVisibleIndex = lastVisible?.index ?: -1,
                lastVisibleOffset = lastVisible?.offset ?: 0,
                lastVisibleSize = lastVisible?.size ?: 0,
                viewportEndOffset = layout.viewportEndOffset,
            )
        }
    }
    val isTranscriptNearBottomNow by remember(sessionId, transcriptListState, nearBottomTolerancePx) {
        derivedStateOf {
            val layout = transcriptListState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()
            isTranscriptNearBottom(
                totalItemsCount = layout.totalItemsCount,
                lastVisibleIndex = lastVisible?.index ?: -1,
                lastVisibleOffset = lastVisible?.offset ?: 0,
                lastVisibleSize = lastVisible?.size ?: 0,
                viewportEndOffset = layout.viewportEndOffset,
                tolerancePixels = nearBottomTolerancePx,
            )
        }
    }

    LaunchedEffect(isTranscriptDragged) {
        if (isTranscriptDragged) {
            transcriptScrollCooldownActive = true
            completionScrollPolicy.readerDidInteract()
        } else {
            delay(TRANSCRIPT_USER_SCROLL_COOLDOWN_MILLIS)
            transcriptScrollCooldownActive = false
        }
    }

    LaunchedEffect(transcriptListState, isTranscriptDragged, nearBottomTolerancePx, readingOlderHysteresisPx) {
        snapshotFlow {
            val layout = transcriptListState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()
            val isNearBottom = isTranscriptNearBottom(
                totalItemsCount = layout.totalItemsCount,
                lastVisibleIndex = lastVisible?.index ?: -1,
                lastVisibleOffset = lastVisible?.offset ?: 0,
                lastVisibleSize = lastVisible?.size ?: 0,
                viewportEndOffset = layout.viewportEndOffset,
                tolerancePixels = nearBottomTolerancePx,
            )
            val distanceFromBottom = when {
                layout.totalItemsCount == 0 -> 0
                lastVisible?.index != layout.totalItemsCount - 1 -> Int.MAX_VALUE
                else -> (lastVisible.offset + lastVisible.size - layout.viewportEndOffset).coerceAtLeast(0)
            }
            TranscriptScrollMetrics(
                observation = TranscriptScrollObservation(
                    isUserDragging = isTranscriptDragged,
                    lastScrolledBackward = transcriptListState.lastScrolledBackward,
                    isNearBottom = isNearBottom,
                ),
                distanceFromBottomPixels = distanceFromBottom,
            )
        }.collect { metrics ->
            followsTranscriptBottom = transcriptFollowState(
                currentlyFollowing = followsTranscriptBottom,
                observation = metrics.observation,
            )
            isReadingOlderTranscript = transcriptReadingOlderState(
                currentlyReadingOlder = isReadingOlderTranscript,
                isNearBottom = metrics.observation.isNearBottom,
                distanceFromBottomPixels = metrics.distanceFromBottomPixels,
                nearBottomTolerancePixels = nearBottomTolerancePx,
                hysteresisPixels = readingOlderHysteresisPx,
            )
        }
    }

    LaunchedEffect(
        state.messages.size,
        state.messages.lastOrNull()?.displayText?.length,
        state.liveReasoning,
        state.liveToolActivity,
        state.delegatedWork.activeCount,
        state.responseCompletionTrigger,
        state.isLoading,
        composerHeightPx,
        statusStackHeightPx,
        transcriptScrollCooldownActive,
        composerPreferences.completionPosition,
    ) {
        // iOS `SessionChatPreferences.CompletionPosition.beginning`: a completed response's
        // own scroll effect takes the viewport to its start instead of the bottom.
        val pinsCompletionBeginning = !state.isStreaming &&
            state.error == null &&
            state.responseCompletionTrigger > 0 &&
            composerPreferences.completionPosition == CompletionPosition.Beginning
        if (pinsCompletionBeginning) return@LaunchedEffect
        if (!shouldAutoScrollTranscript(
                followsBottom = followsTranscriptBottom,
                isScrollInProgress = transcriptListState.isScrollInProgress,
                isUserScrollCooldownActive = transcriptScrollCooldownActive,
            )
        ) {
            return@LaunchedEffect
        }
        delay(32)
        if (!shouldAutoScrollTranscript(
                followsBottom = followsTranscriptBottom,
                isScrollInProgress = transcriptListState.isScrollInProgress,
                isUserScrollCooldownActive = transcriptScrollCooldownActive,
            )
        ) {
            return@LaunchedEffect
        }
        val lastItem = transcriptListState.layoutInfo.totalItemsCount - 1
        if (lastItem >= 0) transcriptListState.animateScrollToItem(lastItem)
    }

    LaunchedEffect(isTranscriptAtBottom, followsTranscriptBottom, transcriptScrollCooldownActive) {
        if (
            isTranscriptAtBottom ||
            !followsTranscriptBottom ||
            transcriptListState.isScrollInProgress ||
            transcriptScrollCooldownActive
        ) {
            return@LaunchedEffect
        }
        // AndroidView-backed Markdown can grow after the message-count effect fires.
        // Re-anchor once the next frame has committed the measured height.
        withFrameNanos { }
        if (
            followsTranscriptBottom &&
            !transcriptListState.isScrollInProgress &&
            !transcriptScrollCooldownActive
        ) {
            val lastItem = transcriptListState.layoutInfo.totalItemsCount - 1
            if (lastItem >= 0) transcriptListState.scrollToItem(lastItem, Int.MAX_VALUE)
        }
    }

    LaunchedEffect(transcriptListState, followsTranscriptBottom, transcriptScrollCooldownActive) {
        snapshotFlow { transcriptListState.isScrollInProgress }.collect { isScrollInProgress ->
            if (
                isScrollInProgress ||
                !followsTranscriptBottom ||
                transcriptScrollCooldownActive ||
                isTranscriptAtBottom
            ) {
                return@collect
            }
            // Content can grow while an earlier follow animation is still running.
            // Catch up after it settles so the transcript cannot remain one layout behind.
            withFrameNanos { }
            if (
                followsTranscriptBottom &&
                !transcriptListState.isScrollInProgress &&
                !transcriptScrollCooldownActive
            ) {
                val lastItem = transcriptListState.layoutInfo.totalItemsCount - 1
                if (lastItem >= 0) transcriptListState.scrollToItem(lastItem, Int.MAX_VALUE)
            }
        }
    }

    LaunchedEffect(state.showsReasoningControl) {
        if (!state.showsReasoningControl) {
            showsReasoningPicker = false
        }
    }
    LaunchedEffect(state.showsProfileControl) {
        if (!state.showsProfileControl) {
            showsProfilePicker = false
        }
    }

    val copyText: (String) -> Unit = { text ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Hermex message", text))
    }
    val handleQueuedPromptAction: (String, QueuedPrompt.Action) -> Unit = { rowId, action ->
        state.queuedPrompt(rowId)?.let { prompt ->
            when (action) {
                QueuedPrompt.Action.Edit -> {
                    queuedPromptDraft = prompt.rawText
                    editingQueuedPrompt = prompt
                }
                QueuedPrompt.Action.SteerNow -> viewModel.steerQueuedPrompt(prompt)
                QueuedPrompt.Action.Delete -> viewModel.deleteQueuedPrompt(prompt)
            }
        }
    }
    val listenText: (MessageActionContext?, String) -> Unit = { actionContext, fallbackText ->
        val text = actionContext?.listenText ?: fallbackText
        val messageId = actionContext?.messageId ?: "assistant-${text.hashCode()}"
        speechJob?.cancel()
        if (listenPlaybackState.activeMessageId == messageId) {
            listenPlaybackController.stop()
        } else {
            val requestGeneration = listenPlaybackController.beginLoading(messageId)
            speechJob = speechScope.launch {
                val audio = if (ServerTtsPolicy.shouldUseServer(text, onHermes = state.isHostSessionCanonical)) {
                    viewModel.synthesizeSpeech(text)
                } else {
                    null
                }
                if (!isActive || !listenPlaybackController.isCurrent(requestGeneration, messageId)) {
                    return@launch
                }
                val played = audio?.takeIf { it.isNotEmpty() }?.let { bytes ->
                    listenPlaybackController.startServerAudio(
                        requestGeneration = requestGeneration,
                        messageId = messageId,
                        title = "Hermex response",
                        audio = bytes,
                    )
                } == true
                if (!played && isActive) {
                    listenPlaybackController.startOnDevice(requestGeneration, messageId, text)
                }
            }
        }
    }

    LaunchedEffect(listenPlaybackState.phase) {
        while (listenPlaybackState.phase == ListenPlaybackPhase.Playing && listenPlaybackState.hasSeekableAudio) {
            delay(200)
            listenPlaybackController.refreshProgress()
        }
    }
    val transcriptMessagesAfter: (MessageActionContext) -> Int = remember(
        state.messages,
        chatDisplaySettings.showThinkingAndToolCards,
    ) {
        { context ->
            state.messages.indices.count { index ->
                index > context.visibleIndex &&
                    state.messages[index].shouldRenderTranscriptItem(chatDisplaySettings.showThinkingAndToolCards)
            }
        }
    }

    LaunchedEffect(consumeSharedDraft, sharedDraftStore) {
        if (consumeSharedDraft) {
            sharedDraftStore?.loadPendingDraft(removeAfterLoad = false)?.let { draft ->
                viewModel.consumeSharedDraft(context, draft) { remainingAttachments ->
                    sharedDraftStore.commitImportedDraft(draft.createdAtEpochMillis, remainingAttachments)
                }
            }
        }
    }

    // A Git or workspace source route leaves its comment Markdown in SharedDraftStore;
    // fold it in on return even when the lifecycle event does not beat the composition.
    LaunchedEffect(sharedDraftStore, viewModel) {
        sharedDraftStore?.loadPendingReviewCommentDraft(removeAfterLoad = true)
            ?.takeIf { it.isNotBlank() }
            ?.let(viewModel::appendReviewCommentMarkdown)
    }

    LaunchedEffect(autoStartVoice, autoVoiceConsumed, appLocked) {
        if (autoStartVoice && !autoVoiceConsumed && !appLocked) {
            autoVoiceConsumed = true
            requestVoiceDictation()
        }
    }

    // The app lock's cover sits over an active chat, so dictation must not keep recording behind
    // it (iOS `ChatComposerView` `.task(id: AppLock.shared.isLocked)` suspends voice input).
    LaunchedEffect(appLocked) {
        if (!appLocked) return@LaunchedEffect
        if (isVoiceDictating) dictationController.cancel { isVoiceDictating = it }
        if (dictationRecorder.isRecording) dictationRecorder.stop(delete = true)
        dictationJob?.cancel()
        dictationJob = null
        isVoiceDictating = false
        isVoiceDictationTranscribing = false
        pendingVoicePermissionAction = null
    }

    LaunchedEffect(botTurnNotifications, viewModel) {
        botTurnNotifications.monitor(viewModel.state)
    }

    DisposableEffect(botTurnNotifications) {
        onDispose { botTurnNotifications.release() }
    }

    // #648: the open chat owns its turn card again — an app-level watch for it goes quiet.
    LaunchedEffect(serverId, sessionId) {
        TurnNotificationWatchRegistry.watch?.stop(serverId, sessionId)
    }

    LaunchedEffect(state.isStreaming) {
        if (state.isStreaming) {
            streamNotifier.monitor(
                serverId = serverId,
                sessionId = sessionId,
                state = viewModel.state,
                completionNotificationsEnabled = { latestResponseCompletionNotificationsEnabled },
                showResponseExcerpts = { latestShowResponseExcerpts },
            )
        }
    }

    DisposableEffect(streamNotifier, serverId, sessionId) {
        onDispose {
            val current = viewModel.state.value
            val watch = TurnNotificationWatchRegistry.watch
            // #648: a turn that still runs when the chat screen closes keeps its card. A canonical
            // Hermes host turn has no WebUI stream id for StreamRecoveryService to follow, so the
            // app-level watch polls `session.active_list`, keeps the card updated and posts the
            // response-complete notification when the session goes quiet. Everything else is
            // cleared on leave as #623 asks.
            val handedOver = watch != null &&
                (current.isStreaming || current.hostTurnRunning) &&
                current.activeStreamId.isNullOrBlank()
            streamNotifier.release(serverId, sessionId, clear = !handedOver)
            if (handedOver) {
                watch.watch(
                    serverId = serverId,
                    serverUrl = repository.serverUrl,
                    sessionId = sessionId,
                    keys = listOfNotNull(current.hostStoredSessionId, current.hostSessionId, sessionId),
                    title = current.sessionTitle,
                    startedAtMillis = current.activeRunStartedAtMillis,
                )
            }
        }
    }

    LaunchedEffect(state.responseCompletionTrigger) {
        if (state.responseCompletionTrigger > 0) viewModel.refreshCompletedTranscriptIfNeeded()
    }

    // The one-time notification offer after a run starts from the phone (iOS
    // `ChatView.offerNotificationsIfNeeded`, #863). Claiming marks it offered before the
    // alert shows, so it is asked once per install and never again; a chat that left the
    // screen while the answer was read shows nothing and leaves the offer for a later run.
    val lifecycleOwner = LocalLifecycleOwner.current
    // Git and workspace source surfaces run on their own routes and leave a review comment's
    // Markdown in SharedDraftStore; fold it into this chat's draft when the chat resumes, as
    // iOS's reviewCommentHook updates draftMessage directly while the sheet stays over the chat.
    val reviewDraftStore = sharedDraftStore
    DisposableEffect(lifecycleOwner, reviewDraftStore, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reviewDraftStore?.loadPendingReviewCommentDraft(removeAfterLoad = true)
                    ?.takeIf { it.isNotBlank() }
                    ?.let(viewModel::appendReviewCommentMarkdown)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // Read finished Hermes replies aloud (iOS `ChatView.announceCompletedReply`, #1936):
    // Android's equivalent is the accessibility manager's announcement; the system screen
    // reader is the only switch, matching VoiceOver with no app preference on iOS.
    val accessibilityManager = remember(context) {
        context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }
    val announcementView = LocalView.current
    val replyReadAloudTracker = remember { TranscriptReplyReadAloudTracker() }
    var isChatSceneActive by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner, replyReadAloudTracker) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isChatSceneActive = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> {
                    isChatSceneActive = false
                    replyReadAloudTracker.forgetWatchedRuns()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            replyReadAloudTracker.forgetWatchedRuns()
        }
    }
    val completedReply = state.completedReply
    var lastObservedRunId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.activeRunId, completedReply, isChatSceneActive) {
        val screenReaderRunning = accessibilityManager
            ?.let { it.isEnabled && it.isTouchExplorationEnabled } == true
        replyReadAloudTracker.replyToRead(
            reply = completedReply,
            screenReaderRunning = screenReaderRunning,
            isOnScreen = true,
            isSceneActive = isChatSceneActive,
        )?.let(announcementView::announceForAccessibility)
        val runId = state.activeRunId
        replyReadAloudTracker.onActiveRunChanged(
            previousRunId = lastObservedRunId,
            runId = runId,
            isOnScreen = true,
            isSceneActive = isChatSceneActive,
        )
        lastObservedRunId = runId
    }
    val latestOnOpenNotificationSettings by rememberUpdatedState(onOpenNotificationSettings)
    val latestLocalSettingsRepository by rememberUpdatedState(localSettingsRepository)
    LaunchedEffect(state.notificationOfferTrigger) {
        if (state.notificationOfferTrigger <= 0) return@LaunchedEffect
        val repository = latestLocalSettingsRepository ?: return@LaunchedEffect
        val offer = NotificationOffer.claim(
            hasOffered = { repository.notificationOfferHasOffered.first() },
            localAlertsEnabled = { repository.responseCompletionNotificationsEnabled.first() },
            authorizationStatus = {
                androidNotificationAuthorizationStatus(
                    context = context,
                    hasRequestedPermission = repository
                        .hasRequestedResponseCompletionNotificationPermission
                        .first(),
                )
            },
            isCurrent = { lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
            isPaired = { chatPushSession.state.value is PushPairingState.Paired },
            canPair = { chatPushSession.deviceRegistrationAvailable },
            markOffered = { repository.setNotificationOfferHasOffered(true) },
        ) ?: return@LaunchedEffect
        pendingNotificationOffer = offer
    }

    LaunchedEffect(viewModel, sessionId, hapticsEnabled) {
        var previousIsStreaming = viewModel.state.value.isStreaming
        var previousCompletionTrigger = viewModel.state.value.responseCompletionTrigger
        viewModel.state
            .map { Triple(it.isStreaming, it.responseCompletionTrigger, it.error != null) }
            .distinctUntilChanged()
            .collect { (isStreaming, completionTrigger, hasError) ->
                if (hapticsEnabled) {
                    when (
                        ChatHapticPolicy.eventForTransition(
                            previousIsStreaming = previousIsStreaming,
                            currentIsStreaming = isStreaming,
                            previousCompletionTrigger = previousCompletionTrigger,
                            currentCompletionTrigger = completionTrigger,
                            hasError = hasError,
                        )
                    ) {
                        ChatHapticEvent.MessageSent -> hapticView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        ChatHapticEvent.ResponseCompleted -> hapticView.performHapticFeedback(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                HapticFeedbackConstants.CONFIRM
                            } else {
                                HapticFeedbackConstants.LONG_PRESS
                            },
                        )
                        ChatHapticEvent.StreamCancelled -> hapticView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        ChatHapticEvent.None -> Unit
                    }
                }
                previousIsStreaming = isStreaming
                previousCompletionTrigger = completionTrigger
            }
    }

    LaunchedEffect(viewModel, hapticsEnabled, streamingPulseEnabled) {
        var previousTrigger = viewModel.state.value.streamingPulseTrigger
        viewModel.state
            .map { it.streamingPulseTrigger }
            .distinctUntilChanged()
            .collect { trigger ->
                if (
                    StreamingPulsePolicy.shouldPulse(
                        previousTrigger = previousTrigger,
                        currentTrigger = trigger,
                        hapticsEnabled = hapticsEnabled,
                        streamingPulseEnabled = streamingPulseEnabled,
                    )
                ) {
                    hapticView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                previousTrigger = trigger
            }
    }

    LaunchedEffect(gitViewModel, state.responseCompletionTrigger, state.isStreaming) {
        if (!state.isStreaming) {
            gitViewModel?.refresh()
        }
    }

    val transcriptLinkHandler: (String) -> Boolean = { destination ->
        when (val outcome = ChatTranscriptLinkPolicy.route(destination, chatWorkspaceRoot, isHermesSession)) {
            ChatTranscriptLinkPolicy.Outcome.NotHandled -> false
            is ChatTranscriptLinkPolicy.Outcome.OpenHTMLReport -> {
                if (htmlReportLoader != null) {
                    externalHTMLReport = TranscriptMediaReference(outcome.path)
                    true
                } else {
                    false
                }
            }
        }
    }
    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            CompositionLocalProvider(
                LocalLayoutDirection provides chatLayoutDirection,
                LocalTranscriptLinkHandler provides transcriptLinkHandler,
                LocalTranscriptMediaFileLoader provides viewModel::transcriptMediaFileData,
                LocalTranscriptWorkspaceRoot provides chatWorkspaceRoot,
                LocalToolCallImageContext provides toolCallImageContext,
            ) {
                Column(Modifier.fillMaxSize()) {
            if (state.isLoading && state.messages.isEmpty()) {
                ChatTranscriptLoadingSkeleton()
            } else if (state.showsTranscriptErrorState) {
                ChatTranscriptErrorState(
                    errorMessage = state.error.orEmpty(),
                    onRetry = viewModel::load,
                )
            } else if (state.messages.isEmpty() && state.compressionReferenceCard == null && state.pendingClarification == null && state.error == null && state.forkOrigin == null && state.waitingSend == null && state.lostTurn == null && state.queuePause == null && state.queuedPrompts.isEmpty() && state.queuedDrafts.isEmpty() && !state.showsTurnOutcome && !showsDelegatedWork) {
                ChatTranscriptEmptyState()
            } else {
                val transcriptActivityAnchorIDs = remember(
                    state.messages,
                    state.messagesOffset,
                    state.completedToolCallGroups,
                    chatDisplaySettings.showThinkingAndToolCards,
                ) {
                    val offset = state.messagesOffset
                    val showCards = chatDisplaySettings.showThinkingAndToolCards
                    if (!showCards) {
                        emptySet()
                    } else {
                        buildSet {
                            state.completedToolCallGroups.forEach { group ->
                                state.messages.getOrNull(group.afterMessageIndex)?.let { message ->
                                    add(TranscriptTurnClassifier.anchorID(message, group.afterMessageIndex, offset))
                                }
                            }
                            state.messages.forEachIndexed { index, message ->
                                if (
                                    message.role == "assistant" &&
                                    (message.reasoning.orEmpty().any { it.text?.isNotBlank() == true } ||
                                        message.toolCalls?.isNotEmpty() == true)
                                ) {
                                    add(TranscriptTurnClassifier.anchorID(message, index, offset))
                                }
                            }
                        }
                    }
                }
                val transcriptRows = remember(
                    state.messages,
                    state.messagesOffset,
                    state.isStreaming,
                    transcriptActivityAnchorIDs,
                ) {
                    val offset = state.messagesOffset
                    val streamingAnchorID = if (state.isStreaming) {
                        state.messages.indexOfLast { it.id == "streaming" }.takeIf { it >= 0 }?.let { index ->
                            TranscriptTurnClassifier.anchorID(state.messages[index], index, offset)
                        }
                    } else {
                        null
                    }
                    transcriptMessages(
                        messages = state.messages,
                        messageOffset = offset,
                        preservingEmptyAssistantID = streamingAnchorID,
                        renderedActivityAnchorIDs = transcriptActivityAnchorIDs,
                    )
                }
                // One heading per turn, even when folding is off (iOS `TranscriptTurnHeadings`, #1936).
                val transcriptTurnHeadings = remember(transcriptRows, transcriptActivityAnchorIDs) {
                    TranscriptTurnHeadings.derive(
                        transcriptMessages = transcriptRows,
                        activityAnchorIDs = transcriptActivityAnchorIDs,
                        rendersBubble = { message ->
                            message.displayText.trim().isNotEmpty() ||
                                (message.role == "user" && message.attachments?.isNotEmpty() == true)
                        },
                    )
                }
                val transcriptTurnFolds = remember(
                    state.messages,
                    state.messagesOffset,
                    state.completedToolCallGroups,
                    state.isStreaming,
                    state.latestRunOutcome,
                    chatDisplaySettings.showThinkingAndToolCards,
                    chatDisplaySettings.foldsSettledTurns,
                    transcriptActivityAnchorIDs,
                    transcriptRows,
                ) {
                    if (!chatDisplaySettings.foldsSettledTurns) {
                        // iOS `foldsSettledTurns ? TranscriptTurnFolds.derive(...) : .none`.
                        TranscriptTurnFolds.none
                    } else {
                        val offset = state.messagesOffset
                        val streamingAnchorID = if (state.isStreaming) {
                            state.messages.indexOfLast { it.id == "streaming" }.takeIf { it >= 0 }?.let { index ->
                                TranscriptTurnClassifier.anchorID(state.messages[index], index, offset)
                            }
                        } else {
                            null
                        }
                        TranscriptTurnFolds.derive(
                            transcriptMessages = transcriptRows,
                            messages = state.messages,
                            messageOffset = offset,
                            activityAnchorIDs = transcriptActivityAnchorIDs,
                            rendersBubble = { message ->
                                message.displayText.trim().isNotEmpty() ||
                                    (message.role == "user" && message.attachments?.isNotEmpty() == true)
                            },
                            isStreamActive = state.isStreaming,
                            streamingAssistantMessageID = streamingAnchorID,
                            latestRunOutcome = state.latestRunOutcome,
                        )
                    }
                }
                val renderedMessages = remember(
                    state.messages,
                    state.messagesOffset,
                    state.completedToolCallGroups,
                    state.compressionReferenceCard,
                    chatDisplaySettings.showThinkingAndToolCards,
                    transcriptTurnFolds,
                    state.expandedTurnKeys,
                ) {
                    val offset = state.messagesOffset
                    val showCards = chatDisplaySettings.showThinkingAndToolCards
                    state.messages.mapIndexedNotNull { index, message ->
                        val renderID = "transcript:${offset + index}"
                        val foldState = transcriptTurnFolds.rowState(renderID, state.expandedTurnKeys)
                        val showsActivity = foldState?.hidesActivity != true
                        val showsBubble = foldState?.hidesBubble != true
                        val hasCompletedToolGroup = showCards && showsActivity &&
                            state.completedToolCallGroups.any { it.afterMessageIndex == index }
                        val hasCompressionReference = state.compressionReferenceCard?.afterMessageIndex == index
                        val rendersBubble = showsBubble && (
                            message.displayText.trim().isNotEmpty() ||
                                message.attachments?.isNotEmpty() == true
                            )
                        val rendersInlineActivity = showCards && showsActivity &&
                            (message.reasoning.orEmpty().any { it.text?.isNotBlank() == true } ||
                                message.toolCalls?.isNotEmpty() == true)
                        val shouldRender = if (message.role == "assistant") {
                            foldState?.fold != null ||
                                rendersBubble ||
                                rendersInlineActivity ||
                                hasCompletedToolGroup ||
                                hasCompressionReference
                        } else {
                            (message.shouldRenderTranscriptItem(showCards) && showsBubble) ||
                                hasCompletedToolGroup ||
                                hasCompressionReference
                        }
                        if (shouldRender) IndexedValue(index, message) else null
                    }
                }
                val leadingTranscriptItemCount = (if (state.forkOrigin != null) 1 else 0) +
                    (if (state.hasOlderMessages) 1 else 0) +
                    (if (state.compressionReferenceCard != null && state.compressionReferenceCard?.afterMessageIndex == null) 1 else 0)
                // iOS `ChatView.scrollToHydratedCompletionIfReady`: with "Show beginning of
                // completed response", once a run completes the viewport moves to the final
                // reply's top — unless the reader took ownership during the run.
                LaunchedEffect(
                    state.responseCompletionTrigger,
                    state.isStreaming,
                    state.error,
                    renderedMessages,
                    composerPreferences.completionPosition,
                ) {
                    if (state.responseCompletionTrigger <= 0 || state.isStreaming || state.error != null) {
                        return@LaunchedEffect
                    }
                    if (composerPreferences.completionPosition != CompletionPosition.Beginning) {
                        return@LaunchedEffect
                    }
                    val runId = completionRunId ?: return@LaunchedEffect
                    val offset = state.messagesOffset
                    val bubbleRows = transcriptMessages(
                        messages = state.messages,
                        messageOffset = offset,
                        renderedActivityAnchorIDs = emptySet(),
                    )
                    val terminalReplyRenderIDs = TranscriptMessageMetaPolicy.terminalReplyRenderIDs(
                        transcriptMessages = bubbleRows,
                        messages = state.messages,
                        messageOffset = offset,
                        rendersBubble = { message ->
                            message.displayText.trim().isNotEmpty() ||
                                (message.role == "user" && message.attachments?.isNotEmpty() == true)
                        },
                        isStreamActive = state.isStreaming,
                        streamingAssistantMessageID = null,
                    )
                    val finalRenderID = ChatCompletionScrollPolicy.finalResponseRenderID(
                        transcriptMessages = bubbleRows,
                        terminalReplyRenderIDs = terminalReplyRenderIDs,
                    ) ?: return@LaunchedEffect
                    val finalRow = bubbleRows.lastOrNull { it.renderID == finalRenderID }
                        ?: return@LaunchedEffect
                    val itemIndex = ChatCompletionScrollPolicy.transcriptItemIndex(
                        renderedMessageIndices = renderedMessages.map { it.index },
                        targetMessageIndex = finalRow.loadedIndex,
                        leadingItemCount = leadingTranscriptItemCount,
                    ) ?: return@LaunchedEffect
                    val consumed = completionScrollPolicy.consumeCompletion(
                        streamID = runId,
                        enabled = true,
                        sceneIsActive = true,
                    )
                    if (!consumed) return@LaunchedEffect
                    withFrameNanos { }
                    followsTranscriptBottom = false
                    isReadingOlderTranscript = false
                    transcriptListState.scrollToItem(itemIndex, 0)
                }
                val settledPlanAnchorIndex = remember(state.messages, state.settledPlan) {
                    val settled = state.settledPlan ?: return@remember -1
                    val byId = settled.afterMessageId?.let { id ->
                        state.messages.indexOfLast { message -> (message.messageId ?: message.id) == id }
                    } ?: -1
                    if (byId >= 0) {
                        byId
                    } else if (settled.followsLastPrompt) {
                        state.messages.indexOfLast { message -> message.role == "user" }
                    } else {
                        -1
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = statusBarHeight)
                        .testTag("chat_transcript")
                        .hermexHazeSource(key = "chat-transcript"),
                    state = transcriptListState,
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = transcriptTopPadding,
                        bottom = composerHeight + 40.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    state.forkOrigin?.let { origin ->
                        item("fork-origin") {
                            ForkOriginRow(origin = origin, onOpen = { onOpenChat(origin.parentSessionId) })
                        }
                    }
                    if (state.hasOlderMessages) {
                        item("load-older-messages") {
                            LoadOlderMessagesButton(
                                isLoading = state.isLoadingOlderMessages,
                                onClick = viewModel::loadOlderMessages,
                            )
                        }
                    }
                    state.compressionReferenceCard
                        ?.takeIf { it.afterMessageIndex == null }
                        ?.let { card ->
                            item("compression-reference-top") {
                                CompressionReferenceMarkerCard(card)
                            }
                    }
                    items(
                        renderedMessages,
                        key = { item ->
                            val message = item.value
                            "message-${state.messagesOffset + item.index}-${message.messageId ?: message.id ?: message.role.orEmpty()}"
                        },
                    ) { item ->
                        val index = item.index
                        val message = item.value
                        val visibleText = message.visibleDisplayText(chatDisplaySettings.hidesAttachmentPaths)
                        val foldState = transcriptTurnFolds.rowState(
                            renderID = "transcript:${state.messagesOffset + index}",
                            expandedTurnKeys = state.expandedTurnKeys,
                        )
                        val showsActivity = foldState?.hidesActivity != true
                        val showsBubble = foldState?.hidesBubble != true
                        val enabledCards = chatDisplaySettings.showThinkingAndToolCards && showsActivity
                        val completedToolGroups = state.completedToolCallGroups.filter { it.afterMessageIndex == index }
                        val actionContext = MessageActionContextResolver.contextFor(
                            message = message,
                            visibleIndex = index,
                            messagesOffset = state.messagesOffset,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            transcriptTurnHeadings["transcript:${state.messagesOffset + index}"]?.let { speaker ->
                                TranscriptTurnHeading(
                                    label = when (speaker) {
                                        TranscriptTurnSpeaker.User -> localizedString("You")
                                        TranscriptTurnSpeaker.Agent -> localizedString("Assistant")
                                    },
                                )
                            }
                            foldState?.fold?.let { fold ->
                                TranscriptTurnFoldRowView(
                                    fold = fold,
                                    isExpanded = foldState.isExpanded,
                                    onToggle = { viewModel.toggleTurnFold(fold.turnKey) },
                                )
                            }
                            if (enabledCards) {
                                completedToolGroups.forEach { group ->
                                    CompletedToolActivityCard(
                                        group = group,
                                        startsExpanded = chatDisplaySettings.toolCardsStartExpanded,
                                    )
                                }
                            }
                            if (showsBubble && message.shouldRenderTranscriptItem(enabledCards)) {
                                MessageRow(
                                    message = message,
                                    isStreamingMessage = state.isStreaming && message.id == "streaming",
                                    showThinkingAndToolCards = enabledCards,
                                    thinkingCardsStartExpanded = chatDisplaySettings.thinkingCardsStartExpanded,
                                    toolCardsStartExpanded = chatDisplaySettings.toolCardsStartExpanded,
                                    hidesAttachmentPaths = chatDisplaySettings.hidesAttachmentPaths,
                                    showsAssistantTurnTimestamps = chatDisplaySettings.showsAssistantTurnTimestamps,
                                    showsResponseSpeed = chatDisplaySettings.showsResponseSpeed,
                                    wrapsCodeBlockLines = chatDisplaySettings.wrapsCodeBlockLines,
                                    streamedTextAnimationEnabled = chatDisplaySettings.streamedTextAnimationEnabled,
                                    loadTranscriptMediaImage = viewModel::transcriptMediaThumbnail,
                                    loadAttachmentFile = viewModel::attachmentTextFile,
                                    openMedia = if (viewModel.canOpenHermesMediaFile) viewModel::hermesMediaFile else null,
                                    htmlReportLoader = htmlReportLoader,
                                    transcriptCacheNamespace = "$serverId|$sessionId",
                                    actionContext = actionContext,
                                    chatPolicy = state.chatPolicy,
                                    isListening = listenPlaybackState.activeMessageId == actionContext?.messageId,
                                    messageActionEnabled = !state.isViewingCachedData && !state.isStreaming && !state.isRunningSessionAction,
                                    isRegeneratingMessage = state.isRegeneratingMessage,
                                    isEditingMessage = state.isEditingMessage,
                                    isForkingMessage = state.isForkingMessage,
                                    onCopy = { copyText(actionContext?.copyText ?: visibleText) },
                                    onListen = { listenText(actionContext, visibleText) },
                                    onSelectText = { selectedTextContext = it },
                                    onAskHermex = viewModel::addSelectedPassage,
                                    onEdit = {
                                        editMessageDraft = it.copyText
                                        if (transcriptMessagesAfter(it) > 0) {
                                            editDiscardContext = it
                                        } else {
                                            editingMessageContext = it
                                        }
                                    },
                                    onRegenerate = {
                                        if (transcriptMessagesAfter(it) > 0) {
                                            regenerateDiscardContext = it
                                        } else {
                                            viewModel.regenerateAssistantResponse(it)
                                        }
                                    },
                                    onFork = viewModel::forkFromMessage,
                                )
                            }
                            state.compressionReferenceCard
                                ?.takeIf { it.afterMessageIndex == index }
                                ?.let { card ->
                                    CompressionReferenceMarkerCard(card)
                                }
                            state.settledPlan
                                ?.takeIf { index == settledPlanAnchorIndex }
                                ?.let { settled ->
                                    PlanRow(plan = settled.plan, onCopy = copyText)
                                }
                            if (showsTurnChangesRecap && turnChangesAnchorIndex == index) {
                                GitTurnChangesCard(
                                    summary = turnChangesSummary,
                                    onOpenAll = {
                                        val files = turnChangesSummary.diffFiles
                                        if (files.isNotEmpty()) {
                                            turnDiffPresentation = TurnDiffPresentation(files = files)
                                        } else {
                                            onOpenGit()
                                        }
                                    },
                                    onOpenFile = { file ->
                                        turnDiffPresentation = TurnDiffPresentation(files = listOf(file), initialPath = file.gitPath())
                                    },
                                )
                            }
                        }
                    }
                    if (chatDisplaySettings.showThinkingAndToolCards && state.liveActivitySegments.isNotEmpty()) {
                        val lastReasoningIndex = state.liveActivitySegments.indexOfLast {
                            it.kind == LiveActivitySegment.Kind.Reasoning
                        }
                        state.liveActivitySegments.forEachIndexed { segmentIndex, segment ->
                            item("live-activity-${segment.id}") {
                                when (segment.kind) {
                                    LiveActivitySegment.Kind.Reasoning -> {
                                        val text = state.liveReasoning.substring(
                                            segment.range.first.coerceIn(0, state.liveReasoning.length),
                                            (segment.range.last + 1).coerceIn(0, state.liveReasoning.length),
                                        )
                                        if (text.isNotBlank()) {
                                            ReasoningAccessoryCard(
                                                text = text,
                                                isLive = segmentIndex == lastReasoningIndex,
                                                startsExpanded = chatDisplaySettings.thinkingCardsStartExpanded,
                                            )
                                        }
                                    }
                                    LiveActivitySegment.Kind.Tools -> {
                                        val tools = state.runningTools.filterIndexed { index, _ ->
                                            index in segment.range
                                        }
                                        if (tools.isNotEmpty()) {
                                            CompletedToolActivityCard(
                                                group = ToolCallGroup(
                                                    afterMessageIndex = 0,
                                                    tools = tools,
                                                    id = segment.id,
                                                ),
                                                startsExpanded = chatDisplaySettings.toolCardsStartExpanded,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (chatDisplaySettings.showThinkingAndToolCards && state.liveReasoning.isNotBlank()) {
                            item("live-reasoning") {
                                ReasoningAccessoryCard(
                                    text = state.liveReasoning,
                                    isLive = true,
                                    startsExpanded = chatDisplaySettings.thinkingCardsStartExpanded,
                                )
                            }
                        }
                        state.liveToolActivity
                            ?.takeIf { chatDisplaySettings.showThinkingAndToolCards && it.isNotBlank() }
                            ?.let { toolActivity ->
                                item("live-tool-activity") {
                                    LiveToolActivityCard(
                                        activity = toolActivity,
                                        startsExpanded = chatDisplaySettings.toolCardsStartExpanded,
                                    )
                                }
                            }
                    }
                    if (showsDelegatedWork) {
                        item("delegated-work") {
                            HermesDelegatedWorkInline(
                                work = state.delegatedWork,
                                onOpen = openDelegatedWork,
                            )
                        }
                    }
                    if (state.showsTurnOutcome) {
                        item("turn-outcome") {
                            HermesTurnOutcomeCard(
                                failure = state.turnOutcome,
                                notice = state.turnNotice,
                                offersRetry = state.offersTurnRetry,
                                mayRetry = state.mayRetryTurn,
                                onRetry = viewModel::retryTurn,
                            )
                        }
                    }
                    state.requestWithdrawal?.let { withdrawal ->
                        item("request-withdrawal") {
                            RequestWithdrawalNote(withdrawal)
                        }
                    }
                    state.lostTurn?.let { turn ->
                        item(LostTurn.ROW_ID) {
                            LostTurnRow(turn = turn, onDiscard = viewModel::discardLostTurn)
                        }
                    }
                    // Stop held the host's queue (#1909): the paused row sits above the prompts
                    // it still lists, and Resume releases them to the host.
                    state.queuePause?.let { pause ->
                        item(QueuePause.ROW_ID) {
                            QueuePauseRow(pause = pause, onResume = viewModel::resumeQueue)
                        }
                    }
                    // The host's own queue, in the order it runs it (iOS `queuedPrompts`, #1602).
                    items(
                        items = state.queuedPrompts,
                        key = { prompt -> queuedPromptRowId(prompt.admissionId) },
                    ) { prompt ->
                        val rowId = queuedPromptRowId(prompt.admissionId)
                        QueuedPromptRow(
                            text = prompt.text,
                            attachments = emptyList(),
                            images = prompt.images,
                            actions = state.queuedPromptActions[rowId].orEmpty(),
                            onCopy = copyText,
                            onAction = { action -> handleQueuedPromptAction(rowId, action) },
                        )
                    }
                    items(
                        count = state.queuedDrafts.size,
                        key = { index -> "queued-prompt-$index" },
                    ) { index ->
                        val draft = state.queuedDrafts[index]
                        QueuedPromptRow(
                            text = draft.text,
                            attachments = draft.attachments,
                            onCopy = copyText,
                        )
                    }
                    state.waitingSend?.let { waiting ->
                        item(WaitingSend.ROW_ID) {
                            WaitingSendRow(message = waiting, onCancel = viewModel::cancelWaitingSend)
                        }
                    }
                    if (showsInlineCommit) {
                        item("inline-commit") {
                            GitInlineCommitButton(
                                phase = gitState.phase,
                                isDisabled = state.isViewingCachedData,
                                onClick = { gitViewModel?.quickCommit(push = true) },
                            )
                        }
                    }
                    item("transcript-bottom-anchor") {
                        Spacer(Modifier.height(1.dp))
                    }
                }
            }
            }
        }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = topBarHeight + 8.dp,
                        bottom = composerHeight + 8.dp,
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides chatLayoutDirection) {
                val botScreenProfile = listOf(
                    state.hostSessionProfile,
                    state.selectedProfile?.name,
                    state.sessionProfile,
                    state.activeProfileName,
                ).firstNotNullOfOrNull { name -> name?.trim()?.takeIf { it.isNotEmpty() } }
                val botScreenEnabled = remember(serverId, context) {
                    BotScreenSettings.isEnabled(BotScreenSettings.preferences(context), serverId)
                }
                val openBotScreenCard: ((Boolean) -> Unit)? =
                    if (
                        onOpenBotScreen != null && botScreenEnabled && botScreenProfile != null &&
                        !state.isViewingCachedData
                    ) {
                        { takesOver -> onOpenBotScreen(botScreenProfile, takesOver) }
                    } else {
                        null
                    }
                ChatStatusStack(
                    state = state,
                    explainsApprovals = chatDisplaySettings.explainsApprovals,
                    onApprovalChoice = viewModel::respondApproval,
                    onSkipApprovals = viewModel::skipApprovalsForCurrentSession,
                    onClarificationDraftChange = viewModel::updateClarificationDraft,
                    onClarificationSubmit = viewModel::respondClarification,
                    onClarificationChoice = { choice -> viewModel.respondClarification(choice) },
                    onClarificationSkip = viewModel::skipPendingClarification,
                    onServerRequestCredential = viewModel::answerServerRequest,
                    onServerRequestApprove = viewModel::approveServerRequest,
                    onServerRequestAnswer = viewModel::answerServerRequestQuestions,
                    onServerRequestSkip = viewModel::skipServerRequest,
                    onStopServerRequest = requestStop,
                    onRetryUploads = viewModel::retryPendingLocalUploads,
                    onDismissError = viewModel::clearError,
                    isComposerFocused = isComposerFocused,
                    onDismissComposerKeyboard = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                    },
                    onOpenBotScreenCard = openBotScreenCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .onSizeChanged { statusStackHeightPx = it.height }
                        .testTag("chat_status_stack"),
                )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(composerHeight + 64.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.46f to MaterialTheme.colorScheme.background.copy(alpha = 0.68f),
                            1f to MaterialTheme.colorScheme.background,
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .onSizeChanged { composerHeightPx = it.height },
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides chatLayoutDirection) {
                    Column {
                        if (listenPlaybackState.showsPlaybackBar) {
                            ListenPlaybackBar(
                                state = listenPlaybackState,
                                onTogglePlayPause = listenPlaybackController::togglePlayPause,
                                onSeek = listenPlaybackController::seekTo,
                                onSpeedChange = listenPlaybackController::setSpeed,
                                onStop = {
                                    speechJob?.cancel()
                                    speechJob = null
                                    listenPlaybackController.stop()
                                },
                            )
                        }
                        state.hostNotice?.let { notice ->
                        HostNoticeRow(
                        notice = notice,
                        waitingCount = state.hostNoticeWaitingCount,
                        onDismiss = viewModel::dismissHostNotice,
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 6.dp)
                            .fillMaxWidth(),
                        )
                        }
                        state.btw?.let { btw ->
                        val requestTakesSlot = state.pendingServerRequest != null ||
                                state.pendingApproval != null ||
                                state.pendingClarification != null
                            HermesBtwSlot(
                                btw = btw,
                                collapsed = requestTakesSlot,
                                onExpand = { showsBtwFullScreen = true },
                                onClose = viewModel::closeBtw,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 6.dp)
                                    .fillMaxWidth(),
                            )
                        }
                        state.pinnedPlan?.let { plan ->
                            PlanStrip(
                                plan = plan,
                                onCopy = copyText,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 6.dp)
                                    .fillMaxWidth(),
                            )
                        }
                        // #647: one status pill above the composer, in the composer's own column so
                        // it never sits over the transcript text; it is the only working indicator
                        // (the transcript row, the typing dot and the overlay pill are gone).
                        val persistentRunStatus = ChatActiveRunStatusPolicy.persistentPresentation(
                            isStartingChat = state.isStreaming && state.activeRunStartedAtMillis == null,
                            hasActiveStream = state.isStreaming,
                            activeStreamRecoveryState = state.activeStreamRecoveryState,
                            isCancellingStream = state.isCancellingStream,
                            activeRunStartedAtMillis = state.activeRunStartedAtMillis,
                            isWaitingForUser = state.pendingServerRequest != null,
                            isCompacting = state.isCompacting,
                        )
                        if (persistentRunStatus != null) {
                            ChatActiveRunStatusPill(
                                presentation = persistentRunStatus,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp)
                                    .padding(bottom = 6.dp)
                                    .testTag("chat_active_run_status"),
                            )
                        }
                        ComposerSurface(
                            state = state,
                            isVoiceDictating = isVoiceDictating,
                            isVoiceDictationTranscribing = isVoiceDictationTranscribing,
                            voiceDictationError = voiceDictationError,
                            streamingSendBehavior = streamingSendBehavior,
                            composerPreferences = composerPreferences,
                            primaryActionTintColor = primaryActionTintColor,
                            showSecondaryBar = !isReadingOlderTranscript,
                            loadContextBreakdown = if (
                                viewModel.canLoadHTMLReports || repository.isHermesHost || repository.isHermesWebapp
                            ) {
                                viewModel::loadContextBreakdown
                            } else {
                                null
                            },
                            onComposerFocusChanged = { isComposerFocused = it },
                            onDraftChange = viewModel::updateDraft,
                            onSend = {
                                followsTranscriptBottom = true
                                transcriptScrollCooldownActive = false
                                isReadingOlderTranscript = false
                                viewModel.send()
                            },
                            onStreamingSend = {
                                followsTranscriptBottom = true
                                transcriptScrollCooldownActive = false
                                isReadingOlderTranscript = false
                                viewModel.submitStreamingDraft(streamingSendBehavior)
                            },
                            onStreamingSendBehavior = { behavior ->
                                followsTranscriptBottom = true
                                transcriptScrollCooldownActive = false
                                isReadingOlderTranscript = false
                                viewModel.submitStreamingDraft(behavior)
                            },
                            onCancel = requestStop,
                            onOpenModelPicker = {
                                modelPickerError = null
                                modelPickerPendingModel = null
                                showsModelPicker = true
                                // #675: a composer config whose `model.options` was cut short
                                // leaves the catalog empty (Favorites only, "Not available") —
                                // opening the picker re-reads it instead of staying stuck.
                                if (shouldReloadModelCatalogOnPickerOpen(
                                        isHermesHost = repository.isHermesHost,
                                        catalogModelCount = state.modelOptions.size,
                                        isLoadingCatalog = state.isLoadingComposerConfig,
                                    )
                                ) {
                                    viewModel.loadComposerConfig()
                                }
                            },
                            onOpenProfilePicker = { showsProfilePicker = true },
                            onOpenReasoningPicker = { showsReasoningPicker = true },
                            onSelectFast = viewModel::selectFast,
                            onOpenWorkspacePicker = { showsWorkspacePicker = true },
                            onLoadWorkspaceSuggestions = viewModel::loadWorkspaceSuggestions,
                            onSearchFilePaths = viewModel::searchFilePaths,
                            onSelectFileReference = viewModel::recordFileChipReference,
                            onLoadFileChipReferences = viewModel::loadFileChipReferences,
                            onAttach = { showsAttachmentOptions = true },
                            onVoiceDictation = requestVoiceDictation,
                            onVoiceNote = requestVoiceNote,
                            onStopVoiceNote = {
                                followsTranscriptBottom = true
                                transcriptScrollCooldownActive = false
                                isReadingOlderTranscript = false
                                viewModel.stopAndSendVoiceNote(recorder)
                            },
                            onCancelVoice = { viewModel.cancelVoiceNote(recorder) },
                            onRemoveAttachment = viewModel::removeAttachment,
                            onRemoveQuote = viewModel::removeQuote,
                            loadAttachmentImage = viewModel::attachmentImageData,
                            loadAttachmentFile = viewModel::attachmentTextFile,
                            loadAttachmentDraftData = viewModel::pendingAttachmentDraftData,
                        )
                    }
                }
            }
            val showsJumpToLatest = !isTranscriptNearBottomNow && (!state.isStreaming || !followsTranscriptBottom)
            if (showsJumpToLatest) {
                HermexIconButton(
                    label = localizedString("Go to latest message"),
                    symbol = "↓",
                    onClick = {
                        followsTranscriptBottom = true
                        transcriptScrollCooldownActive = false
                        isReadingOlderTranscript = false
                        val lastItem = transcriptListState.layoutInfo.totalItemsCount - 1
                        if (lastItem >= 0) {
                            speechScope.launch {
                                transcriptListState.scrollToItem(lastItem, Int.MAX_VALUE)
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = composerHeight + 20.dp)
                        .size(48.dp)
                        .testTag("chat_scroll_to_bottom"),
                )
            }
        }
        ChatTopBar(
            title = state.headerTitle,
            subtitle = state.headerSubtitle,
            hasRepository = gitState.hasRepository,
            showsFilesButton = chatDisplaySettings.showsChatFilesButton,
            showsGitControls = chatDisplaySettings.showsChatGitControls,
            delegatedWorkCount = if (showsDelegatedWork) state.delegatedWork.activeCount else 0,
            onBack = onBack,
            onOpenWorkspace = onOpenWorkspace,
            onOpenGit = onOpenGit,
            onOpenDelegatedWork = openDelegatedWork,
            canClearConversation = state.messages.isNotEmpty() &&
                !state.isStreaming &&
                !state.isRunningSessionAction &&
                !state.isViewingCachedData,
            onClearConversation = { showsClearConversationConfirmation = true },
            modifier = Modifier.onSizeChanged { topBarHeightPx = it.height },
        )
    }

    turnDiffPresentation?.let { presentation ->
        gitRepository?.let { repository ->
            GitTurnDiffSheet(
                sessionId = sessionId,
                repository = repository,
                presentation = presentation,
                onAddToPrompt = viewModel::appendReviewCommentMarkdown,
                onDismiss = { turnDiffPresentation = null },
            )
        }
    }

    externalHTMLReport?.let { reference ->
        htmlReportLoader?.let { loader ->
            TranscriptHTMLReportSheet(
                reference = reference,
                loader = loader,
                onDismiss = { externalHTMLReport = null },
            )
        }
    }

    toolCallImageGallery.value?.let { gallery ->
        TranscriptImageLightboxPager(
            gallery = gallery,
            loadMediaImage = viewModel::transcriptMediaThumbnail,
            onDismiss = { toolCallImageGallery.value = null },
        )
    }

    selectedTextContext?.let { context ->
        SelectableMessageTextSheet(
            text = context.copyText,
            onAskHermex = { passage ->
                viewModel.addSelectedPassage(passage)
                selectedTextContext = null
            },
            onDismiss = { selectedTextContext = null },
        )
    }

    editingMessageContext?.let { context ->
        EditMessageSheet(
            draft = editMessageDraft,
            onDraftChange = { editMessageDraft = it },
            onDismiss = {
                editingMessageContext = null
                editMessageDraft = ""
            },
            onSubmit = {
                viewModel.editMessage(context, editMessageDraft)
                editingMessageContext = null
                editMessageDraft = ""
            },
        )
    }

    editingQueuedPrompt?.let { prompt ->
        EditMessageSheet(
            draft = queuedPromptDraft,
            onDraftChange = { queuedPromptDraft = it },
            onDismiss = {
                editingQueuedPrompt = null
                queuedPromptDraft = ""
            },
            title = localizedString("Edit Prompt"),
            submitLabel = localizedString("Save"),
            footer = localizedString("Saving moves this prompt to the end of the queue."),
            onSubmit = {
                val text = queuedPromptDraft
                editingQueuedPrompt = null
                queuedPromptDraft = ""
                viewModel.replaceQueuedPrompt(prompt, text)
            },
        )
    }

    editDiscardContext?.let { context ->
        DiscardLaterMessagesDialog(
            "Editing this message will discard ${transcriptMessagesAfter(context)} later messages.",
            "Discard & Edit",
            {
                editDiscardContext = null
                editMessageDraft = ""
            },
        ) {
            editDiscardContext = null
            editingMessageContext = context
        }
    }

    regenerateDiscardContext?.let { context ->
        DiscardLaterMessagesDialog(
            "Regenerating this response will discard ${transcriptMessagesAfter(context)} later messages.",
            "Discard & Regenerate",
            { regenerateDiscardContext = null },
        ) {
            regenerateDiscardContext = null
            viewModel.regenerateAssistantResponse(context)
        }
    }

    // A guarded model change waits for the user's OK (iOS `HermesModelConfirmationModifier` /
    // `BotChatControls.confirmation`): the host's own message, Change model resends with its
    // confirmation token, Cancel keeps the previous model.
    state.pendingModelConfirmation?.let { confirmation ->
        AlertDialog(
            modifier = Modifier.testTag("chat_model_confirm"),
            onDismissRequest = { viewModel.dismissModelConfirmation() },
            title = { Text(localizedString("Change chat model?")) },
            text = { Text(confirmation.message) },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissModelConfirmation() }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmModelChange() }) {
                    Text(localizedString("Change model"))
                }
            },
        )
    }

    // A `/rollback N [file]` restore waits for confirmation (iOS #1728): the checkpoint by its
    // time and message, and what the restore overwrites.
    state.pendingHermesRollback?.let { request ->
        AlertDialog(
            onDismissRequest = { viewModel.cancelHermesRollback() },
            title = {
                Text(localizedStringFormat("Restore checkpoint %@?", request.checkpoint.number.toString()))
            },
            text = { Text(HermesRollbackNotices.confirmationMessage(request)) },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelHermesRollback() }) {
                    Text(localizedString("Cancel"))
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmHermesRollback(request) }) {
                    Text(localizedString("Restore"), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }

    pendingNotificationOffer?.let { offer ->
        val offerMessage = when (offer) {
            NotificationOffer.Offer.LocalAlerts -> localizedString(
                "Hermex can alert you when a reply finishes or fails while the app is in the background. You can change this in Settings → Notifications.",
            )
            NotificationOffer.Offer.Push -> localizedString(
                "Push notifications reach this device even when Hermex is closed. Setup can change your Hermes host, so it runs step by step in Settings.",
            )
        }
        val offerConfirmLabel = when (offer) {
            NotificationOffer.Offer.LocalAlerts -> localizedString("Notify Me")
            NotificationOffer.Offer.Push -> localizedString("Open Settings")
        }
        AlertDialog(
            onDismissRequest = { pendingNotificationOffer = null },
            title = { Text(localizedString("Want a notification when it’s done?")) },
            text = { Text(offerMessage) },
            dismissButton = {
                TextButton(onClick = { pendingNotificationOffer = null }) {
                    Text(localizedString("Not now"))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingNotificationOffer = null
                        when (offer) {
                            NotificationOffer.Offer.LocalAlerts -> enableLocalAlerts()
                            NotificationOffer.Offer.Push -> latestOnOpenNotificationSettings()
                        }
                    },
                ) {
                    Text(offerConfirmLabel)
                }
            },
        )
    }

    if (showsClearConversationConfirmation) {
        ClearConversationDialog(
            onDismiss = { showsClearConversationConfirmation = false },
            onConfirm = {
                showsClearConversationConfirmation = false
                viewModel.clearConversation()
            },
        )
    }

    if (showsStopConfirmation) {
        StopConfirmationDialog(
            discardsQueuedPrompts = state.stopDiscardsQueuedPrompts,
            onDismiss = { showsStopConfirmation = false },
            onConfirm = {
                showsStopConfirmation = false
                viewModel.cancel()
            },
        )
    }

    state.btw?.let { btw ->
        if (showsBtwFullScreen) {
            val btwRunStatus = ChatActiveRunStatusPolicy.presentation(
                isStartingChat = state.isStreaming && state.activeRunStartedAtMillis == null,
                hasActiveStream = state.isStreaming,
                activeStreamRecoveryState = state.activeStreamRecoveryState,
                isCancellingStream = state.isCancellingStream,
                isScrolledNearBottom = false,
                activeRunStartedAtMillis = null,
                isWaitingForUser = state.pendingServerRequest != null,
                isCompacting = state.isCompacting,
            )
            HermesBtwFullScreen(
                btw = btw,
                sessionTitle = state.headerTitle,
                runStatus = btwRunStatus,
                onCollapse = { showsBtwFullScreen = false },
                onClose = {
                    showsBtwFullScreen = false
                    viewModel.closeBtw()
                },
            )
        }
    }

    if (showsDelegatedWorkSheet) {
        HermesDelegatedWorkSheet(
            work = state.delegatedWork,
            onDismiss = { showsDelegatedWorkSheet = false },
            onRefresh = viewModel::refreshDelegatedWork,
            onShowTail = viewModel::loadDelegatedWorkerTail,
            onHideTail = viewModel::hideDelegatedWorkerTail,
            onInterrupt = viewModel::interruptDelegatedWorker,
            onPrepareSteer = viewModel::prepareSteerDelegatedWorker,
            onSteer = viewModel::steerDelegatedWorker,
        )
    }

    if (showsModelPicker) {
        ModelPickerDialog(
            models = state.modelOptions,
            selected = state.selectedModel,
            favoriteKeys = favoriteModelKeys,
            recentKeys = recentModelKeys,
            isHermesHost = repository.isHermesHost,
            customProviders = state.customModelProviders,
            isLoadingModels = state.isLoadingComposerConfig && state.modelOptions.isEmpty(),
            errorMessage = modelPickerError,
            onDismiss = {
                showsModelPicker = false
                modelPickerPendingModel = null
                modelPickerError = null
            },
            onSelect = { model ->
                modelPickerError = null
                modelPickerPendingModel = model
                viewModel.clearError()
                viewModel.selectModel(model)
            },
            onToggleFavorite = { model ->
                val aliases = model.savedFavoriteKeyAliases()
                val isFavorite = aliases.any { it in favoriteModelKeys }
                modelPickerScope.launch {
                    val settings = localSettingsRepository ?: return@launch
                    if (isFavorite) {
                        aliases.forEach { alias -> settings.removeFavoriteModel(alias.fallbackModel()) }
                    } else {
                        settings.toggleFavoriteModel(model)
                    }
                }
            },
            onDeleteSavedCustom = { model ->
                val aliases = model.savedFavoriteKeyAliases()
                modelPickerScope.launch {
                    val settings = localSettingsRepository ?: return@launch
                    aliases.forEach { alias ->
                        settings.removeFavoriteModel(alias.fallbackModel())
                        settings.removeRecentModel(alias.fallbackModel())
                    }
                }
            },
        )
        // A refused pick stays on the picker showing the host's own words (#624) instead of
        // closing the sheet and leaving the person on a dead-end chat banner.
        LaunchedEffect(
            showsModelPicker,
            modelPickerPendingModel,
            state.isRunningSessionAction,
            state.error,
            state.pendingModelConfirmation,
        ) {
            val pending = modelPickerPendingModel ?: return@LaunchedEffect
            if (!showsModelPicker || state.isRunningSessionAction) return@LaunchedEffect
            val error = state.error
            if (error != null) {
                modelPickerError = error
                modelPickerPendingModel = null
            } else if (state.pendingModelConfirmation != null) {
                showsModelPicker = false
                modelPickerPendingModel = null
            } else {
                showsModelPicker = false
                modelPickerPendingModel = null
                modelPickerScope.launch {
                    localSettingsRepository?.recordRecentModel(pending)
                }
            }
        }
    }
    if (showsProfilePicker && state.showsProfileControl) {
        ProfilePickerDialog(
            profiles = state.profileOptions,
            selected = state.selectedProfile,
            onDismiss = { showsProfilePicker = false },
            onSelect = { profile ->
                showsProfilePicker = false
                viewModel.selectProfile(profile)
            },
        )
    }
    state.pendingProfileSwitch?.let { pending ->
        StartNewProfileSessionDialog(
            profileTitle = pending.profile.displayTitle,
            onDismiss = viewModel::dismissPendingProfileSwitch,
            onConfirm = viewModel::confirmProfileSwitchStartingNewSession,
        )
    }
    if (showsReasoningPicker && state.showsReasoningControl) {
        ReasoningPickerDialog(
            efforts = state.reasoningOptions,
            selected = state.selectedReasoning,
            onDismiss = { showsReasoningPicker = false },
            onSelect = { effort ->
                showsReasoningPicker = false
                viewModel.selectReasoning(effort)
            },
        )
    }
    if (showsWorkspacePicker) {
        WorkspacePickerDialog(
            roots = state.workspaceRoots,
            selected = state.selectedWorkspacePath,
            suggestions = state.workspaceSuggestions,
            onLoadSuggestions = viewModel::loadWorkspaceSuggestions,
            onDismiss = { showsWorkspacePicker = false },
            onManage = workspaceRepository?.takeIf { !repository.isHermesHost }?.let {
                {
                    showsWorkspacePicker = false
                    showsWorkspaceManager = true
                }
            },
            onSelect = { path ->
                showsWorkspacePicker = false
                viewModel.selectWorkspace(path)
            },
        )
    }
    if (showsWorkspaceManager && workspaceRepository != null && !repository.isHermesHost) {
        WorkspaceManagerDialog(
            viewModelKey = "workspace-manager:${repository.serverUrl}",
            repository = workspaceRepository,
            onDismiss = { showsWorkspaceManager = false },
            onRegistryChanged = viewModel::loadComposerConfig,
        )
    }
    if (showsAttachmentOptions) {
        AttachmentOptionsSheet(
            onDismiss = { showsAttachmentOptions = false },
            onAttachFile = {
                showsAttachmentOptions = false
                attachmentPicker.launch(arrayOf("*/*"))
            },
            onPhotos = {
                showsAttachmentOptions = false
                // iOS 1896: opening Photos releases composer focus so the picker has the screen.
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onCamera = {
                showsAttachmentOptions = false
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                showsCameraCapture = true
            },
        )
    }
    if (showsCameraCapture) {
        CameraCaptureScreen(
            onBack = { showsCameraCapture = false },
            onCaptured = { file ->
                showsCameraCapture = false
                viewModel.attachCapturedPhoto(file)
            },
        )
    }
}

private val ChatUiState.showsTranscriptErrorState: Boolean
    get() = ChatTranscriptErrorPolicy.shows(this)

@Composable
private fun ComposerAttachmentStrip(
    attachments: List<UploadResponse>,
    onRemove: (UploadResponse) -> Unit,
    onPreview: (UploadResponse) -> Unit,
    loadAttachmentImage: suspend (String) -> ByteArray?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(108.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        attachments.forEach { attachment ->
            ComposerAttachmentTile(
                attachment = attachment,
                onRemove = { onRemove(attachment) },
                onPreview = { onPreview(attachment) },
                loadAttachmentImage = loadAttachmentImage,
            )
        }
    }
}

@Composable
private fun ComposerAttachmentTile(
    attachment: UploadResponse,
    onRemove: () -> Unit,
    onPreview: () -> Unit,
    loadAttachmentImage: suspend (String) -> ByteArray?,
) {
    val removeDescription = localizedStringFormat("Remove attachment %@", attachment.displayName)
    Box(
        modifier = Modifier.padding(top = 6.dp, end = 6.dp),
    ) {
        if (attachment.inferredIsImage) {
            RemoteAttachmentImageTile(
                path = attachment.resolvedAttachmentPath,
                size = 96.dp,
                cornerRadius = 14.dp,
                loadAttachmentImage = loadAttachmentImage,
                onPreview = onPreview,
            )
        } else {
            Row(
                modifier = Modifier
                    .width(222.dp)
                    .height(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onPreview)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 58.dp, height = 68.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(attachment.badgeColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            attachment.fileKindLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = attachment.badgeColor,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            attachment.fileExtensionLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = attachment.badgeColor,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        attachment.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        attachment.fileDetailText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.background)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                .semantics { contentDescription = removeDescription },
        ) {
            Text(
                text = "X",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun RemoteAttachmentImageTile(
    path: String?,
    size: Dp,
    cornerRadius: Dp,
    loadAttachmentImage: suspend (String) -> ByteArray?,
    onPreview: () -> Unit,
) {
    var bytes by remember(path) { mutableStateOf<ByteArray?>(null) }
    var didAttemptLoad by remember(path) { mutableStateOf(false) }
    var remoteLoadApproved by remember(path) { mutableStateOf(false) }
    val remoteUrl = remember(path) {
        path?.let { (TranscriptMediaReference(it).source as? TranscriptMediaSource.RemoteUrl)?.url }
    }
    val isRemote = remoteUrl != null
    val remoteLoadBlocked = remoteUrl?.scheme != null && remoteUrl.scheme != "https"
    LaunchedEffect(path, remoteLoadApproved) {
        bytes = null
        didAttemptLoad = false
        if (isRemote && (!remoteLoadApproved || remoteLoadBlocked)) return@LaunchedEffect
        val resolvedPath = path?.takeIf { it.isNotBlank() }
        if (resolvedPath != null) {
            bytes = loadAttachmentImage(resolvedPath)
        }
        didAttemptLoad = true
    }
    val bitmap = rememberDecodedBitmap(bytes, maxDimension = 1_024, maxPixels = 1_500_000L)
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .clickable(enabled = !remoteLoadBlocked) {
                if (isRemote && !remoteLoadApproved && !remoteLoadBlocked) remoteLoadApproved = true else if (!remoteLoadBlocked) onPreview()
            }
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        when {
            remoteLoadBlocked -> Text(
                "${localizedString("Remote")}\nHTTP",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            isRemote && !remoteLoadApproved -> Text(
                localizedString("Load remote image"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            bitmap != null -> {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = localizedString("Image"),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            !didAttemptLoad -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            else -> Text(
                localizedString("Image"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun AttachmentPreviewSheet(
    attachment: UploadResponse,
    loadAttachmentData: suspend (String) -> ByteArray?,
    loadAttachmentFile: suspend (String) -> FileResponse?,
    loadDraftAttachmentData: suspend (UploadResponse) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    val serverPath = attachment.path?.trim()?.takeIf { it.isNotBlank() }
    val usesDraftCopy = serverPath == null && !attachment.inferredIsImage
    var draftBytes by remember(attachment) { mutableStateOf<ByteArray?>(null) }
    var draftAttempted by remember(attachment) { mutableStateOf(false) }
    LaunchedEffect(attachment, usesDraftCopy) {
        draftAttempted = false
        draftBytes = null
        if (usesDraftCopy) {
            draftBytes = loadDraftAttachmentData(attachment)
        }
        draftAttempted = true
    }
    val stagedText = remember(draftBytes) { draftBytes?.let(StagedPasteText::from) }
    val stagedPdf = draftBytes != null &&
        (attachment.displayName.substringAfterLast('.', missingDelimiterValue = "").lowercase() == "pdf" ||
            attachment.mime?.lowercase()?.startsWith("application/pdf") == true)
    PickerSheet(
        title = attachment.displayName,
        onDismiss = onDismiss,
        heightFraction = 0.48f,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                when {
                    attachment.inferredIsImage -> "Image attachment"
                    attachment.inferredIsAudio -> "Audio attachment"
                    else -> "File attachment"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (attachment.inferredIsImage) {
                AttachmentPreviewImage(
                    path = attachment.resolvedAttachmentPath,
                    loadAttachmentData = loadAttachmentData,
                    contentDescription = attachment.displayName,
                )
            } else if (usesDraftCopy) {
                when {
                    !draftAttempted -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                    draftBytes == null -> AttachmentPreviewUnavailable(
                        message = localizedString("This attachment does not have a server file path."),
                        path = attachment.displayName,
                    )
                    attachment.inferredIsAudio -> InlineAudioAttachmentPlayer(
                        title = attachment.displayName,
                        path = null,
                        loadAttachmentData = loadAttachmentData,
                        initialData = draftBytes,
                    )
                    stagedPdf -> WorkspacePdfPreview(
                        bytes = requireNotNull(draftBytes),
                        path = attachment.displayName,
                        modifier = Modifier.fillMaxWidth().height(360.dp),
                    )
                    attachment.isKnownUnsupportedBinary -> AttachmentPreviewUnavailable(
                        message = localizedString("Preview is not available for this file type."),
                        path = attachment.displayName,
                    )
                    stagedText != null -> StagedTextPreview(text = stagedText, path = attachment.displayName)
                    else -> AttachmentPreviewUnavailable(
                        message = localizedString("Preview is not available for this file type."),
                        path = attachment.displayName,
                    )
                }
            } else if (attachment.inferredIsAudio) {
                InlineAudioAttachmentPlayer(
                    title = attachment.displayName,
                    path = attachment.resolvedAttachmentPath,
                    loadAttachmentData = loadAttachmentData,
                )
            } else if (attachment.isKnownUnsupportedBinary) {
                AttachmentPreviewUnavailable(
                    message = localizedString("Preview is not available for this file type."),
                    path = attachment.resolvedAttachmentPath ?: attachment.displayName,
                )
            } else {
                AttachmentTextPreview(
                    path = attachment.resolvedAttachmentPath,
                    loadAttachmentFile = loadAttachmentFile,
                )
            }
            AttachmentInfoRow("Name", attachment.displayName)
            AttachmentInfoRow("Path", attachment.path?.takeIf { it.isNotBlank() } ?: "Unavailable")
            AttachmentInfoRow("Type", attachment.mime?.takeIf { it.isNotBlank() } ?: attachment.fileExtensionLabel)
            AttachmentInfoRow("Size", attachment.size.formatBytesOrUnavailable())
        }
    }
}

@Composable
private fun StagedTextPreview(
    text: StagedPasteText,
    path: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SelectionContainer {
            Text(
                text = text.text.ifEmpty { " " },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (!text.isWhole) {
            Text(
                localizedString("Preview truncated"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AttachmentInfoRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(
            text = value,
            modifier = Modifier.weight(2f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChatTopBar(
    title: String,
    subtitle: String?,
    hasRepository: Boolean,
    showsFilesButton: Boolean,
    showsGitControls: Boolean,
    delegatedWorkCount: Int,
    onBack: () -> Unit,
    onOpenWorkspace: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenDelegatedWork: () -> Unit,
    canClearConversation: Boolean,
    onClearConversation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var actionsExpanded by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .hermexGlass(
                shape = RectangleShape,
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Base,
                tintEnabled = false,
                drawsBorder = false,
                noiseFactor = 0f,
                blurRadius = 10.dp,
            )
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.68f))
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .testTag("chat_top_bar"),
    ) {
        HermexIconButton(
            label = localizedString("Back"),
            symbol = "\u2039",
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(
                    horizontal = when {
                        showsFilesButton && showsGitControls && hasRepository -> 152.dp
                        showsFilesButton || (showsGitControls && hasRepository) -> 108.dp
                        else -> 64.dp
                    } + if (delegatedWorkCount > 0) 52.dp else 0.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        if (ChatToolbarActionsPolicy.showsTrailingCluster(
                showsFilesButton = showsFilesButton,
                showsGitControls = showsGitControls,
                hasRepository = hasRepository,
                showsSessionActions = true,
                showsDelegatedWork = delegatedWorkCount > 0,
            )
        ) Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (delegatedWorkCount > 0) {
                HermesDelegatedWorkButton(
                    count = delegatedWorkCount,
                    onClick = onOpenDelegatedWork,
                )
            }
            Row(
                modifier = Modifier
                    .hermexGlass(shape = CircleShape, castsShadow = false)
                    .padding(1.dp),
            ) {
                if (showsFilesButton) {
                    HermexIconButton(
                        label = localizedString("Files"),
                        symbol = "\u2302",
                        onClick = onOpenWorkspace,
                        tonalContainerColor = Color.Transparent,
                        modifier = Modifier.size(44.dp),
                    )
                }
                if (showsGitControls && hasRepository) {
                    HermexIconButton(
                        label = localizedString("Git"),
                        symbol = "Git",
                        onClick = onOpenGit,
                        tonalContainerColor = Color.Transparent,
                        modifier = Modifier.size(44.dp),
                    )
                }
                Box {
                    HermexIconButton(
                        label = localizedString("Session actions"),
                        symbol = "\u22ef",
                        onClick = { actionsExpanded = true },
                        tonalContainerColor = Color.Transparent,
                        modifier = Modifier.size(44.dp),
                    )
                    DropdownMenu(
                        expanded = actionsExpanded,
                        onDismissRequest = { actionsExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(localizedString("Clear conversation")) },
                            enabled = canClearConversation,
                            onClick = {
                                actionsExpanded = false
                                onClearConversation()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatStatusStack(
    state: ChatUiState,
    explainsApprovals: Boolean,
    onApprovalChoice: (ApprovalChoice) -> Unit,
    onSkipApprovals: () -> Unit,
    onClarificationDraftChange: (String) -> Unit,
    onClarificationSubmit: () -> Unit,
    onClarificationChoice: (String) -> Unit,
    /** #712: the live clarify card's Skip — an empty `clarify.respond` answer (canonical host). */
    onClarificationSkip: () -> Unit,
    /** A sudo password or secret typed for a server request; empty is the host's skip. */
    onServerRequestCredential: (String) -> Unit,
    /** One of the approval's own choices, exactly as the host offered them. */
    onServerRequestApprove: (BotApprovalRequest.Choice) -> Unit,
    /** One question's answers: keyed by `qid` for a batch, unkeyed for a single question. */
    onServerRequestAnswer: (List<BotQuestionAnswer>) -> Unit,
    onServerRequestSkip: () -> Unit,
    /** Ends the work a Desktop task is blocking, which is all the phone owns for one. */
    onStopServerRequest: () -> Unit,
    onRetryUploads: () -> Unit,
    onDismissError: () -> Unit,
    isComposerFocused: Boolean,
    onDismissComposerKeyboard: () -> Unit,
    /** Opens the bot's Screen (`takesOver` = Take Over); null keeps the Screen card hidden. */
    onOpenBotScreenCard: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val hasQueuedPrompts = state.queuedPrompts.isNotEmpty() || state.queuedDrafts.isNotEmpty()
    Column(
        modifier = modifier
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (state.isViewingCachedData) InlineNotice("Offline cache")
        state.activeStreamRecoveryLabel?.let { recoveryLabel ->
            StreamRecoveryStatusPill(recoveryLabel)
        }
        if (!state.isRecoveringStream) {
            state.notice?.let { InlineNotice(it) }
        }
        if (!state.showsTranscriptErrorState) {
            state.error?.let { message -> InlineNotice(message, isError = true, onDismiss = onDismissError) }
        }
        if (state.pendingLocalUploadCount > 0 && !state.isUploadingAttachment) {
            HermexPillButton(
                label = localizedString("Retry"),
                onClick = onRetryUploads,
            )
        }
        if (state.isSessionApprovalBypassEnabled) {
            ApprovalBypassStatusPill()
        }
        state.pendingApproval?.let { approval ->
            val hostApproval = state.hostPrompt?.takeIf { it.kind == HostPromptKind.Approval }
            val target = hostApproval?.target
            val targetChoices = if (target == null) {
                null
            } else {
                val offered = hostApproval.choices.mapNotNull { wire ->
                    when (wire) {
                        "once" -> ApprovalChoice.Once
                        "session" -> ApprovalChoice.Session
                        "always" -> ApprovalChoice.Always
                        "deny" -> ApprovalChoice.Deny
                        else -> null
                    }
                }
                (offered.ifEmpty { listOf(ApprovalChoice.Once, ApprovalChoice.Always, ApprovalChoice.Deny) })
                    .filter { it != ApprovalChoice.Session }
                    .ifEmpty { listOf(ApprovalChoice.Once, ApprovalChoice.Always, ApprovalChoice.Deny) }
            }
            RequestInsetSlot(
                requestId = approval.stableId,
                isComposerFocused = isComposerFocused,
                hasQueuedPrompts = hasQueuedPrompts,
                title = localizedString("Approval needed"),
                summary = requestBarSummary(target?.name, approval.command, approval.description),
                count = state.pendingApprovalCount,
                barTag = "approval_request_bar",
                onDismissComposerKeyboard = onDismissComposerKeyboard,
            ) {
                ApprovalCard(
                    approval = approval,
                    count = state.pendingApprovalCount,
                    isResponding = state.isRespondingToPendingPrompt,
                    scopeLine = hostApproval?.scopeLine ?: approval.webuiScopeLine,
                    summary = state.approvalSummary
                        ?.takeIf { state.approvalSummaryApprovalId == approval.stableId },
                    explainsApprovals = explainsApprovals,
                    target = target,
                    risk = hostApproval?.risk,
                    choices = targetChoices,
                    onChoice = onApprovalChoice,
                    onSkipAll = onSkipApprovals,
                )
            }
        }
        state.pendingClarification?.let { clarification ->
            RequestInsetSlot(
                requestId = clarification.stableId,
                isComposerFocused = isComposerFocused,
                hasQueuedPrompts = hasQueuedPrompts,
                title = localizedString("Input needed"),
                summary = requestBarSummary(clarification.displayQuestion),
                count = state.pendingClarificationCount,
                barTag = "clarification_request_bar",
                onDismissComposerKeyboard = onDismissComposerKeyboard,
            ) {
                ClarificationCard(
                    clarification = clarification,
                    count = state.pendingClarificationCount,
                    draft = state.clarificationDraft,
                    isResponding = state.isRespondingToPendingPrompt,
                    onDraftChange = onClarificationDraftChange,
                    onSubmit = onClarificationSubmit,
                    onChoice = onClarificationChoice,
                    canSkip = state.hostPrompt?.canonical == true,
                    onSkip = onClarificationSkip,
                )
            }
        }
        // A host server request (an approval, a question, sudo, secret, a Desktop task) takes
        // the same request slot (iOS `ChatView.hermesRequestInset` → `BotPendingRequestCard`).
        // The card renders exactly the choices the host offered, which the webui approval card
        // cannot: its four buttons are that protocol's, not this prompt's.
        state.pendingServerRequest?.let { serverRequest ->
            serverRequest.pending?.let { request ->
                val resolution = state.serverRequestResolution
                    ?.takeIf { it.requestId == request.requestId }
                RequestInsetSlot(
                    requestId = serverRequest.id,
                    isComposerFocused = isComposerFocused,
                    hasQueuedPrompts = hasQueuedPrompts,
                    title = if (request is BotPendingRequest.Approval) {
                        localizedString("Approval needed")
                    } else {
                        localizedString("Input needed")
                    },
                    summary = when (request) {
                        is BotPendingRequest.Approval -> requestBarSummary(
                            request.approval.target?.name,
                            request.approval.command,
                            request.approval.consequence,
                        )
                        is BotPendingRequest.Question -> requestBarSummary(
                            request.question.questions.firstOrNull { !it.isAnswered }?.prompt
                                ?: request.question.questions.firstOrNull()?.prompt,
                        )
                        is BotPendingRequest.Credential -> requestBarSummary(
                            request.credential.displayName,
                            request.credential.site,
                            request.credential.prompt,
                        )
                        is BotPendingRequest.DesktopTask -> ""
                        is BotPendingRequest.Connection -> ""
                    },
                    count = 1,
                    barTag = "bot_request_bar",
                    onDismissComposerKeyboard = onDismissComposerKeyboard,
                ) {
                    BotPendingRequestCard(
                        request = request,
                        identity = localizedString("Hermes"),
                        isEnabled = state.answeringServerRequestId == null &&
                            resolution?.blocksFurtherAnswers != true,
                        canStop = state.isStreaming,
                        isAnswering = state.answeringServerRequestId != null,
                        resolution = resolution,
                        onApprove = onServerRequestApprove,
                        onAnswer = onServerRequestAnswer,
                        onSkip = onServerRequestSkip,
                        onCredential = onServerRequestCredential,
                        onStop = onStopServerRequest,
                        confirmTargetAlways = true,
                    )
                }
            }
        }
        // The bot's Screen entry (iOS `ChatView.botScreenCard`): shown once the current turn has
        // a `computer_use` tool running or finished, while the route can open the Screen.
        if (onOpenBotScreenCard != null) {
            state.screenUse?.let { use ->
                BotScreenCard(
                    use = use,
                    onOpen = { onOpenBotScreenCard(false) },
                    onTakeOver = { onOpenBotScreenCard(true) },
                )
            }
        }
    }
}

/**
 * One request card in the status stack. Mirrors iOS #1941's `collapsesWhileComposing`: while the
 * composer is focused over queued prompts the full card is replaced by a compact bar, and tapping
 * that bar dismisses the keyboard before expanding the card again.
 */
@Composable
private fun RequestInsetSlot(
    requestId: String,
    isComposerFocused: Boolean,
    hasQueuedPrompts: Boolean,
    title: String,
    summary: String,
    count: Int,
    barTag: String,
    onDismissComposerKeyboard: () -> Unit,
    content: @Composable () -> Unit,
) {
    var expanded by remember(requestId) {
        mutableStateOf(
            ApprovalRequestInsetPolicy.startsExpanded(
                isComposerFocused = isComposerFocused,
                hasQueuedPrompts = hasQueuedPrompts,
            ),
        )
    }
    LaunchedEffect(requestId, isComposerFocused, hasQueuedPrompts) {
        if (
            ApprovalRequestInsetPolicy.collapsesWhileComposing(
                isExpanded = expanded,
                isComposerFocused = isComposerFocused,
                hasQueuedPrompts = hasQueuedPrompts,
            )
        ) {
            expanded = false
        }
    }
    if (
        ApprovalRequestInsetPolicy.showsExpandedCard(
            isExpanded = expanded,
            isComposerFocused = isComposerFocused,
            hasQueuedPrompts = hasQueuedPrompts,
        )
    ) {
        content()
    } else {
        PendingRequestBar(
            title = title,
            summary = summary,
            count = count,
            onExpand = {
                onDismissComposerKeyboard()
                expanded = true
            },
            modifier = Modifier.testTag(barTag),
        )
    }
}

@Composable
private fun PendingRequestBar(
    title: String,
    summary: String,
    count: Int,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .clickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (count > 1) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (summary.isNotBlank()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun requestBarSummary(vararg candidates: String?): String =
    candidates.asSequence()
        .mapNotNull { it }
        .flatMap { it.lineSequence() }
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        .orEmpty()

@Composable
private fun ChatTranscriptLoadingSkeleton() {
    val loadingDescription = localizedString("Loading messages")
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = 132.dp)
            .semantics { contentDescription = loadingDescription },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(22.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.72f),
            trackColor = Color.Transparent,
        )
    }
}

@Composable
private fun ChatTranscriptLoadingSkeletonRow(configuration: ChatSkeletonRow) {
    when (configuration.role) {
        ChatSkeletonRole.Assistant -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            configuration.lines.forEach { width ->
                ChatSkeletonLine(width = width)
            }
        }

        ChatSkeletonRole.User -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 48.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = configuration.maxLineWidth + 24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.End,
            ) {
                configuration.lines.forEach { width ->
                    ChatSkeletonLine(width = width)
                }
            }
        }
    }
}

@Composable
private fun ChatSkeletonLine(width: Dp) {
    Box(
        modifier = Modifier
            .height(19.dp)
            .width(width)
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
    )
}

private enum class ChatSkeletonRole {
    Assistant,
    User,
}

private data class ChatSkeletonRow(
    val role: ChatSkeletonRole,
    val lines: List<Dp>,
) {
    val maxLineWidth: Dp = lines.maxOrNull() ?: 0.dp
}

private val chatSkeletonRows = listOf(
    ChatSkeletonRow(ChatSkeletonRole.Assistant, listOf(320.dp, 260.dp)),
    ChatSkeletonRow(ChatSkeletonRole.User, listOf(280.dp)),
    ChatSkeletonRow(ChatSkeletonRole.Assistant, listOf(330.dp, 300.dp, 240.dp)),
    ChatSkeletonRow(ChatSkeletonRole.User, listOf(260.dp)),
    ChatSkeletonRow(ChatSkeletonRole.Assistant, listOf(340.dp, 245.dp)),
)

@Composable
private fun LoadOlderMessagesButton(
    isLoading: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(
            onClick = onClick,
            enabled = !isLoading,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                if (isLoading) localizedString("Loading older messages") else localizedString("Load older messages"),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ChatTranscriptErrorState(
    errorMessage: String,
    onRetry: () -> Unit,
) {
    val errorDescription = localizedString("Could Not Load Messages")
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp)
            .semantics { contentDescription = errorDescription },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(com.uzairansar.hermex.R.drawable.ic_hermex_exclamation_triangle),
            contentDescription = null,
            modifier = Modifier.size(34.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.error.copy(alpha = 0.82f)),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            localizedString("Could Not Load Messages"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (errorMessage.isBlank()) "Something went wrong." else localizedString(errorMessage),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
        )
        Spacer(Modifier.height(14.dp))
        HermexPillButton(
            label = localizedString("Try Again"),
            onClick = onRetry,
        )
    }
}

@Composable
private fun ChatTranscriptEmptyState() {
    Box(Modifier.fillMaxSize())
}

@Composable
private fun StreamRecoveryStatusPill(label: String) {
    Row(
        modifier = Modifier
            .hermexGlass(shape = CircleShape, castsShadow = false)
            .semantics { contentDescription = label }
            .padding(horizontal = 11.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(13.dp),
            strokeWidth = 1.7.dp,
            color = MaterialTheme.colorScheme.secondary,
            trackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
            strokeCap = StrokeCap.Round,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InlineNotice(
    text: String,
    isError: Boolean = false,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        if (onDismiss != null) {
            HermexIconButton(
                label = localizedString("Close"),
                symbol = "\u00d7",
                onClick = onDismiss,
                modifier = Modifier.testTag("inline_notice_dismiss"),
            )
        }
    }
}

@Composable
private fun SlashAutocompleteSurface(
    result: SlashAutocompleteResult,
    onSelect: (SlashAutocompleteSuggestion) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 280.dp)
            .hermexGlass(
                shape = RoundedCornerShape(16.dp),
                surfaceLevel = HermexSurfaceLevel.Floating,
            ),
    ) {
        if (result.suggestions.isEmpty()) {
            Text(
                text = result.emptyMessage ?: "No matching commands",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 20.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 280.dp),
            ) {
                itemsIndexed(
                    items = result.suggestions,
                    key = { _, suggestion -> suggestion.key },
                ) { index, suggestion ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { onSelect(suggestion) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = suggestion.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = if (suggestion.kind == SlashAutocompleteSuggestionKind.Argument) {
                                    FontFamily.Default
                                } else {
                                    FontFamily.Monospace
                                },
                                color = if (suggestion.isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            suggestion.argumentHint?.let { hint ->
                                Text(
                                    text = hint,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        (if (suggestion.isSelected) localizedString("Current") else suggestion.detail)?.let { detail ->
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (suggestion.isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 144.dp),
                            )
                        }
                    }
                    if (index < result.suggestions.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileAutocompleteSurface(
    matches: List<ComposerFilePathMatch>,
    isLoading: Boolean,
    onSelect: (ComposerFilePathMatch) -> Unit,
    botCompletions: List<BotMentions.Completion> = emptyList(),
    onSelectBot: (BotMentions.Completion) -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 280.dp)
            .hermexGlass(
                shape = RoundedCornerShape(16.dp),
                surfaceLevel = HermexSurfaceLevel.Floating,
            ),
    ) {
        if (botCompletions.isEmpty() && matches.isEmpty()) {
            Text(
                text = if (isLoading) localizedString("Searching files…") else localizedString("No matching files or folders."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 20.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 280.dp),
            ) {
                if (botCompletions.isNotEmpty()) {
                    // iOS `BotAtAutocompleteView`: a "Bots" section above the workspace files.
                    item(key = "section:bots") {
                        AtPanelSectionHeader(localizedString("Bots"))
                    }
                    itemsIndexed(
                        items = botCompletions,
                        key = { _, item -> "bot:${item.id}" },
                    ) { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onSelectBot(item) }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .testTag("bot_at_row_${item.tag}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "@${item.tag}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
                        if (index < botCompletions.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                            )
                        }
                    }
                }
                if (matches.isNotEmpty() || isLoading) {
                    if (botCompletions.isNotEmpty()) {
                        item(key = "section:files") {
                            AtPanelSectionHeader(localizedString("Files"))
                        }
                    }
                    if (matches.isEmpty()) {
                        item(key = "files:searching") {
                            Text(
                                text = localizedString("Searching files…"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 20.dp),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = matches,
                            key = { _, match -> match.path },
                        ) { index, match ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { onSelect(match) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f), RoundedCornerShape(7.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (match.isDirectory) {
                                        Image(
                                            painter = painterResource(com.uzairansar.hermex.R.drawable.ic_lucide_folder),
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                        )
                                    } else {
                                        Text(
                                            text = WorkspaceFilePreviewPolicy.badgeLabel(match.name, isDirectory = false),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                Text(
                                    text = match.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (match.parentPath.isNotEmpty()) {
                                    Text(
                                        text = match.parentPath,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (match.isDirectory) {
                                    Image(
                                        painter = painterResource(com.uzairansar.hermex.R.drawable.ic_hermex_chevron_right),
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                                    )
                                }
                            }
                            if (index < matches.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The uppercase section label the `@` panel gives "Bots" and "Files" (iOS `BotAtAutocompleteView`). */
@Composable
private fun AtPanelSectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerSurface(
    state: ChatUiState,
    isVoiceDictating: Boolean,
    isVoiceDictationTranscribing: Boolean,
    voiceDictationError: String?,
    streamingSendBehavior: StreamingSendBehavior,
    composerPreferences: ComposerPreferences,
    primaryActionTintColor: Color?,
    showSecondaryBar: Boolean,
    loadContextBreakdown: (suspend () -> HermesContextBreakdown?)? = null,
    onComposerFocusChanged: (Boolean) -> Unit,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStreamingSend: () -> Unit,
    /** Sends this one message with a held-out behavior picked from the send-choice card (#345). */
    onStreamingSendBehavior: (StreamingSendBehavior) -> Unit,
    onCancel: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onOpenProfilePicker: () -> Unit,
    onOpenReasoningPicker: () -> Unit,
    onSelectFast: (Boolean) -> Unit,
    onOpenWorkspacePicker: () -> Unit,
    onLoadWorkspaceSuggestions: (String) -> Unit,
    onSearchFilePaths: (String) -> Unit,
    onSelectFileReference: (String) -> Unit,
    onLoadFileChipReferences: (String) -> Unit,
    onAttach: () -> Unit,
    onVoiceDictation: () -> Unit,
    onVoiceNote: () -> Unit,
    onStopVoiceNote: () -> Unit,
    onCancelVoice: () -> Unit,
    onRemoveAttachment: (UploadResponse) -> Unit,
    onRemoveQuote: (String) -> Unit,
    loadAttachmentImage: suspend (String) -> ByteArray?,
    loadAttachmentFile: suspend (String) -> FileResponse?,
    loadAttachmentDraftData: suspend (UploadResponse) -> ByteArray?,
) {
    var previewAttachment by remember { mutableStateOf<UploadResponse?>(null) }
    var selectedQuote by remember { mutableStateOf<ComposerQuote?>(null) }
    // A plain-text Send while the chat shows its offline cache waits for the reconnect (#1407),
    // so it stays enabled; the waiting send itself holds every other Send.
    val offersWaitingSend = ChatWaitingSendPolicy.offersWaitingSend(
        isViewingCachedData = state.isViewingCachedData,
        isStreaming = state.isStreaming,
        hasAttachments = state.pendingAttachments.isNotEmpty(),
        hasWaitingSend = state.waitingSend != null,
    )
    val canSend = ComposerSendAvailabilityPolicy.hasSendableContent(
        state.draft,
        state.pendingAttachments.size,
        state.quotes.size,
    ) &&
        (!state.isViewingCachedData || (offersWaitingSend && state.draft.isNotBlank() && state.pendingAttachments.isEmpty())) &&
        !state.isRunningSessionAction &&
        !state.isRollingBack &&
        !state.isUploadingAttachment &&
        !state.isRecordingVoiceNote &&
        !state.isTranscribingVoiceNote
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    // Settings' Dismiss keyboard after sending (`SettingsAppPages.swift:8`): a send that lands
    // also drops focus, which is iOS `ChatSendFocusPolicy.focusAfterSubmission` with dismiss on.
    val dismissComposerKeyboard: () -> Unit = {
        if (composerPreferences.dismissKeyboardAfterSend) {
            keyboardController?.hide()
            focusManager.clearFocus()
        }
    }
    val submitDraft: () -> Unit = {
        onSend()
        dismissComposerKeyboard()
    }
    val submitStreamingDraft: () -> Unit = {
        onStreamingSend()
        dismissComposerKeyboard()
    }
    // Settings' Prompt Cache Timer (#1919): the model pill shows the cache countdown while the
    // chat is not waiting for a stream, like iOS `composerPromptCache`.
    val promptCacheWarmUntilMillis =
        if (composerPreferences.showsPromptCacheTimer && !state.isStreaming) state.promptCacheWarmUntilMillis else null
    val promptCacheState = rememberPromptCacheState(promptCacheWarmUntilMillis)
    val promptCacheDescription = if (promptCacheState != null) promptCacheSpokenTimeLeft(promptCacheState) else null
    val promptCacheTrailing: (@Composable () -> Unit)? = if (promptCacheState != null) {
        { PromptCacheTimerLabel(state = promptCacheState) }
    } else {
        null
    }
    // The send-choice card (iOS `ChatComposerSendButton.choices`, #345): mid-run a hold on the
    // send-while-responding pill opens it; picking a row sends this one message that way.
    var showsSendChoices by remember { mutableStateOf(false) }
    val stagedFilesDropSteer = ChatSendChoicePolicy.stagedFilesDropSteer(
        hasStagedAttachments = state.pendingAttachments.isNotEmpty(),
        isHostSessionCanonical = state.isHostSessionCanonical,
    )
    val sendChoices = ChatSendChoicePolicy.choices(
        hasText = state.draft.isNotBlank() || state.quotes.isNotEmpty(),
        hasStagedAttachments = state.pendingAttachments.isNotEmpty(),
        stagedFilesDropSteer = stagedFilesDropSteer,
    )
    // The run ending, or Send turning into Stop, closes the card (iOS `.onChange(of: sendChoices)`).
    LaunchedEffect(sendChoices) {
        if (sendChoices.isEmpty()) showsSendChoices = false
    }
    if (showsSendChoices) {
        SendChoiceSheet(
            choices = sendChoices,
            onPick = { behavior ->
                showsSendChoices = false
                onStreamingSendBehavior(behavior)
                dismissComposerKeyboard()
            },
            onDismiss = { showsSendChoices = false },
        )
    }
    val messageDescription = localizedString("message").replaceFirstChar { character ->
        if (character.isLowerCase()) character.titlecase() else character.toString()
    }
    val isImeVisible = WindowInsets.isImeVisible
    val slashAutocompleteContext = remember(
        state.modelOptions,
        state.profileOptions,
        state.reasoningOptions,
        state.workspaceRoots,
        state.workspaceSuggestions,
        state.skillSuggestions,
        state.agentCommands,
        state.selectedModel,
        state.selectedProfile,
        state.selectedReasoning,
        state.selectedWorkspacePath,
    ) {
        state.slashAutocompleteContext()
    }
    var composerField by remember { mutableStateOf(TextFieldValue(state.draft)) }
    LaunchedEffect(state.draft) {
        // A programmatic replacement drops the IME's composition (#642):
        // `copy(text = …)` would keep a stale composing range that the chip mapping turns into
        // an empty visual range and the cursor anchor builder throws on.
        composerFieldForReplacedDraft(composerField, state.draft)?.let { composerField = it }
    }
    val composerSelection = composerField.selection
    val botMentions = remember(
        state.profileOptions,
        state.hostSessionProfile,
        state.selectedProfile?.name,
        state.sessionProfile,
        state.activeProfileName,
        state.isHostSessionCanonical,
    ) {
        state.botMentions
    }
    val fileTrigger = remember(
        state.draft,
        composerSelection.start,
        composerSelection.end,
        state.offersFilePathSearch,
        state.isViewingCachedData,
        isVoiceDictating,
        botMentions,
    ) {
        if ((!state.offersFilePathSearch && botMentions == null) || state.isViewingCachedData || isVoiceDictating) {
            null
        } else {
            ComposerFileTrigger.detect(
                draft = state.draft,
                caret = composerSelection.start,
                selectionLength = (composerSelection.end - composerSelection.start).coerceAtLeast(0),
            )
        }
    }
    val slashAutocompleteResult = remember(state.draft, slashAutocompleteContext, fileTrigger) {
        if (fileTrigger != null) {
            SlashAutocompleteResult(isVisible = false)
        } else {
            SlashAutocompletePolicy.evaluate(state.draft, slashAutocompleteContext)
        }
    }
    LaunchedEffect(fileTrigger?.query, state.fileChipScopeRevision) {
        val query = fileTrigger?.query ?: return@LaunchedEffect
        onSearchFilePaths(query)
    }
    val fileReferenceCandidates = remember(state.draft) {
        ComposerChipTokenizer.fileReferenceCandidates(state.draft)
    }
    LaunchedEffect(fileReferenceCandidates) {
        if (fileReferenceCandidates.isNotEmpty()) onLoadFileChipReferences(state.draft)
    }
    val chipCatalog = remember(state.skillSuggestions, state.fileChipPaths, botMentions) {
        ComposerChipCatalog(
            skills = state.skillSuggestions,
            filePaths = state.fileChipPaths,
            bots = botMentions?.chipReferences().orEmpty(),
        )
    }
    var renderedChips by remember { mutableStateOf(emptyList<ComposerChipToken>()) }
    val chipTokens = remember(state.draft, chipCatalog) {
        ComposerChipTokenizer.tokens(
            inDraft = state.draft,
            catalog = chipCatalog,
            preservingTrailing = renderedChips,
        )
    }
    SideEffect {
        if (renderedChips != chipTokens) renderedChips = chipTokens
    }
    val chipBackground = MaterialTheme.colorScheme.secondaryContainer
    val chipContent = MaterialTheme.colorScheme.onSecondaryContainer
    val chipVisualTransformation = remember(chipTokens, chipBackground, chipContent) {
        ComposerChipVisualTransformation(
            tokens = chipTokens,
            chipBackground = chipBackground,
            chipContent = chipContent,
        )
    }
    val slashWorkspaceQuery = remember(state.draft) {
        SlashAutocompletePolicy.workspaceArgumentQuery(state.draft)
    }
    LaunchedEffect(slashWorkspaceQuery) {
        val query = slashWorkspaceQuery ?: return@LaunchedEffect
        delay(160)
        onLoadWorkspaceSuggestions(query)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("chat_composer"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        when {
            state.isRecordingVoiceNote -> ComposerVoiceRecordingStatus(
                startedAtMillis = state.voiceNoteStartedAtMillis,
                onStop = onStopVoiceNote,
                onCancel = onCancelVoice,
            )
            state.isTranscribingVoiceNote -> ComposerVoiceTranscribingStatus()
            isVoiceDictationTranscribing -> ComposerVoiceDictationStatus("Transcribing...", isError = false)
            isVoiceDictating -> ComposerVoiceDictationStatus("Listening...", isError = false)
            voiceDictationError != null -> ComposerVoiceDictationStatus(voiceDictationError, isError = true)
        }
        if (fileTrigger != null) {
            val botCompletions = botMentions?.completions(fileTrigger.query).orEmpty()
            FileAutocompleteSurface(
                matches = state.filePathMatches,
                isLoading = state.isLoadingFilePathMatches,
                onSelect = { match ->
                    val completed = fileTrigger.applying(
                        if (match.isDirectory) "@${match.path}/" else "@${match.path} ",
                        state.draft,
                    )
                    composerField = TextFieldValue(completed.draft, TextRange(completed.caret))
                    onDraftChange(completed.draft)
                    if (!match.isDirectory) onSelectFileReference(match.path)
                },
                botCompletions = botCompletions,
                onSelectBot = { item ->
                    val completed = fileTrigger.applying("@${item.tag} ", state.draft)
                    composerField = TextFieldValue(completed.draft, TextRange(completed.caret))
                    onDraftChange(completed.draft)
                },
            )
        } else if (slashAutocompleteResult.isVisible) {
            SlashAutocompleteSurface(
                result = slashAutocompleteResult,
                onSelect = { suggestion -> onDraftChange(suggestion.replacement) },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hermexGlass(
                    shape = HermexGlassShape,
                    surfaceLevel = HermexSurfaceLevel.Floating,
                ),
        ) {
            if (state.pendingAttachments.isNotEmpty()) {
                ComposerAttachmentStrip(
                    attachments = state.pendingAttachments,
                    onRemove = onRemoveAttachment,
                    onPreview = { previewAttachment = it },
                    loadAttachmentImage = loadAttachmentImage,
                )
            }
            if (state.quotes.isNotEmpty()) {
                ComposerQuoteChipRow(
                    quotes = state.quotes,
                    onOpen = { selectedQuote = it },
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(top = 10.dp),
                )
            }
            BasicTextField(
                value = composerField,
                onValueChange = { value ->
                    composerField = value
                    if (value.text != state.draft) onDraftChange(value.text)
                },
                visualTransformation = chipVisualTransformation,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp, max = 132.dp)
                    .onFocusChanged { onComposerFocusChanged(it.isFocused) }
                    .padding(horizontal = 18.dp, vertical = 14.dp)
                    // Settings' Send with Return (`SettingsAppPages.swift:9`): a hardware
                    // keyboard's Return sends; ⇧↩ and ⌥↩ still type a newline.
                    .onPreviewKeyEvent { event ->
                        val action = ComposerReturnKeyPolicy.action(
                            returnSends = composerPreferences.returnSends,
                            isReturnKey = event.key == Key.Enter || event.key == Key.NumPadEnter,
                            shiftPressed = event.isShiftPressed,
                            altPressed = event.isAltPressed,
                            canSend = canSend && !state.isStreaming,
                        )
                        when (action) {
                            ComposerReturnKeyAction.Send -> {
                                if (event.type == KeyEventType.KeyDown) submitDraft()
                                true
                            }
                            ComposerReturnKeyAction.Swallow -> true
                            ComposerReturnKeyAction.PassThrough -> false
                        }
                    }
                    .semantics { contentDescription = messageDescription },
                // Settings' Send with Return on the on-screen keyboard (#1799, iOS
                // `returnKeyType = .send` + `insertText`): `Send` turns the IME's Return key
                // into the composer's Send; `Default` keeps it a newline key.
                keyboardOptions = KeyboardOptions(
                    imeAction = when (ComposerReturnKeyPolicy.imeAction(composerPreferences.returnSends)) {
                        ComposerImeAction.Send -> ImeAction.Send
                        ComposerImeAction.Default -> ImeAction.Default
                    },
                ),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (composerPreferences.returnSends) {
                            if (canSend && !state.isStreaming) submitDraft()
                        }
                    },
                ),
                // iOS 3d8be3ab / #1425: the composer stays editable while the chat is offline,
                // so a reply can be drafted before the connection returns. Sending stays gated.
                enabled = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = if (state.isViewingCachedData) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        if (state.draft.isEmpty()) {
                            Text(
                                if (state.isViewingCachedData) localizedString("Reconnect to send messages.") else localizedString("Ask anything... /commands"),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            // #612: the model pill no longer shares a weighted row with the fixed mode pills
            // and three 48dp buttons (which left it 0dp wide on a narrow phone). The mode pills
            // share the model's row only when the model keeps a readable width; the buttons sit
            // on the row below.
            ComposerModelAndModePillsRow(
                state = state,
                onOpenModelPicker = onOpenModelPicker,
                onOpenReasoningPicker = onOpenReasoningPicker,
                onSelectFast = onSelectFast,
                promptCacheDescription = promptCacheDescription,
                promptCacheTrailing = promptCacheTrailing,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = ComposerPillLayout.HORIZONTAL_PADDING_DP.dp)
                    .padding(top = 2.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(ComposerPillLayout.PILL_GAP_DP.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ComposerInlineIconButton(
                    label = localizedString("Attach"),
                    iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_plus,
                    onClick = onAttach,
                    // #665: an attachment may be staged mid-run (iOS `allowsAttaching =
                    // allowsHostControls`): a Steer with files queues them on a canonical host.
                    enabled = !state.isUploadingAttachment && !state.isViewingCachedData,
                )
                Spacer(Modifier.weight(1f))
                ComposerInlineIconButton(
                    label = localizedString("Voice dictation. Long press to record a voice note."),
                    iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_mic,
                    onClick = onVoiceDictation,
                    onLongClick = onVoiceNote,
                    enabled = !state.isStreaming && !state.isViewingCachedData && !state.isRecordingVoiceNote && !state.isTranscribingVoiceNote && !state.isRunningSessionAction,
                )
                HermexIconButton(
                    label = if (state.isStreaming) localizedString("Stop") else localizedString("Send"),
                    symbol = if (state.isStreaming) "■" else "↑",
                    onClick = if (state.isStreaming) onCancel else submitDraft,
                    enabled = if (state.isStreaming) {
                        true
                    } else {
                        canSend
                    },
                    filled = true,
                    filledContainerColor = hermexPrimaryActionContainerColor(
                        if (state.isStreaming) true else canSend,
                        primaryActionTintColor,
                    ),
                    filledContentColor = hermexPrimaryActionContentColor(
                        if (state.isStreaming) true else canSend,
                        primaryActionTintColor,
                    ),
                    modifier = Modifier.size(48.dp),
                )
            }
            if (state.isStreaming && (state.draft.isNotBlank() || state.quotes.isNotEmpty())) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (state.draft.trimStart().startsWith("/queue", ignoreCase = true)) {
                        HermexPillButton(localizedString("Queue"), submitDraft, enabled = !state.isRunningSessionAction, filled = true)
                    }
                    HermexPillButton(
                        // #665: with staged files a canonical host's Steer queues (iOS
                        // `ChatComposerSendButton.runningBehavior`), so the pill names the route
                        // the tap takes.
                        if (stagedFilesDropSteer && streamingSendBehavior == StreamingSendBehavior.Steer) {
                            StreamingSendBehavior.Queue.actionLabel
                        } else {
                            streamingSendBehavior.actionLabel
                        },
                        submitStreamingDraft,
                        enabled = !state.isRunningSessionAction,
                        filled = true,
                        onLongClick = if (sendChoices.isEmpty()) {
                            null
                        } else {
                            { showsSendChoices = true }
                        },
                    )
                }
            }
        }
        if (!isImeVisible && showSecondaryBar) {
            ComposerSecondaryBar(
                state = state,
                loadContextBreakdown = loadContextBreakdown,
                onOpenWorkspacePicker = onOpenWorkspacePicker,
                onOpenProfilePicker = onOpenProfilePicker,
            )
        }
    }
    previewAttachment?.let { attachment ->
        AttachmentPreviewSheet(
            attachment = attachment,
            loadAttachmentData = loadAttachmentImage,
            loadAttachmentFile = loadAttachmentFile,
            loadDraftAttachmentData = loadAttachmentDraftData,
            onDismiss = { previewAttachment = null },
        )
    }
    selectedQuote?.let { quote ->
        ComposerQuoteDetailSheet(
            quote = quote,
            onRemove = {
                onRemoveQuote(quote.id)
                selectedQuote = null
            },
            onDismiss = { selectedQuote = null },
        )
    }
}

/**
 * The composer's model pill beside its mode pills (#612). A `BoxWithConstraints` row measures the
 * composer so [ComposerPillLayout] decides whether the Reasoning and Fast pills fit beside a
 * readable model pill; when they do not, the mode pills wrap onto the line below and the model
 * pill keeps the row's whole width. The attach/mic/Send buttons live on their own row below, so
 * they never squeeze the model pill out of existence.
 */
@Composable
private fun ComposerModelAndModePillsRow(
    state: ChatUiState,
    onOpenModelPicker: () -> Unit,
    onOpenReasoningPicker: () -> Unit,
    onSelectFast: (Boolean) -> Unit,
    promptCacheDescription: String?,
    promptCacheTrailing: (@Composable () -> Unit)?,
) {
    val showsReasoning = state.showsReasoningControl
    val showsFast = state.showsFastControl
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val shareRow = ComposerPillLayout.modePillsShareModelRow(
            screenWidthDp = maxWidth.value.toInt(),
            showsReasoning = showsReasoning,
            showsFast = showsFast,
        )
        val padding = Modifier.padding(horizontal = ComposerPillLayout.HORIZONTAL_PADDING_DP.dp)
        if (shareRow) {
            Row(
                modifier = padding
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(ComposerPillLayout.PILL_GAP_DP.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ComposerModelPill(
                    state = state,
                    onOpenModelPicker = onOpenModelPicker,
                    promptCacheDescription = promptCacheDescription,
                    promptCacheTrailing = promptCacheTrailing,
                    modifier = Modifier.weight(1f),
                )
                if (showsReasoning) ComposerReasoningPill(state, onOpenReasoningPicker)
                if (showsFast) ComposerFastPill(state, onSelectFast)
            }
        } else {
            Column(
                modifier = padding
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(ComposerPillLayout.PILL_GAP_DP.dp),
            ) {
                ComposerModelPill(
                    state = state,
                    onOpenModelPicker = onOpenModelPicker,
                    promptCacheDescription = promptCacheDescription,
                    promptCacheTrailing = promptCacheTrailing,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showsReasoning || showsFast) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ComposerPillLayout.PILL_GAP_DP.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showsReasoning) ComposerReasoningPill(state, onOpenReasoningPicker)
                        if (showsFast) ComposerFastPill(state, onSelectFast)
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerModelPill(
    state: ChatUiState,
    onOpenModelPicker: () -> Unit,
    promptCacheDescription: String?,
    promptCacheTrailing: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    HermexSelectorPill(
        label = state.selectedModel?.label?.takeIf { it.isNotBlank() }
            ?: state.selectedModel?.name?.takeIf { it.isNotBlank() }
            ?: state.selectedModel?.id?.takeIf { it.isNotBlank() }
            ?: "Model",
        onClick = onOpenModelPicker,
        enabled = (state.selectedModel != null || state.modelOptions.isNotEmpty()) &&
            !state.isViewingCachedData && !state.isRunningSessionAction,
        modifier = modifier,
        glassed = false,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
        trailingDescription = promptCacheDescription,
        trailing = promptCacheTrailing,
    )
}

@Composable
private fun ComposerReasoningPill(
    state: ChatUiState,
    onOpenReasoningPicker: () -> Unit,
) {
    HermexSelectorPill(
        label = ReasoningEffortOption.titleFor(state.selectedReasoning),
        onClick = onOpenReasoningPicker,
        enabled = state.reasoningOptions.isNotEmpty() && !state.isStreaming &&
            !state.isViewingCachedData && !state.isRunningSessionAction,
        leadingIcon = com.uzairansar.hermex.R.drawable.ic_lucide_brain,
        minWidth = ComposerPillLayout.REASONING_PILL_WIDTH_DP.dp,
        maxWidth = 100.dp,
        glassed = false,
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 10.dp),
    )
}

@Composable
private fun ComposerFastPill(
    state: ChatUiState,
    onSelectFast: (Boolean) -> Unit,
) {
    val fast = state.selectedFast ?: false
    val fastLabel = if (fast) localizedString("Fast") else localizedString("Normal")
    HermexSelectorPill(
        label = fastLabel,
        onClick = { onSelectFast(!fast) },
        enabled = !state.isViewingCachedData && !state.isRunningSessionAction && state.hostAttached,
        glassed = false,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
    )
}

/**
 * The composer's explicitly quoted passages, ahead of the typed draft (iOS quote chips drawn
 * before the editor text). Tapping one opens the Quoted passage sheet, where it can be removed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerQuoteChipRow(
    quotes: List<ComposerQuote>,
    onOpen: (ComposerQuote) -> Unit,
    modifier: Modifier = Modifier,
) {
    val quoteGlyph = "\u201C"
    val quotedPassageLabel = localizedString("Quoted passage")
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        quotes.forEach { quote ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .clickable { onOpen(quote) }
                    .semantics { contentDescription = "$quotedPassageLabel: ${quote.text}" }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    quoteGlyph,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    quote.preview,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The Quoted passage sheet: the full passage, Done, and Remove Quote (iOS `ComposerQuoteDetailView`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposerQuoteDetailSheet(
    quote: ComposerQuote,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(localizedString("Done"))
                }
                Text(
                    localizedString("Quoted passage"),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onRemove) {
                    Text(localizedString("Remove Quote"), color = MaterialTheme.colorScheme.error)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SelectionContainer {
                Text(
                    quote.text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComposerInlineIconButton(
    label: String,
    iconRes: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean,
) {
    Image(
        painter = painterResource(iconRes),
        contentDescription = label,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .then(
                if (onLongClick == null) {
                    Modifier.clickable(enabled = enabled, onClick = onClick)
                } else {
                    Modifier.combinedClickable(
                        enabled = enabled,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                },
            )
            .padding(9.dp),
        colorFilter = ColorFilter.tint(
            MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.82f else 0.34f),
        ),
    )
}

@Composable
private fun ComposerVoiceRecordingStatus(
    startedAtMillis: Long?,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    var nowMillis by remember(startedAtMillis) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAtMillis) {
        while (startedAtMillis != null) {
            nowMillis = System.currentTimeMillis()
            delay(500)
        }
    }
    val elapsedSeconds = (((nowMillis - (startedAtMillis ?: nowMillis)).coerceAtLeast(0L)) / 1000L).toInt()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .hermexGlass(
                shape = RoundedCornerShape(12.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error),
        )
        Text(
            formatVoiceElapsed(elapsedSeconds),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            localizedString("Recording voice note"),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        HermexPillButton(localizedString("Cancel"), onCancel, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp))
        HermexPillButton(localizedString("Use"), onStop, filled = true, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
    }
}

@Composable
private fun ComposerVoiceTranscribingStatus() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .hermexGlass(
                shape = RoundedCornerShape(12.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(
            localizedString("Sending voice note..."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
private fun ComposerVoiceDictationStatus(text: String, isError: Boolean) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
    )
}

private fun formatVoiceElapsed(totalSeconds: Int): String =
    "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"

internal fun voiceDictationDraft(baseDraft: String, transcript: String): String {
    val spoken = transcript.trim()
    if (spoken.isEmpty()) return baseDraft
    if (baseDraft.isBlank()) return spoken
    val separator = if (baseDraft.last().isWhitespace()) "" else " "
    return "$baseDraft$separator$spoken"
}

@Composable
private fun ComposerSecondaryBar(
    state: ChatUiState,
    loadContextBreakdown: (suspend () -> HermesContextBreakdown?)? = null,
    onOpenWorkspacePicker: () -> Unit,
    onOpenProfilePicker: () -> Unit,
) {
    val showsWorkspace = state.hasWorkspaceChoices
    val showsProfile = state.showsProfileControl
    val contextSnapshot = state.contextWindowSnapshot
    val showsContextIndicator = contextSnapshot?.percentage != null || loadContextBreakdown != null
    if (!showsWorkspace && !showsProfile && !showsContextIndicator) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showsWorkspace) {
            HermexSelectorPill(
                label = state.workspaceTitle,
                onClick = onOpenWorkspacePicker,
                enabled = !state.isStreaming && !state.isViewingCachedData && !state.isRunningSessionAction,
                leadingIcon = com.uzairansar.hermex.R.drawable.ic_lucide_folder,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.testTag("chat_workspace_picker"),
            )
        }
        if (showsProfile) {
            HermexSelectorPill(
                label = state.profileTitle,
                onClick = onOpenProfilePicker,
                enabled = !state.isStreaming && !state.isViewingCachedData && !state.isRunningSessionAction,
                leadingIcon = com.uzairansar.hermex.R.drawable.ic_lucide_user_round_cog,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        if (showsContextIndicator) {
            ContextWindowIndicator(
                snapshot = contextSnapshot,
                loadContextBreakdown = loadContextBreakdown,
                promptCacheWarmUntilMillis = state.promptCacheWarmUntilMillis,
            )
        }
    }
}

@Composable
private fun ContextWindowIndicator(
    snapshot: ContextWindowSnapshot?,
    loadContextBreakdown: (suspend () -> HermesContextBreakdown?)? = null,
    promptCacheWarmUntilMillis: Long? = null,
) {
    val presentation = ContextWindowBreakdownPolicy.presentation(
        snapshot = snapshot,
        loadsBreakdown = loadContextBreakdown != null,
    )
    var showsDetails by remember { mutableStateOf(false) }
    val percentage = presentation.percentage
    val clamped = (percentage ?: 0.0).coerceIn(0.0, 1.0)
    val indicatorDescription = if (presentation.isInteractive) {
        localizedString("Context usage")
    } else {
        localizedString("Context usage loading")
    }
    val valueDescription = percentage?.let { localizedString("%@ percent", presentation.percentageLabel) }
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.13f)
    val progressColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = presentation.isInteractive) { showsDetails = true }
            .semantics(mergeDescendants = true) {
                contentDescription = indicatorDescription
                if (valueDescription != null) stateDescription = valueDescription
            }
            .hermexGlass(shape = CircleShape, castsShadow = false),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(30.dp)) {
            drawCircle(
                color = trackColor,
                style = Stroke(width = 3.dp.toPx()),
            )
            if (percentage != null) {
                drawArc(
                    color = progressColor,
                    startAngle = -90f,
                    sweepAngle = (360f * clamped).toFloat(),
                    useCenter = false,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = presentation.percentageLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (percentage != null) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.secondary
            },
        )
    }
    if (showsDetails) {
        ContextWindowDetailsSheet(
            snapshot = snapshot,
            loadContextBreakdown = loadContextBreakdown,
            promptCacheWarmUntilMillis = promptCacheWarmUntilMillis,
            onDismiss = { showsDetails = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContextWindowDetailsSheet(
    snapshot: ContextWindowSnapshot?,
    loadContextBreakdown: (suspend () -> HermesContextBreakdown?)? = null,
    promptCacheWarmUntilMillis: Long? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val promptCacheClock = remember(promptCacheWarmUntilMillis) { promptCacheWarmUntilMillis?.let(::PromptCacheClock) }
    val promptCacheState = rememberPromptCacheState(promptCacheWarmUntilMillis)
    var breakdownState by remember {
        mutableStateOf<ContextWindowBreakdownState>(ContextWindowBreakdownState.Loading)
    }
    // iOS `.task` on the popover: read the breakdown once per opening, never on recomposition.
    LaunchedEffect(Unit) {
        val load = loadContextBreakdown ?: return@LaunchedEffect
        val loaded = load()
        breakdownState = if (loaded != null) {
            ContextWindowBreakdownState.Loaded(loaded)
        } else {
            ContextWindowBreakdownState.Unavailable
        }
    }
    val loadsBreakdown = loadContextBreakdown != null
    val headline = ContextWindowBreakdownPolicy.headline(snapshot, breakdownState)
    val headlineText = when (headline) {
        is ContextWindowHeadline.Tokens -> headline.label
        ContextWindowHeadline.Loading -> CONTEXT_NO_PERCENTAGE
        ContextWindowHeadline.Unavailable -> localizedString("Unavailable")
    }
    val usageRows = ContextWindowBreakdownPolicy.usageRows(snapshot, loadsBreakdown)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 18.dp, top = 14.dp, end = 18.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = localizedString("Context Window"),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(onClick = onDismiss) {
                    Text(localizedString("Done"))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = headlineText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (ContextWindowBreakdownPolicy.headlineIsEstimate(snapshot, breakdownState)) {
                    Text(
                        text = localizedString("Estimated"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            if (usageRows.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                usageRows.forEach { row ->
                    ContextWindowInfoRow(
                        label = localizedString(row.labelKey),
                        value = row.value ?: localizedString("Unavailable"),
                    )
                }
            }
            when (val state = breakdownState) {
                ContextWindowBreakdownState.Loading -> Unit
                ContextWindowBreakdownState.Unavailable -> {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = localizedString("Breakdown unavailable"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }

                is ContextWindowBreakdownState.Loaded -> {
                    val loaded = state.breakdown
                    if (loaded.categories.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        loaded.categories.forEach { category ->
                            ContextWindowInfoRow(
                                label = category.label,
                                value = ContextWindowBreakdownPolicy.formatTokens(category.tokens),
                            )
                        }
                        ContextWindowInfoRow(
                            label = localizedString("Estimated"),
                            value = ContextWindowBreakdownPolicy.formatTokens(loaded.estimatedTotal),
                        )
                    }
                    if (loaded.files.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = localizedString("Context files"),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.semantics { heading() },
                        )
                        loaded.files.forEach { file ->
                            val tokens = ContextWindowBreakdownPolicy.formatTokens(file.tokens)
                            ContextWindowInfoRow(
                                label = file.label,
                                value = if (file.isLoaded) tokens else "$tokens · ${localizedString("Not loaded")}",
                            )
                        }
                    }
                }
            }
            if (promptCacheClock != null && promptCacheState != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PromptCacheSettingsRow(clock = promptCacheClock, state = promptCacheState)
            }
        }
    }
}

@Composable
private fun ContextWindowInfoRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ListenPlaybackBar(
    state: ListenPlaybackUiState,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedChange: (ListenPlaybackSpeed) -> Unit,
    onStop: () -> Unit,
) {
    var showsSpeedMenu by remember { mutableStateOf(false) }
    val playbackPositionDescription = localizedString("Listen")
    val maximumPosition = state.durationMillis.coerceAtLeast(1).toFloat()
    val currentPosition = state.elapsedMillis.coerceIn(0, state.durationMillis.coerceAtLeast(0)).toFloat()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .testTag("listen_playback_bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.phase == ListenPlaybackPhase.Loading) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                    )
                }
            } else {
                HermexIconButton(
                    label = if (state.isPlaying) localizedString("Pause") else localizedString("Listen"),
                    symbol = if (state.isPlaying) "Ⅱ" else "▶",
                    onClick = onTogglePlayPause,
                    enabled = state.isReady,
                    modifier = Modifier.size(36.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Slider(
                    value = currentPosition.coerceIn(0f, maximumPosition),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..maximumPosition,
                    enabled = state.isReady && state.durationMillis > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .semantics { contentDescription = playbackPositionDescription },
                )
                Text(
                    text = "${formatPlaybackDuration(state.elapsedMillis)} / ${formatPlaybackDuration(state.durationMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            Box {
                TextButton(
                    onClick = { showsSpeedMenu = true },
                    enabled = state.isReady,
                    modifier = Modifier.semantics { contentDescription = state.speed.title },
                ) {
                    Text(state.speed.title, fontWeight = FontWeight.SemiBold)
                }
                DropdownMenu(
                    expanded = showsSpeedMenu,
                    onDismissRequest = { showsSpeedMenu = false },
                ) {
                    ListenPlaybackSpeed.entries.forEach { speed ->
                        DropdownMenuItem(
                            text = { Text(speed.title) },
                            trailingIcon = {
                                if (speed == state.speed) Text("✓")
                            },
                            onClick = {
                                showsSpeedMenu = false
                                onSpeedChange(speed)
                            },
                        )
                    }
                }
            }
            HermexIconButton(
                label = localizedString("Stop Listening"),
                symbol = "×",
                onClick = onStop,
                modifier = Modifier.size(36.dp),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun AttachmentOptionsSheet(
    onDismiss: () -> Unit,
    onAttachFile: () -> Unit,
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
) {
    PickerSheet(
        title = "Attach",
        onDismiss = onDismiss,
        heightFraction = 0.44f,
    ) {
        Column(Modifier.fillMaxSize()) {
            PickerSectionHeader("Attach")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SelectorRow(
                title = localizedString("Attach File"),
                subtitle = "Choose from documents",
                selected = false,
                onClick = onAttachFile,
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(start = 52.dp),
            )
            SelectorRow(
                title = localizedString("Photos"),
                subtitle = "Choose images from your library",
                selected = false,
                onClick = onPhotos,
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(start = 52.dp),
            )
            SelectorRow(
                title = localizedString("Camera"),
                subtitle = "Take a new photo",
                selected = false,
                onClick = onCamera,
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(start = 52.dp),
            )
        }
    }
}

/**
 * The send-choice card (iOS `SendChoiceCard`, #345): Steer / Queue / Stop and send for this one
 * message while a response runs. Android shows the rows in a bottom PickerSheet — the same picker
 * chrome its other composer menus use — instead of iOS's card beside the Send button.
 */
@Composable
private fun SendChoiceSheet(
    choices: List<StreamingSendBehavior>,
    onPick: (StreamingSendBehavior) -> Unit,
    onDismiss: () -> Unit,
) {
    PickerSheet(
        title = "Send choices",
        onDismiss = onDismiss,
        heightFraction = 0.42f,
    ) {
        Column(Modifier.fillMaxSize()) {
            PickerSectionHeader("Send choices")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            choices.forEachIndexed { index, behavior ->
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 52.dp),
                    )
                }
                SelectorRow(
                    title = localizedString(behavior.title),
                    subtitle = localizedString(behavior.settingsDescription),
                    selected = false,
                    onClick = { onPick(behavior) },
                )
            }
        }
    }
}

@Composable
private fun ModelPickerDialog(
    models: List<ModelSummary>,
    selected: ModelSummary?,
    favoriteKeys: List<ModelFavoriteKey>,
    recentKeys: List<ModelFavoriteKey>,
    isHermesHost: Boolean,
    customProviders: Set<String> = emptySet(),
    isLoadingModels: Boolean = false,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSelect: (ModelSummary) -> Unit,
    onToggleFavorite: (ModelSummary) -> Unit,
    onDeleteSavedCustom: (ModelSummary) -> Unit,
) {
    var searchText by rememberSaveable { mutableStateOf("") }
    var customModelId by rememberSaveable { mutableStateOf("") }
    var customProviderId by rememberSaveable { mutableStateOf("") }
    val query = searchText.trim()
    val providerChoices = remember(models) {
        ModelPickerSelection.providerChoices(models, emptyList()).map { ModelProviderChoice(id = it.id, name = it.name) }
    }
    val customOption = remember(customModelId, customProviderId) {
        val modelId = customModelId.trim()
        val providerId = customProviderId.trim().lowercase(Locale.US)
        if (modelId.isNotBlank() && providerId.isNotBlank()) {
            ModelSummary(id = modelId, name = modelId, label = modelId, provider = providerId)
        } else {
            null
        }
    }
    // #676: one row carries the ✓ — a selected model without a provider used to check every
    // same-named catalog row (two ✓ for deepseek-v4.1-flash in Favorites), and a selection the
    // catalog resolved against a wrong provider checked none of them.
    val selectedRowKey = remember(models, selected) {
        ModelPickerSelection.selectedRowKey(models, selected)
    }
    val modelGroups = remember(models, selected, favoriteKeys, recentKeys, query, isHermesHost, customProviders) {
        customModelGroups(
            catalogModels = models,
            selected = selected,
            favoriteKeys = favoriteKeys,
            recentKeys = recentKeys,
            query = query,
            isHermesHost = isHermesHost,
            customProviders = customProviders,
        ) + ModelPickerSelection.groups(models, emptyList(), query, idPrefix = "catalog")
    }

    LaunchedEffect(providerChoices, selected) {
        if (customProviderId.isBlank()) {
            customProviderId = selected?.normalizedProvider ?: providerChoices.firstOrNull()?.id.orEmpty()
        }
    }

    PickerSheet(
        title = "Choose Model",
        onDismiss = onDismiss,
    ) {
        SharedModelPickerSurface(
            query = searchText,
            onQueryChange = { searchText = it },
            groups = modelGroups,
            hasCatalogModels = models.isNotEmpty(),
            errorMessage = errorMessage,
            // #675: while the catalog read is still in flight the sheet says so instead of
            // leaving the favourites as a wall of "Not available".
            loadingLabel = if (isLoadingModels) "Loading models..." else null,
            isSelected = { model -> selectedRowKey != null && model.favoriteKeyOrNull() == selectedRowKey },
            onSelect = onSelect,
            // #672: on a Hermes host the catalog is authoritative, so a typed id + provider can
            // only resolve onto a catalog row — the Custom Model block (Use Custom + the
            // favourite star) is dead weight there and hidden; a webui keeps it.
            header = if (showsCustomModelEntry(isHermesHost)) {
                {
                    CustomModelEntry(
                        modelId = customModelId,
                        providerId = customProviderId,
                        providerChoices = providerChoices,
                        customOption = customOption,
                        isFavorite = customOption?.savedFavoriteKeyAliases()?.any { it in favoriteKeys } == true,
                        onModelIdChange = { customModelId = it },
                        onProviderIdChange = { customProviderId = it },
                        onUseCustom = { option -> onSelect(option) },
                        onToggleFavorite = { option -> onToggleFavorite(option) },
                    )
                }
            } else {
                null
            },
            rowTrailing = { model, allowsDelete ->
                val isFavorite = model.savedFavoriteKeyAliases().any { it in favoriteKeys }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { onToggleFavorite(model) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (isFavorite) "\u2605" else "\u2606",
                            color = if (isFavorite) {
                                Color(0xFFFFB300)
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    if (allowsDelete) {
                        TextButton(
                            onClick = { onDeleteSavedCustom(model) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            Text(
                                localizedString("Delete"),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            },
        )
    }
}

/**
 * Whether Choose Model draws the "Custom Model" block — the exact-id + provider fields, the
 * "Use Custom" button and its favourite star (#672). A webui host keeps it (its
 * `POST /api/session/update` accepts any model id + provider from `config.yaml`); a Hermes host
 * hides it: `model.options` is authoritative there, so a typed pick can only resolve onto a
 * catalog row — "Use Custom" would answer "The host could not resolve that model." for anything
 * else, and the star would only make a "Not available" Favorites row or duplicate a catalog row.
 */
internal fun showsCustomModelEntry(isHermesHost: Boolean): Boolean = !isHermesHost

/**
 * Whether opening Choose Model should re-read the composer config (#675): a Hermes host whose
 * catalog came back empty (the `model.options` read timed out, or the host was busy) and no
 * read is in flight yet — without the retry the picker stays on Favorites alone for the life of
 * the view model.
 */
internal fun shouldReloadModelCatalogOnPickerOpen(
    isHermesHost: Boolean,
    catalogModelCount: Int,
    isLoadingCatalog: Boolean,
): Boolean = isHermesHost && catalogModelCount == 0 && !isLoadingCatalog

@Composable
private fun CustomModelEntry(
    modelId: String,
    providerId: String,
    providerChoices: List<ModelProviderChoice>,
    customOption: ModelSummary?,
    isFavorite: Boolean,
    onModelIdChange: (String) -> Unit,
    onProviderIdChange: (String) -> Unit,
    onUseCustom: (ModelSummary) -> Unit,
    onToggleFavorite: (ModelSummary) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            localizedString("Custom Model"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedTextField(
            value = modelId,
            onValueChange = onModelIdChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(localizedString("Exact model ID")) },
            singleLine = true,
            shape = HermexCardShape,
        )
        OutlinedTextField(
            value = providerId,
            onValueChange = onProviderIdChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(localizedString("Provider ID")) },
            singleLine = true,
            shape = HermexCardShape,
        )
        if (providerChoices.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                providerChoices.forEach { provider ->
                    HermexPillButton(
                        label = provider.name,
                        onClick = { onProviderIdChange(provider.id) },
                        filled = provider.id.equals(providerId.trim(), ignoreCase = true),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HermexPillButton(
                label = localizedString("Use Custom"),
                onClick = { customOption?.let(onUseCustom) },
                enabled = customOption != null,
                filled = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                leading = {
                    Text("+", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(4.dp))
                },
            )
            TextButton(
                onClick = { customOption?.let(onToggleFavorite) },
                enabled = customOption != null,
            ) {
                Text(
                    if (isFavorite) "\u2605" else "\u2606",
                    color = if (isFavorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.secondary,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

private data class ModelProviderChoice(
    val id: String,
    val name: String,
)

internal const val FAVORITES_MODEL_GROUP_ID = "favorite-models"

internal fun customModelGroups(
    catalogModels: List<ModelSummary>,
    selected: ModelSummary?,
    favoriteKeys: List<ModelFavoriteKey>,
    recentKeys: List<ModelFavoriteKey>,
    query: String,
    isHermesHost: Boolean,
    customProviders: Set<String> = emptySet(),
): List<SharedModelPickerGroup> {
    val catalogKeys = catalogModels.mapNotNull { it.favoriteKeyOrNull() }.toSet()
    // #664: Favorites — every starred model at the top of the picker (iOS
    // `ModelFavoritesStore.visibleFavoriteOptions`): resolved against the host catalog so a
    // webui-era key (`@opencode-go:deepseek-v4.1-flash`) shows as the catalog model, and a row
    // the catalog cannot place still shows, disabled with a short reason.
    val favoriteRows = catalogModels.visibleFavoriteModels(favoriteKeys)
        .map { model -> resolveFavoriteRow(model, catalogModels, isHermesHost) }
        .distinctBy { row -> row.model.favoriteKeyOrNull() }
        .filter { row -> ModelPickerSelection.matchesQuery(row.model, query) }
    val favoriteModels = favoriteRows.map { it.model }
    // #624/#664/#669: Saved Custom entries are the pinned models of a **custom provider** that
    // are not favorites — the OmniRoute personal/memory combos a chat pins on use, and nothing
    // else: a pinned catalog-provider recent (`@opencode-go:deepseek-v4.1-flash`) stays in its
    // provider group (or Favorites when starred). Every custom entry stays in the group. On a
    // Hermes host a row resolves onto the host catalog when it can; a row that cannot still
    // shows, disabled with a short reason (SharedModelPickerGroup.unavailableReasons).
    val storedCustomRows = SavedCustomModelResolver.resolveSavedCustomModels(
        models = catalogModels.visibleRecentModels(recentKeys, favoriteKeys)
            .filter { model ->
                val key = model.favoriteKeyOrNull() ?: return@filter false
                ModelPickerSelection.matchesQuery(model, query) &&
                    if (isHermesHost) {
                        isCustomProviderModel(model, customProviders)
                    } else {
                        key !in catalogKeys
                    }
            },
        catalogModels = catalogModels,
        isHermesHost = isHermesHost,
    )
    val storedCustomModels = storedCustomRows.map { it.model }
    val resolvedSelected = selected?.let { model ->
        SavedCustomModelResolver.resolve(model, catalogModels, isHermesHost)
    }
    val selectedCustom = (resolvedSelected ?: selected)
        ?.takeIf { selectedModel -> catalogModels.none { ModelPickerSelection.isSelected(it, selectedModel) } }
        ?.takeIf { ModelPickerSelection.matchesQuery(it, query) }
        ?.takeIf { selectedModel ->
            val selectedKey = selectedModel.favoriteKeyOrNull()
            selectedKey != null && selectedKey !in favoriteKeys &&
                storedCustomModels.none { it.favoriteKeyOrNull() == selectedKey }
        }
    val selectedCustomReason = savedCustomUnavailableReason(
        isHermesHost = isHermesHost,
        resolvedSelected = resolvedSelected,
        shownSelected = selectedCustom,
    )

    return buildList {
        if (favoriteModels.isNotEmpty()) {
            add(
                SharedModelPickerGroup(
                    id = FAVORITES_MODEL_GROUP_ID,
                    title = "Favorites",
                    providerId = null,
                    models = favoriteModels,
                    expandedByDefault = true,
                    unavailableReasons = favoriteRows.mapNotNull { row ->
                        row.unavailableReason?.let { reason -> row.model.pickerRowKey() to reason }
                    }.toMap(),
                ),
            )
        }
        if (selectedCustom != null) {
            add(
                SharedModelPickerGroup(
                    id = "current-custom-model",
                    title = "Current Custom",
                    providerId = null,
                    models = listOf(selectedCustom),
                    unavailableReasons = listOfNotNull(
                        selectedCustomReason?.let { reason -> selectedCustom.pickerRowKey() to reason },
                    ).toMap(),
                ),
            )
        }
        if (storedCustomModels.isNotEmpty()) {
            add(
                SharedModelPickerGroup(
                    id = "saved-custom-models",
                    title = "Saved Custom",
                    providerId = null,
                    models = storedCustomModels,
                    allowsDelete = true,
                    unavailableReasons = storedCustomRows.mapNotNull { row ->
                        row.unavailableReason?.let { reason -> row.model.pickerRowKey() to reason }
                    }.toMap(),
                ),
            )
        }
    }
}

/**
 * Whether a pinned model belongs in Saved Custom on a Hermes host (#669): only a model of the
 * Profile's own provider (`model.options` `is_user_defined`, the OmniRoute combos) qualifies —
 * its stored provider may be the webui-era `custom:<slug>` spelling or the catalog slug itself,
 * and such a model stays pinned even when the host catalog also lists it under its provider. A
 * host that named no user-defined provider falls back to the `custom:` spelling.
 */
private fun isCustomProviderModel(model: ModelSummary, customProviders: Set<String>): Boolean {
    val raw = model.normalizedProvider?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val slug = raw.canonicalProviderIdOrNull() ?: raw
    if (customProviders.isNotEmpty()) return customProviders.any { it.equals(slug, ignoreCase = true) }
    return raw.startsWith("custom:", ignoreCase = true)
}

/**
 * One Favorites row after resolution against the host catalog (#664): a catalog model stays
 * itself, a webui-era key (`@opencode-go:deepseek-v4.1-flash`) maps onto its catalog model, and
 * a row neither can place keeps its stored model, disabled with a short reason. A webui keeps
 * the stored model as-is.
 */
private fun resolveFavoriteRow(
    model: ModelSummary,
    catalogModels: List<ModelSummary>,
    isHermesHost: Boolean,
): ResolvedSavedCustomModel {
    if (!isHermesHost) return ResolvedSavedCustomModel(model = model)
    val resolved = SavedCustomModelResolver.resolve(model, catalogModels, isHermesHost = true)
    return if (resolved != null) {
        ResolvedSavedCustomModel(model = resolved)
    } else {
        ResolvedSavedCustomModel(model = model, unavailableReason = SavedCustomModelResolver.UNAVAILABLE_REASON)
    }
}

/** The reason a shown Current Custom row is disabled: the host catalog could not resolve it. */
private fun savedCustomUnavailableReason(
    isHermesHost: Boolean,
    resolvedSelected: ModelSummary?,
    shownSelected: ModelSummary?,
): String? {
    if (!isHermesHost || shownSelected == null || resolvedSelected != null) return null
    return SavedCustomModelResolver.UNAVAILABLE_REASON
}

@Composable
private fun ProfilePickerDialog(
    profiles: List<ProfileSummary>,
    selected: ProfileSummary?,
    onDismiss: () -> Unit,
    onSelect: (ProfileSummary) -> Unit,
) {
    PickerSheet(
        title = "Choose Profile",
        onDismiss = onDismiss,
    ) {
        Column(Modifier.fillMaxSize()) {
            if (profiles.isEmpty()) {
                EmptyPickerMessage("No profiles available.")
            } else {
                PickerSectionHeader("Profile")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(profiles, key = { it.name ?: it.displayName ?: it.hashCode().toString() }) { profile ->
                        SelectorRow(
                            title = profile.displayTitle,
                            subtitle = profile.modelProviderText,
                            selected = profile == selected,
                            onClick = { onSelect(profile) },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 52.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReasoningPickerDialog(
    efforts: List<String>,
    selected: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    PickerSheet(
        title = "Reasoning",
        onDismiss = onDismiss,
    ) {
        Column(Modifier.fillMaxSize()) {
            if (efforts.isEmpty()) {
                EmptyPickerMessage("No reasoning options available.")
            } else {
                PickerSectionHeader("Reasoning")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(efforts, key = { it }) { effort ->
                        SelectorRow(
                            title = localizedString(ReasoningEffortOption.titleFor(effort)),
                            subtitle = null,
                            selected = effort == selected,
                            onClick = { onSelect(effort) },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 52.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspacePickerDialog(
    roots: List<WorkspaceRoot>,
    selected: String?,
    suggestions: List<String>,
    onLoadSuggestions: (String) -> Unit,
    onDismiss: () -> Unit,
    onManage: (() -> Unit)? = null,
    onSelect: (String) -> Unit,
) {
    var prefix by rememberSaveable { mutableStateOf("") }
    var acceptedWorkspacePath by rememberSaveable { mutableStateOf<String?>(null) }
    val effectiveSelected = acceptedWorkspacePath ?: selected
    LaunchedEffect(prefix) {
        if (prefix.isNotBlank()) {
            delay(250)
        }
        onLoadSuggestions(prefix)
    }
    val savedRows = remember(roots) {
        roots.mapNotNull { root ->
            val path = root.path?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            WorkspacePickerRow(path = path, name = root.name)
        }.distinctBy { it.path }
    }
    val savedPaths = remember(savedRows) { savedRows.map { it.path }.toSet() }
    val suggestionRows = remember(suggestions, savedPaths, effectiveSelected) {
        suggestions
            .map { it.trim() }
            .filter { it.isNotBlank() && it !in savedPaths && it != effectiveSelected }
            .distinct()
    }
    val selectWorkspace: (String) -> Unit = { path ->
        if (acceptedWorkspacePath == null) {
            acceptedWorkspacePath = path
            onSelect(path)
        }
    }

    PickerSheet(
        title = "Choose Workspace",
        onDismiss = onDismiss,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("workspace_picker_list"),
        ) {
            item("workspace-input") {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(localizedString("Workspace path")) },
                        singleLine = true,
                        shape = HermexCardShape,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (onManage != null) {
                item("workspace-manage") {
                    TextButton(
                        onClick = onManage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(localizedString("Manage Workspaces"))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (!effectiveSelected.isNullOrBlank()) {
                item("current-header") {
                    PickerSectionHeader("Current")
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                item("current-workspace") {
                    SelectorRow(
                        title = localizedString("Current Workspace"),
                        subtitle = effectiveSelected,
                        selected = true,
                        onClick = { selectWorkspace(effectiveSelected) },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 52.dp),
                    )
                }
            }
            if (savedRows.isNotEmpty()) {
                item("saved-header") {
                    PickerSectionHeader("Saved Workspaces")
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                items(savedRows, key = { "saved-${it.path}" }) { row ->
                    SelectorRow(
                        title = row.displayTitle,
                        subtitle = row.path,
                        selected = row.path == effectiveSelected,
                        onClick = { selectWorkspace(row.path) },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 52.dp),
                    )
                }
            }
            if (suggestionRows.isNotEmpty()) {
                item("suggestions-header") {
                    PickerSectionHeader("Suggestions")
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                items(suggestionRows, key = { "suggestion-$it" }) { path ->
                    SelectorRow(
                        title = path.lastPathComponentFallback(),
                        subtitle = path,
                        selected = path == effectiveSelected,
                        onClick = { selectWorkspace(path) },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 52.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickerSheet(
    title: String,
    onDismiss: () -> Unit,
    heightFraction: Float = 0.86f,
    content: @Composable () -> Unit,
) {
    val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        scrimColor = Color.Black.copy(alpha = 0.52f),
        shape = sheetShape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(heightFraction)
                .navigationBarsPadding()
                .hermexGlass(
                    shape = sheetShape,
                    surfaceLevel = HermexSurfaceLevel.Floating,
                )
                .testTag("picker_sheet"),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 8.dp),
            ) {
                Text(
                    localizedString(title),
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Text(localizedString("Done"))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            content()
        }
    }
}

@Composable
private fun PickerSectionHeader(title: String) {
    Text(
        localizedString(title),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.secondary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun EmptyPickerMessage(text: String) {
    Text(
        localizedString(text),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.secondary,
    )
}

private data class WorkspacePickerRow(
    val path: String,
    val name: String?,
)

@Composable
private fun SelectorRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(HermexCardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (selected) "\u2713" else "",
            modifier = Modifier.width(24.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ApprovalCard(
    approval: PendingApproval,
    count: Int,
    isResponding: Boolean,
    scopeLine: ApprovalScope.Line?,
    summary: ApprovalSummaryState?,
    explainsApprovals: Boolean,
    target: BotApprovalRequest.Target? = null,
    risk: String? = null,
    choices: List<ApprovalChoice>? = null,
    onChoice: (ApprovalChoice) -> Unit,
    onSkipAll: () -> Unit,
) {
    var confirmingAlways by remember(approval.stableId) { mutableStateOf(false) }
    val description = approval.description?.trim()?.takeIf { it.isNotEmpty() }
    val command = approval.command?.trim()?.takeIf { it.isNotEmpty() }
    val visibleChoices = choices ?: listOf(ApprovalChoice.Once, ApprovalChoice.Session, ApprovalChoice.Always, ApprovalChoice.Deny)
    @Composable
    fun choiceTitle(choice: ApprovalChoice): String {
        if (target != null) {
            val renamed = when (choice) {
                ApprovalChoice.Once -> "Allow"
                ApprovalChoice.Always -> "Always allow…"
                ApprovalChoice.Session, ApprovalChoice.Deny -> null
            }
            if (renamed != null) return localizedString(renamed)
        }
        return when (choice) {
            ApprovalChoice.Once -> localizedString("Allow once")
            ApprovalChoice.Session -> localizedString("Allow session")
            ApprovalChoice.Always -> localizedString("Always allow")
            ApprovalChoice.Deny -> localizedString("Deny")
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .padding(12.dp)
            .testTag("approval_card"),
    ) {
        val approvalTitle = target?.let { text -> localizedString(text.title) }
            ?: localizedString("Approval required")
        Text(
            approvalTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        if (target != null) {
            Box(Modifier.padding(top = 6.dp)) {
                ApprovalTargetDetails(
                    target = target,
                    risk = risk,
                    offersOnce = visibleChoices.contains(ApprovalChoice.Once),
                )
            }
        } else {
            // iOS `ApprovalRequestInset.swift:203-208`: the flagged reason on its own, then the
            // command as a raised monospace block (210-220), then the optional plain-language
            // summary (222-224) and the scope line (226-231). Sandbox targets replace these.
            description?.let { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            command?.let { text ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (description == null) 6.dp else 10.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text,
                                modifier = Modifier.testTag("approval_command"),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            if (ApprovalSummaryPolicy.showsLine(explainsApprovals, summary)) {
                Column(
                    modifier = Modifier.padding(top = 10.dp).testTag("approval_summary"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        localizedString("In plain words (AI summary)"),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    when (summary) {
                        is ApprovalSummaryState.Ready -> Text(
                            summary.text,
                            style = MaterialTheme.typography.bodyMedium,
                        )

                        ApprovalSummaryState.Loading -> Text(
                            localizedString("Summarizing…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        else -> Unit
                    }
                }
            }
        }
        if (target != null && confirmingAlways) {
            AlertDialog(
                onDismissRequest = { confirmingAlways = false },
                title = { Text(localizedString(target.alwaysTitle)) },
                text = { Text(localizedString(BotApprovalRequest.Target.ALWAYS_CONSEQUENCE)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmingAlways = false
                        onChoice(ApprovalChoice.Always)
                    }) { Text(localizedString("Always allow")) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingAlways = false }) { Text(localizedString("Cancel")) }
                },
            )
        }
        scopeLine?.let { scope ->
            Text(
                localizedStringFormat(scope.template, *scope.arguments.toTypedArray()),
                modifier = Modifier.padding(top = 8.dp).testTag("approval_scope"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            visibleChoices.forEach { choice ->
                HermexPillButton(
                    label = choiceTitle(choice),
                    onClick = {
                        if (target != null && choice == ApprovalChoice.Always) {
                            confirmingAlways = true
                        } else {
                            onChoice(choice)
                        }
                    },
                    enabled = !isResponding,
                    filled = choice == visibleChoices.firstOrNull(),
                )
            }
        }
        if (target == null) {
            HermexPillButton(
                localizedString("Skip all this session"),
                onSkipAll,
                enabled = !isResponding,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ApprovalBypassStatusPill() {
    Row(
        modifier = Modifier
            .hermexGlass(shape = CircleShape, castsShadow = false)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(localizedString("Approval bypass active"), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ClarificationCard(
    clarification: PendingClarification,
    count: Int,
    draft: String,
    isResponding: Boolean,
    onDraftChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onChoice: (String) -> Unit,
    canSkip: Boolean,
    onSkip: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .padding(12.dp)
            .testTag("clarification_card"),
    ) {
        Text(localizedString("Clarification needed"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (count > 1) Text(localizedStringFormat("Pending prompts: %lld", count), style = MaterialTheme.typography.bodySmall)
        Text(clarification.displayQuestion, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        if (clarification.displayChoices.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                clarification.displayChoices.forEach { choice ->
                    HermexPillButton(choice, { onChoice(choice) }, enabled = !isResponding)
                }
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            placeholder = { Text(localizedString("Response")) },
            minLines = 1,
            maxLines = 4,
            enabled = !isResponding,
            shape = HermexCardShape,
        )
        Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HermexPillButton(
                label = localizedString("Submit"),
                onClick = onSubmit,
                enabled = draft.isNotBlank() && !isResponding,
                filled = true,
            )
            if (canSkip) {
                HermexPillButton(
                    label = localizedString("Skip"),
                    onClick = onSkip,
                    enabled = !isResponding,
                    modifier = Modifier.testTag("clarification_skip"),
                )
            }
        }
    }
}

@Composable
private fun MessageRow(
    message: ChatMessage,
    isStreamingMessage: Boolean,
    showThinkingAndToolCards: Boolean,
    thinkingCardsStartExpanded: Boolean,
    toolCardsStartExpanded: Boolean,
    hidesAttachmentPaths: Boolean,
    showsAssistantTurnTimestamps: Boolean,
    showsResponseSpeed: Boolean,
    wrapsCodeBlockLines: Boolean,
    streamedTextAnimationEnabled: Boolean,
    loadTranscriptMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    loadAttachmentFile: suspend (String) -> FileResponse?,
    openMedia: (suspend (String) -> HermesMediaFile?)? = null,
    htmlReportLoader: TranscriptHTMLReportLoader?,
    transcriptCacheNamespace: String,
    actionContext: MessageActionContext?,
    chatPolicy: HermesChatPolicy,
    isListening: Boolean,
    messageActionEnabled: Boolean,
    isRegeneratingMessage: Boolean,
    isEditingMessage: Boolean,
    isForkingMessage: Boolean,
    onCopy: () -> Unit,
    onListen: () -> Unit,
    onSelectText: (MessageActionContext) -> Unit,
    onAskHermex: (String) -> Unit,
    onEdit: (MessageActionContext) -> Unit,
    onRegenerate: (MessageActionContext) -> Unit,
    onFork: (MessageActionContext) -> Unit,
) {
    val visibleText = message.visibleDisplayText(hidesAttachmentPaths)
    val attachments = message.displayAttachments
    val linkPreviewUrl = remember(message.content, message.role, isStreamingMessage) {
        TranscriptLinkPreviewEligibility.previewUrlFor(message, isStreamingMessage)
    }
    var previewAttachment by remember { mutableStateOf<MessageAttachment?>(null) }
    var previewTranscriptMedia by remember { mutableStateOf<TranscriptMediaPreviewTarget?>(null) }
    var previewHTMLReport by remember { mutableStateOf<TranscriptMediaReference?>(null) }
    var transcriptImageGallery by remember { mutableStateOf<ImageLightboxGallery?>(null) }
    var showsMessageActions by remember { mutableStateOf(false) }
    val previewMessageAttachment: (MessageAttachment) -> Unit = { attachment ->
        val path = attachment.resolvedAttachmentPath
        val reference = path?.let { TranscriptMediaReference(it) }
        if (
            openMedia != null &&
            reference != null &&
            reference.isVideoCandidate &&
            reference.source is TranscriptMediaSource.LocalPath
        ) {
            previewTranscriptMedia = TranscriptMediaPreviewTarget(reference, attachment.name)
        } else {
            previewAttachment = attachment
        }
    }
    message.markerKind?.let { markerKind ->
        MarkerMessageCard(
            kind = markerKind,
            content = message.visibleDisplayText(hidesAttachmentPaths),
        )
        return
    }
    HermesDelegationCompletion.from(message)?.let { completion ->
        HermesDelegationCompletionCard(
            completion = completion,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        return
    }
    when (message.role) {
        "user" -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (attachments.isNotEmpty()) {
                    MessageAttachmentGrid(
                        attachments = attachments,
                        onPreview = previewMessageAttachment,
                        loadAttachmentImage = { path ->
                            try {
                                loadTranscriptMediaImage(TranscriptMediaReference(path))
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Throwable) {
                                null
                            }
                        },
                    )
                }
                if (visibleText.isNotBlank() || attachments.isEmpty()) {
                    UserMessageBubble(
                        text = visibleText.ifBlank { "(empty)" },
                        onShowActions = { showsMessageActions = true },
                    )
                }
                linkPreviewUrl?.let { url ->
                    TranscriptLinkPreviewCard(url = url)
                }
            }
        }

        "local_notice" -> LocalStatusMessageRow(
            text = visibleText.ifBlank { " " },
            symbol = "\u2713",
            accentColor = Color(0xFF34C759),
        )

        "local_assistant" -> LocalStatusMessageRow(
            text = visibleText.ifBlank { " " },
            symbol = "\u2318",
            accentColor = MaterialTheme.colorScheme.primary,
        )

        else -> AssistantMessageRow(
            visibleText = visibleText,
            attachments = attachments,
            reasoningTexts = message.reasoningTexts,
            tools = message.toolCalls.orEmpty(),
            timestamp = message.timestamp,
            tokensPerSecond = message.turnTokensPerSecond,
            isStreamingMessage = isStreamingMessage,
            showThinkingAndToolCards = showThinkingAndToolCards,
            thinkingCardsStartExpanded = thinkingCardsStartExpanded,
            toolCardsStartExpanded = toolCardsStartExpanded,
            showsAssistantTurnTimestamp = showsAssistantTurnTimestamps,
            showsResponseSpeed = showsResponseSpeed,
            wrapsCodeBlockLines = wrapsCodeBlockLines,
            streamedTextAnimationEnabled = streamedTextAnimationEnabled,
            linkPreviewUrl = linkPreviewUrl,
            loadTranscriptMediaImage = loadTranscriptMediaImage,
            onAskHermex = onAskHermex,
            htmlReportLoader = htmlReportLoader,
            transcriptCacheNamespace = transcriptCacheNamespace,
            onPreviewAttachment = previewMessageAttachment,
            onPreviewTranscriptMedia = { reference, replyMedia ->
                if (reference.isHTMLReportCandidate && htmlReportLoader != null) {
                    previewHTMLReport = reference
                } else if (reference.opensInImageLightbox) {
                    transcriptImageGallery = ImageLightboxGallery.of(reference, replyMedia)
                } else {
                    previewTranscriptMedia = TranscriptMediaPreviewTarget(reference)
                }
            },
            onShowActions = { showsMessageActions = true },
        )
    }
    previewAttachment?.let { attachment ->
        MessageAttachmentPreviewSheet(
            attachment = attachment,
            loadAttachmentData = { path -> loadTranscriptMediaImage(TranscriptMediaReference(path)) },
            loadAttachmentFile = loadAttachmentFile,
            onDismiss = { previewAttachment = null },
        )
    }
    previewTranscriptMedia?.let { target ->
        TranscriptMediaPreviewSheet(
            reference = target.reference,
            name = target.name,
            openMedia = openMedia,
            loadMediaImage = { reference ->
                try {
                    loadTranscriptMediaImage(reference)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                }
            },
            onDismiss = { previewTranscriptMedia = null },
        )
    }
    previewHTMLReport?.let { reference ->
        htmlReportLoader?.let { loader ->
            TranscriptHTMLReportSheet(
                reference = reference,
                loader = loader,
                onDismiss = { previewHTMLReport = null },
            )
        }
    }
    transcriptImageGallery?.let { gallery ->
        TranscriptImageLightboxPager(
            gallery = gallery,
            loadMediaImage = loadTranscriptMediaImage,
            onDismiss = { transcriptImageGallery = null },
        )
    }
    if (showsMessageActions && actionContext != null) {
        MessageActionSheet(
            context = actionContext,
            chatPolicy = chatPolicy,
            isListening = isListening,
            messageActionEnabled = messageActionEnabled,
            isRegeneratingMessage = isRegeneratingMessage,
            isEditingMessage = isEditingMessage,
            isForkingMessage = isForkingMessage,
            onCopy = {
                showsMessageActions = false
                onCopy()
            },
            onListen = {
                showsMessageActions = false
                onListen()
            },
            onSelectText = {
                showsMessageActions = false
                onSelectText(actionContext)
            },
            onEdit = {
                showsMessageActions = false
                onEdit(actionContext)
            },
            onRegenerate = {
                showsMessageActions = false
                onRegenerate(actionContext)
            },
            onFork = {
                showsMessageActions = false
                onFork(actionContext)
            },
            onDismiss = { showsMessageActions = false },
        )
    }
}

@Composable
private fun DiscardLaterMessagesDialog(
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Discard Later Messages?")) },
        text = { Text(message) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedString("Cancel"))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun StopConfirmationDialog(
    discardsQueuedPrompts: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Stop this response?")) },
        text = {
            Text(
                if (discardsQueuedPrompts) {
                    localizedString("Queued messages are discarded and the pending approval is denied.")
                } else {
                    localizedString("The pending approval is denied.")
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedString("Cancel"))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(localizedString("Stop"), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun ClearConversationDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Clear conversation")) },
        text = { Text(localizedString("Clear all messages? This cannot be undone.")) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedString("Cancel"))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(localizedString("Clear"), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun StartNewProfileSessionDialog(
    profileTitle: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Start New Session?")) },
        text = {
            Text(
                localizedStringFormat(
                    "Switch to %@ and start a new session. This keeps the current transcript on its original profile.",
                    profileTitle,
                ),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedString("Cancel"))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(localizedString("Start New Session"))
            }
        },
    )
}

@Composable
private fun SelectableMessageTextSheet(
    text: String,
    onDismiss: () -> Unit,
    onAskHermex: ((String) -> Unit)? = null,
) {
    PickerSheet(
        title = "Select Text",
        onDismiss = onDismiss,
        heightFraction = 0.86f,
    ) {
        val scrollState = rememberScrollState()
        QuotableText(
            text = text.ifBlank { " " },
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(18.dp),
            textSizeSp = 16f,
            onAskHermex = onAskHermex,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditMessageSheet(
    draft: String,
    onDraftChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
    title: String? = null,
    submitLabel: String? = null,
    footer: String? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.64f)
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, top = 10.dp, end = 8.dp, bottom = 8.dp),
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    Text(localizedString("Cancel"))
                }
                Text(
                    title ?: localizedString("Edit Message"),
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(
                    onClick = onSubmit,
                    enabled = draft.trim().isNotEmpty(),
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Text(submitLabel ?: localizedString("Send"))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(16.dp),
                textStyle = MaterialTheme.typography.bodyLarge,
                minLines = 8,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
            footer?.let { text ->
                Text(
                    text,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AssistantMessageRow(
    visibleText: String,
    attachments: List<MessageAttachment>,
    reasoningTexts: List<String>,
    tools: List<ToolCall>,
    timestamp: Double?,
    tokensPerSecond: Double?,
    isStreamingMessage: Boolean,
    showThinkingAndToolCards: Boolean,
    thinkingCardsStartExpanded: Boolean,
    toolCardsStartExpanded: Boolean,
    showsAssistantTurnTimestamp: Boolean,
    showsResponseSpeed: Boolean,
    wrapsCodeBlockLines: Boolean,
    streamedTextAnimationEnabled: Boolean,
    linkPreviewUrl: HttpUrl?,
    loadTranscriptMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    onAskHermex: (String) -> Unit,
    htmlReportLoader: TranscriptHTMLReportLoader?,
    transcriptCacheNamespace: String,
    onPreviewAttachment: (MessageAttachment) -> Unit,
    onPreviewTranscriptMedia: (TranscriptMediaReference, List<TranscriptMediaReference>) -> Unit,
    onShowActions: () -> Unit,
) {
    val hasHiddenCards = !showThinkingAndToolCards && (reasoningTexts.isNotEmpty() || tools.isNotEmpty())
    if (visibleText.isBlank() && attachments.isEmpty() && linkPreviewUrl == null && hasHiddenCards) return
    val transcriptWorkspaceRoot = LocalTranscriptWorkspaceRoot.current
    val transcriptMediaSegments = remember(visibleText, transcriptWorkspaceRoot) {
        TranscriptMediaParser.segments(visibleText, transcriptWorkspaceRoot)
    }
    val containsTranscriptMedia = transcriptMediaSegments.any { it is TranscriptMediaSegment.Media }
    val replyMedia = remember(transcriptMediaSegments) {
        transcriptMediaSegments.filterIsInstance<TranscriptMediaSegment.Media>().map { it.reference }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .messageActionsGesture(
                enabled = visibleText.isNotBlank(),
                onLongPress = onShowActions,
            )
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showThinkingAndToolCards) {
            reasoningTexts.forEach { reasoningText ->
                ReasoningAccessoryCard(
                    text = reasoningText,
                    isLive = false,
                    startsExpanded = thinkingCardsStartExpanded,
                )
            }
            if (tools.isNotEmpty()) {
                ToolActivityCard(
                    tools = tools,
                    startsExpanded = toolCardsStartExpanded,
                )
            }
        }
        if (visibleText.isNotBlank()) {
            if (showsAssistantTurnTimestamp || (showsResponseSpeed && responseSpeedText(tokensPerSecond) != null)) {
                AssistantTurnHeader(
                    timestamp = timestamp.takeIf { showsAssistantTurnTimestamp },
                    tokensPerSecond = tokensPerSecond.takeIf { showsResponseSpeed },
                )
            }
            if (containsTranscriptMedia) {
                TranscriptMediaContentView(
                    segments = transcriptMediaSegments,
                    loadMediaImage = loadTranscriptMediaImage,
                    htmlReportLoader = htmlReportLoader,
                    transcriptCacheNamespace = transcriptCacheNamespace,
                    onPreviewMedia = { reference -> onPreviewTranscriptMedia(reference, replyMedia) },
                    wrapsCodeBlockLines = wrapsCodeBlockLines,
                    isStreaming = isStreamingMessage,
                    streamedTextAnimationEnabled = streamedTextAnimationEnabled,
                    onAskHermex = onAskHermex,
                )
            } else {
                MarkdownText(
                    markdown = visibleText,
                    wrapsCodeBlockLines = wrapsCodeBlockLines,
                    isStreaming = isStreamingMessage,
                    streamedTextAnimationEnabled = streamedTextAnimationEnabled,
                    onAskHermex = onAskHermex,
                )
            }
        } else if (attachments.isEmpty() && reasoningTexts.isEmpty() && tools.isEmpty()) {
            MarkdownText("(empty)")
        }
        linkPreviewUrl?.let { url ->
            TranscriptLinkPreviewCard(url = url)
        }
        if (attachments.isNotEmpty()) {
            MessageAttachmentGrid(
                attachments = attachments,
                onPreview = onPreviewAttachment,
                loadAttachmentImage = { path ->
                    try {
                        loadTranscriptMediaImage(TranscriptMediaReference(path))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        null
                    }
                },
                alignEnd = false,
            )
        }
    }
}

@Composable
private fun TranscriptMediaContentView(
    segments: List<TranscriptMediaSegment>,
    loadMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    htmlReportLoader: TranscriptHTMLReportLoader?,
    transcriptCacheNamespace: String,
    onPreviewMedia: (TranscriptMediaReference) -> Unit,
    wrapsCodeBlockLines: Boolean,
    isStreaming: Boolean,
    streamedTextAnimationEnabled: Boolean,
    onAskHermex: ((String) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { segment ->
            when (segment) {
                is TranscriptMediaSegment.Text -> {
                    if (segment.text.isNotBlank()) {
                        MarkdownText(
                            markdown = segment.text,
                            wrapsCodeBlockLines = wrapsCodeBlockLines,
                            isStreaming = isStreaming,
                            streamedTextAnimationEnabled = streamedTextAnimationEnabled,
                            onAskHermex = onAskHermex,
                        )
                    }
                }
                is TranscriptMediaSegment.Media -> {
                    // A Hermes document or HTML report follows the chat direction (#259); the
                    // other media keeps its leading-edge anchor inside an RTL message.
                    if (segment.reference.isHTMLReportCandidate && htmlReportLoader != null) {
                        TranscriptMediaThumbnailView(
                            reference = segment.reference,
                            loadMediaImage = loadMediaImage,
                            htmlReportLoader = htmlReportLoader,
                            transcriptCacheNamespace = transcriptCacheNamespace,
                            isStreaming = isStreaming,
                            onPreviewMedia = onPreviewMedia,
                        )
                    } else {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            TranscriptMediaThumbnailView(
                                reference = segment.reference,
                                loadMediaImage = loadMediaImage,
                                htmlReportLoader = htmlReportLoader,
                                transcriptCacheNamespace = transcriptCacheNamespace,
                                isStreaming = isStreaming,
                                onPreviewMedia = onPreviewMedia,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptMediaThumbnailView(
    reference: TranscriptMediaReference,
    loadMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    htmlReportLoader: TranscriptHTMLReportLoader?,
    transcriptCacheNamespace: String,
    isStreaming: Boolean,
    onPreviewMedia: (TranscriptMediaReference) -> Unit,
) {
    if (reference.isHTMLReportCandidate && HTMLReport.rendersInline(reference, htmlReportLoader, isStreaming)) {
        val loader = htmlReportLoader ?: return
        TranscriptHTMLReportView(
            reference = reference,
            cacheNamespace = transcriptCacheNamespace,
            loader = loader,
            isStreaming = isStreaming,
            loadMediaData = loadMediaImage,
            onExpand = { onPreviewMedia(reference) },
            fileCard = {
                TranscriptMediaFileDownloadView(
                    reference = reference,
                    loadMediaData = loadMediaImage,
                )
            },
        )
        return
    }
    when (reference.mediaKind) {
        TranscriptMediaKind.Audio -> {
            TranscriptMediaAudioView(
                reference = reference,
                loadMediaData = loadMediaImage,
            )
            return
        }
        TranscriptMediaKind.Video -> {
            TranscriptMediaVideoPosterTile(
                reference = reference,
                cacheNamespace = transcriptCacheNamespace,
                attachGeneration = htmlReportLoader?.loadKey,
                loadPosterData = loadMediaImage,
                onPreviewMedia = onPreviewMedia,
            )
            return
        }
        TranscriptMediaKind.Unsupported -> {
            TranscriptMediaFileDownloadView(
                reference = reference,
                loadMediaData = loadMediaImage,
            )
            return
        }
        TranscriptMediaKind.Image -> Unit
    }

    var bytes by remember(reference.id) { mutableStateOf<ByteArray?>(null) }
    var loadedImageKey by remember(reference.id) { mutableStateOf<TranscriptMediaImageCacheKey?>(null) }
    var didAttemptLoad by remember(reference.id) { mutableStateOf(false) }
    var remoteLoadApproved by remember(reference.id) { mutableStateOf(false) }
    var remotePoster by remember(reference.id) { mutableStateOf<ByteArray?>(null) }
    val isRemote = reference.source is TranscriptMediaSource.RemoteUrl
    val remoteUrl = (reference.source as? TranscriptMediaSource.RemoteUrl)?.url
    val remoteHost = remoteUrl?.host
    val remoteLoadBlocked = remoteUrl?.scheme != null && remoteUrl.scheme != "https"
    val cacheKey = remember(transcriptCacheNamespace, reference.id) {
        TranscriptMediaImageCacheKey(transcriptCacheNamespace, reference)
    }
    val attachGeneration = htmlReportLoader?.loadKey
    val waitsForAttach = TranscriptMediaImageLoadPolicy.waitsForAttach(
        reference = reference,
        hasHermesLoader = htmlReportLoader != null,
        attachKey = attachGeneration,
    )
    val remoteReady = !isRemote || (remoteLoadApproved && !remoteLoadBlocked)
    LaunchedEffect(reference.id, remoteReady, attachGeneration) {
        if (!remoteReady) return@LaunchedEffect
        if (TranscriptMediaImageLoadPolicy.reusesLoadedImage(bytes != null, loadedImageKey, cacheKey)) {
            return@LaunchedEffect
        }
        bytes = null
        didAttemptLoad = false
        val loaded = TranscriptImageCache.shared.image(
            forKey = cacheKey.cacheKey,
            generation = attachGeneration,
            retries = !waitsForAttach,
        ) {
            loadMediaImage(reference)
        }
        bytes = loaded
        loadedImageKey = if (loaded == null) null else cacheKey
        didAttemptLoad = loaded != null || !waitsForAttach
    }
    val bitmap = rememberDecodedBitmap(bytes, maxDimension = 840, maxPixels = 1_000_000L)
    val resolvedKind = remember(reference.id, bytes) {
        bytes?.let { TranscriptMediaDataClassifier.resolvedKind(reference, it) }
    }
    LaunchedEffect(reference.id, bytes, resolvedKind, cacheKey, attachGeneration) {
        val data = bytes ?: return@LaunchedEffect
        if (resolvedKind != TranscriptMediaKind.Video) return@LaunchedEffect
        remotePoster = TranscriptMediaRemoteVideoPoster.loadPoster(
            from = data,
            reference = reference,
            cacheNamespace = transcriptCacheNamespace,
            generation = attachGeneration,
        )
    }

    val shape = RoundedCornerShape(10.dp)
    val videoAccessibilityLabel = localizedStringFormat("Open media video %@", reference.displayName)
    when {
        remoteLoadBlocked -> {
            TranscriptMediaUnavailableChip(reference = reference, detail = "Insecure remote media blocked")
        }
        isRemote && !remoteLoadApproved -> {
            Column(
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
                    .clickable { remoteLoadApproved = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(localizedString("Load remote image"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    remoteHost ?: localizedString("Remote"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        bitmap != null -> {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = localizedStringFormat("Open media image %@", reference.displayName),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 210.dp, height = 132.dp)
                    .clip(shape)
                    .clickable { onPreviewMedia(reference) }
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
            )
        }
        resolvedKind == TranscriptMediaKind.Audio && bytes != null -> {
            TranscriptMediaAudioView(
                reference = reference,
                initialData = bytes,
                remoteAlreadyApproved = true,
                loadMediaData = loadMediaImage,
            )
        }
        resolvedKind == TranscriptMediaKind.Video -> {
            Box(
                modifier = Modifier
                    .size(width = 210.dp, height = 132.dp)
                    .clip(shape)
                    .clickable { onPreviewMedia(reference) }
                    .semantics {
                        contentDescription = videoAccessibilityLabel
                    },
            ) {
                TranscriptMediaVideoPosterFrame(
                    reference = reference,
                    posterBytes = remotePoster,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        resolvedKind == TranscriptMediaKind.Unsupported && bytes != null -> {
            TranscriptMediaFileDownloadView(
                reference = reference,
                initialData = bytes,
                loadMediaData = loadMediaImage,
            )
        }
        didAttemptLoad -> TranscriptMediaUnavailableChip(reference = reference)
        else -> {
            Box(
                modifier = Modifier
                    .size(width = 210.dp, height = 132.dp)
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun TranscriptMediaAudioView(
    reference: TranscriptMediaReference,
    loadMediaData: suspend (TranscriptMediaReference) -> ByteArray?,
    initialData: ByteArray? = null,
    remoteAlreadyApproved: Boolean = false,
) {
    Column(
        modifier = Modifier.widthIn(max = 300.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        InlineAudioAttachmentPlayer(
            title = reference.displayName,
            path = reference.rawReference,
            loadAttachmentData = {
                initialData ?: try {
                    loadMediaData(reference)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                }
            },
            requiresRemoteApproval = !remoteAlreadyApproved,
        )
        TranscriptMediaDownloadButton(
            reference = reference,
            initialData = initialData,
            loadMediaData = loadMediaData,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

@Composable
private fun TranscriptMediaVideoTile(
    reference: TranscriptMediaReference,
    onPreviewMedia: (TranscriptMediaReference) -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val accessibilityLabel = localizedStringFormat("Open media video %@", reference.displayName)
    Box(
        modifier = Modifier
            .size(width = 210.dp, height = 132.dp)
            .clip(shape)
            .clickable { onPreviewMedia(reference) }
            .semantics { contentDescription = accessibilityLabel },
    ) {
        TranscriptMediaVideoTileContent(reference = reference, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun TranscriptMediaVideoTileContent(
    reference: TranscriptMediaReference,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val playSymbol = "▶"
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
            .padding(horizontal = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            playSymbol,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            reference.displayName,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

@Composable
private fun TranscriptMediaVideoPosterFrame(
    reference: TranscriptMediaReference,
    posterBytes: ByteArray?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val playSymbol = "▶"
    val bitmap = rememberDecodedBitmap(posterBytes, maxDimension = 512, maxPixels = 1_048_576L)
    if (bitmap != null) {
        Box(
            modifier = modifier
                .clip(shape)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    playSymbol,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    } else {
        TranscriptMediaVideoTileContent(reference = reference, modifier = modifier.clip(shape))
    }
}

@Composable
private fun TranscriptMediaVideoPosterTile(
    reference: TranscriptMediaReference,
    cacheNamespace: String,
    attachGeneration: Int?,
    loadPosterData: suspend (TranscriptMediaReference) -> ByteArray?,
    onPreviewMedia: (TranscriptMediaReference) -> Unit,
) {
    val rootView = LocalView.current
    val posterKey = remember(cacheNamespace, reference.id) {
        TranscriptVideoPoster.cacheKey(
            TranscriptMediaImageCacheKey(cacheNamespace, reference).cacheKey,
        )
    }
    var poster by remember(reference.id) { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var admittedKey by remember(reference.id) { mutableStateOf<String?>(null) }
    var reach by remember(reference.id) { mutableStateOf<ScrollReach?>(null) }
    var finishedLoad by remember(reference.id) { mutableStateOf<Pair<String, Int?>?>(null) }
    LaunchedEffect(reach, posterKey) {
        admittedKey = LoadsUntilFarPolicy.admission(admittedKey, reach, posterKey)
    }
    LaunchedEffect(admittedKey, attachGeneration) {
        val attach = attachGeneration
        val loadID = posterKey to attach
        if (admittedKey != posterKey || poster?.first == posterKey || finishedLoad == loadID) {
            return@LaunchedEffect
        }
        val loaded = TranscriptImageCache.shared.image(
            forKey = posterKey,
            generation = attach,
            retries = false,
        ) {
            loadPosterData(reference)
        }
        finishedLoad = loadID
        poster = loaded?.let { posterKey to it }
    }
    val accessibilityLabel = localizedStringFormat("Open media video %@", reference.displayName)
    Box(
        modifier = Modifier
            .size(width = 210.dp, height = 132.dp)
            .clip(RoundedCornerShape(10.dp))
            .onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                val location = IntArray(2)
                rootView.getLocationInWindow(location)
                val viewportTop = location[1].toFloat()
                val viewportBottom = viewportTop + rootView.height
                reach = ScrollReach.of(bounds.top, bounds.bottom, viewportTop, viewportBottom)
            }
            .clickable { onPreviewMedia(reference) }
            .semantics { contentDescription = accessibilityLabel },
    ) {
        TranscriptMediaVideoPosterFrame(
            reference = reference,
            posterBytes = poster?.takeIf { it.first == posterKey }?.second,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun TranscriptMediaFileDownloadView(
    reference: TranscriptMediaReference,
    loadMediaData: suspend (TranscriptMediaReference) -> ByteArray?,
    initialData: ByteArray? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            reference.fileExtension?.uppercase(Locale.ROOT)?.take(5) ?: "FILE",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                reference.displayName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
        TranscriptMediaDownloadButton(
            reference = reference,
            initialData = initialData,
            loadMediaData = loadMediaData,
        )
    }
}

@Composable
internal fun TranscriptMediaDownloadButton(
    reference: TranscriptMediaReference,
    loadMediaData: suspend (TranscriptMediaReference) -> ByteArray?,
    initialData: ByteArray? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transcriptFileLoader = LocalTranscriptMediaFileLoader.current
    var cachedData by remember(reference.id, initialData) { mutableStateOf(initialData) }
    var pendingData by remember(reference.id) { mutableStateOf<ByteArray?>(null) }
    var isLoading by remember(reference.id) { mutableStateOf(false) }
    val resolvedKind = cachedData?.let { TranscriptMediaDataClassifier.resolvedKind(reference, it) }
        ?: reference.mediaKind
    val mimeType = when (resolvedKind) {
        TranscriptMediaKind.Image -> "image/*"
        TranscriptMediaKind.Audio -> "audio/*"
        TranscriptMediaKind.Video -> "video/*"
        TranscriptMediaKind.Unsupported -> "application/octet-stream"
    }
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        val data = pendingData
        pendingData = null
        if (uri != null && data != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "w").use { output ->
                            requireNotNull(output) { "Could not open the selected file." }
                            output.write(data)
                        }
                    }.isSuccess
                }
                Toast.makeText(
                    context,
                    if (saved) "Download complete" else context.localizedString("Download Failed"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val downloadLabel = label ?: localizedString("Download")
    HermexIconButton(
        label = downloadLabel,
        symbol = if (isLoading) "…" else "↓",
        enabled = enabled && !isLoading,
        onClick = {
            scope.launch {
                isLoading = true
                val data = cachedData ?: try {
                    transcriptFileLoader(reference) ?: loadMediaData(reference)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                }
                isLoading = false
                if (data == null) {
                    Toast.makeText(context, context.localizedString("Could not load media."), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                cachedData = data
                pendingData = data
                val extension = TranscriptMediaDataClassifier.suggestedExtension(reference, data)
                createDocument.launch(reference.exportFilename(extension))
            }
        },
        modifier = modifier.size(38.dp),
    )
}

@Composable
private fun TranscriptMediaUnavailableChip(
    reference: TranscriptMediaReference,
    detail: String = "Media unavailable",
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .widthIn(max = 240.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (reference.isRasterImageCandidate) "IMG" else "FILE",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                reference.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                localizedString(detail),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TranscriptMediaPreviewSheet(
    reference: TranscriptMediaReference,
    loadMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    name: String? = null,
    openMedia: (suspend (String) -> HermesMediaFile?)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wholeFileLoader = LocalTranscriptMediaFileLoader.current
    val loadMediaData: suspend (TranscriptMediaReference) -> ByteArray? = remember(loadMediaImage, wholeFileLoader) {
        { target -> wholeFileLoader(target) ?: loadMediaImage(target) }
    }
    val controller = remember(reference.id, name, openMedia) {
        TranscriptMediaPreviewController(
            reference = reference,
            name = name,
            temporaryDirectory = File(context.cacheDir, TranscriptMediaSharePolicy.DIRECTORY).apply { mkdirs() },
            loadMediaData = loadMediaData,
            openMedia = openMedia,
        )
    }
    val state by controller.state.collectAsStateWithLifecycle()
    var isSaving by remember(reference.id) { mutableStateOf(false) }
    var isPreparingShare by remember(reference.id) { mutableStateOf(false) }
    var shareFiles by remember(reference.id) { mutableStateOf<List<File>>(emptyList()) }
    var saveMessage by remember(reference.id) { mutableStateOf<String?>(null) }
    DisposableEffect(controller) {
        onDispose { controller.cleanupTemporaryFiles() }
    }
    // iOS `18529cac` (#1697/#414): the shared file is deleted when the sheet closes, after the
    // share sheet (the system chooser here) has had the uri.
    val latestShareFiles by rememberUpdatedState(shareFiles)
    DisposableEffect(reference.id) {
        onDispose { latestShareFiles.forEach { file -> file.delete() } }
    }
    LaunchedEffect(controller) {
        controller.load()
    }

    val bytes = state.bytes
    val bitmap = rememberDecodedBitmap(bytes, maxDimension = 4_096, maxPixels = 8_000_000L)
    val resolvedKind = remember(reference.id, bytes, bitmap) {
        bytes?.let { data ->
            if (bitmap != null) TranscriptMediaKind.Image else TranscriptMediaDataClassifier.resolvedKind(reference, data)
        } ?: reference.mediaKind
    }
    val title = name?.trim()?.takeIf { it.isNotBlank() } ?: reference.displayName
    val videoSource = state.videoSource
    val streamingSource = videoSource as? TranscriptVideoSource.Streaming
    val localVideoFile = (videoSource as? TranscriptVideoSource.LocalFile)?.file
    val exportsOriginalFile = state.exportsOriginalFile
    val shareMedia: () -> Unit = {
        val mediaBytes = bytes
        if (exportsOriginalFile) {
            scope.launch {
                isPreparingShare = true
                try {
                    val file = controller.originalVideo()
                    shareTranscriptMediaFile(context, file.file, TranscriptMediaKind.Video)
                        .onSuccess { shared -> shareFiles = shareFiles + shared }
                        .onFailure { error ->
                            saveMessage = "Could not share media: ${error.localizedMessage ?: "Unknown error."}"
                        }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    saveMessage = "Could not share media: ${error.localizedMessage ?: "Unknown error."}"
                } finally {
                    isPreparingShare = false
                }
            }
        } else if (mediaBytes == null) {
            saveMessage = "Could not share media."
        } else {
            scope.launch {
                isPreparingShare = true
                try {
                    shareTranscriptMedia(context, reference, mediaBytes, resolvedKind)
                        .onSuccess { file -> shareFiles = shareFiles + file }
                        .onFailure { error ->
                            saveMessage = "Could not share media: ${error.localizedMessage ?: "Unknown error."}"
                        }
                } finally {
                    isPreparingShare = false
                }
            }
        }
    }
    val saveMedia: () -> Unit = {
        val mediaBytes = bytes
        if (exportsOriginalFile) {
            scope.launch {
                isSaving = true
                try {
                    saveMessage = withContext(Dispatchers.IO) {
                        runCatching {
                            val file = controller.originalVideo()
                            saveTranscriptMediaVideoFileToGallery(context, reference, file.file)
                        }.getOrElse { error ->
                            "Could not save video: ${error.localizedMessage ?: "Unknown error."}"
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } finally {
                    isSaving = false
                }
            }
        } else if (mediaBytes == null) {
            saveMessage = "Could not save media."
        } else {
            scope.launch {
                isSaving = true
                try {
                    saveMessage = withContext(Dispatchers.IO) {
                        when (resolvedKind) {
                            TranscriptMediaKind.Image -> saveTranscriptMediaImageToGallery(context, reference, mediaBytes)
                            TranscriptMediaKind.Video -> saveTranscriptMediaVideoToGallery(context, reference, mediaBytes)
                            else -> "This media type cannot be saved to Photos."
                        }
                    }
                } finally {
                    isSaving = false
                }
            }
        }
    }
    val legacyStoragePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveMedia() else saveMessage = "Photos permission is required to save this media."
    }

    PickerSheet(
        title = title,
        onDismiss = onDismiss,
        heightFraction = 0.72f,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                bitmap != null -> {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(420.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
                resolvedKind == TranscriptMediaKind.Audio && bytes != null -> TranscriptMediaAudioView(
                    reference = reference,
                    initialData = bytes,
                    remoteAlreadyApproved = true,
                    loadMediaData = loadMediaImage,
                )
                streamingSource != null -> TranscriptVideoStreamingPlayer(
                    mediaFile = streamingSource.mediaFile,
                    onFailure = { error -> controller.playbackFailed(error) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                )
                resolvedKind == TranscriptMediaKind.Video && localVideoFile != null -> AndroidView(
                    factory = { viewContext ->
                        VideoView(viewContext).apply {
                            val controllerView = MediaController(viewContext)
                            controllerView.setAnchorView(this)
                            setMediaController(controllerView)
                        }
                    },
                    update = { videoView ->
                        val path = localVideoFile.absolutePath
                        if (videoView.tag != path) {
                            videoView.tag = path
                            videoView.setVideoPath(path)
                            videoView.setOnPreparedListener { player ->
                                player.isLooping = false
                                videoView.seekTo(1)
                            }
                        }
                    },
                    onRelease = { videoView ->
                        videoView.stopPlayback()
                        videoView.setMediaController(null)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                )
                resolvedKind == TranscriptMediaKind.Unsupported && bytes != null -> TranscriptMediaFileDownloadView(
                    reference = reference,
                    initialData = bytes,
                    loadMediaData = loadMediaImage,
                )
                state.isLoading || state.isTransferring -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                        Text(
                            localizedString("Loading media..."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
                state.errorMessage != null -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            state.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        if (state.isPastPreviewCap) {
                            Text(
                                localizedString("This file is too large to preview on this device (25 MB maximum)."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        HermexPillButton(
                            label = localizedString("Try Again"),
                            onClick = {
                                scope.launch { controller.load(force = true) }
                            },
                            enabled = !state.isLoading,
                        )
                    }
                }
                else -> TranscriptMediaUnavailableChip(reference = reference)
            }
            if (state.isTransferring) {
                val fraction = state.transferFraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    localizedStringFormat("Download %@", title),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            when {
                exportsOriginalFile -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TranscriptMediaOriginalDownloadButton(
                            reference = reference,
                            name = name,
                            loadOriginal = { controller.originalVideo() },
                            enabled = !state.isLoading && !state.isTransferring,
                        )
                        HermexPillButton(
                            label = localizedString("Share"),
                            onClick = shareMedia,
                            enabled = !isPreparingShare && !state.isTransferring,
                        )
                        HermexPillButton(
                            label = if (isSaving) localizedString("Saving") else localizedString("Save"),
                            onClick = {
                                if (
                                    Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                } else {
                                    saveMedia()
                                }
                            },
                            enabled = !isSaving && !state.isTransferring,
                            filled = true,
                        )
                    }
                }
                bytes != null && (resolvedKind == TranscriptMediaKind.Image || resolvedKind == TranscriptMediaKind.Video) -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TranscriptMediaDownloadButton(
                            reference = reference,
                            initialData = bytes,
                            loadMediaData = loadMediaImage,
                        )
                        HermexPillButton(
                            label = localizedString("Share"),
                            onClick = shareMedia,
                            enabled = !isPreparingShare,
                        )
                        HermexPillButton(
                            label = if (isSaving) localizedString("Saving") else localizedString("Save"),
                            onClick = {
                                if (
                                    Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                } else {
                                    saveMedia()
                                }
                            },
                            enabled = !isSaving,
                            filled = true,
                        )
                    }
                }
            }
            saveMessage?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            AttachmentInfoRow("Reference", reference.rawReference)
        }
    }
}

internal fun saveTranscriptMediaImageToGallery(
    context: Context,
    reference: TranscriptMediaReference,
    bytes: ByteArray,
): String = runCatching {
    val resolver = context.contentResolver
    val fileName = reference.exportFilename(TranscriptMediaDataClassifier.suggestedExtension(reference, bytes))
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, fileName.galleryMimeType())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Hermex")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Gallery did not create an image entry.")
    try {
        resolver.openOutputStream(uri)?.use { output ->
            output.write(bytes)
        } ?: error("Could not open gallery item.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        "Image saved to gallery."
    } catch (error: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
}.getOrElse { error ->
    "Could not save image: ${error.localizedMessage ?: "Unknown error."}"
}

private fun saveTranscriptMediaVideoToGallery(
    context: Context,
    reference: TranscriptMediaReference,
    bytes: ByteArray,
): String = runCatching {
    val resolver = context.contentResolver
    val extension = TranscriptMediaDataClassifier.suggestedExtension(reference, bytes)
    val fileName = reference.exportFilename(extension)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, when (extension) {
            "mov" -> "video/quicktime"
            "m4v" -> "video/x-m4v"
            else -> "video/mp4"
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Hermex")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("Gallery did not create a video entry.")
    try {
        resolver.openOutputStream(uri)?.use { output -> output.write(bytes) }
            ?: error("Could not open gallery item.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        "Video saved to gallery."
    } catch (error: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
}.getOrElse { error ->
    "Could not save video: ${error.localizedMessage ?: "Unknown error."}"
}

internal fun String.galleryMimeType(): String =
    when (substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)) {
        "bmp" -> "image/bmp"
        "gif" -> "image/gif"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "tif", "tiff" -> "image/tiff"
        "webp" -> "image/webp"
        else -> "image/png"
    }

@Composable
private fun TranscriptLinkPreviewCard(
    url: HttpUrl,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(12.dp)
    val canLoadPreview = url.isHttps
    var previewRequested by remember(url) { mutableStateOf(false) }
    val metadata by produceState(LinkPreviewMetadata(), url, previewRequested) {
        if (previewRequested && canLoadPreview) value = LinkPreviewMetadataProvider.metadata(url)
    }
    val previewBitmap = rememberDecodedBitmap(
        bytes = metadata.imageBytes,
        maxDimension = 1_024,
        maxPixels = 1_500_000L,
    )
    Row(
        modifier = modifier
            .widthIn(max = 300.dp)
            .clip(shape)
            .clickable {
                if (canLoadPreview && !previewRequested) {
                    previewRequested = true
                } else {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())))
                    }
                }
            }
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), shape)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        previewBitmap?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(42.dp)
                .clip(RoundedCornerShape(100.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                metadata.title ?: url.host,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                metadata.description
                    ?: if (canLoadPreview && !previewRequested) localizedString("Details") else url.transcriptPreviewDisplayText(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            ">",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun AssistantTurnHeader(timestamp: Double?, tokensPerSecond: Double?) {
    val speed = responseSpeedText(tokensPerSecond)
    val details = listOfNotNull(timestamp.shortTimeText(), speed)
    val headerDescription = if (timestamp != null) {
        "Response Timestamps"
    } else {
        localizedString("Response Speed")
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = headerDescription },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "\u2726",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        details.forEach { detail ->
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

internal fun responseSpeedText(tokensPerSecond: Double?, locale: Locale = Locale.getDefault()): String? {
    val value = tokensPerSecond?.takeIf { it.isFinite() && it > 0.0 } ?: return null
    val formatter = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }
    return "${formatter.format(value)} t/s"
}

@Composable
private fun LocalStatusMessageRow(
    text: String,
    symbol: String,
    accentColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .hermexGlass(shape = RoundedCornerShape(16.dp), castsShadow = false)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                symbol,
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(Modifier.weight(1f)) {
            MarkdownText(text)
        }
    }
}

@Composable
private fun ForkOriginRow(
    origin: ForkOrigin,
    onOpen: () -> Unit,
) {
    // iOS `ForkOrigin.title`: the parent's list title, or a fallback when it is not cached.
    val parentTitle = origin.parent?.let { parent ->
        parent.title?.trim()?.takeIf { it.isNotEmpty() } ?: localizedString("Untitled Session")
    }
    val title = parentTitle
        ?.let { localizedStringFormat("Forked from %@", it) }
        ?: localizedString("Forked from another chat")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = localizedString("Opens the original chat."), onClick = onOpen)
            .testTag("fork_origin_row"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                ForkOrigin.BRANCH_SYMBOL,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                ForkOrigin.CHEVRON_SYMBOL,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
    }
}

/**
 * How a Hermes chat's last turn ended, under it (iOS `HermesTurnOutcomeRow`, #878, #1139): a
 * failure shows its title, the host's raw error, when a rate limit resets, and Retry or the
 * billing page; a warning shows the host's own sentence. The reset line is a live clock: it
 * reads the current time and drops once the reset passes, while nothing animates.
 */
@Composable
private fun HermesTurnOutcomeCard(
    failure: HermesTurnOutcome?,
    notice: HermesTurnOutcome?,
    /** The host says retrying helps and kept the prompt to resend (iOS `retryTarget != nil`). */
    offersRetry: Boolean,
    mayRetry: Boolean,
    onRetry: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val zone = remember { ZoneId.systemDefault() }
    val locale = LocalConfiguration.current.locales[0]
    // A live clock, not one read per resetsAt: the line counts against the current time and
    // drops once the reset passes while the card sits there (iOS `resetsAt > Date()` on every
    // redraw). The wait lives with the composition and restarts when the turn's reset changes.
    val resetsAt = failure?.surface?.resetsAt
    var now by remember(resetsAt) { mutableStateOf(Instant.now()) }
    LaunchedEffect(resetsAt) {
        while (true) {
            val wait = HermesTurnOutcome.resetWait(Instant.now(), resetsAt) ?: break
            delay(wait.toMillis().coerceAtLeast(1))
            now = Instant.now()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("turn_outcome_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (failure != null) {
            TurnOutcomeBlock(
                symbol = "\u2715",
                tint = MaterialTheme.colorScheme.error,
                title = localizedString(failure.titleKey),
                detail = failure.error,
                resetLine = failure.resetTime(now, zone, locale)
                    ?.let { time -> localizedString("Limit resets at %@", time) },
            ) {
                val billingUrl = notice?.billingUrl
                if (offersRetry || billingUrl != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (offersRetry) {
                            HermexPillButton(
                                label = localizedString("Retry"),
                                onClick = onRetry,
                                enabled = mayRetry,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (billingUrl != null) {
                            // The browser directly, not an in-app sheet: the provider's sign-in
                            // lives there (iOS opens Safari past the link router, #770).
                            HermexPillButton(
                                label = localizedString("Open billing page"),
                                onClick = { runCatching { uriHandler.openUri(billingUrl) } },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
        notice?.warning?.let { warning ->
            // The host's words, verbatim: a fixed sentence could lie about a new warning.
            TurnOutcomeBlock(
                symbol = "\u26A0",
                tint = MaterialTheme.colorScheme.tertiary,
                title = localizedString("Reply shown but not saved"),
                detail = warning,
                resetLine = null,
            )
        }
    }
}

/**
 * One recessed block: icon and title, then the detail and the reset line under the title, then
 * any buttons across the full width (iOS `HermesTurnOutcomeRow.block`).
 */
@Composable
private fun TurnOutcomeBlock(
    symbol: String,
    tint: Color,
    title: String,
    detail: String?,
    resetLine: String?,
    buttons: @Composable () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                symbol,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                fontWeight = FontWeight.SemiBold,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (detail != null) {
                    // Raw provider text is often a JSON blob: capped, and selectable to copy.
                    SelectionContainer {
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (resetLine != null) {
                    Text(
                        resetLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        buttons()
    }
}

/**
 * The line left in a withdrawn request's slot, in the room system line's style (iOS
 * `BotRequestWithdrawalNote`, #892). Static: it appears and goes without a transition,
 * and a screen reader hears it once.
 */
@Composable
private fun RequestWithdrawalNote(withdrawal: RequestWithdrawal) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag("request_withdrawal_note"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            withdrawal.symbol,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            localizedString(withdrawal.message),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun MarkerMessageCard(
    kind: ChatMarkerKind,
    content: String,
) {
    val cardBody = markerCardBody(kind, content)
    val summary = markerSummary(kind, cardBody)
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                kind.symbol,
                modifier = Modifier.width(18.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                kind.title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                summary,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    cardBody.ifBlank { kind.title },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun CompressionReferenceMarkerCard(card: CompressionReferenceCard) {
    MarkerMessageCard(
        kind = ChatMarkerKind.CompressionReference,
        content = card.referenceText,
    )
}

@Composable
private fun ReasoningAccessoryCard(
    text: String,
    isLive: Boolean,
    startsExpanded: Boolean = false,
) {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return
    var userToggledExpansion by remember { mutableStateOf<Boolean?>(null) }
    val expanded = userToggledExpansion ?: startsExpanded
    val summary = if (isLive) ReasoningSummaryFormatter.latestThought(trimmed) else ReasoningSummaryFormatter.summary(trimmed)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { userToggledExpansion = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(com.uzairansar.hermex.R.drawable.ic_lucide_brain),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary),
            )
            Text(
                if (isLive) localizedString("Thinking") else localizedString("Thought"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                summary,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    trimmed,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun LiveToolActivityCard(
    activity: String,
    startsExpanded: Boolean = false,
) {
    val trimmed = activity.trim()
    if (trimmed.isEmpty()) return
    var userToggledExpansion by remember { mutableStateOf<Boolean?>(null) }
    val expanded = userToggledExpansion ?: startsExpanded
    val accentColor = MaterialTheme.colorScheme.secondary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { userToggledExpansion = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(com.uzairansar.hermex.R.drawable.ic_lucide_hammer),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(accentColor),
            )
            Text(
                localizedString("Tool"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                trimmed,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TranscriptStatusPill(text = localizedString("Running"), color = accentColor)
            Text(
                if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            ToolDetailSection(title = localizedString("Activity"), value = trimmed)
        }
    }
}

/**
 * The newest host notice above the composer (iOS `HostNoticeRow`, #1746): a level marker, the
 * host's text as sent (a notice with `detail` shows two lines and opens the full detail on tap;
 * one without shows up to six lines) and a close button.
 */
@Composable
private fun HostNoticeRow(
    notice: HermesHostNotices.Notice,
    waitingCount: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showsDetail by remember(notice.id, notice.text) { mutableStateOf(false) }
    val levelLabel = when (notice.level) {
        HermesHostNotices.Notice.Level.Info -> localizedString("Notice: %@", notice.text)
        HermesHostNotices.Notice.Level.Warning -> localizedString("Warning: %@", notice.text)
        HermesHostNotices.Notice.Level.Error -> localizedString("Error: %@", notice.text)
        HermesHostNotices.Notice.Level.Success -> localizedString("Success: %@", notice.text)
    }
    val waitingLabel = if (waitingCount > 0) localizedPluralString("%lld more", waitingCount) else ""
    val markerColor = when (notice.level) {
        HermesHostNotices.Notice.Level.Info -> MaterialTheme.colorScheme.onSurfaceVariant
        HermesHostNotices.Notice.Level.Warning -> Color(0xFFF59E0B)
        HermesHostNotices.Notice.Level.Error -> MaterialTheme.colorScheme.error
        HermesHostNotices.Notice.Level.Success -> Color(0xFF22C55E)
    }
    Column(
        modifier = modifier
            .hermexGlass(
                shape = RoundedCornerShape(12.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics { contentDescription = levelLabel },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(markerColor),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = notice.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (notice.detail != null) 2 else 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (notice.detail != null) {
                        Modifier.clickable { showsDetail = true }
                    } else {
                        Modifier
                    },
                )
                if (waitingCount > 0) {
                    Text(
                        text = waitingLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HermexIconButton(
                label = localizedString("Dismiss"),
                symbol = "×",
                onClick = onDismiss,
            )
        }
    }
    if (showsDetail) {
        AlertDialog(
            onDismissRequest = { showsDetail = false },
            title = { Text(text = notice.text) },
            text = { Text(text = notice.detail.orEmpty()) },
            confirmButton = {
                TextButton(onClick = { showsDetail = false }) {
                    Text(localizedString("OK"))
                }
            },
        )
    }
}

@Composable
private fun TranscriptTurnHeading(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .clearAndSetSemantics {
                contentDescription = label
                heading()
            },
    )
}

@Composable
private fun TranscriptTurnFoldRowView(
    fold: TranscriptTurnFold,
    isExpanded: Boolean,
    onToggle: () -> Unit,
) {
    val title = fold.label.elapsed?.let { elapsed ->
        localizedString(fold.label.titleKey, elapsed)
    } ?: localizedString(fold.label.titleKey)
    val stateText = if (isExpanded) localizedString("Expanded") else localizedString("Collapsed")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("turn_fold_row"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(horizontal = 8.dp)
                .semantics {
                    contentDescription = title
                    stateDescription = stateText
                },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (isExpanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        )
    }
}

@Composable
private fun CompletedToolActivityCard(
    group: ToolCallGroup,
    startsExpanded: Boolean = false,
) {
    ToolActivityCard(
        tools = group.tools,
        startsExpanded = startsExpanded,
    )
}

@Composable
private fun GitInlineCommitButton(
    phase: ChatGitPhase?,
    isDisabled: Boolean,
    onClick: () -> Unit,
) {
    val isRunning = phase != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !isDisabled && !isRunning, onClick = onClick)
            .hermexGlass(
                shape = RoundedCornerShape(12.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .semantics { contentDescription = "Commit and push" }
            .testTag("chat_inline_commit"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isRunning) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
            androidx.compose.material3.Icon(
                painter = painterResource(com.uzairansar.hermex.R.drawable.ic_hermex_arrow_up),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(
            phase?.inlineTitle?.let { localizedString(it) } ?: localizedString("Commit & Push"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun GitTurnChangesCard(
    summary: TurnFileChangeSummary,
    onOpenAll: () -> Unit,
    onOpenFile: (GitFileChange) -> Unit,
) {
    var expanded by remember(summary) { mutableStateOf(true) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "\u270e",
                modifier = Modifier.width(18.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                localizedString("File changes"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                "+${summary.totalAdditions} -${summary.totalDeletions}  ${summary.fileCount}",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                localizedString("Open diff"),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenAll)
                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.changes.forEach { change ->
                    GitTurnChangeRow(
                        change = change,
                        onClick = { change.gitFile?.let(onOpenFile) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GitTurnChangeRow(
    change: TurnFileChange,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = 9.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            change.path,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        if (change.additions > 0 || change.deletions > 0) {
            Text(
                "+${change.additions} -${change.deletions}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        TranscriptStatusPill(
            text = change.displayStatus,
            color = gitStatusColor(change.displayStatus),
        )
    }
}

@Composable
private fun gitStatusColor(status: String): Color {
    val normalized = status.lowercase()
    return when {
        "delete" in normalized || normalized == "d" -> MaterialTheme.colorScheme.error
        "add" in normalized || "new" in normalized || "untracked" in normalized || normalized == "a" -> MaterialTheme.colorScheme.tertiary
        "rename" in normalized -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GitTurnDiffSheet(
    sessionId: String,
    repository: GitRepository,
    presentation: TurnDiffPresentation,
    onAddToPrompt: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val files = presentation.files.distinctBy { it.gitPath() }
    var selectedFile by remember(presentation) {
        mutableStateOf(
            files.firstOrNull { it.gitPath() == presentation.initialPath }
                ?: files.firstOrNull(),
        )
    }
    var retryNonce by remember(presentation) { mutableIntStateOf(0) }
    var diff by remember(presentation) { mutableStateOf<GitDiffResponse?>(null) }
    var error by remember(presentation) { mutableStateOf<String?>(null) }
    var isLoading by remember(presentation) { mutableStateOf(false) }

    LaunchedEffect(selectedFile, retryNonce) {
        val file = selectedFile
        val path = file?.gitPath()
        if (file == null || path.isNullOrBlank()) {
            diff = null
            error = "No diffable files are available for this turn."
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        error = null
        diff = null
        runSuspendCatching { repository.diff(sessionId, path, file.gitDiffKind()) }
            .onSuccess { response ->
                diff = response
                error = response.error
            }
            .onFailure { throwable ->
                error = throwable.message ?: "Could not load diff."
            }
        isLoading = false
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (files.size == 1) "1 file changed" else "${files.size} files changed",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    selectedFile?.gitPath()?.let { path ->
                        Text(
                            path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                }
                TextButton(onClick = onDismiss) { Text(localizedString("Done")) }
            }

            if (files.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    files.forEach { file ->
                        val path = file.gitPath().orEmpty()
                        HermexPillButton(
                            label = path.substringAfterLast('/').substringAfterLast('\\').ifBlank { "File" },
                            onClick = { selectedFile = file },
                            filled = file.gitPath() == selectedFile?.gitPath(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                when {
                    isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                    error != null && diff == null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(localizedString(error.orEmpty()), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        HermexPillButton(localizedString("Try Again"), onClick = { retryNonce++ })
                    }
                    diff != null -> HermexGitDiffContent(
                        diff = requireNotNull(diff),
                        path = selectedFile?.gitPath(),
                        onAddToPrompt = onAddToPrompt,
                        onReturnToChat = onDismiss,
                    )
                    else -> Text(localizedString("No diff selected."), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun GitFileChange.gitPath(): String? =
    (path ?: workspacePath)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun GitFileChange.gitDiffKind(): String =
    if (staged == true) "staged" else "unstaged"

@Composable
private fun ToolActivityCard(
    tools: List<ToolCall>,
    startsExpanded: Boolean = false,
) {
    var userToggledExpansion by remember { mutableStateOf<Boolean?>(null) }
    val expanded = userToggledExpansion ?: startsExpanded
    val entries = remember(tools) { ToolCallSummaryFormatter.entries(tools, isLive = false) }
    val groupSummary = remember(entries) { toolCallGroupSummary(entries) }
    val hasFailure = entries.any { it.row.isFailure } || tools.any { it.isError == true }
    val accentColor = if (hasFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
    val summary = if (tools.size > 1) {
        if (expanded) {
            localizedString("Show fewer tool calls")
        } else {
            localizedGroupSummarySentence(groupSummary)
                ?: localizedPluralString("+%lld previous tool calls", entries.size)
        }
    } else {
        tools.firstOrNull()?.let { ToolCallSummaryFormatter.row(it, isLive = false)?.summary } ?: ""
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(10.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Raised,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { userToggledExpansion = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (hasFailure) "!" else "\u2692",
                modifier = Modifier.width(18.dp),
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (tools.size == 1) localizedString("Tool") else localizedPluralString("%lld tools", tools.size),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = summary,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasFailure) {
                TranscriptStatusPill(text = localizedString("Failed"), color = accentColor)
            }
            Text(
                if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tools.forEach { tool ->
                    ToolCallCard(tool, startsExpanded = startsExpanded)
                }
            }
        }
    }
}

@Composable
private fun localizedGroupSummarySentence(summary: ToolCallGroupSummary): String? {
    if (summary.parts.isEmpty()) return null
    val phrases = summary.parts.map { part ->
        when (part) {
            is ToolCallGroupSummary.Part.ChangedFiles -> localizedPluralString("changed %lld files", part.count)
            is ToolCallGroupSummary.Part.Commands -> localizedPluralString("ran %lld commands", part.count)
            is ToolCallGroupSummary.Part.DelegatedTasks -> localizedPluralString("delegated %lld tasks", part.count)
            is ToolCallGroupSummary.Part.Searches -> localizedPluralString("searched %lld times", part.count)
            is ToolCallGroupSummary.Part.ReadFiles -> localizedPluralString("read %lld files", part.count)
            is ToolCallGroupSummary.Part.ReadActions -> localizedPluralString("%lld read actions", part.count)
            is ToolCallGroupSummary.Part.WebPages -> localizedPluralString("fetched %lld pages", part.count)
        }
    }.toMutableList()
    if (summary.otherActionCount > 0) {
        phrases.add(localizedPluralString("%lld other actions", summary.otherActionCount))
    }
    val list = when (phrases.size) {
        1 -> phrases[0]
        2 -> "${phrases[0]} and ${phrases[1]}"
        else -> phrases.dropLast(1).joinToString(", ") + ", and " + phrases.last()
    }
    return list.replaceFirstChar { it.uppercaseChar() }
}

private fun toolRowGlyph(icon: String): String = when (icon) {
    "terminal" -> ">_"
    "doc.text" -> "\u25A4"
    "pencil.line" -> "\u270E"
    "magnifyingglass" -> "\u2315"
    "globe" -> "\u25CD"
    "list.bullet" -> "\u2630"
    "book" -> "\u25A3"
    "brain" -> "\u2726"
    "arrow.triangle.branch" -> "\u2442"
    "powerplug" -> "\u2398"
    "play" -> "\u25B6"
    "checklist" -> "\u2611"
    "clock" -> "\u25F7"
    "bubble.left" -> "\u25D7"
    "eye" -> "\u25C9"
    else -> "\u2692"
}

@Composable
private fun ToolCallCard(
    tool: ToolCall,
    startsExpanded: Boolean = false,
) {
    var userToggledExpansion by remember { mutableStateOf<Boolean?>(null) }
    val expanded = userToggledExpansion ?: startsExpanded
    val row = ToolCallSummaryFormatter.row(tool, isLive = false)
    val isFailure = row?.isFailure == true || tool.isError == true
    val accentColor = if (isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(
                shape = RoundedCornerShape(9.dp),
                castsShadow = false,
                surfaceLevel = HermexSurfaceLevel.Base,
            )
            .padding(horizontal = 9.dp, vertical = if (expanded) 8.dp else 7.dp),
        verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(7.dp))
                .clickable { userToggledExpansion = !expanded },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (isFailure) "!" else toolRowGlyph(row?.icon ?: "wrench"),
                modifier = Modifier.width(18.dp),
                style = MaterialTheme.typography.labelMedium,
                color = accentColor,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = row?.summary ?: tool.displayName,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            row?.detail?.let { detail ->
                Text(
                    text = detail,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } ?: androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            row?.diffCounts?.let { counts ->
                DiffCountsLabel(additions = counts.additions, deletions = counts.deletions)
            }
            (row?.statusText ?: tool.collapsedStatusText)?.let { status ->
                TranscriptStatusPill(text = localizedString(status), color = accentColor)
            }
            Text(
                if (expanded) "\u2303" else "\u2304",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (expanded) {
            ToolCallDetails(tool, row?.status)
        }
    }
}

@Composable
private fun TranscriptStatusPill(
    text: String,
    color: Color,
) {
    Text(
        text,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
    )
}

@Composable
private fun ToolCallDetails(
    tool: ToolCall,
    status: ToolCallLogStatus? = null,
) {
    val imageContext = LocalToolCallImageContext.current
    val content = ToolCallDisplayFormatter.openedContent(tool)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        content.diff?.let { diff ->
            ToolCallDiffSection(diff)
        }
        if (imageContext != null && status != null) {
            ToolCallImage.reference(tool, status)?.let { image ->
                TranscriptMediaThumbnailView(
                    reference = image,
                    loadMediaImage = imageContext.loadImage,
                    htmlReportLoader = null,
                    transcriptCacheNamespace = imageContext.cacheNamespace,
                    isStreaming = false,
                    onPreviewMedia = imageContext.preview,
                )
            }
        }
        if (content.argumentRows.isNotEmpty()) {
            val argsText = content.argumentRows.joinToString("\n") { "${it.key}: ${it.value}" }
            ToolDetailSection(title = localizedString("Arguments"), value = argsText)
        }
        content.result?.let { result ->
            ToolDetailSection(
                title = localizedString(result.title),
                value = result.text,
                monospaced = result.isMonospaced,
            )
        }
    }
}

@Composable
private fun ToolCallDiffSection(diff: ToolCallDiff) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        ChatDiffBody(diff = diff.document, wraps = true)
        if (diff.isTruncated) {
            Text(
                localizedString("Partial diff. The server sent only the first part of this edit."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ToolDetailSection(
    title: String,
    value: String,
    monospaced: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.secondary,
        )
        SelectionContainer {
            Text(
                value,
                style = if (monospaced) {
                    MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                } else {
                    MaterialTheme.typography.bodySmall
                },
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}


private val ToolCall.collapsedStatusText: String?
    get() = when {
        isError == true -> "Failed"
        result != null -> "Done"
        else -> null
    }

private enum class ChatMarkerKind(
    val title: String,
    val symbol: String,
) {
    ContextCompaction("Context compaction", "\u2198"),
    PreservedTaskList("Preserved task list", "\u2611"),
    CompressionReference("Context compaction", "\u2605"),
}

private val ChatMessage.markerKind: ChatMarkerKind?
    get() {
        val roleName = role ?: return null
        if (roleName == "tool") return null
        val text = displayText.withoutAttachedFilesMarker().trim()
        if (
            roleName == "user" &&
            text.startsWith(preservedTaskListPrefix, ignoreCase = true)
        ) {
            return ChatMarkerKind.PreservedTaskList
        }
        if (isContextCompactionText(text)) {
            return ChatMarkerKind.ContextCompaction
        }
        return null
    }

private const val preservedTaskListPrefix = "[your active task list was preserved across context compression]"

private fun isContextCompactionText(text: String?): Boolean {
    val trimmed = text.orEmpty().trim()
    return trimmed.startsWith("[context compaction", ignoreCase = true) ||
        trimmed.startsWith("context compaction", ignoreCase = true)
}

private fun markerCardBody(kind: ChatMarkerKind, content: String?): String {
    val text = content.orEmpty().trim()
    if (kind != ChatMarkerKind.PreservedTaskList) return text
    return if (text.startsWith(preservedTaskListPrefix, ignoreCase = true)) {
        text.drop(preservedTaskListPrefix.length).trim()
    } else {
        text
    }
}

private fun markerSummary(kind: ChatMarkerKind, body: String): String {
    val oneLine = body.replace('\n', ' ').trim()
    if (kind == ChatMarkerKind.CompressionReference) {
        return if (oneLine.isBlank()) {
            "Reference only"
        } else {
            "Reference only \u00b7 ${if (oneLine.length <= 80) oneLine else "${oneLine.take(80)}..."}"
        }
    }
    val value = if (oneLine.isBlank()) kind.title else oneLine
    return if (value.length <= 80) value else "${value.take(80)}..."
}

private fun Modifier.messageActionsGesture(
    enabled: Boolean,
    onLongPress: () -> Unit,
): Modifier {
    if (!enabled) return this
    return pointerInput(onLongPress) {
        detectTapGestures(onLongPress = { onLongPress() })
    }
}

@Composable
private fun planCountText(plan: ChatPlan): String =
    localizedString("%lld of %lld", plan.completedCount, plan.items.size)

@Composable
private fun planProgressText(plan: ChatPlan): String {
    val count = planCountText(plan)
    val current = plan.current ?: return count
    return count + " · " + current.content
}

@Composable
private fun planItemStateLabel(item: ChatPlan.Item): String = when (item.status) {
    "completed" -> localizedString("Done")
    "cancelled" -> localizedString("Cancelled")
    "in_progress" -> localizedString("In progress")
    else -> localizedString("Pending")
}

/** Every item of a plan with its state, as the strip and the settled row expand to. */
@Composable
private fun PlanItemList(
    plan: ChatPlan,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        plan.items.forEach { item ->
            val symbol = when (item.status) {
                "completed" -> "\u2713"
                "cancelled" -> "\u00d7"
                "in_progress" -> "\u25d0"
                else -> "\u25cb"
            }
            val stateLabel = planItemStateLabel(item)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "$stateLabel: ${item.content}" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    symbol,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == "in_progress") {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    item.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.isDone) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textDecoration = if (item.isDone) TextDecoration.LineThrough else null,
                )
            }
        }
    }
}

/**
 * A running plan pinned above the composer (iOS `HermesPlanStrip`): one line with the count,
 * the current step and a chevron. Tap expands the list upward; long-press copies it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlanStrip(
    plan: ChatPlan,
    onCopy: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isExpanded by remember(plan.revision, plan.items) { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .widthIn(max = 560.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
    ) {
        if (isExpanded) {
            PlanItemList(
                plan = plan,
                modifier = Modifier
                    .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { isExpanded = !isExpanded },
                    onLongClick = { onCopy(plan.copyText) },
                )
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                localizedString("\u2611"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                planCountText(plan),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                plan.current?.content.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (isExpanded) "\u2304" else "\u2303",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The plan in the transcript once it leaves the strip (iOS `HermesPlanRowView`): `Plan`,
 * then its progress. Expanding lists every item; long-press copies the list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlanRow(
    plan: ChatPlan,
    onCopy: (String) -> Unit,
) {
    var isExpanded by remember(plan.revision, plan.items) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = { isExpanded = !isExpanded },
                    onLongClick = { onCopy(plan.copyText) },
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                localizedString("\u2611"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                localizedString("Plan"),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                planProgressText(plan),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (isExpanded) "\u2304" else "\u203a",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isExpanded) {
            PlanItemList(
                plan = plan,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            )
        }
    }
}

/**
 * A queued prompt at the transcript's end (iOS `ChatQueuedPromptRow`): a dimmed user bubble
 * whose meta reads "Queued" in place of a time, with Copy its only action.
 */
@Composable
private fun QueuedPromptRow(
    text: String,
    attachments: List<UploadResponse>,
    images: List<MessageAttachment> = emptyList(),
    actions: List<QueuedPrompt.Action> = emptyList(),
    onCopy: (String) -> Unit,
    onAction: (QueuedPrompt.Action) -> Unit = {},
) {
    var actionsExpanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (text.isNotBlank()) {
            Box(Modifier.alpha(0.62f)) {
                UserMessageBubble(text = text, onShowActions = {})
            }
        }
        if (images.isNotEmpty()) {
            Text(
                images.joinToString(", ") { it.name.orEmpty() },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (attachments.isNotEmpty()) {
            Text(
                attachments.joinToString(", ") { it.filename.orEmpty() },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                localizedString("Queued"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HermexIconButton(
                label = localizedString("Copy"),
                symbol = "\u29c9",
                onClick = { onCopy(text) },
                modifier = Modifier.size(28.dp),
            )
            if (actions.isNotEmpty()) {
                Box {
                    HermexIconButton(
                        label = localizedString("Queued prompt actions"),
                        symbol = "\u22ef",
                        onClick = { actionsExpanded = true },
                        tonalContainerColor = Color.Transparent,
                        modifier = Modifier.size(28.dp),
                    )
                    DropdownMenu(
                        expanded = actionsExpanded,
                        onDismissRequest = { actionsExpanded = false },
                    ) {
                        actions.forEach { action ->
                            when (action) {
                                QueuedPrompt.Action.Edit -> DropdownMenuItem(
                                    text = { Text(localizedString("Edit")) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(
                                                com.uzairansar.hermex.R.drawable.ic_hermex_square_and_pencil,
                                            ),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        actionsExpanded = false
                                        onAction(action)
                                    },
                                )

                                QueuedPrompt.Action.SteerNow -> DropdownMenuItem(
                                    text = { Text(localizedString("Steer Now")) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(
                                                com.uzairansar.hermex.R.drawable.ic_hermex_message_arrow,
                                            ),
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        actionsExpanded = false
                                        onAction(action)
                                    },
                                )

                                QueuedPrompt.Action.Delete -> DropdownMenuItem(
                                    text = {
                                        Text(
                                            localizedString("Delete"),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(
                                                com.uzairansar.hermex.R.drawable.ic_hermex_trash,
                                            ),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        actionsExpanded = false
                                        onAction(action)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Stop held the host's queue (iOS `ChatQueuePauseRow`, #1909): "Paused" beside Resume, which
 * sends `prompt.resume_queue`. While the resume is in flight the button reads "Resuming…" and
 * ignores another tap; the row goes when the host reports `queue_held: false`.
 */
@Composable
private fun QueuePauseRow(
    pause: QueuePause,
    onResume: () -> Unit,
) {
    val resumeDescription = localizedString("Resume queued messages")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .testTag(QueuePause.ROW_ID)
            .semantics(mergeDescendants = true) { contentDescription = resumeDescription },
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = localizedString("Paused"),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = onResume,
            enabled = !pause.isResuming,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text(
                text = if (pause.isResuming) localizedString("Resuming…") else localizedString("Resume"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * A Send waiting for the reconnect (iOS `ChatWaitingSendRow`, #1407): the queued prompt's dimmed
 * bubble, "Waiting for connection" in place of a time, and Cancel, which puts the text back in
 * the composer. Static: nothing animates while it waits.
 */
@Composable
private fun WaitingSendRow(
    message: WaitingSend,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(WaitingSend.ROW_ID),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val cancelLabel = localizedString("Cancel waiting message")
        Box(Modifier.alpha(0.62f)) {
            UserMessageBubble(text = message.text, onShowActions = {})
        }
        Row(
            modifier = Modifier.padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                localizedString("Waiting for connection"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onCancel,
                modifier = Modifier.semantics {
                    contentDescription = cancelLabel
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            ) {
                Text(
                    localizedString("Cancel"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * A turn the host lost across its restart (iOS `ChatLostTurnRow`): its prompt when the transcript
 * lacks it, then "Lost during restart" and Discard, and why the queue waits. Static.
 */
@Composable
private fun LostTurnRow(
    turn: LostTurn,
    onDiscard: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(LostTurn.ROW_ID),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val discardLabel = localizedString("Discard lost reply")
        turn.prompt?.takeIf { it.isNotBlank() }?.let { prompt ->
            UserMessageBubble(text = prompt, onShowActions = {})
        }
        Row(
            modifier = Modifier.padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                localizedString("Lost during restart"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFFF9500),
            )
            TextButton(
                onClick = onDiscard,
                modifier = Modifier.semantics {
                    contentDescription = discardLabel
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
            ) {
                Text(
                    localizedString("Discard"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Text(
            localizedString("Hermes restarted before this reply finished. Messages queued after it wait until you discard it."),
            modifier = Modifier.padding(horizontal = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

@Composable
private fun UserMessageBubble(
    text: String,
    onShowActions: () -> Unit,
) {
    val bubbleShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .widthIn(max = 520.dp)
            .testTag("user_message_bubble")
            .messageActionsGesture(
                enabled = text.isNotBlank(),
                onLongPress = onShowActions,
            )
            .clip(bubbleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), bubbleShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        SelectionContainer {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageActionSheet(
    context: MessageActionContext,
    chatPolicy: HermesChatPolicy,
    isListening: Boolean,
    messageActionEnabled: Boolean,
    isRegeneratingMessage: Boolean,
    isEditingMessage: Boolean,
    isForkingMessage: Boolean,
    onCopy: () -> Unit,
    onListen: () -> Unit,
    onSelectText: () -> Unit,
    onEdit: () -> Unit,
    onRegenerate: () -> Unit,
    onFork: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val actionRows = MessageActionPolicy.rows(chatPolicy)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (context.role == MessageActionRole.Assistant) {
                MessageActionSheetRow(
                    title = if (isListening) localizedString("Stop Listening") else localizedString("Listen"),
                    symbol = "\u266a",
                    enabled = context.listenText?.isNotBlank() == true,
                    onClick = onListen,
                )
                MessageActionSheetRow(
                    title = localizedString("Select Text"),
                    symbol = "T",
                    onClick = onSelectText,
                )
                if (actionRows.regenerate) {
                    MessageActionSheetRow(
                        title = localizedString("Regenerate Response"),
                        symbol = "\u21bb",
                        enabled = messageActionEnabled && !isRegeneratingMessage,
                        onClick = onRegenerate,
                    )
                }
            }
            if (context.role == MessageActionRole.User && actionRows.edit) {
                MessageActionSheetRow(
                    title = localizedString("Edit Message"),
                    symbol = "\u270e",
                    enabled = messageActionEnabled && !isEditingMessage,
                    onClick = onEdit,
                )
            }
            if (actionRows.fork) {
                MessageActionSheetRow(
                    title = localizedString("Fork From Here"),
                    symbol = "\u21b1",
                    enabled = messageActionEnabled && !isForkingMessage,
                    onClick = onFork,
                )
            }
            MessageActionSheetRow(
                title = localizedString("Copy"),
                symbol = "\u2398",
                onClick = onCopy,
            )
        }
    }
}

@Composable
private fun MessageActionSheetRow(
    title: String,
    symbol: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                symbol,
                modifier = Modifier.width(22.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                localizedString(title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun MessageAttachmentGrid(
    attachments: List<MessageAttachment>,
    onPreview: (MessageAttachment) -> Unit,
    loadAttachmentImage: suspend (String) -> ByteArray?,
    alignEnd: Boolean = true,
) {
    val audioAttachments = attachments.filter { it.inferredIsAudio }
    val gridAttachments = attachments.filterNot { it.inferredIsAudio }
    val rows = gridAttachments.chunked(2)
    Column(
        modifier = Modifier
            .widthIn(max = 244.dp)
            .fillMaxWidth(),
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        audioAttachments.forEach { attachment ->
            InlineAudioAttachmentPlayer(
                title = attachment.displayName,
                path = attachment.resolvedAttachmentPath,
                loadAttachmentData = loadAttachmentImage,
            )
        }
        rows.forEach { row ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { attachment ->
                    MessageAttachmentTile(
                        attachment = attachment,
                        onPreview = { onPreview(attachment) },
                        loadAttachmentImage = loadAttachmentImage,
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineAudioAttachmentPlayer(
    title: String,
    path: String?,
    loadAttachmentData: suspend (String) -> ByteArray?,
    requiresRemoteApproval: Boolean = true,
    initialData: ByteArray? = null,
) {
    val context = LocalContext.current
    var phase by remember(path) { mutableStateOf(AudioAttachmentPhase.Loading) }
    var player by remember(path) { mutableStateOf<MediaPlayer?>(null) }
    var tempFile by remember(path) { mutableStateOf<File?>(null) }
    var isPlaying by remember(path) { mutableStateOf(false) }
    var currentMs by remember(path) { mutableIntStateOf(0) }
    var durationMs by remember(path) { mutableIntStateOf(0) }
    var remoteLoadApproved by remember(path) { mutableStateOf(false) }
    val remoteUrl = remember(path) {
        path?.let { (TranscriptMediaReference(it).source as? TranscriptMediaSource.RemoteUrl)?.url }
    }
    val isRemote = requiresRemoteApproval && remoteUrl != null
    val remoteLoadBlocked = remoteUrl?.scheme != null && remoteUrl.scheme != "https"

    LaunchedEffect(path, remoteLoadApproved, initialData) {
        phase = AudioAttachmentPhase.Loading
        isPlaying = false
        currentMs = 0
        durationMs = 0
        val resolvedPath = path?.takeIf { it.isNotBlank() }
        if (initialData == null && resolvedPath == null) {
            phase = AudioAttachmentPhase.Failed
            return@LaunchedEffect
        }
        if (isRemote && (!remoteLoadApproved || remoteLoadBlocked)) {
            phase = if (remoteLoadBlocked) AudioAttachmentPhase.BlockedRemote else AudioAttachmentPhase.AwaitingRemoteApproval
            return@LaunchedEffect
        }
        val bytes = initialData ?: loadAttachmentData(resolvedPath ?: "")
        if (bytes == null || bytes.isEmpty()) {
            phase = AudioAttachmentPhase.Failed
            return@LaunchedEffect
        }
        var audioFile: File? = null
        var candidatePlayer: MediaPlayer? = null
        val prepared = runCatching {
            audioFile = withContext(Dispatchers.IO) {
                File.createTempFile("hermex-attachment-", ".audio", context.cacheDir).also { it.writeBytes(bytes) }
            }
            val mediaPlayer = MediaPlayer().apply {
                setOnCompletionListener { completedPlayer ->
                    isPlaying = false
                    currentMs = 0
                    completedPlayer.seekTo(0)
                    AudioAttachmentPlaybackCenter.clear(completedPlayer)
                }
                setOnErrorListener { failedPlayer, _, _ ->
                    AudioAttachmentPlaybackCenter.clear(failedPlayer)
                    isPlaying = false
                    phase = AudioAttachmentPhase.Failed
                    true
                }
            }
            candidatePlayer = mediaPlayer
            withContext(Dispatchers.IO) {
                mediaPlayer.setDataSource(requireNotNull(audioFile).absolutePath)
                mediaPlayer.prepare()
            }
            tempFile = audioFile
            mediaPlayer
        }.getOrElse {
            runCatching { candidatePlayer?.release() }
            withContext(Dispatchers.IO) { runCatching { audioFile?.delete() } }
            null
        }
        if (prepared == null) {
            phase = AudioAttachmentPhase.Failed
        } else {
            player = prepared
            durationMs = prepared.duration.coerceAtLeast(0)
            phase = AudioAttachmentPhase.Ready
        }
    }

    LaunchedEffect(isPlaying, player) {
        while (isPlaying) {
            player?.let { currentMs = it.currentPosition.coerceAtLeast(0) }
            delay(200)
        }
    }

    val latestPlayer by rememberUpdatedState(player)
    val latestTempFile by rememberUpdatedState(tempFile)
    DisposableEffect(path) {
        onDispose {
            latestPlayer?.let { mediaPlayer ->
                AudioAttachmentPlaybackCenter.clear(mediaPlayer)
                mediaPlayer.release()
            }
            latestTempFile?.delete()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(enabled = phase == AudioAttachmentPhase.Ready || phase == AudioAttachmentPhase.AwaitingRemoteApproval) {
                    if (phase == AudioAttachmentPhase.AwaitingRemoteApproval) {
                        remoteLoadApproved = true
                        return@clickable
                    }
                    val mediaPlayer = player ?: return@clickable
                    if (isPlaying) {
                        mediaPlayer.pause()
                        isPlaying = false
                        AudioAttachmentPlaybackCenter.clear(mediaPlayer)
                    } else {
                        AudioAttachmentPlaybackCenter.play(mediaPlayer) {
                            mediaPlayer.pause()
                            isPlaying = false
                        }
                        mediaPlayer.start()
                        isPlaying = true
                    }
                }
                .background(
                    if (phase == AudioAttachmentPhase.Ready) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (phase) {
                AudioAttachmentPhase.Loading -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                AudioAttachmentPhase.Failed -> Text("!", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                AudioAttachmentPhase.BlockedRemote -> Text("!", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                AudioAttachmentPhase.AwaitingRemoteApproval -> Text(">", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                AudioAttachmentPhase.Ready -> Text(
                    if (isPlaying) "II" else ">",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (phase == AudioAttachmentPhase.Failed || phase == AudioAttachmentPhase.BlockedRemote || phase == AudioAttachmentPhase.AwaitingRemoteApproval) {
                Text(
                    when (phase) {
                        AudioAttachmentPhase.AwaitingRemoteApproval -> "Tap to load remote audio"
                        AudioAttachmentPhase.BlockedRemote -> "Insecure remote audio blocked"
                        else -> "Couldn't play this audio"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            } else {
                Slider(
                    value = currentMs.toFloat().coerceIn(0f, durationMs.coerceAtLeast(1).toFloat()),
                    onValueChange = { value ->
                        val seekTo = value.toInt()
                        currentMs = seekTo
                        player?.seekTo(seekTo)
                    },
                    valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
                    enabled = phase == AudioAttachmentPhase.Ready,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        currentMs.formatAudioDuration(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        durationMs.formatAudioDuration(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private enum class AudioAttachmentPhase {
    Loading,
    BlockedRemote,
    AwaitingRemoteApproval,
    Ready,
    Failed,
}

private object AudioAttachmentPlaybackCenter {
    private var activePlayer: MediaPlayer? = null
    private var activePause: (() -> Unit)? = null

    fun play(player: MediaPlayer, pauseCurrent: () -> Unit) {
        if (activePlayer !== player) {
            activePause?.invoke()
        }
        activePlayer = player
        activePause = pauseCurrent
    }

    fun clear(player: MediaPlayer) {
        if (activePlayer === player) {
            activePlayer = null
            activePause = null
        }
    }
}

@Composable
private fun MessageAttachmentTile(
    attachment: MessageAttachment,
    onPreview: () -> Unit,
    loadAttachmentImage: suspend (String) -> ByteArray?,
) {
    if (attachment.inferredIsImage) {
        RemoteAttachmentImageTile(
            path = attachment.resolvedAttachmentPath,
            size = 118.dp,
            cornerRadius = 14.dp,
            loadAttachmentImage = loadAttachmentImage,
            onPreview = onPreview,
        )
    } else {
        Column(
            modifier = Modifier
                .size(118.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onPreview)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .padding(horizontal = 9.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                attachment.fileKindLabel,
                style = MaterialTheme.typography.titleMedium,
                color = attachment.badgeColor,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                attachment.displayName,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                attachment.fileExtensionLabel,
                style = MaterialTheme.typography.labelMedium,
                color = attachment.badgeColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AttachmentPreviewImage(
    path: String?,
    loadAttachmentData: suspend (String) -> ByteArray?,
    contentDescription: String,
) {
    var bytes by remember(path) { mutableStateOf<ByteArray?>(null) }
    var didAttemptLoad by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        bytes = null
        didAttemptLoad = false
        val resolvedPath = path?.takeIf { it.isNotBlank() }
        if (resolvedPath != null) {
            bytes = loadAttachmentData(resolvedPath)
        }
        didAttemptLoad = true
    }
    val bitmap = rememberDecodedBitmap(bytes, maxDimension = 2_048, maxPixels = 4_000_000L)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(280.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            !didAttemptLoad -> CircularProgressIndicator(strokeWidth = 2.dp)
            else -> Text(
                localizedString("Image preview could not be loaded."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun rememberDecodedBitmap(
    bytes: ByteArray?,
    maxDimension: Int,
    maxPixels: Long,
): Bitmap? {
    val bitmap by produceState<Bitmap?>(initialValue = null, bytes, maxDimension, maxPixels) {
        value = withContext(Dispatchers.IO) {
            bytes?.let { decodeSampledBitmap(it, maxDimension, maxPixels) }
        }
    }
    return bitmap
}

internal fun decodeSampledBitmap(
    bytes: ByteArray,
    maxDimension: Int,
    maxPixels: Long,
): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (
        bounds.outWidth / sampleSize > maxDimension ||
        bounds.outHeight / sampleSize > maxDimension ||
        (bounds.outWidth.toLong() / sampleSize) * (bounds.outHeight.toLong() / sampleSize) > maxPixels
    ) {
        sampleSize *= 2
    }
    return BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize },
    )
}

@Composable
private fun AttachmentTextPreview(
    path: String?,
    loadAttachmentFile: suspend (String) -> FileResponse?,
) {
    var file by remember(path) { mutableStateOf<FileResponse?>(null) }
    var didAttemptLoad by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        file = null
        didAttemptLoad = false
        val resolvedPath = path?.takeIf { it.isNotBlank() }
        if (resolvedPath != null) {
            file = loadAttachmentFile(resolvedPath)
        }
        didAttemptLoad = true
    }

    val error = file?.error?.trim()?.takeIf { it.isNotBlank() }
    val content = file?.content
    when {
        !didAttemptLoad -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
        }
        error != null -> AttachmentPreviewUnavailable(error, path ?: "Unavailable")
        content != null -> {
            val verticalState = rememberScrollState()
            val horizontalState = rememberScrollState()
            SelectionContainer {
                Text(
                    text = content.ifEmpty { " " },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .horizontalScroll(horizontalState)
                        .verticalScroll(verticalState)
                        .padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        else -> AttachmentPreviewUnavailable(message = null, path = path ?: "Unavailable")
    }
}

@Composable
private fun AttachmentPreviewUnavailable(
    message: String?,
    path: String,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            localizedString("No Preview"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SelectionContainer {
            Text(
                path,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MessageAttachmentPreviewSheet(
    attachment: MessageAttachment,
    loadAttachmentData: suspend (String) -> ByteArray?,
    loadAttachmentFile: suspend (String) -> FileResponse?,
    onDismiss: () -> Unit,
) {
    PickerSheet(
        title = attachment.displayName,
        onDismiss = onDismiss,
        heightFraction = 0.48f,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (attachment.inferredIsImage) "Image attachment" else "File attachment",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (attachment.inferredIsImage) {
                AttachmentPreviewImage(
                    path = attachment.resolvedAttachmentPath,
                    loadAttachmentData = loadAttachmentData,
                    contentDescription = attachment.displayName,
                )
            } else if (attachment.inferredIsAudio) {
                InlineAudioAttachmentPlayer(
                    title = attachment.displayName,
                    path = attachment.resolvedAttachmentPath,
                    loadAttachmentData = loadAttachmentData,
                )
            } else if (attachment.isKnownUnsupportedBinary) {
                AttachmentPreviewUnavailable(
                    message = localizedString("Preview is not available for this file type."),
                    path = attachment.resolvedAttachmentPath ?: attachment.displayName,
                )
            } else {
                AttachmentTextPreview(
                    path = attachment.resolvedAttachmentPath,
                    loadAttachmentFile = loadAttachmentFile,
                )
            }
            AttachmentInfoRow("Name", attachment.displayName)
            AttachmentInfoRow("Path", attachment.path?.takeIf { it.isNotBlank() } ?: "Unavailable")
            AttachmentInfoRow("Type", attachment.mime?.takeIf { it.isNotBlank() } ?: attachment.fileExtensionLabel)
            AttachmentInfoRow("Size", attachment.size?.toLong().formatBytesOrUnavailable())
        }
    }
}

private fun ChatUiState.slashAutocompleteContext(): SlashAutocompleteContext =
    SlashAutocompleteContext(
        modelIds = modelOptions.mapNotNull { model ->
            model.id?.trim()?.takeIf { it.isNotEmpty() }
                ?: model.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: model.label?.trim()?.takeIf { it.isNotEmpty() }
        },
        profileNames = profileOptions.mapNotNull { profile ->
            profile.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: profile.displayName?.trim()?.takeIf { it.isNotEmpty() }
        },
        reasoningEfforts = (listOf("show", "hide") + reasoningOptions).distinct(),
        workspacePaths = buildList {
            workspaceRoots.mapNotNullTo(this) { root -> root.path?.trim()?.takeIf { it.isNotEmpty() } }
            workspaceSuggestions.mapNotNullTo(this) { path -> path.trim().takeIf { it.isNotEmpty() } }
        },
        skillSuggestions = skillSuggestions,
        serverCommands = agentCommands.mapNotNull { command ->
            command.displayName?.let { name ->
                SlashServerCommand(
                    name = name,
                    description = command.displayDescription,
                    argumentHint = command.displayArgsHint,
                    isMobileVisible = command.isMobileVisible,
                )
            }
        },
        selectedModelId = selectedModel?.id ?: selectedModel?.name ?: selectedModel?.label,
        selectedProfileName = selectedProfile?.name ?: selectedProfile?.displayName,
        selectedReasoningEffort = selectedReasoning,
        selectedWorkspacePath = selectedWorkspacePath,
    )

private val ModelSummary.displayTitle: String
    get() = label?.takeIf { it.isNotBlank() }
        ?: name?.takeIf { it.isNotBlank() }
        ?: id?.takeIf { it.isNotBlank() }
        ?: "Model"

private val ProfileSummary.displayTitle: String
    get() = displayName?.takeIf { it.isNotBlank() }
        ?: name?.takeIf { it.isNotBlank() }
        ?: "Profile"

private val ProfileSummary.modelProviderText: String?
    get() = listOfNotNull(
        model?.takeIf { it.isNotBlank() },
        provider?.takeIf { it.isNotBlank() },
    ).joinToString(" / ").ifBlank { null }

private val ChatUiState.profileTitle: String
    get() {
        selectedProfile?.displayTitle?.takeIf { it != "Profile" }?.let { return it }
        val profileName = sessionProfile?.trim()?.takeIf { it.isNotBlank() }
            ?: activeProfileName?.trim()?.takeIf { it.isNotBlank() }
            ?: return "Profile"
        return profileOptions.firstOrNull { it.name == profileName }?.displayTitle ?: profileName
    }

private val ChatUiState.headerTitle: String
    get() = sessionTitle?.trim()?.takeIf { it.isNotBlank() } ?: "Untitled Session"

private val ChatUiState.headerSubtitle: String?
    get() {
        val workspace = (sessionWorkspacePath ?: selectedWorkspacePath)?.trim()?.takeIf { it.isNotBlank() }
        if (workspace != null) return workspace.lastPathComponentFallback()
        val profile = profileTitle
        return profile.trim().takeIf { it.isNotBlank() && it != "Profile" }
    }

private val ChatUiState.workspaceTitle: String
    get() {
        val workspace = selectedWorkspacePath?.takeIf { it.isNotBlank() } ?: return "Workspace"
        val root = workspaceRoots.firstOrNull { it.path == workspace }
        return root?.name?.takeIf { it.isNotBlank() } ?: workspace.lastPathComponentFallback()
    }

private fun HttpUrl.transcriptPreviewDisplayText(): String =
    toString()
        .removePrefix("$scheme://")
        .removeSuffix("/")

private val ChatUiState.hasWorkspaceChoices: Boolean
    get() = workspaceRoots.any { !it.path.isNullOrBlank() } || workspaceSuggestions.any { it.isNotBlank() }

private val WorkspacePickerRow.displayTitle: String
    get() = name?.takeIf { it.isNotBlank() } ?: path.lastPathComponentFallback()

private val UploadResponse.displayName: String
    get() = filename?.trim()?.takeIf { it.isNotBlank() }
        ?: path?.trim()?.takeIf { it.isNotBlank() }?.lastPathComponentFallback()
        ?: if (inferredIsImage) "Image" else "File"

private val UploadResponse.resolvedAttachmentPath: String?
    get() = path?.trim()?.takeIf { it.isNotBlank() }
        ?: filename?.trim()?.takeIf { it.isNotBlank() }

private val UploadResponse.inferredIsImage: Boolean
    get() = isImage == true ||
        mime?.lowercase()?.startsWith("image/") == true ||
        fileExtension.lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tiff", "tif", "ico")

private val UploadResponse.inferredIsAudio: Boolean
    get() {
        if (isImage == true) return false
        if (mime?.lowercase()?.startsWith("audio/") == true) return true
        val filenameExtension = filename?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
        val pathExtension = path?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
        return filenameExtension in audioAttachmentExtensions || pathExtension in audioAttachmentExtensions
    }

private val UploadResponse.isKnownUnsupportedBinary: Boolean
    get() = attachmentExtension(filename, path, displayName) in unsupportedBinaryAttachmentExtensions

private val UploadResponse.fileExtension: String
    get() = displayName.substringAfterLast('.', missingDelimiterValue = "").take(5)

private val UploadResponse.fileExtensionLabel: String
    get() = fileExtension.uppercase().ifBlank { "FILE" }

private val UploadResponse.fileKindLabel: String
    get() = attachmentKindLabel(fileExtension, mime)

private val UploadResponse.fileDetailText: String
    get() = size.formatBytesOrUnavailable().takeUnless { it == "Unavailable" } ?: fileExtensionLabel

private val UploadResponse.badgeColor: Color
    get() = attachmentBadgeColor(fileExtension, mime)

private fun attachmentKindLabel(extension: String, mime: String?): String {
    val lowerMime = mime?.lowercase().orEmpty()
    return when (extension.lowercase()) {
        "csv", "tsv", "xls", "xlsx" -> "TABLE"
        "pdf" -> "PDF"
        "zip", "tar", "gz", "tgz", "rar", "7z" -> "ZIP"
        "json" -> "JSON"
        "md" -> "MD"
        "txt", "log" -> "TEXT"
        "xml", "yaml", "yml" -> "DOC"
        "mp3", "m4a", "wav", "aac", "flac", "ogg", "opus" -> "AUDIO"
        "mp4", "mov", "m4v", "webm", "mkv", "avi" -> "VIDEO"
        else -> when {
            lowerMime.startsWith("audio/") -> "AUDIO"
            lowerMime.startsWith("video/") -> "VIDEO"
            lowerMime.startsWith("text/") -> "TEXT"
            else -> "FILE"
        }
    }
}

private fun attachmentBadgeColor(extension: String, mime: String?): Color {
    val lowerMime = mime?.lowercase().orEmpty()
    return when (extension.lowercase()) {
        "csv", "tsv", "xls", "xlsx" -> Color(0xFF34A853)
        "pdf" -> Color(0xFFE53935)
        "json", "md", "txt", "log", "xml", "yaml", "yml" -> Color(0xFF007AFF)
        "mp3", "m4a", "wav", "aac", "flac", "ogg", "opus" -> Color(0xFFFF9500)
        "mp4", "mov", "m4v", "webm", "mkv", "avi" -> Color(0xFFFF2D55)
        "zip", "tar", "gz", "tgz", "rar", "7z" -> Color(0xFF8E8E93)
        else -> when {
            lowerMime.startsWith("audio/") -> Color(0xFFFF9500)
            lowerMime.startsWith("video/") -> Color(0xFFFF2D55)
            lowerMime.startsWith("text/") -> Color(0xFF007AFF)
            else -> Color(0xFF5856D6)
        }
    }
}

private val MessageAttachment.fileKindLabel: String
    get() = attachmentKindLabel(fileExtension, mime)

private val MessageAttachment.badgeColor: Color
    get() = attachmentBadgeColor(fileExtension, mime)

private fun ChatMessage.visibleDisplayText(hidesAttachmentPaths: Boolean): String {
    // A Bot Chat's prompt carries Desktop's `@mentions` note on the wire; the transcript shows
    // the typed text (iOS `HermesTranscriptHistory` / `displayed` stripping it for user rows).
    val text = if (role == "user") BotMentions.displayText(displayText) else displayText
    return if (hidesAttachmentPaths) text.withoutAttachedFilesMarker() else text
}

private val ChatMessage.reasoningTexts: List<String>
    get() = reasoning.orEmpty().mapNotNull { segment ->
        segment.text?.trim()?.takeIf { it.isNotEmpty() }
    }

private val ChatMessage.displayAttachments: List<MessageAttachment>
    get() = attachments?.takeIf { it.isNotEmpty() }
        ?: inferredAttachmentsFromMarker(displayText)

private val MessageAttachment.displayName: String
    get() = name?.trim()?.takeIf { it.isNotBlank() }
        ?: path?.trim()?.takeIf { it.isNotBlank() }?.lastPathComponentFallback()
        ?: if (inferredIsImage) "Image" else "File"

private val MessageAttachment.resolvedAttachmentPath: String?
    get() = path?.trim()?.takeIf { it.isNotBlank() }
        ?: name?.trim()?.takeIf { it.isNotBlank() }

private val MessageAttachment.inferredIsImage: Boolean
    get() = isImage == true ||
        mime?.lowercase()?.startsWith("image/") == true ||
        fileExtension.lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tiff", "tif", "ico")

private val MessageAttachment.inferredIsAudio: Boolean
    get() {
        if (isImage == true) return false
        if (mime?.lowercase()?.startsWith("audio/") == true) return true
        val nameExtension = name?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
        val pathExtension = path?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase()
        return nameExtension in audioAttachmentExtensions || pathExtension in audioAttachmentExtensions
    }

private val MessageAttachment.isKnownUnsupportedBinary: Boolean
    get() = attachmentExtension(name, path, displayName) in unsupportedBinaryAttachmentExtensions

private val MessageAttachment.fileExtension: String
    get() = displayName.substringAfterLast('.', missingDelimiterValue = "").take(5)

private val MessageAttachment.fileExtensionLabel: String
    get() = fileExtension.uppercase().ifBlank { "FILE" }

private val MessageAttachment.fileDetailText: String
    get() = size?.toLong().formatBytesOrUnavailable().takeUnless { it == "Unavailable" } ?: fileExtensionLabel

private fun inferredAttachmentsFromMarker(content: String): List<MessageAttachment> {
    val markerStart = content.lastIndexOf("[Attached files:")
    if (markerStart < 0) return emptyList()
    val close = content.indexOf(']', startIndex = markerStart)
    if (close < 0) return emptyList()
    if (content.substring(close + 1).trim().isNotEmpty()) return emptyList()
    val body = content.substring(markerStart + "[Attached files:".length, close)
    val references = body.split(",").map { it.trim() }.filter { it.isNotBlank() }
    if (references.isEmpty()) return emptyList()
    val fallbackDirectory = references.firstOrNull { it.contains("/") }
        ?.substringBeforeLast('/', missingDelimiterValue = "")
        ?.takeIf { it.isNotBlank() }
    return references.map { reference ->
        val name = reference.lastPathComponentFallback()
        val path = when {
            reference.contains("/") -> reference
            name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tiff", "tif") && fallbackDirectory != null -> "$fallbackDirectory/$name"
            else -> null
        }
        MessageAttachment(
            name = name,
            path = path,
            isImage = name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "tiff", "tif"),
        )
    }
}

private fun String.withoutAttachedFilesMarker(): String {
    val markerStart = lastIndexOf("[Attached files:")
    if (markerStart < 0) return this
    val close = indexOf(']', startIndex = markerStart)
    if (close < 0) return this
    if (substring(close + 1).trim().isNotEmpty()) return this
    return substring(0, markerStart).trimEnd()
}

private fun Double?.shortTimeText(): String? {
    val timestamp = this ?: return null
    val millis = (timestamp * 1000).toLong()
    return runCatching {
        DateTimeFormatter
            .ofLocalizedTime(FormatStyle.SHORT)
            .withLocale(Locale.getDefault())
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(millis))
    }.getOrNull()
}

private fun Long?.formatBytesOrUnavailable(): String {
    val value = this ?: return "Unavailable"
    val units = listOf("B", "KB", "MB", "GB")
    var amount = value.toDouble()
    var unitIndex = 0
    while (amount >= 1024.0 && unitIndex < units.lastIndex) {
        amount /= 1024.0
        unitIndex += 1
    }
    return if (unitIndex == 0) {
        "${value} ${units[unitIndex]}"
    } else {
        String.format(Locale.US, "%.1f %s", amount, units[unitIndex])
    }
}

private fun Int.formatAudioDuration(): String {
    val totalSeconds = (coerceAtLeast(0) / 1000)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

private val audioAttachmentExtensions = setOf("m4a", "mp3", "wav", "aac", "caf", "ogg", "oga", "opus", "flac")

private val unsupportedBinaryAttachmentExtensions = setOf(
    "7z",
    "a",
    "aiff",
    "avi",
    "bin",
    "bz2",
    "class",
    "db",
    "dmg",
    "doc",
    "docx",
    "dylib",
    "exe",
    "flac",
    "gz",
    "jar",
    "m4a",
    "mov",
    "mp3",
    "mp4",
    "o",
    "pdf",
    "pkg",
    "ppt",
    "pptx",
    "pyc",
    "rar",
    "sqlite",
    "svg",
    "tar",
    "tgz",
    "wav",
    "xls",
    "xlsx",
    "xz",
    "zip",
)

private fun hasPostNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun canPostAndroidNotifications(context: Context): Boolean =
    AndroidNotificationPermissionPolicy.canPostNotifications(
        sdkInt = Build.VERSION.SDK_INT,
        permissionGranted = hasPostNotificationPermission(context),
    ) && StreamStatusNotifier(context.applicationContext).canPostCompletionNotifications()

private fun androidNotificationAuthorizationStatus(
    context: Context,
    hasRequestedPermission: Boolean,
): AndroidNotificationPermissionPolicy.AuthorizationStatus =
    AndroidNotificationPermissionPolicy.authorizationStatus(
        sdkInt = Build.VERSION.SDK_INT,
        permissionGranted = hasPostNotificationPermission(context),
        notificationsEnabled = StreamStatusNotifier(context.applicationContext).canPostCompletionNotifications(),
        hasRequestedPermission = hasRequestedPermission,
    )

private fun openAndroidAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun attachmentExtension(vararg candidates: String?): String =
    candidates.firstNotNullOfOrNull { candidate ->
        candidate
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.substringAfterLast('.', missingDelimiterValue = "")
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
    }.orEmpty()

private fun String.lastPathComponentFallback(): String {
    val trimmed = trim().trimEnd('/', '\\')
    return trimmed.substringAfterLast('/').substringAfterLast('\\').ifBlank { this }
}


/**
 * The label and spoken label of a run-status presentation at [nowMillis] (#622, #647), for the
 * single status pill above the composer. The active run reads the same words the transcript's
 * working row used to: "Working for %@" (or "Compacting context · %@" while the host compacts).
 */
@Composable
private fun chatActiveRunStatusWords(
    presentation: ChatActiveRunStatusPresentation,
    startedAtMillis: Long?,
    nowMillis: Long,
): Pair<String, String> {
    val elapsed = startedAtMillis?.let {
        ChatWorkingElapsedFormatter.label(startedAtMillis = it, nowMillis = nowMillis)
    }
    val labelKey = chatActiveRunStatusLabelKey(presentation.kind, elapsed != null, presentation.isCompacting)
    val label = if (elapsed != null) localizedString(labelKey, elapsed) else localizedString(labelKey)
    val accessibility = when {
        presentation.isCompacting && startedAtMillis != null -> localizedString(
            ChatWorkingRowLabel.compactingAccessibilityKey,
            ChatWorkingElapsedFormatter.spokenLabel(startedAtMillis = startedAtMillis, nowMillis = nowMillis),
        )
        elapsed != null -> localizedString(
            "Hermes has been working for %@",
            ChatWorkingElapsedFormatter.spokenLabel(startedAtMillis = startedAtMillis, nowMillis = nowMillis),
        )
        else -> localizedString(presentation.kind.accessibilityKey)
    }
    return label to accessibility
}

/**
 * The run-status pill above the composer (iOS `ChatActiveRunStatusView`): a static dot and a label;
 * an active run's elapsed time ticks once a second in a loop that wraps only this label, so
 * nothing else re-renders and the tick stops when the pill hides. Since #647 it is the chat's only
 * working indicator, drawn in the composer's column above the composer.
 */
@Composable
internal fun ChatActiveRunStatusPill(
    presentation: ChatActiveRunStatusPresentation,
    modifier: Modifier = Modifier,
) {
    val startedAtMillis = presentation.startedAtMillis
    var nowMillis by remember(startedAtMillis) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAtMillis) {
        while (startedAtMillis != null) {
            nowMillis = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val (label, accessibility) = chatActiveRunStatusWords(presentation, startedAtMillis, nowMillis)
    Row(
        modifier = modifier
            .hermexGlass(shape = CircleShape, castsShadow = false)
            .padding(horizontal = 11.dp, vertical = 7.dp)
            .clearAndSetSemantics { contentDescription = accessibility },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondary),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
