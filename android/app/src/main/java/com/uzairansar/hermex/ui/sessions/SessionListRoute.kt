package com.uzairansar.hermex.ui.sessions

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.widget.Toast
import android.graphics.Color as AndroidColor
import androidx.annotation.DrawableRes
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import com.uzairansar.hermex.AppContainer
import com.uzairansar.hermex.R
import com.uzairansar.hermex.core.model.ProjectSummary
import com.uzairansar.hermex.core.model.SessionExportFile
import com.uzairansar.hermex.core.model.SessionExportFormat
import com.uzairansar.hermex.core.model.HermesReferences
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.core.runSuspendCatching
import com.uzairansar.hermex.data.repository.AuthState
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.data.share.SharedDraft
import com.uzairansar.hermex.ui.bots.BotCreateOutcome
import com.uzairansar.hermex.ui.bots.BotCreatePhase
import com.uzairansar.hermex.ui.bots.BotDeepLink
import com.uzairansar.hermex.ui.bots.BotCreateSheet
import com.uzairansar.hermex.ui.bots.BotCreator
import com.uzairansar.hermex.ui.bots.BotDeleteOutcome
import com.uzairansar.hermex.ui.bots.BotDuplicate
import com.uzairansar.hermex.ui.bots.BotDuplicatePrefill
import com.uzairansar.hermex.ui.bots.BotConnectionRoute
import com.uzairansar.hermex.ui.bots.BotModeGate
import com.uzairansar.hermex.ui.bots.BotModelCatalog
import com.uzairansar.hermex.ui.bots.BotModelEditor
import com.uzairansar.hermex.ui.bots.BotModelSheet
import com.uzairansar.hermex.ui.bots.BotProfileEditorSheet
import com.uzairansar.hermex.ui.bots.BotProfileSeed
import com.uzairansar.hermex.ui.bots.BotRoster
import com.uzairansar.hermex.ui.bots.BotRosterActions
import com.uzairansar.hermex.ui.bots.BotRosterWrite
import com.uzairansar.hermex.ui.bots.BotRosterWriteOutcome
import com.uzairansar.hermex.ui.bots.BotRowActionCallbacks
import com.uzairansar.hermex.ui.bots.BotSummary
import com.uzairansar.hermex.data.secure.ServerRegistry
import com.uzairansar.hermex.ui.bots.BotsPreviewScreen
import com.uzairansar.hermex.ui.bots.rememberBotProfileEditorState
import com.uzairansar.hermex.ui.share.ShareDestination
import com.uzairansar.hermex.ui.share.ShareDestinationPolicy
import com.uzairansar.hermex.ui.share.ShareDestinationSheet
import com.uzairansar.hermex.transport.HermesNewProfile
import com.uzairansar.hermex.transport.HermesProfileCalls
import com.uzairansar.hermex.ui.ShortcutDestination
import com.uzairansar.hermex.ui.ProfileShortcutPublisher
import com.uzairansar.hermex.ui.SavedStatePolicy
import com.uzairansar.hermex.ui.theme.HermesHeaderLogo
import com.uzairansar.hermex.data.settings.APIKeysModel
import com.uzairansar.hermex.ui.settings.APIKeysRoute
import com.uzairansar.hermex.ui.theme.HermexCardShape
import com.uzairansar.hermex.ui.theme.HermexColors
import com.uzairansar.hermex.ui.theme.HermexGlassShape
import com.uzairansar.hermex.ui.theme.HermexPillShape
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.hermexGlass
import com.uzairansar.hermex.ui.theme.hermexColorFromHex
import kotlinx.coroutines.delay
import com.uzairansar.hermex.ui.theme.hermexBackgroundColor
import com.uzairansar.hermex.ui.theme.hermexPrimaryActionContainerColor
import com.uzairansar.hermex.ui.theme.hermexPrimaryActionContentColor
import com.uzairansar.hermex.ui.theme.primaryActionTintApplies
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong
import com.uzairansar.hermex.push.HermexPushUpdateOffer
import com.uzairansar.hermex.push.HermexPushPlugin
import com.uzairansar.hermex.ui.localization.localizedPluralString
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.widget.BotWidgetDestination
import com.uzairansar.hermex.widget.BotWidgetPublisher
import com.uzairansar.hermex.widget.BotWidgetProvider
import com.uzairansar.hermex.widget.BotWidgetServerTitle
import com.uzairansar.hermex.widget.BotWidgetSnapshot
import com.uzairansar.hermex.widget.BotWidgetSnapshotFile

/**
 * The session list ViewModel shared across the app's destinations so a chat can cover the
 * list and poll for another chat that needs the user (#1874). Activity-scoped via the local
 * [ViewModelStoreOwner], keyed by the active server.
 */
@Composable
fun rememberSharedSessionListViewModel(
    container: AppContainer,
    loggedIn: AuthState.LoggedIn,
): SessionListViewModel {
    val factory = remember(container, loggedIn.server) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SessionListViewModel(
                repository = container.sessionRepository(loggedIn.server),
                panelsRepository = container.panelsRepository(loggedIn.server),
                localSettingsRepository = container.localSettingsRepository,
                serverId = loggedIn.server.toString(),
                botCanonicalSessions = container.botCanonicalSessions(loggedIn.server),
                botRooms = container.botRooms(loggedIn.server),
                projectLanes = container.projectLanes(loggedIn.server),
                isHermesHost = container.isHermesHost(loggedIn.server),
                sessionRoster = container.sessionRoster(loggedIn.server),
                sessionActivity = container.sessionActivity(loggedIn.server),
                hostSetup = container.hostSetup(loggedIn.server),
                sessionWrites = container.sessionWrites(loggedIn.server),
                draftLookup = container.sessionDraftIndex,
                botHistory = container.botHistoryCache.searcher(ServerRegistry.normalizedId(loggedIn.server)),
            ) as T
        }
    }
    return viewModel(key = "shared-sessions:${loggedIn.server}", factory = factory)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SessionListRoute(
    authState: AuthState,
    container: AppContainer,
    shortcutAction: String? = null,
    shortcutNonce: String? = null,
    shortcutProfile: String? = null,
    botWidgetEntity: String? = null,
    /** A validated bot deep link's destination (`hermes-agent://bot?...`, iOS `BotDeepLink`). */
    botDestination: String? = null,
    initialArchived: Boolean = false,
    selectedSessionId: String? = null,
    /**
     * Opens a chat, threading the lane folder a fresh session starts in (#1683) beside the
     * other per-open flags, so the chat's draft keys by the folder it was opened from.
     */
    onOpenChat: (String, String?) -> Unit,
    onOpenVoiceChat: (String, String?) -> Unit,
    onOpenSharedDraft: (String, String?) -> Unit,
    onOpenPanels: () -> Unit,
    onOpenPanel: (String) -> Unit = { onOpenPanels() },
    onOpenKanban: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Opens Settings scrolled to Notifications (the push update card, #1807). */
    onOpenNotificationSettings: () -> Unit = onOpenSettings,
    /** Opens the Add Server flow from the home avatar's server switcher (#377). */
    onAddServer: () -> Unit = onOpenSettings,
    onNeedsOnboarding: () -> Unit,
    /** Opens a group room (#225 S2): one room's screen over its own socket. */
    onOpenRoom: (String) -> Unit = {},
    /** Opens a group room with the shared text already in its composer (#1918). */
    onOpenRoomWithDraft: (String, String) -> Unit = { roomId, _ -> onOpenRoom(roomId) },
    /** Opens a bot's Screen; a bot deep link's `screen=1` asks for it after the chat opens. */
    onOpenBotScreen: (String) -> Unit = {},
    /** Activity-scoped list model shared with the chat's cross-chat banner (#1874). */
    sharedViewModel: SessionListViewModel? = null,
) {
    val loggedIn = authState as? AuthState.LoggedIn
    if (loggedIn == null) {
        LaunchedEffect(Unit) { onNeedsOnboarding() }
        return
    }
    val viewModel: SessionListViewModel = sharedViewModel ?: viewModel(
        key = "sessions:${loggedIn.server}",
        factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return SessionListViewModel(
                    repository = container.sessionRepository(loggedIn.server),
                    panelsRepository = container.panelsRepository(loggedIn.server),
                    localSettingsRepository = container.localSettingsRepository,
                    serverId = loggedIn.server.toString(),
                    botCanonicalSessions = container.botCanonicalSessions(loggedIn.server),
                    botRooms = container.botRooms(loggedIn.server),
                    projectLanes = container.projectLanes(loggedIn.server),
                    isHermesHost = container.isHermesHost(loggedIn.server),
                    sessionRoster = container.sessionRoster(loggedIn.server),
                    sessionActivity = container.sessionActivity(loggedIn.server),
                hostSetup = container.hostSetup(loggedIn.server),
                    sessionWrites = container.sessionWrites(loggedIn.server),
                    draftLookup = container.sessionDraftIndex,
                    botHistory = container.botHistoryCache.searcher(ServerRegistry.normalizedId(loggedIn.server)),
                ) as T
            }

            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                @Suppress("UNCHECKED_CAST")
                return SessionListViewModel(
                    repository = container.sessionRepository(loggedIn.server),
                    panelsRepository = container.panelsRepository(loggedIn.server),
                    localSettingsRepository = container.localSettingsRepository,
                    serverId = loggedIn.server.toString(),
                    savedStateHandle = extras.createSavedStateHandle(),
                    botCanonicalSessions = container.botCanonicalSessions(loggedIn.server),
                    botRooms = container.botRooms(loggedIn.server),
                    projectLanes = container.projectLanes(loggedIn.server),
                    isHermesHost = container.isHermesHost(loggedIn.server),
                    sessionRoster = container.sessionRoster(loggedIn.server),
                    sessionActivity = container.sessionActivity(loggedIn.server),
                hostSetup = container.hostSetup(loggedIn.server),
                    sessionWrites = container.sessionWrites(loggedIn.server),
                    draftLookup = container.sessionDraftIndex,
                    botHistory = container.botHistoryCache.searcher(ServerRegistry.normalizedId(loggedIn.server)),
                ) as T
            }
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val serverKey = loggedIn.server.toString()
    val pushUpdateController = remember(serverKey) { container.pushUpdateController(serverKey) }
    val pushUpdateOfferFlow = remember(pushUpdateController) {
        pushUpdateController?.offer ?: kotlinx.coroutines.flow.MutableStateFlow<HermexPushUpdateOffer?>(null)
    }
    val pushUpdateOffer by pushUpdateOfferFlow.collectAsStateWithLifecycle()
    LaunchedEffect(pushUpdateController) { pushUpdateController?.checkIfDue() }
    // A Bot widget's tap arrives as its `bot-widget` link: the digest already chose this server
    // (HermexApp), so open the bot the link names once the roster read has it (#1647/#405).
    var openedBotWidgetEntity by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(botWidgetEntity, state.profileOptions, state.isLoadingProfiles) {
        val entity = botWidgetEntity?.takeIf { it != openedBotWidgetEntity } ?: return@LaunchedEffect
        if (state.isLoadingProfiles) return@LaunchedEffect
        openedBotWidgetEntity = entity
        val destination = BotWidgetDestination.parseEntity(entity) ?: return@LaunchedEffect
        if (BotWidgetDestination.serverKey(loggedIn.server.toString()) != destination.serverKey) return@LaunchedEffect
        val bot = BotRoster.fromProfiles(state.profileOptions).firstOrNull { it.id == destination.profile }
            ?: return@LaunchedEffect
        viewModel.openBotChat(bot)
    }
    // A bot deep link (`hermes-agent://bot?server=&connection=&profile=…`, iOS `BotDeepLink`):
    // HermexApp already routed the server and connection, so this waits for the roster and opens
    // the named bot's own canonical chat; `screen=1` opens its Screen after the chat.
    var openedBotDestination by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(botDestination, state.profileOptions, state.isLoadingProfiles, state.profileError) {
        val raw = botDestination?.takeIf { it != openedBotDestination } ?: return@LaunchedEffect
        if (state.isLoadingProfiles) return@LaunchedEffect
        if (state.profileOptions.isEmpty() && state.profileError == null) return@LaunchedEffect
        openedBotDestination = raw
        val destination = BotDeepLink.parseRouteValue(raw) ?: return@LaunchedEffect
        val bot = BotRoster.fromProfiles(state.profileOptions).firstOrNull { it.id == destination.profile }
            ?: return@LaunchedEffect
        viewModel.openBotChat(bot)
        if (destination.opensScreen) onOpenBotScreen(destination.profile)
    }
    // The Bot widget's snapshot is this server's roster as the Bots inbox just read it
    // (iOS `BotWidgetPublisher.publish`); an empty roster with no error drops the server.
    val widgetContext = LocalContext.current.applicationContext
    LaunchedEffect(state.profileOptions, state.isLoadingProfiles, state.profileError, loggedIn.server) {
        if (state.isLoadingProfiles || state.profileError != null) return@LaunchedEffect
        val bots = BotRoster.fromProfiles(state.profileOptions)
            .map { BotWidgetSnapshot.Bot(profile = it.id, title = it.name) }
        val serverUrl = loggedIn.server.toString()
        val title = BotWidgetServerTitle.resolve(loggedIn.account.displayName, serverUrl)
        withContext(Dispatchers.IO) {
            BotWidgetPublisher(
                file = BotWidgetSnapshotFile(widgetContext.filesDir),
                reloadWidget = { BotWidgetProvider.requestUpdate(widgetContext) },
            ).publish(bots, serverUrl, title)
        }
    }
    val hasStreamingRow = state.sessions.any { it.isActiveStreaming }
    // iOS polls only while the list is visible and a row is streaming (`ActiveSessionMonitorTaskID`).
    LaunchedEffect(hasStreamingRow) {
        if (!hasStreamingRow) return@LaunchedEffect
        while (true) {
            delay(AttentionPollIntervalMillis)
            viewModel.refreshAttentionStates()
        }
    }
    val headerLogoColorHex = loggedIn.account.headerLogoColorHex
    // The home avatar's long-press server switcher (iOS `AvatarServerSwitcherMenu`, #377).
    val serverSnapshot by container.authRepository.servers.collectAsStateWithLifecycle()
    val serverSwitcherModel = remember(serverSnapshot) {
        HomeServerSwitcherModel.from(serverSnapshot.servers, serverSnapshot.activeServerId)
    }
    val serverSwitchScope = rememberCoroutineScope()
    val shortcutKey = listOfNotNull(shortcutAction, shortcutNonce).joinToString(":")
    var shortcutConsumed by rememberSaveable(shortcutKey) { mutableStateOf(false) }
    var pendingShortcutAction by rememberSaveable(shortcutKey) { mutableStateOf<String?>(null) }
    var pendingShareDraft by remember { mutableStateOf<SharedDraft?>(null) }
    var expandedActionsFor by rememberSaveable { mutableStateOf<String?>(null) }
    var profilesExpanded by rememberSaveable { mutableStateOf(false) }
    var projectsExpanded by rememberSaveable { mutableStateOf(false) }
    var scheduledSessionsExpanded by rememberSaveable { mutableStateOf(false) }
    var viewingAllScheduledSessions by rememberSaveable { mutableStateOf(false) }
    var scheduledSessionsQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var isCreatingProject by rememberSaveable { mutableStateOf(false) }
    var showsBots by rememberSaveable { mutableStateOf(false) }
    var showingBotConnection by rememberSaveable { mutableStateOf(false) }
    var showingApiKeys by rememberSaveable { mutableStateOf(false) }
    // The bot whose persona the sheet edits, resolved to the roster row's identity at tap time
    // (iOS `BotProfileEditSelection` keeps the same pair: which bot, on which connection).
    var editingBotSeed by remember { mutableStateOf<BotProfileSeed?>(null) }
    // Which bot's Default Model sheet is open over that editor: iOS renders the Model section in
    // the one editor and opens `modelPicker` from its row (`BotProfileEditorView.swift:124-127`).
    var editingBotModelId by rememberSaveable { mutableStateOf<String?>(null) }
    // A webui has no `/api/ws`, so there is no `profiles.configure` to carry a persona save.
    val canEditBots = remember(loggedIn.server) { container.canEditBotProfiles(loggedIn.server) }
    // Desktop avatars for the roster (#295): one process cache fed by the host's
    // `profiles.get_asset`, painted per server exactly as iOS `BotAvatarStore.shared` is.
    val avatarStore = container.botAvatarStore
    val avatarSource = remember(loggedIn.server) { container.botAvatarSource(loggedIn.server) }
    val avatarImages by avatarStore.images.collectAsStateWithLifecycle()
    val rosterAvatars = avatarImages
        .filterKeys { it.serverId == loggedIn.server.toString() }
        .mapKeys { it.key.profileId }
    // The roster row actions' state (#224 S3), iOS `BotInbox.editing`/`notice`:
    // `pendingRosterWrites` names the bots with a write in flight (their rows
    // offer nothing until the reply lands), and `rosterNotice` is the one line
    // a write leaves behind. The writes ride one roster-scoped socket session —
    // the same HostProfileSession the persona editor opens per sheet — opened
    // lazily on the first write and closed when the roster goes away.
    var pendingRosterWrites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rosterNotice by remember { mutableStateOf<String?>(null) }
    var duplicatingBot by remember { mutableStateOf<BotSummary?>(null) }
    var creatingNewBot by rememberSaveable { mutableStateOf(false) }
    var isDuplicating by remember { mutableStateOf(false) }
    val rosterScope = rememberCoroutineScope()
    val rosterContext = LocalContext.current
    val rosterWriteSession = remember(loggedIn.server, canEditBots) {
        if (canEditBots) container.botProfileEditor(loggedIn.server) else null
    }
    DisposableEffect(rosterWriteSession) {
        onDispose { rosterWriteSession?.close() }
    }
    fun rosterWriteOutcomeNotice(outcome: BotRosterWriteOutcome): String? = when (outcome) {
        BotRosterWriteOutcome.Applied -> null
        BotRosterWriteOutcome.Conflict ->
            "This bot changed in Hermes Desktop. The list was refreshed; try again."
        BotRosterWriteOutcome.NotApplied, is BotRosterWriteOutcome.Refused ->
            "Hermes did not save this change."
    }
    fun performRosterWrite(write: BotRosterWrite.Configure) {
        val session = rosterWriteSession ?: return
        if (write.botId in pendingRosterWrites) return
        rosterNotice = null
        pendingRosterWrites = pendingRosterWrites + write.botId
        rosterScope.launch {
            try {
                val reply = session.call(HermesProfileCalls.configureRequest(write.changes))
                rosterNotice = rosterWriteOutcomeNotice(BotRosterActions.outcome(reply))
            } finally {
                pendingRosterWrites = pendingRosterWrites - write.botId
                // Every outcome reloads: applied rows re-read their look, a
                // conflict shows fresh state, a refusal leaves the roster as-is.
                viewModel.refreshProfiles()
            }
        }
    }
    /**
     * The S4 delete (iOS `BotInbox.delete`, `BotInbox.swift:539-557`): refuse while a write
     * for this bot is already in flight, send the REST delete, then either forget the bot's
     * local seen mark and reload the roster, or leave its row alone and report the outcome.
     * A refused call says the bot is still there; a lost reply is reported as uncertain and
     * is never retried on its own — the roster read the user can pull settles it.
     */
    fun performRosterDelete(botId: String) {
        if (botId in pendingRosterWrites) return
        rosterNotice = null
        pendingRosterWrites = pendingRosterWrites + botId
        rosterScope.launch {
            try {
                val result = runSuspendCatching {
                    container.panelsRepository(loggedIn.server).deleteProfile(botId)
                }
                when (val outcome = BotRosterActions.deleteOutcome(result)) {
                    BotDeleteOutcome.Deleted -> {
                        viewModel.forgetBot(botId)
                        viewModel.refreshProfiles()
                    }
                    else -> BotRosterActions.deleteNotice(outcome)?.let { notice ->
                        rosterNotice = rosterContext.localizedString(notice)
                    }
                }
            } finally {
                pendingRosterWrites = pendingRosterWrites - botId
            }
        }
    }
    /**
     * The Duplicate sheet's create (#566, iOS `BotCreator.create`): the host clones the source
     * with `profiles.create {clone_from}`, so the copy really carries the source's instructions,
     * settings and skills the sheet promises, then the copy's look is written under the sheet's
     * title (`configureLook`, revision 0). Only `ok: true` counts as created; a refusal or a
     * reply without it created nothing and says so.
     */
    fun confirmBotDuplicate(prefill: BotDuplicatePrefill, title: String) {
        val session = rosterWriteSession ?: return
        if (isDuplicating) return
        // Localized through the Context overload: this runs from a callback,
        // not composition, and the string is captured before the coroutine.
        val refusedNotice = rosterContext.localizedString(
            "Hermes refused this name. It may already exist on the host.",
        )
        val slug = BotDuplicate.slug(title) ?: return
        isDuplicating = true
        rosterNotice = null
        rosterScope.launch {
            try {
                val reply = session.call(
                    HermesProfileCalls.createRequest(
                        HermesNewProfile(
                            name = slug,
                            description = prefill.role?.trim()?.takeIf { it.isNotEmpty() },
                            cloneFrom = prefill.cloneFrom,
                            sharesCredentials = true,
                        ),
                    ),
                )
                if (BotRosterActions.createOutcome(reply) != BotCreateOutcome.Created) {
                    rosterNotice = refusedNotice
                    return@launch
                }
                if (prefill.appearance.isNotEmpty()) {
                    // The copy's face (iOS `configureLook`): a look write that did not land
                    // leaves the created bot in place, so its outcome is not named here.
                    runCatching {
                        session.call(
                            HermesProfileCalls.configureRequest(
                                BotRosterActions.setLook(slug, prefill.appearance, title).changes,
                            ),
                        )
                    }
                }
                duplicatingBot = null
                viewModel.refreshProfiles()
            } catch (error: Exception) {
                rosterNotice = error.message ?: refusedNotice
            } finally {
                isDuplicating = false
            }
        }
    }
    // The `/api/models` + `/api/providers` catalog the Default Model sheet groups; a failed
    // read leaves the shared picker's empty state, as iOS shows when `configuredModelOptions`
    // cannot be read (`BotProfileEditor.load`).
    val botModelCatalog: suspend () -> BotModelCatalog = remember(loggedIn.server) {
        {
            val panels = container.panelsRepository(loggedIn.server)
            runCatching {
                BotModelCatalog(
                    models = panels.models().flattenedModels,
                    providers = panels.providers().providers.orEmpty(),
                )
            }.getOrElse { BotModelCatalog() }
        }
    }
    val context = LocalContext.current
    val latestContext by rememberUpdatedState(context)
    val latestOnOpenChat by rememberUpdatedState(onOpenChat)
    val latestOnOpenVoiceChat by rememberUpdatedState(onOpenVoiceChat)
    val latestOnOpenSharedDraft by rememberUpdatedState(onOpenSharedDraft)
    val profileShortcutPublisher = remember(context) { ProfileShortcutPublisher(context) }
    val configuration = LocalConfiguration.current
    val usesCompactFloatingAction = configuration.fontScale >= 1.3f ||
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val primaryActionTintColor = remember(state.tintPrimaryActionsWithThemeColor, headerLogoColorHex, state.isMutating) {
        if (primaryActionTintApplies(state.tintPrimaryActionsWithThemeColor, !state.isMutating)) {
            hermexColorFromHex(headerLogoColorHex)
        } else {
            null
        }
    }

    BackHandler(enabled = searchExpanded) {
        viewModel.clearSearch()
        searchExpanded = false
    }
    BackHandler(enabled = viewingAllScheduledSessions) {
        viewingAllScheduledSessions = false
        scheduledSessionsQuery = ""
    }
    // iOS #498: turning the gate off closes a Bots screen that is already open.
    LaunchedEffect(state.botModeEnabled) {
        if (!state.botModeEnabled) showsBots = false
    }
    BackHandler(enabled = BotModeGate.showsBotsInbox(state.botModeEnabled, showsBots) && !showingBotConnection) {
        showsBots = false
    }

    // Navigation keeps this ViewModel alive while chat is on top. Refresh each time
    // the sessions destination re-enters composition so newly changed chats appear.
    LaunchedEffect(viewModel) {
        viewModel.refreshAllOnVisible()
    }
    // The host's socket announces session and project changes (#1885, iOS
    // `followsHermesChanges`): follow them while the list is in front, and refresh once on
    // return to the foreground since events were missed while it was away.
    val lifecycleOwner = LocalLifecycleOwner.current
    val hostChangeFeed = remember(loggedIn.server) { container.hermesChangeFeed(loggedIn.server) }
    LaunchedEffect(hostChangeFeed, lifecycleOwner) {
        val feed = hostChangeFeed ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            feed.changes(setOf("sessions.changed", "projects.changed")).collect { event ->
                viewModel.onHermesHostChange(event)
            }
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SessionListEvent.OpenSession -> when (event.destination) {
                    SessionOpenDestination.Chat -> latestOnOpenChat(event.sessionId, event.startingFolder)
                    SessionOpenDestination.VoiceChat -> latestOnOpenVoiceChat(event.sessionId, event.startingFolder)
                    SessionOpenDestination.SharedDraft -> latestOnOpenSharedDraft(event.sessionId, event.startingFolder)
                }
                is SessionListEvent.ExportReady -> {
                    shareSessionExport(latestContext, event.file)
                        .onFailure { error ->
                            viewModel.reportActionError(error.message ?: "Could not share session export.")
                        }
                }
                is SessionListEvent.MarkAllReadDone -> {
                    val message = latestContext.localizedPluralString("Marked %lld chats as read", event.count)
                    Toast.makeText(latestContext.applicationContext, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(initialArchived) {
        if (initialArchived && !state.showArchived) {
            viewModel.toggleArchived()
        }
    }
    LaunchedEffect(state.profileOptions, state.isLoadingProfiles) {
        if (!state.isLoadingProfiles) {
            profileShortcutPublisher.publish(state.profileOptions)
        }
    }
    val copySessionTitle: (SessionSummary) -> Unit = { session ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Hermex session title", session.displayTitle))
    }
    val copySessionDeepLink: (SessionSummary) -> Unit = { session ->
        ShortcutDestination.sessionUri(session.sessionId)?.let { deepLink ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Hermex session deeplink", deepLink))
        }
    }
    val sessionRowContent: @Composable (SessionSummary, String) -> Unit = { session, rowKey ->
        SessionRow(
            session = session,
            projects = state.projects,
            isMutating = state.isMutating,
            isViewingCachedData = state.isViewingCachedData,
            showsMessageCount = state.sessionRowDisplaySettings.showMessageCount,
            showsWorkspace = state.sessionRowDisplaySettings.showWorkspace,
            selected = selectedSessionId != null && selectedSessionId == session.sessionId,
            actionsExpanded = expandedActionsFor == rowKey,
            onOpen = { viewModel.openSession(session) },
            isUnread = state.isUnread(session),
            attentionState = state.attentionStateFor(session),
            canToggleUnread = state.canToggleUnread(session),
            searchExcerpt = state.searchExcerpt(session, state.searchQuery),
            onToggleUnread = { viewModel.toggleUnread(session) },
            onToggleActions = {
                expandedActionsFor = if (expandedActionsFor == rowKey) null else rowKey
            },
            onPin = { viewModel.togglePin(session) },
            onArchive = { viewModel.toggleArchive(session) },
            onCopyTitle = { copySessionTitle(session) },
            onCopyDeepLink = { copySessionDeepLink(session) },
            onRename = { viewModel.requestRename(session) },
            onDelete = { viewModel.requestDelete(session) },
            onBranch = { viewModel.requestBranch(session) },
            onDuplicate = { viewModel.duplicate(session) },
            onMove = { projectId -> viewModel.move(session, projectId) },
            onExport = { format -> viewModel.exportSession(session, format) },
        )
    }

    LaunchedEffect(shortcutKey, shortcutAction, shortcutProfile, shortcutConsumed) {
        if (!shortcutConsumed && shortcutAction == ShortcutDestination.ShareAction) {
            shortcutConsumed = true
            val draft = container.sharedDraftStore.loadPendingDraft(removeAfterLoad = false)
            if (draft != null) {
                pendingShareDraft = draft
                viewModel.refreshBotChats()
                viewModel.refreshBotRooms()
            }
        } else if (!shortcutConsumed && shortcutAction != null && pendingShortcutAction == null) {
            pendingShortcutAction = shortcutAction
        }
    }

    if (BotModeGate.showsBotsInbox(state.botModeEnabled, showsBots)) {
        // The canonical chats live on the gateway roster, not the REST rows: read them when the
        // Bots screen opens, as iOS does when its inbox appears (`BotInbox.open`). The live
        // statuses ride beside them (#566, iOS `startLiveStatusRead`), and the poll ends with
        // the screen.
        LaunchedEffect(Unit) {
            viewModel.refreshBotChats()
            viewModel.refreshBotLiveStatuses()
        }
        DisposableEffect(Unit) {
            onDispose {
                viewModel.stopBotLiveStatuses()
                viewModel.stopBotReconnect()
            }
        }
        val roster = BotRoster.fromProfiles(state.profileOptions)
        // The roster's Desktop faces (#295): read once per roster/open, then again when rows move.
        // The source is null on a webui, which has no `/api/ws` gateway to carry the read.
        LaunchedEffect(showsBots, state.profileOptions, avatarSource) {
            val source = avatarSource ?: return@LaunchedEffect
            avatarStore.refresh(loggedIn.server.toString(), roster, source)
        }
        if (showingBotConnection) {
            BotConnectionRoute(
                server = loggedIn.server,
                authRepository = container.authRepository,
                isServerSignIn = loggedIn.account.kind == com.uzairansar.hermex.core.model.ServerKind.Dashboard,
                onDone = { showingBotConnection = false },
                onSaved = {
                    // The saved sign-in makes the next roster read connect at once (iOS `inbox.signInSaved()`).
                    viewModel.refreshBotChats()
                    viewModel.refreshProfiles()
                },
            )
        } else BotsPreviewScreen(
            bots = roster,
            avatars = rosterAvatars,
            isLoading = state.isLoadingProfiles,
            error = state.profileError,
            link = state.botLink,
            routeAdvice = state.botRouteAdvice,
            needsSignIn = state.botNeedsSignIn,
            needsAddress = state.botNeedsAddress,
            isReconnecting = state.botIsReconnecting,
            onReconnect = viewModel::reconnectBots,
            onUpdateSignIn = { showingBotConnection = true },
            messageHits = state.botMessageHits,
            isSearchingMessages = state.isSearchingBotMessages,
            messageSearchError = state.botMessageSearchError,
            roomMessageHits = state.botRoomMessageHits,
            isSearchingRoomMessages = state.isSearchingRoomMessages,
            roomMessageSearchError = state.botRoomMessageSearchError,
            onSearchMessages = viewModel::searchBotMessages,
            onBack = {
                editingBotSeed = null
                showsBots = false
            },
            onOpenBot = viewModel::openBotChat,
            // Group rooms are the roster's second half (#225): the host's `groups.list` answer,
            // drawn in the unfiled block and the pinned tiles like iOS; the pin/hide marks are
            // phone-local (`BotRoomOrganizeStore`) and persist per server.
            rooms = state.botRooms,
            onOpenRoom = { room -> onOpenRoom(room.id) },
            // "New Group Chat" (iOS `BotsInboxView.swift:300-315`, #390): the host's capabilities
            // must offer `groups.create`, and one create attempt dials the room socket itself.
            canCreateRoom = state.botRoomCapabilities.enabled &&
                state.botRoomCapabilities.methods.contains(HermesMethod.GroupsCreate),
            roomHostFactory = {
                val server = (authState as? AuthState.LoggedIn)?.server
                server?.let { container.botRoomHost(it) }
            },
            onRoomCreated = { room -> onOpenRoom(room.id) },
            onRoomsReconciled = viewModel::reconcileBotRooms,
            roomFlags = state.botRoomFlags,
            onRoomPinnedChange = viewModel::setBotRoomPinned,
            onRoomHiddenChange = viewModel::setBotRoomHidden,
            sectionOrder = state.botSectionOrder,
            onSectionOrderChange = { ids ->
                if (ids.isEmpty()) {
                    viewModel.resetBotSectionOrder()
                } else {
                    viewModel.setBotSectionOrder(ids)
                }
            },
            seen = state.botSeen,
            liveStatuses = state.botLiveStatuses,
            liveStatusesAreStale = state.botLiveStatusesStale,
            returnedFrom = state.returnedFromBotId,
            onBotReturn = viewModel::noteBotReturn,
            canEditBots = canEditBots && editingBotSeed == null,
            // The roster row is a BotSummary (a look); the editor addresses the Profile, so its
            // look block and revision come from the same REST row the roster was drawn from.
            onEditBot = { bot ->
                state.profileOptions.firstOrNull { it.name == bot.id }
                    ?.let(BotProfileSeed::from)
                    ?.let { seed -> editingBotSeed = seed }
            },
            rowActions = BotRowActionCallbacks(
                onWrite = ::performRosterWrite,
                onDeleteRequest = ::performRosterDelete,
                pending = pendingRosterWrites,
            ),
            // S4 carries the REST delete, so the menu offers it wherever a bot may be edited;
            // `BotRosterActions.mayDelete` still hides it for the built-in "default" Profile.
            deleteAvailable = canEditBots,
            notice = rosterNotice,
            duplicateSource = duplicatingBot,
            onDuplicateSheetOpen = { bot -> duplicatingBot = bot },
            onDuplicateSheetDismiss = {
                if (!isDuplicating) duplicatingBot = null
            },
            onDuplicateConfirm = { prefill, title -> confirmBotDuplicate(prefill, title) },
            isDuplicating = isDuplicating,
            onOpenConnection = { showingBotConnection = true },
            onNewBot = if (rosterWriteSession != null) {
                { creatingNewBot = true }
            } else {
                null
            },
        )
    } else if (viewingAllScheduledSessions) {
        ScheduledSessionsScreen(
            state = state,
            query = scheduledSessionsQuery,
            onQueryChange = {
                scheduledSessionsQuery = SavedStatePolicy.boundedInput(
                    it,
                    SavedStatePolicy.MaximumSearchCharacters,
                )
            },
            onBack = {
                viewingAllScheduledSessions = false
                scheduledSessionsQuery = ""
            },
            onRefresh = viewModel::refreshAll,
            onUndoArchive = viewModel::undoArchive,
            onLoadMoreScheduled = viewModel::loadMoreScheduledSessions,
            sessionRowContent = sessionRowContent,
        )
    } else Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        PullToRefreshBox(
            isRefreshing = state.isLoading,
            onRefresh = viewModel::refreshAll,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .testTag("session_list"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 18.dp,
                    bottom = 108.dp,
                ),
            ) {
                item {
                    SessionsHeader(
                        avatarInitials = loggedIn.account.initials.ifBlank { "MU" },
                        avatarColorHex = headerLogoColorHex,
                        servers = serverSwitcherModel,
                        query = state.searchQuery,
                        searchExpanded = searchExpanded,
                        onSearchExpandedChange = { searchExpanded = it },
                        onQueryChange = viewModel::updateSearchQuery,
                        onSearch = viewModel::searchNow,
                        onClear = viewModel::clearSearch,
                        onSettings = onOpenSettings,
                        onSwitchServer = { id ->
                            serverSwitchScope.launch {
                                runSuspendCatching { container.authRepository.activate(id) }
                            }
                        },
                        onAddServer = onAddServer,
                        onManageServers = onOpenSettings,
                    )
                }
                if (state.botModeEnabled && !state.showArchived) {
                    item(key = "bots_switch") {
                        SessionsBotsSwitch(
                            showsBots = showsBots,
                            onShowsBotsChange = { showsBots = it },
                        )
                    }
                }
                if (!state.isViewingCachedData && state.providerMissing) {
                    item(key = "provider_missing_banner") {
                        ProviderMissingBanner(onAddAPIKey = { showingApiKeys = true })
                    }
                }
                if (!state.showArchived && !searchExpanded) {
                    pushUpdateOffer?.let { offer ->
                        item(key = "push_update_card") {
                            HermesPushUpdateCard(
                                offer = offer,
                                onOpen = onOpenNotificationSettings,
                                onDismiss = { pushUpdateController?.dismiss() },
                            )
                        }
                    }
                }
                if (state.showArchived) {
                    item {
                        ArchivedModeRow(
                            count = state.visibleSessions.size,
                            onClose = viewModel::toggleArchived,
                        )
                    }
                } else {
                    if (!searchExpanded) {
                        item {
                            UtilityRows(
                                settings = state.mainPageDisplaySettings,
                                onOpenPanel = onOpenPanel,
                                onOpenKanban = onOpenKanban,
                            )
                        }
                        if (state.mainPageDisplaySettings.showActiveProfile && !state.isSingleProfileMode) {
                            item {
                                ActiveProfileSection(
                                    state = state,
                                    expanded = profilesExpanded,
                                    onToggleExpanded = { profilesExpanded = !profilesExpanded },
                                    onSelectProfile = viewModel::switchProfile,
                                    onShowAllProfiles = viewModel::showAllHermesProfiles,
                                )
                            }
                        }
                        if (state.mainPageDisplaySettings.showProjects) {
                            item {
                                ProjectSection(
                                projects = state.projects,
                                sessions = state.sessions,
                                selectedProjectId = state.selectedProjectId,
                                expanded = projectsExpanded,
                                isMutating = state.isMutating,
                                isViewingCachedData = state.isViewingCachedData,
                                onToggleExpanded = { projectsExpanded = !projectsExpanded },
                                onSelectProject = viewModel::selectProject,
                                onAddProject = {
                                    viewModel.beginCreateProject()
                                    isCreatingProject = true
                                },
                                onRenameProject = viewModel::requestRenameProject,
                                onDeleteProject = viewModel::requestDeleteProject,
                                )
                            }
                        }
                    }
                }
                item {
                    StatusStack(state = state)
                }
                if (state.isHermesHost && !state.showArchived) {
                    item(key = "session_status_filters") {
                        HermesStatusFilterBar(
                            state = state,
                            onSelectFilter = viewModel::selectStatusFilter,
                            onMarkAllRead = viewModel::markAllRead,
                        )
                    }
                }
                if (state.isLoading && state.sessions.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(top = 30.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        }
                    }
                } else {
                    val scheduledGroups = state.scheduledSessionGroups
                    val needsYouSessions = if (state.showArchived) emptyList() else scheduledGroups.needsYou
                    if (needsYouSessions.isNotEmpty()) {
                        item(key = "needs_you_header") {
                            NeedsYouHeader(count = needsYouSessions.size)
                        }
                        itemsIndexed(
                            items = needsYouSessions,
                            key = { index, session -> "needs_you:${session.stableId}:$index" },
                        ) { index, session ->
                            sessionRowContent(session, "needs_you:${session.stableId}:$index")
                        }
                    }
                    val searchIsActive = state.searchQuery.trim().isNotEmpty()
                    val showsScheduledDisclosure = !state.showArchived &&
                        scheduledGroups.showsDisclosure(searchIsActive)
                    val scheduledIsExpanded = searchIsActive || scheduledSessionsExpanded
                    val scheduledRows = if (searchIsActive) {
                        scheduledGroups.scheduled
                    } else {
                        scheduledGroups.scheduledPreview
                    }
                    if (showsScheduledDisclosure) {
                        item(key = "scheduled_sessions_disclosure") {
                            ScheduledSessionsDisclosureHeader(
                                count = scheduledGroups.totalScheduledCount,
                                expanded = scheduledIsExpanded,
                                searchIsActive = searchIsActive,
                                onToggle = { scheduledSessionsExpanded = !scheduledSessionsExpanded },
                            )
                        }
                        if (scheduledIsExpanded) {
                            itemsIndexed(
                                items = scheduledRows,
                                key = { index, session -> "scheduled:${session.stableId}:$index" },
                            ) { index, session ->
                                sessionRowContent(session, "scheduled:${session.stableId}:$index")
                            }
                            if (!searchIsActive && scheduledGroups.hasAdditionalScheduledSessions) {
                                item(key = "scheduled_sessions_view_all") {
                                    ScheduledSessionsViewAllRow(
                                        onClick = {
                                            scheduledSessionsQuery = ""
                                            viewingAllScheduledSessions = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (!state.showArchived && !searchExpanded) {
                        item(key = "sessions_heading") {
                            Text(
                                stringResource(R.string.sessions_title),
                                modifier = Modifier.padding(start = 8.dp, top = 22.dp, bottom = 10.dp),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    val ordinarySessions = if (state.showArchived) state.visibleSessions else scheduledGroups.ordinary
                    if (ordinarySessions.isEmpty()) {
                        if (!showsScheduledDisclosure || scheduledGroups.scheduled.isEmpty()) {
                            item { EmptySessionsRow(state) }
                        }
                    } else {
                        itemsIndexed(
                            items = ordinarySessions,
                            key = { index, session -> "ordinary:${session.stableId}:$index" },
                        ) { index, session ->
                            sessionRowContent(session, "ordinary:${session.stableId}:$index")
                        }
                    }
                    if (state.isHermesHost && state.hasMoreSessions && !searchIsActive) {
                        item(key = "load_more_sessions") {
                            LoadMoreRow(
                                enabled = !state.isLoadingMoreSessions,
                                autoLoad = state.statusFilter == HermesSessionStatusFilter.All,
                                onLoadMore = viewModel::loadMoreSessions,
                            )
                        }
                    }
                }
            }
        }

        if (!searchExpanded) {
            NewChatFloatingButton(
                onClick = { viewModel.createSession() },
                enabled = !state.isMutating,
                tintColor = primaryActionTintColor,
                compact = usesCompactFloatingAction,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 24.dp, bottom = 22.dp),
            )
        }
        // The archive's Undo sits at the list's bottom edge, clear of the New Chat pill
        // (iOS shows the toast on the screen its row was swiped on).
        ArchiveUndoToast(
            undo = state.archiveUndo,
            onUndo = viewModel::undoArchive,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 88.dp),
        )
    }

    SessionDialogs(state, viewModel, onOpenChat)
    if (showingApiKeys) {
        val apiKeysModel = remember(loggedIn.server, state.activeProfileName) {
            APIKeysModel(container.environmentClient(loggedIn.server), state.activeProfileName)
        }
        ModalBottomSheet(
            onDismissRequest = {
                showingApiKeys = false
                viewModel.readHermesSetup()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            APIKeysRoute(
                model = apiKeysModel,
                onBack = {
                    showingApiKeys = false
                    viewModel.readHermesSetup()
                },
            )
        }
    }
    pendingShareDraft?.let { draft ->
        ShareDestinationSheet(
            draft = draft,
            sessions = ShareDestinationPolicy.eligibleSessions(state.sessions),
            bots = BotRoster.fromProfiles(state.profileOptions),
            rooms = state.botRooms,
            roomCapabilities = state.botRoomCapabilities,
            onCancel = { pendingShareDraft = null },
            onPick = { destination ->
                when (destination) {
                    ShareDestination.NewSession -> {
                        pendingShareDraft = null
                        viewModel.createSession(destination = SessionOpenDestination.SharedDraft)
                    }
                    is ShareDestination.Session -> {
                        pendingShareDraft = null
                        viewModel.openSession(destination.session, destination = SessionOpenDestination.SharedDraft)
                    }
                    is ShareDestination.BotChat -> {
                        pendingShareDraft = null
                        viewModel.openBotChat(destination.bot, destination = SessionOpenDestination.SharedDraft)
                    }
                    is ShareDestination.Room -> {
                        if (!ShareDestinationPolicy.roomsTakeShare(draft.attachments.isNotEmpty())) {
                            return@ShareDestinationSheet
                        }
                        val text = ShareDestinationPolicy.roomText(draft.text)
                        container.sharedDraftStore.loadPendingDraft(removeAfterLoad = true)
                        pendingShareDraft = null
                        onOpenRoomWithDraft(destination.room.id, text)
                    }
                }
            },
        )
    }
    pendingShortcutAction?.let { action ->
        val isVoice = action == ShortcutDestination.NewVoiceSessionAction
        val isProfile = action == ShortcutDestination.NewProfileSessionAction
        AlertDialog(
            onDismissRequest = {
                pendingShortcutAction = null
                shortcutConsumed = true
            },
            title = { Text(if (isVoice) localizedString("Voice input") else localizedString("New Chat")) },
            text = {
                Text(if (isVoice) localizedString("Voice input") else localizedString("New Chat"))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingShortcutAction = null
                        shortcutConsumed = true
                        when {
                            isVoice -> viewModel.createSession(destination = SessionOpenDestination.VoiceChat)
                            isProfile -> viewModel.createSession(profile = shortcutProfile)
                            else -> viewModel.createSession()
                        }
                    },
                ) { Text(localizedString("Continue")) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingShortcutAction = null
                        shortcutConsumed = true
                    },
                ) { Text(localizedString("Cancel")) }
            },
        )
    }
    if (isCreatingProject) {
        AlertDialog(
            onDismissRequest = {
                isCreatingProject = false
                viewModel.dismissCreateProject()
            },
            title = { Text(localizedString("New Project")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    OutlinedTextField(
                        value = state.newProjectName,
                        onValueChange = viewModel::updateNewProjectName,
                        label = { Text(localizedString("Project name")) },
                        singleLine = true,
                    )
                    ProjectColorPicker(
                        selectedColorHex = state.newProjectColor,
                        onColorSelected = viewModel::updateNewProjectColor,
                        enabled = !state.isMutating,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.createProject()
                        isCreatingProject = false
                    },
                    enabled = state.newProjectName.isNotBlank() && !state.isMutating,
                ) {
                    Text(localizedString("Create"))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        isCreatingProject = false
                        viewModel.dismissCreateProject()
                    },
                ) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
    // The persona editor (iOS `BotProfileEditorView`, pushed from the roster's Edit):
    // `profiles.describe` on open, `profiles.configure` on Save, and a fresh socket per opening
    // so an editor nobody is looking at never holds the host.
    if (creatingNewBot || duplicatingBot != null) {
        val session = rosterWriteSession
        if (session != null) {
            val source = duplicatingBot
            val creator = remember(session, creatingNewBot, source?.id) {
                BotCreator(
                    roster = BotRoster.fromProfiles(state.profileOptions),
                    source = source,
                    wire = session,
                    onCreated = {
                        // The new Profile and its canonical chat are on the host now: re-read
                        // the roster, the canonical chats and rooms as iOS's inbox does on open.
                        viewModel.refreshProfiles()
                        viewModel.refreshBotChats()
                        viewModel.refreshBotRooms()
                    },
                )
            }
            BotCreateSheet(
                creator = creator,
                loadModelCatalog = botModelCatalog,
                onDismiss = {
                    if (creator.ui.value.phase != BotCreatePhase.Creating) {
                        creatingNewBot = false
                        duplicatingBot = null
                    }
                },
            )
        } else {
            LaunchedEffect(Unit) {
                creatingNewBot = false
                duplicatingBot = null
            }
        }
    }
    val editingSeed = editingBotSeed
    if (editingSeed != null) {
        val editorSession = remember(editingSeed) { container.botProfileEditor(loggedIn.server) }
        if (editorSession != null) {
            DisposableEffect(editorSession) {
                onDispose { editorSession.close() }
            }
            val editorState = rememberBotProfileEditorState(editingSeed, editorSession)
            // One editor carries identity, persona and model, as iOS does: the Model row's picker
            // is the #155 sheet, and it needs the roster row (a `BotSummary`) the seed came from.
            val editingModelBot = state.profileOptions
                .firstOrNull { it.name == editingSeed.name }
                ?.let(BotRoster::fromProfile)
            val savedScope = rememberCoroutineScope()
            BotProfileEditorSheet(
                state = editorState,
                loadCatalog = botModelCatalog,
                onEditModel = editingModelBot?.let { bot -> { editingBotModelId = bot.id } },
                onDismiss = {
                    // A saved section changed what the roster shows: re-read it once the sheet
                    // is gone (iOS rebuilds the inbox from its `onSaved` revision).
                    if (editorState.savedSomething()) viewModel.refreshProfiles()
                    editingBotSeed = null
                    editingBotModelId = null
                },
            )
            if (editingModelBot != null && editingBotModelId == editingModelBot.id) {
                // The Default Model sheet (iOS `modelPicker`, `BotProfileEditorView.swift:288-301`),
                // with its own socket: `profiles.describe` on open, `profiles.configure` on Save.
                val modelGateway = remember(editingModelBot.id, loggedIn.server) {
                    container.botModelRepository(loggedIn.server)
                }
                DisposableEffect(modelGateway) {
                    onDispose { modelGateway.close() }
                }
                val modelEditor = remember(editingModelBot.id, modelGateway) {
                    BotModelEditor(editingModelBot, modelGateway)
                }
                val modelCatalog by produceState(BotModelCatalog(), editingModelBot.id) {
                    value = botModelCatalog()
                }
                BotModelSheet(
                    bot = editingModelBot,
                    editor = modelEditor,
                    models = modelCatalog.models,
                    providers = modelCatalog.providers,
                    onDismiss = { editingBotModelId = null },
                    onSaved = {
                        // The row prints what `profiles.describe` answered, so re-read it here
                        // instead of closing the editor the user is still editing in — but never
                        // over unsaved persona edits, as iOS refuses to reload a dirty editor
                        // (`BotProfileEditorView.swift:61-64`).
                        viewModel.refreshProfiles()
                        if (!editorState.ui.value.isDirty) {
                            savedScope.launch { editorState.load() }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ScheduledSessionsDisclosureHeader(
    count: Int,
    expanded: Boolean,
    searchIsActive: Boolean,
    onToggle: () -> Unit,
) {
    val accessibilityLabel = when {
        searchIsActive -> localizedString("Scheduled sessions")
        expanded -> localizedString("Collapse scheduled sessions")
        else -> localizedString("Expand scheduled sessions")
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (searchIsActive) 16.dp else 12.dp)
            .clip(HermexCardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .clickable(enabled = !searchIsActive, onClick = onToggle)
            .semantics { contentDescription = accessibilityLabel }
            .testTag("scheduled_sessions_disclosure")
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_lucide_calendar_clock),
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
            modifier = Modifier.size(20.dp),
        )
        Text(
            localizedString("Scheduled sessions"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
        if (!searchIsActive) {
            Image(
                painter = painterResource(R.drawable.ic_hermex_chevron_down),
                contentDescription = null,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
            )
        }
    }
}

@Composable
private fun ScheduledSessionsViewAllRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("scheduled_sessions_view_all")
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_search),
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(18.dp),
        )
        Text(
            localizedString("View all"),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Image(
            painter = painterResource(R.drawable.ic_hermex_chevron_right),
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * The Hermes host list's "Load more" row (iOS `HermesSessionListView.swift:774-786` and
 * `SessionListComponents.swift:1316-1323`): tapping reads the next page; appearing in view
 * starts that read too, and a running page disables the row until it lands.
 */
@Composable
private fun LoadMoreRow(
    enabled: Boolean,
    onLoadMore: () -> Unit,
    autoLoad: Boolean = true,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    // A status filter never fetches on its own; the row stays, and a tap loads (iOS #1767).
    LaunchedEffect(autoLoad) {
        if (autoLoad && enabled) currentOnLoadMore()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = currentOnLoadMore)
            .testTag("load_more")
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            localizedString("Load more"),
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            },
        )
    }
}

/**
 * The rows waiting on the user, under a "Needs you" header with their count
 * (iOS `NeedsYouSessionsSection`, `SessionListComponents.swift:1234`).
 */
@Composable
private fun NeedsYouHeader(count: Int) {
    val label = localizedString("Needs you")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = label
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.secondary,
        )
        Spacer(Modifier.weight(1f))
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}

/** The iOS asset tint for the row's attention badge (`AttentionApproval` and friends). */
@Composable
private fun attentionTint(state: SessionRowAttentionState): Color {
    val dark = isSystemInDarkTheme()
    return when (state) {
        SessionRowAttentionState.Approval ->
            if (dark) HermexColors.AttentionApprovalDark else HermexColors.AttentionApprovalLight
        SessionRowAttentionState.Input ->
            if (dark) HermexColors.AttentionInputDark else HermexColors.AttentionInputLight
        SessionRowAttentionState.Working ->
            if (dark) HermexColors.AttentionWorkingDark else HermexColors.AttentionWorkingLight
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduledSessionsScreen(
    state: SessionListUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onUndoArchive: () -> Unit,
    onLoadMoreScheduled: () -> Unit,
    sessionRowContent: @Composable (SessionSummary, String) -> Unit,
) {
    val sessions = state.scheduledSessions(query)
    PullToRefreshBox(
        isRefreshing = state.isLoading,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 18.dp,
                bottom = 36.dp,
            ),
        ) {
            item(key = "scheduled_sessions_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HermexIconButton(
                        label = localizedString("Back"),
                        symbol = "<",
                        onClick = onBack,
                        tonalContainerColor = Color.Transparent,
                    )
                    Text(
                        localizedString("Scheduled sessions"),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        sessions.size.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item(key = "scheduled_sessions_search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    label = { Text(stringResource(R.string.search_sessions)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 10.dp)
                        .testTag("scheduled_sessions_search_field"),
                )
            }
            if (state.isLoading && sessions.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(top = 30.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                }
            } else if (sessions.isEmpty()) {
                item { EmptySessionsRow() }
            } else {
                itemsIndexed(
                    items = sessions,
                    key = { index, session -> "scheduled-all:${session.stableId}:$index" },
                ) { index, session ->
                    sessionRowContent(session, "scheduled-all:${session.stableId}:$index")
                }
            }
            if (state.isHermesHost && state.hasMoreScheduledSessions && query.trim().isEmpty()) {
                item(key = "scheduled_load_more") {
                    LoadMoreRow(
                        enabled = !state.isLoadingMoreScheduledSessions,
                        onLoadMore = onLoadMoreScheduled,
                    )
                }
            }
        }
        ArchiveUndoToast(
            undo = state.archiveUndo,
            onUndo = onUndoArchive,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        )
    }
}

/**
 * iOS #498's Sessions/Bots switch. Shown only while the Bot Mode switch is on (default-on since
 * #566 S8 / #614; the Settings toggle turns it off); picking Bots swaps the session list for the
 * Bots roster, and picking Sessions comes back.
 */
@Composable
private fun SessionsBotsSwitch(
    showsBots: Boolean,
    onShowsBotsChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .testTag("sessions_bots_switch"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = !showsBots,
            onClick = { onShowsBotsChange(false) },
            label = { Text(localizedString("Sessions")) },
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = showsBots,
            onClick = { onShowsBotsChange(true) },
            label = { Text(localizedString("Bots")) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SessionsHeader(
    avatarInitials: String,
    avatarColorHex: String,
    servers: HomeServerSwitcherModel,
    query: String,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onSwitchServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onManageServers: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(if (searchExpanded) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!searchExpanded) {
            HermesHeaderLogo(
                modifier = Modifier
                    .width(160.dp)
                    .height(46.dp),
                tint = hermexColorFromHex(avatarColorHex) ?: HermexColors.HeaderGold,
            )
            Spacer(Modifier.weight(1f))
        }
        SessionSearchChrome(
            query = query,
            avatarInitials = avatarInitials,
            avatarColorHex = avatarColorHex,
            servers = servers,
            expanded = searchExpanded,
            onExpandedChange = onSearchExpandedChange,
            onQueryChange = onQueryChange,
            onSearch = onSearch,
            onClear = onClear,
            onSettings = onSettings,
            onSwitchServer = onSwitchServer,
            onAddServer = onAddServer,
            onManageServers = onManageServers,
            modifier = if (searchExpanded) Modifier.weight(1f) else Modifier,
        )
    }
}

@Composable
private fun SessionSearchChrome(
    query: String,
    avatarInitials: String,
    avatarColorHex: String,
    servers: HomeServerSwitcherModel,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
    onSwitchServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onManageServers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var switcherExpanded by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded) {
        if (expanded) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    Row(
        modifier = modifier
            .height(48.dp)
            .then(if (expanded) Modifier.fillMaxWidth() else Modifier.width(96.dp))
            .hermexGlass(shape = CircleShape, castsShadow = false)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (expanded) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isBlank()) {
                    Text(
                        stringResource(R.string.search_sessions),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("session_search_field"),
                )
            }
            if (query.isNotBlank()) {
                HermexIconButton(localizedString("Clear"), "x", onClear, tonalContainerColor = Color.Transparent)
            }
        } else {
            HermexIconButton(
                label = stringResource(R.string.search_sessions),
                symbol = "⌕",
                onClick = { onExpandedChange(true) },
                tonalContainerColor = Color.Transparent,
            )
        }
        Box {
            HermexIconButton(
                label = if (expanded) stringResource(R.string.close_search) else stringResource(R.string.settings_title),
                symbol = if (expanded) "x" else avatarInitials,
                onClick = {
                    if (expanded) {
                        keyboardController?.hide()
                        onClear()
                        onExpandedChange(false)
                    } else {
                        onSettings()
                    }
                },
                filled = !expanded,
                filledContainerColor = hermexColorFromHex(avatarColorHex) ?: HermexColors.HeaderGold,
                filledContentColor = Color.Black,
                tonalContainerColor = Color.Transparent,
                onLongClick = if (expanded) null else ({ switcherExpanded = true }),
                onLongClickLabel = if (expanded) null else localizedString("Switch"),
            )
            if (!expanded) {
                DropdownMenu(
                    expanded = switcherExpanded,
                    onDismissRequest = { switcherExpanded = false },
                ) {
                    HomeServerSwitcherMenu(
                        model = servers,
                        onSwitchServer = { id ->
                            switcherExpanded = false
                            onSwitchServer(id)
                        },
                        onAddServer = {
                            switcherExpanded = false
                            onAddServer()
                        },
                        onManageServers = {
                            switcherExpanded = false
                            onManageServers()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun NewChatFloatingButton(
    onClick: () -> Unit,
    enabled: Boolean,
    tintColor: Color?,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .height(58.dp)
            .then(if (compact) Modifier.width(58.dp) else Modifier)
            .clip(CircleShape)
            .background(hermexPrimaryActionContainerColor(enabled, tintColor)),
        shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(contentColor = hermexPrimaryActionContentColor(enabled, tintColor)),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = if (compact) 0.dp else 22.dp,
            vertical = 0.dp,
        ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_hermex_square_and_pencil),
                contentDescription = if (compact) stringResource(R.string.new_chat) else null,
                modifier = Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(hermexPrimaryActionContentColor(enabled, tintColor)),
            )
            if (!compact) {
                Text(localizedString("Chat"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * "Archived · Undo" after the server confirms an archive (iOS `showArchiveUndoToast` and
 * `ActionToastView`, `SessionListView.swift:1341-1358`): a glass capsule with the archive
 * glyph, the message and one action. [SessionArchiveUndoWindow] keeps it for its four
 * seconds; VoiceOver reads the session's name before the message, as iOS's label does.
 */
@Composable
private fun ArchiveUndoToast(
    undo: SessionArchiveUndo?,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (undo == null) return
    val message = localizedString("Archived")
    val label = localizedStringFormat("%@, %@", undo.session.displayTitle, message)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .hermexGlass(shape = HermexPillShape)
            .testTag("archive_undo_toast")
            .padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_archive_box),
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(20.dp),
        )
        Text(
            message,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 9.dp)
                .semantics { contentDescription = label },
        )
        TextButton(
            onClick = onUndo,
            modifier = Modifier.heightIn(min = 44.dp).testTag("archive_undo_action"),
        ) {
            Text(
                localizedString("Undo"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun UtilityRows(
    settings: com.uzairansar.hermex.data.preferences.MainPageDisplaySettings,
    onOpenPanel: (String) -> Unit,
    onOpenKanban: () -> Unit,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val rows = buildList {
            if (settings.showTasks) add(UtilityDestination(R.string.nav_tasks, R.drawable.ic_lucide_calendar_clock) { onOpenPanel("tasks") })
            if (settings.showKanban) add(UtilityDestination(R.string.nav_kanban, R.drawable.ic_lucide_columns_3, onOpenKanban))
            if (settings.showSkills) add(UtilityDestination(R.string.nav_skills, R.drawable.ic_lucide_hammer) { onOpenPanel("skills") })
            if (settings.showMemory) add(UtilityDestination(R.string.nav_memory, R.drawable.ic_lucide_brain) { onOpenPanel("memory") })
            if (settings.showInsights) add(UtilityDestination(R.string.nav_insights, R.drawable.ic_lucide_chart_column_increasing) { onOpenPanel("insights") })
        }
        if (isLandscape) {
            rows.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth()) {
                    pair.forEach { destination ->
                        UtilityRow(stringResource(destination.label), destination.icon, destination.onOpen, Modifier.weight(1f))
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else {
            rows.forEach { destination ->
                UtilityRow(stringResource(destination.label), destination.icon, destination.onOpen)
            }
        }
    }
}

private data class UtilityDestination(
    @param:androidx.annotation.StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    val onOpen: () -> Unit,
)

@Composable
private fun ActiveProfileSection(
    state: SessionListUiState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectProfile: (ProfileSummary) -> Unit,
    onShowAllProfiles: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(HermexCardShape)
                .clickable(onClick = onToggleExpanded)
                .heightIn(min = 44.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SidebarUtilityIcon(
                iconRes = R.drawable.ic_lucide_user_round_cog,
                tint = if (state.profileError == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary,
            )
            Text(
                stringResource(R.string.nav_active_profile),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
            Image(
                painter = painterResource(if (expanded) R.drawable.ic_hermex_chevron_down else R.drawable.ic_hermex_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary),
            )
        }

        if (expanded) {
            when {
                state.isLoadingProfiles && state.profileOptions.isEmpty() -> ProfileStatusRow("Loading profiles...")
                state.profileError != null && state.profileOptions.isEmpty() -> ProfileStatusRow("Could not load profiles")
                state.profileOptions.isEmpty() -> ProfileStatusRow("No profiles")
                else -> {
                    if (state.isHermesHost) {
                        AllProfilesOptionRow(
                            selected = state.showsAllProfiles,
                            enabled = !state.isSwitchingProfile && !state.isViewingCachedData,
                            onClick = onShowAllProfiles,
                        )
                    }
                    state.profileOptions.forEach { profile ->
                        ProfileOptionRow(
                            profile = profile,
                            selected = !state.showsAllProfiles && profile.name == state.activeProfileName,
                            enabled = !state.isSwitchingProfile && !state.isViewingCachedData,
                            onClick = { onSelectProfile(profile) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * The Hermes host's "All Profiles" scope row (iOS `hermesShowsAllProfiles`): only Hermes hosts
 * list it, so a webui keeps today's Profile rows alone.
 */
@Composable
private fun AllProfilesOptionRow(
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 42.dp, end = 24.dp)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.20f), shape)
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled && !selected, onClick = onClick)
            .semantics { this.selected = selected }
            .heightIn(min = 56.dp)
            .padding(start = 18.dp, end = 10.dp, top = 7.dp, bottom = 7.dp)
            .testTag("profile_option_all"),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SidebarUtilityIcon(
            iconRes = R.drawable.ic_lucide_user_round_cog,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            localizedString("All Profiles"),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            SelectedSubrowIndicator()
        }
    }
}

@Composable
private fun ProfileStatusRow(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(start = 72.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    )
}

@Composable
private fun ProfileOptionRow(
    profile: ProfileSummary,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 42.dp, end = 24.dp)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.20f), shape)
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled && !selected, onClick = onClick)
            .semantics { this.selected = selected }
            .heightIn(min = 56.dp)
            .padding(start = 18.dp, end = 10.dp, top = 7.dp, bottom = 7.dp)
            .testTag("profile_option_${profile.name.orEmpty()}"),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SidebarUtilityIcon(
            iconRes = R.drawable.ic_lucide_user_round_cog,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                profile.displayTitle,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            profile.modelProviderText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            SelectedSubrowIndicator()
        }
    }
}

@Composable
private fun SelectedSubrowIndicator(contentDescription: String? = null) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_check),
            contentDescription = contentDescription,
            modifier = Modifier.size(12.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onPrimary),
        )
    }
}

@Composable
private fun UtilityRow(
    title: String,
    @DrawableRes iconRes: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(HermexCardShape)
            .clickable(onClick = onOpen)
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SidebarUtilityIcon(iconRes = iconRes)
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SidebarUtilityIcon(
    @DrawableRes iconRes: Int,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    Image(
        painter = painterResource(iconRes),
        contentDescription = null,
        modifier = Modifier
            .size(21.dp)
            .width(28.dp),
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
private fun SearchRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    isLoading: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text(stringResource(R.string.search_sessions)) },
            modifier = Modifier.weight(1f),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.outline,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.68f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.58f),
            ),
            shape = HermexGlassShape,
        )
        HermexIconButton(localizedString("Go"), "⌕", onSearch, enabled = !isLoading)
        if (query.isNotBlank()) {
            HermexIconButton(localizedString("Clear"), "×", onClear)
        }
    }
}

@Composable
private fun ArchivedModeRow(
    count: Int,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.archived_sessions_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                localizedStringFormat(
                    if (count == 1) "%lld archived session" else "%lld archived sessions",
                    count,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        HermexPillButton(localizedString("Done"), onClose)
    }
}

@Composable
private fun ProjectSection(
    projects: List<ProjectSummary>,
    sessions: List<SessionSummary>,
    selectedProjectId: String?,
    expanded: Boolean,
    isMutating: Boolean,
    isViewingCachedData: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectProject: (String?) -> Unit,
    onAddProject: () -> Unit,
    onRenameProject: (ProjectSummary) -> Unit,
    onDeleteProject: (ProjectSummary) -> Unit,
) {
    var actionProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(HermexCardShape)
                    .clickable(onClick = onToggleExpanded),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SidebarUtilityIcon(iconRes = R.drawable.ic_lucide_folder)
                Text(
                    stringResource(R.string.nav_projects),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Image(
                    painter = painterResource(if (expanded) R.drawable.ic_hermex_chevron_down else R.drawable.ic_hermex_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary),
                )
            }
            if (expanded) {
                HermexIconButton(
                    label = localizedString("Add project"),
                    symbol = "+",
                    onClick = onAddProject,
                    enabled = !isViewingCachedData && !isMutating,
                    tonalContainerColor = Color.Transparent,
                    modifier = Modifier.size(44.dp),
                )
            }
            if (selectedProjectId != null) {
                HermexPillButton(
                    label = localizedString("All"),
                    onClick = { onSelectProject(null) },
                    enabled = !isMutating,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        if (expanded) {
            when {
                projects.isEmpty() -> ProjectStatusSubrow("No projects")
                else -> projects.forEach { project ->
                    val projectId = project.projectId
                    ProjectFilterSubrow(
                        project = project,
                        count = sessions.count { it.projectId == projectId && it.archived != true },
                        selected = projectId != null && projectId == selectedProjectId,
                        actionsExpanded = actionProjectId == project.stableId,
                        actionsEnabled = !isViewingCachedData && !isMutating && projectId != null,
                        onSelect = {
                            if (projectId != null) {
                                onSelectProject(projectId)
                            }
                        },
                        onToggleActions = {
                            actionProjectId = if (actionProjectId == project.stableId) null else project.stableId
                        },
                        onRename = { onRenameProject(project) },
                        onDelete = { onDeleteProject(project) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProjectStatusSubrow(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 42.dp, end = 24.dp)
            .heightIn(min = 44.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SidebarUtilityIcon(iconRes = R.drawable.ic_lucide_folder, tint = MaterialTheme.colorScheme.secondary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun ProjectFilterSubrow(
    project: ProjectSummary,
    count: Int,
    selected: Boolean,
    actionsExpanded: Boolean,
    actionsEnabled: Boolean,
    onSelect: () -> Unit,
    onToggleActions: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 42.dp, end = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (selected) {
                        Modifier
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.20f), RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    },
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .clickable(enabled = project.projectId != null, onClick = onSelect)
                    .semantics { this.selected = selected }
                    .padding(start = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SidebarUtilityIcon(iconRes = R.drawable.ic_lucide_folder, tint = project.displayColor)
                Text(
                    project.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (count > 0) {
                    Text(
                        count.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                if (selected) {
                    SelectedSubrowIndicator()
                }
            }
            HermexIconButton(
                label = localizedStringFormat("Project actions for %@", project.displayName),
                symbol = "...",
                onClick = onToggleActions,
                enabled = actionsEnabled,
                tonalContainerColor = Color.Transparent,
                modifier = Modifier.size(44.dp),
            )
        }
        if (actionsExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 64.dp, top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HermexPillButton(localizedString("Rename"), onRename, enabled = actionsEnabled)
                HermexPillButton(localizedString("Delete"), onDelete, enabled = actionsEnabled)
            }
        }
    }
}

@Composable
private fun ProjectColorPicker(
    selectedColorHex: String?,
    onColorSelected: (String?) -> Unit,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                localizedString("Color"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(selectedColorHex.hexColorOrNull() ?: MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), CircleShape),
            )
            Text(
                selectedColorHex ?: "Default",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ProjectColorSwatch(
                name = "Default",
                hex = null,
                selected = selectedColorHex == null,
                enabled = enabled,
                onClick = { onColorSelected(null) },
            )
            ProjectColorPalette.forEach { option ->
                ProjectColorSwatch(
                    name = option.name,
                    hex = option.hex,
                    selected = selectedColorHex.equals(option.hex, ignoreCase = true),
                    enabled = enabled,
                    onClick = { onColorSelected(option.hex) },
                )
            }
        }
    }
}

@Composable
private fun ProjectColorSwatch(
    name: String,
    hex: String?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val swatchColor = hex.hexColorOrNull() ?: MaterialTheme.colorScheme.surfaceVariant
    Column(
        modifier = Modifier
            .width(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(swatchColor)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (hex == null) {
                Text(
                    "-",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun ProviderMissingBanner(onAddAPIKey: () -> Unit) {
    val orange = Color(0xFFFF9500)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(orange.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("provider_missing_banner"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_lock),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            colorFilter = ColorFilter.tint(orange),
        )
        Text(
            text = localizedString("No model provider yet. Add an API key so Hermes can answer."),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = orange,
        )
        TextButton(onClick = onAddAPIKey) {
            Text(
                text = localizedString("Add API Key"),
                fontWeight = FontWeight.SemiBold,
                color = orange,
            )
        }
    }
}

@Composable
private fun StatusStack(state: SessionListUiState) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.isSearchingRemoteSessions) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                StatusLine("Searching sessions", MaterialTheme.colorScheme.secondary)
            }
        }
        if (state.isViewingCachedData) StatusLine("Offline cache", MaterialTheme.colorScheme.tertiary)
        state.notice?.let { StatusLine(it, MaterialTheme.colorScheme.tertiary) }
        state.searchError?.let { StatusLine(it, MaterialTheme.colorScheme.error) }
        // Error copy reaches this state as English catalogue keys (the host refusals, the
        // streaming 503 sentence): localize it here, as Panels/Git/Workspace routes do.
        state.error?.let { StatusLine(localizedString(it), MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun StatusLine(text: String, color: Color) {
    Text(text, color = color, style = MaterialTheme.typography.bodySmall)
}

/**
 * The Filter bar (#1767, iOS `HermesStatusFilterSection`): one status at a time, picking it
 * again goes back to All, and Mark All as Read names the unread chats in the Profile and lane
 * shown before the tap and is off while nothing in scope can be marked or a Mark All writes.
 */
@Composable
private fun HermesStatusFilterBar(
    state: SessionListUiState,
    onSelectFilter: (HermesSessionStatusFilter) -> Unit,
    onMarkAllRead: () -> Unit,
) {
    val unread = state.unreadRowsInScope(state.selectedProjectId)
    val canMarkAll = unread.isNotEmpty() && !state.isMarkingAllRead
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("session_status_filters")
            .padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HermesSessionStatusFilter.choices.forEach { filter ->
            FilterChip(
                selected = state.statusFilter == filter,
                onClick = { onSelectFilter(filter) },
                label = { Text(localizedString(filter.titleKey)) },
                modifier = Modifier.testTag("session_filter_${filter.name.lowercase()}"),
            )
        }
        TextButton(
            onClick = onMarkAllRead,
            enabled = canMarkAll,
            modifier = Modifier.testTag("mark_all_read"),
        ) {
            Text(localizedPluralString("Mark %lld Chats as Read", unread.size))
        }
    }
}

@Composable
private fun EmptySessionsRow(state: SessionListUiState? = null) {
    val searchIsActive = state?.searchQuery?.trim()?.isNotEmpty() == true
    val title = when {
        state == null -> localizedString("No sessions match this view.")
        searchIsActive -> localizedString("No matching sessions")
        state.statusFilter == HermesSessionStatusFilter.Working -> localizedString("No working chats")
        state.statusFilter == HermesSessionStatusFilter.Unread -> localizedString("No unread chats")
        state.statusFilter == HermesSessionStatusFilter.Draft -> localizedString("No drafts")
        state.selectedProjectId != null -> localizedString("No sessions in this project")
        else -> localizedString("No sessions yet")
    }
    val description: String? = null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 34.dp)
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (description != null) {
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    session: SessionSummary,
    projects: List<ProjectSummary>,
    isMutating: Boolean,
    isViewingCachedData: Boolean,
    showsMessageCount: Boolean,
    showsWorkspace: Boolean,
    selected: Boolean,
    actionsExpanded: Boolean,
    isUnread: Boolean,
    attentionState: SessionRowAttentionState?,
    canToggleUnread: Boolean,
    /** Set only while a remote content search shows this row, so the row can say why it matched. */
    searchExcerpt: SessionSearchExcerpt?,
    onOpen: () -> Unit,
    onToggleUnread: () -> Unit,
    onToggleActions: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
    onCopyTitle: () -> Unit,
    onCopyDeepLink: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onBranch: () -> Unit,
    onDuplicate: () -> Unit,
    onMove: (String?) -> Unit,
    onExport: (SessionExportFormat) -> Unit,
) {
    val metadata = session.sessionRowMetadataLabel(showsMessageCount, showsWorkspace)
    val sourceLabel = session.sourceDisplayLabel
    val unreadLabel = localizedString("Unread")
    val mutationActionsEnabled = !isMutating && !session.isSessionReadOnly
    val rowMinimumHeight = if (
        metadata != null || session.isActiveStreaming || isViewingCachedData ||
        session.isSessionReadOnly || sourceLabel != null
    ) 54.dp else 46.dp
    val minimumHeight = if (searchExcerpt == null) rowMinimumHeight else rowMinimumHeight + 16.dp
    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        SessionSwipeContainer(
            enabled = mutationActionsEnabled,
            archived = session.archived == true,
            onArchive = onArchive,
            onDelete = onDelete,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = minimumHeight)
                    .background(
                        if (selected) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        else hermexBackgroundColor(),
                    )
                    .semantics { this.selected = selected }
                    .testTag("session_row_${session.stableId}")
                    .combinedClickable(
                        onClick = onOpen,
                        onLongClickLabel = "Session actions",
                        onLongClick = { if (!isMutating) onToggleActions() },
                    )
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            if (isUnread && attentionState == null) {
                // iOS shows the unread mark only when no attention badge occupies the slot
                // (`SessionRowView.swift:32`).
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .semantics { contentDescription = unreadLabel },
                )
            } else if (session.isActiveStreaming) {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF34C759)),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = session.displayTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (session.pinned == true) {
                        // iOS `SessionRowView.swift:262`: the accent-coloured pin.fill next to the title.
                        Image(
                            painter = painterResource(R.drawable.ic_lucide_pin),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.padding(start = 6.dp).size(12.dp),
                        )
                    }
                    session.relativeDate?.let {
                        if (attentionState == null) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                            )
                        }
                    }
                    if (attentionState != null) {
                        // One line, one meaning: the attention state takes the slot the
                        // relative time would sit in (`SessionRowView.swift:212-249`).
                        val attentionLabel = localizedString(attentionState.accessibilityLabel)
                        val attentionTitle = localizedString(attentionState.title)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = attentionTitle,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = attentionTint(attentionState),
                            maxLines = 1,
                            modifier = Modifier.clearAndSetSemantics {
                                contentDescription = attentionLabel
                            },
                        )
                    }
                }
                searchExcerpt?.let { excerpt ->
                    // One line saying why this row matched, with the match bolded (iOS
                    // `SessionRowView.excerptText`); VoiceOver reads the plain text.
                    val excerptLabel = localizedString("Matched: %@", excerpt.text)
                    Text(
                        text = excerpt.annotatedString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clearAndSetSemantics { contentDescription = excerptLabel },
                    )
                }
                if (
                    metadata != null || session.isActiveStreaming || isViewingCachedData ||
                    session.isSessionReadOnly || sourceLabel != null
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (session.isActiveStreaming) SessionStateBadge(localizedString("Live"), Color(0xFF34C759))
                        if (isViewingCachedData) SessionStateBadge(localizedString("Cached"), Color(0xFFFF9500))
                        if (session.isSessionReadOnly) SessionStateBadge(localizedString("Read-only"), MaterialTheme.colorScheme.secondary)
                        metadata?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                        if (sourceLabel != null) {
                            Spacer(Modifier.weight(1f))
                            SessionSourceBadge(sourceLabel)
                        }
                    }
                }
            }
            }
        }
        if (actionsExpanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (session.archived == true) MiniBadge("Archived")
                if (session.isActiveStreaming) MiniBadge("Streaming", tint = MaterialTheme.colorScheme.primary)
                if (session.isSessionReadOnly) MiniBadge("Read-only", tint = MaterialTheme.colorScheme.secondary)
                HermexPillButton(localizedString("Copy Full Title"), onCopyTitle, enabled = true)
                HermexPillButton(
                    if (isUnread) localizedString("Mark as Read") else localizedString("Mark as Unread"),
                    onToggleUnread,
                    enabled = canToggleUnread,
                )
                HermexPillButton(
                    localizedString("Copy Deeplink"),
                    onCopyDeepLink,
                    enabled = !isMutating && !isViewingCachedData && session.sessionId != null,
                )
                HermexPillButton(if (session.pinned == true) localizedString("Unpin") else localizedString("Pin"), onPin, enabled = mutationActionsEnabled)
                HermexPillButton(if (session.archived == true) localizedString("Restore") else localizedString("Archive"), onArchive, enabled = mutationActionsEnabled)
                HermexPillButton(localizedString("Rename"), onRename, enabled = mutationActionsEnabled)
                HermexPillButton(localizedString("Branch"), onBranch, enabled = mutationActionsEnabled)
                HermexPillButton(localizedString("Duplicate"), onDuplicate, enabled = mutationActionsEnabled && !isViewingCachedData && !session.requiresExternalImport && session.sessionId != null)
                HermexPillButton(localizedString("Export HTML"), { onExport(SessionExportFormat.Html) }, enabled = !isMutating && !isViewingCachedData && session.sessionId != null)
                HermexPillButton(localizedString("Export JSON"), { onExport(SessionExportFormat.Json) }, enabled = !isMutating && !isViewingCachedData && session.sessionId != null)
                HermexPillButton(localizedString("Delete"), onDelete, enabled = mutationActionsEnabled)
                HermexPillButton(localizedString("No project"), { onMove(null) }, enabled = mutationActionsEnabled && session.projectId != null)
                projects.forEach { project ->
                    val projectId = project.projectId
                    HermexPillButton(
                        label = if (session.projectId == projectId) "In ${project.displayName}" else "Move ${project.displayName}",
                        onClick = { if (projectId != null) onMove(projectId) },
                        enabled = mutationActionsEnabled && projectId != null && session.projectId != projectId,
                    )
                }
            }
        }
    }

}

@Composable
private fun SessionSwipeContainer(
    enabled: Boolean,
    archived: Boolean,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val revealWidthPx = with(LocalDensity.current) { 168.dp.toPx() }
    val viewConfiguration = LocalViewConfiguration.current
    val swipeViewConfiguration = remember(viewConfiguration) {
        object : ViewConfiguration by viewConfiguration {
            override val touchSlop: Float = viewConfiguration.touchSlop * 0.55f
        }
    }
    var offsetPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(enabled) {
        if (!enabled) offsetPx = 0f
    }

    CompositionLocalProvider(LocalViewConfiguration provides swipeViewConfiguration) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (offsetPx < -0.5f) {
                Row(
                    modifier = Modifier.matchParentSize(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SwipeAction(
                        label = localizedString("Delete"),
                        iconRes = R.drawable.ic_hermex_trash,
                        color = Color(0xFFFF3B30),
                        onClick = {
                            offsetPx = 0f
                            onDelete()
                        },
                    )
                    SwipeAction(
                        label = if (archived) localizedString("Restore") else localizedString("Archive"),
                        iconRes = R.drawable.ic_hermex_archive_box,
                        color = Color(0xFFFF9500),
                        onClick = {
                            offsetPx = 0f
                            onArchive()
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
                            offsetPx = (offsetPx + delta).coerceIn(-revealWidthPx, 0f)
                        },
                        onDragStopped = { velocity ->
                            val targetOffset = when {
                                velocity < -250f -> -revealWidthPx
                                velocity > 250f -> 0f
                                offsetPx <= -revealWidthPx * 0.18f -> -revealWidthPx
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

@Composable
private fun SwipeAction(
    label: String,
    @DrawableRes iconRes: Int,
    color: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(84.dp)
            .fillMaxSize()
            .testTag("session_swipe_action_${label.lowercase()}")
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(color)
                .testTag("session_swipe_action_${label.lowercase()}_circle"),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("session_swipe_action_${label.lowercase()}_icon"),
                colorFilter = ColorFilter.tint(Color.White),
            )
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun SessionSourceBadge(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .padding(horizontal = 5.dp, vertical = 2.dp)
            .clearAndSetSemantics { },
    )
}

@Composable
private fun SessionStateBadge(
    label: String,
    tint: Color,
) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = tint,
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.12f))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}

@Composable
private fun MiniBadge(
    label: String,
    tint: Color = MaterialTheme.colorScheme.secondary,
) {
    Text(
        text = label,
        color = tint,
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.10f))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}

@Composable
private fun SessionDialogs(
    state: SessionListUiState,
    viewModel: SessionListViewModel,
    onOpenChat: (String, String?) -> Unit,
) {
    state.renameSession?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissRename,
            title = { Text(localizedString("Rename Session")) },
            text = {
                OutlinedTextField(
                    value = state.renameDraft,
                    onValueChange = viewModel::updateRenameDraft,
                    label = { Text(localizedString("Title")) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRename, enabled = !state.isMutating && state.renameDraft.isNotBlank()) { Text(localizedString("Rename")) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissRename) { Text(localizedString("Cancel")) }
            },
        )
    }

    state.deleteSession?.let { session ->
        AlertDialog(
            onDismissRequest = { if (!state.isMutating) viewModel.dismissDelete() },
            title = { Text(localizedString("Delete Session?")) },
            text = { Text(session.title ?: localizedString("Delete Session?")) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete, enabled = !state.isMutating) { Text(localizedString("Delete")) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDelete, enabled = !state.isMutating) { Text(localizedString("Cancel")) }
            },
        )
    }

    state.branchSession?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissBranch,
            title = { Text(localizedString("Branch Session")) },
            text = {
                OutlinedTextField(
                    value = state.branchTitleDraft,
                    onValueChange = viewModel::updateBranchTitleDraft,
                    label = { Text(localizedString("Optional title")) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmBranch, enabled = !state.isMutating) { Text(localizedString("Branch")) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissBranch) { Text(localizedString("Cancel")) }
            },
        )
    }

    state.renameProject?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissRenameProject,
            title = { Text(localizedString("Rename Project")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    OutlinedTextField(
                        value = state.renameProjectDraft,
                        onValueChange = viewModel::updateRenameProjectDraft,
                        label = { Text(localizedString("Project name")) },
                        singleLine = true,
                    )
                    ProjectColorPicker(
                        selectedColorHex = state.renameProjectColor,
                        onColorSelected = viewModel::updateRenameProjectColor,
                        enabled = !state.isMutating,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmRenameProject, enabled = !state.isMutating && state.renameProjectDraft.isNotBlank()) { Text(localizedString("Rename")) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissRenameProject) { Text(localizedString("Cancel")) }
            },
        )
    }

    state.deleteProject?.let { project ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteProject,
            title = { Text(localizedString("Delete Project?")) },
            text = { Text(project.displayName) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDeleteProject, enabled = !state.isMutating) { Text(localizedString("Delete")) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDeleteProject) { Text(localizedString("Cancel")) }
            },
        )
    }
}

private val ProjectSummary.displayName: String
    get() = name?.takeIf { it.isNotBlank() } ?: "Untitled Project"

private val ProjectSummary.displayColor: Color
    get() = color.hexColorOrNull() ?: when (stableColorSeed % 5) {
        0 -> Color(0xFF34C759)
        1 -> Color(0xFF007AFF)
        2 -> Color(0xFFFF3B30)
        3 -> Color(0xFFFF9500)
        else -> Color(0xFF5856D6)
    }

private val ProjectSummary.stableColorSeed: Int
    get() = (projectId ?: displayName).fold(0) { acc, char -> acc + char.code }

private fun String?.hexColorOrNull(): Color? {
    val raw = this?.trim()?.takeIf { it.matches(Regex("^#?[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$")) } ?: return null
    return runCatching { Color(AndroidColor.parseColor(raw.withLeadingHash())) }.getOrNull()
}

private fun String.withLeadingHash(): String = if (startsWith('#')) this else "#$this"

private val ProfileSummary.displayTitle: String
    get() = displayName?.takeIf { it.isNotBlank() }
        ?: name?.takeIf { it.isNotBlank() }?.let { if (it == "default") "Default" else it }
        ?: "Profile"

private val ProfileSummary.modelProviderText: String?
    get() = model?.trim()?.takeIf { it.isNotBlank() }

private val SessionListUiState.activeProfileDisplayText: String
    get() = profileOptions.firstOrNull { it.name == activeProfileName }?.displayTitle
        ?: activeProfileName?.takeIf { it.isNotBlank() }
        ?: "Default"

private fun accountInitials(accountName: String): String {
    val words = accountName
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
    val initials = when {
        words.size >= 2 -> "${words.first().first()}${words.last().first()}"
        words.size == 1 -> words.first().take(2)
        else -> "H"
    }
    return initials.uppercase()
}

internal val SessionSummary.isActiveStreaming: Boolean
    get() = isStreaming == true || !activeStreamId.isNullOrBlank()

private val SessionSummary.displayTitle: String
    get() = HermesReferences.title(title) ?: "Untitled Session"

/** The excerpt with its matched runs bolded, as one line (iOS `SessionRowView.excerptText`). */
private fun SessionSearchExcerpt.annotatedString(): AnnotatedString = buildAnnotatedString {
    highlighted.forEach { span ->
        if (span.isMatch) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) }
        } else {
            append(span.text)
        }
    }
}

private fun SessionSummary.sessionRowMetadataLabel(
    showsMessageCount: Boolean,
    showsWorkspace: Boolean,
): String? = listOfNotNull(
        messageCount?.takeIf { showsMessageCount && it >= 0 }?.let(::messageCountLabel),
        workspace?.takeIf { showsWorkspace && it.isNotBlank() }?.sessionWorkspaceDisplayName(),
    ).joinToString(" \u2022 ").ifBlank { null }

private val SessionSummary.metadataLabel: String?
    get() = listOfNotNull(
        messageCount?.takeIf { it >= 0 }?.let(::messageCountLabel),
        workspace?.takeIf { it.isNotBlank() }?.sessionWorkspaceDisplayName(),
        model?.takeIf { it.isNotBlank() },
    ).joinToString(" \u00b7 ").ifBlank { "No metadata" }

private fun String.sessionWorkspaceDisplayName(): String {
    val normalized = trim()
    return if ('\\' in normalized) normalized else normalized.substringAfterLast('/')
}

private fun messageCountLabel(count: Int): String =
    "$count ${if (count == 1) "message" else "messages"}"

private val SessionSummary.relativeDate: String?
    get() {
        val timestamp = lastMessageAt ?: updatedAt ?: createdAt ?: return null
        val millis = (timestamp * 1000).roundToLong()
        val then = runCatching { Instant.ofEpochMilli(millis) }.getOrNull() ?: return null
        val seconds = Duration.between(then, Instant.now()).seconds.coerceAtLeast(0)
        return when {
            seconds < 60 -> "now"
            seconds < 3_600 -> "${seconds / 60} min ago"
            seconds < 86_400 -> "${seconds / 3_600} hr ago"
            seconds < 604_800 -> {
                val days = seconds / 86_400
                "$days ${if (days == 1L) "day" else "days"} ago"
            }
            else -> "${seconds / 604_800} wk ago"
        }
    }

private suspend fun shareSessionExport(context: Context, export: SessionExportFile): Result<Unit> =
    runCatching {
        val uri = withContext(Dispatchers.IO) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", export.file)
        }
        val intent = Intent(Intent.ACTION_SEND)
            .setType(export.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, "Export Session"))
    }


/**
 * The hermex-push update card at the top of the session list (#1807, iOS
 * `HermexPushUpdateCard`). Its action opens Settings -> Notifications; the X dismisses
 * this offer for this server until a different offer arrives.
 */
@Composable
private fun HermesPushUpdateCard(
    offer: HermexPushUpdateOffer,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val restart = offer.kind is HermexPushUpdateOffer.Kind.Restart
    val title = if (restart) localizedString("Restart Hermes to finish") else localizedString("Plugin update available")
    val minimum = HermexPushPlugin.minimumVersion.text
    val message = when (val kind = offer.kind) {
        is HermexPushUpdateOffer.Kind.Required -> kind.loaded?.let { loaded ->
            localizedStringFormat(
                "Your Hermes host has hermex-push %@ loaded. This version of Hermex needs %@ or newer.",
                loaded.text,
                minimum,
            )
        } ?: localizedStringFormat(
            "Your Hermes host has an older hermex-push. This version of Hermex needs %@ or newer.",
            minimum,
        )
        is HermexPushUpdateOffer.Kind.Newer -> localizedStringFormat(
            "A newer hermex-push is available. Your Hermes host runs %@.",
            kind.loaded.text,
        )
        HermexPushUpdateOffer.Kind.Restart -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .hermexGlass(shape = HermexCardShape, castsShadow = false)
            .padding(16.dp)
            .testTag("push_update_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            HermexIconButton(
                label = localizedString("Not now"),
                symbol = "×",
                onClick = onDismiss,
            )
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
        HermexPillButton(
            label = if (restart) localizedString("Open Notifications") else localizedString("Update plugin…"),
            onClick = onOpen,
            filled = true,
        )
        Text(
            localizedString("Opens Notifications settings."),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
}
