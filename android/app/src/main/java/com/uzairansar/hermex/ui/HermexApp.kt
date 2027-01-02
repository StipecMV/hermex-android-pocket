package com.uzairansar.hermex.ui

import android.content.Intent
import android.app.Activity
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.uzairansar.hermex.AppContainer
import com.uzairansar.hermex.BuildConfig
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.repository.AuthState
import com.uzairansar.hermex.data.secure.ServerRegistry
import com.uzairansar.hermex.data.usage.UsageFeature
import com.uzairansar.hermex.push.HostRelayPushSessionSource
import com.uzairansar.hermex.push.RelayPushConversationResolver
import com.uzairansar.hermex.push.RelayPushOpenTarget
import com.uzairansar.hermex.push.RelayPushTap
import com.uzairansar.hermex.ui.bots.BotDeepLink
import com.uzairansar.hermex.ui.bots.BotDeepLinkAccount
import com.uzairansar.hermex.ui.bots.BotDeepLinkOutcome
import com.uzairansar.hermex.ui.bots.BotDeepLinkRouter
import com.uzairansar.hermex.ui.bots.BotDestination
import com.uzairansar.hermex.ui.bots.BotRoomRoute
import com.uzairansar.hermex.ui.bots.restorer
import com.uzairansar.hermex.ui.chat.ChatRoute
import com.uzairansar.hermex.ui.git.GitRoute
import com.uzairansar.hermex.ui.kanban.KanbanBackend
import com.uzairansar.hermex.ui.kanban.KanbanLabRoute
import com.uzairansar.hermex.ui.kanban.KanbanLabFixtureDataSource
import com.uzairansar.hermex.ui.kanban.KanbanLiveTiming
import com.uzairansar.hermex.ui.kanban.supportedKanbanLabScenarios
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.move.MoveToHermesRoute
import com.uzairansar.hermex.ui.onboarding.OnboardingRoute
import com.uzairansar.hermex.ui.panels.PanelsRoute
import com.uzairansar.hermex.ui.push.HermesPushPairingSession
import com.uzairansar.hermex.ui.screen.ScreenRoute
import com.uzairansar.hermex.ui.sessions.CrossChatNeedsYouBanner
import com.uzairansar.hermex.ui.sessions.SessionListRoute
import com.uzairansar.hermex.ui.sessions.rememberSharedSessionListViewModel
import com.uzairansar.hermex.data.settings.APIKeysModel
import com.uzairansar.hermex.data.settings.ConnectedAppsModel
import com.uzairansar.hermex.data.settings.PluginsModel
import com.uzairansar.hermex.data.settings.ServeEveryProfileModel
import com.uzairansar.hermex.ui.settings.APIKeysRoute
import com.uzairansar.hermex.ui.settings.ConnectedAppsRoute
import com.uzairansar.hermex.ui.settings.DiagnosticsRoute
import com.uzairansar.hermex.ui.settings.HermesPushAutomationRoute
import com.uzairansar.hermex.ui.settings.PluginsRoute
import com.uzairansar.hermex.ui.settings.ServeEveryProfileRoute
import com.uzairansar.hermex.ui.settings.SettingsRoute
import com.uzairansar.hermex.ui.settings.UsageReportsRoute
import com.uzairansar.hermex.ui.theme.HermexTheme
import com.uzairansar.hermex.widget.BotWidgetDestination
import com.uzairansar.hermex.widget.HermesUsageDestination
import com.uzairansar.hermex.ui.theme.LocalHermexHapticsEnabled
import com.uzairansar.hermex.ui.workspace.WorkspaceRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun HermexApp(
    container: AppContainer,
    shortcutIntents: Flow<Intent> = emptyFlow(),
    onResetSecureStorage: suspend () -> Result<Unit> = { Result.failure(IllegalStateException("Reset is unavailable.")) },
    onShortcutIntentConsumed: (Intent) -> Unit = {},
) {
    val context = LocalContext.current
    val usesRegularWidthShell = usesRegularWidthSessionLayout(currentWindowWidthDp())
    val navController = rememberNavController()
    val authState by container.authRepository.state.collectAsStateWithLifecycle()
    val themeMode by container.localSettingsRepository.themeMode.collectAsStateWithLifecycle(
        initialValue = com.uzairansar.hermex.data.preferences.AppThemeMode.System,
    )
    /** The app-wide accent pick `set_theme` writes (#1727); null is the theme's own accent. */
    val accentHex by container.localSettingsRepository.accentHex.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val hapticsEnabled by container.localSettingsRepository.hapticsEnabled.collectAsStateWithLifecycle(
        initialValue = true,
    )
    val appLockState by container.appLock.state.collectAsStateWithLifecycle()
    val botModeEnabled by container.localSettingsRepository.botModeEnabled.collectAsStateWithLifecycle(
        initialValue = false,
    )
    val latestBotModeEnabled by rememberUpdatedState(botModeEnabled)
    val localHeaderLogoColorHex by container.localSettingsRepository.headerLogoColorHex.collectAsStateWithLifecycle(
        initialValue = "#FFD700",
    )
    val activeAccount = (authState as? AuthState.LoggedIn)?.account
    val activeServerKey = (authState as? AuthState.LoggedIn)?.server?.toString()
    val headerLogoColorHex = activeAccount?.headerLogoColorHex ?: localHeaderLogoColorHex
    var observedServerKey by rememberSaveable { mutableStateOf(activeServerKey) }
    var wasLoggedIn by rememberSaveable { mutableStateOf(activeServerKey != null) }
    var pendingAuthenticatedRoute by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAuthenticatedServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var restoredSessionValidationComplete by remember(container.authRepository) {
        mutableStateOf(container.authRepository.restoredSessionValidationComplete)
    }
    val latestAuthState by rememberUpdatedState(authState)
    val latestOnShortcutIntentConsumed by rememberUpdatedState(onShortcutIntentConsumed)
    val profileShortcutPublisher = remember(context) { ProfileShortcutPublisher(context) }
    // One session builder for the whole app (#123): the screens ask the container for the
    // server they are showing instead of building a store of their own (ADR-18). Remembered
    // so a recomposition does not hand the routes a new lambda every frame.
    val pushSessionFor: (String) -> HermesPushPairingSession = remember(container) {
        { serverKey -> container.pushSession(serverKey) }
    }

    container.secureStorageFailure?.let {
        HermexTheme(themeMode = themeMode, accentHex = accentHex) {
            SecureStorageRecoveryScreen(onResetSecureStorage)
        }
        return
    }

    LaunchedEffect(authState) {
        if (authState !is AuthState.LoggedIn) profileShortcutPublisher.publish(emptyList())
    }

    LaunchedEffect(container.authRepository) {
        if (authState is AuthState.LoggedIn) {
            container.authRepository.validateRestoredSessionOnce()
        }
        restoredSessionValidationComplete = true
    }

    LaunchedEffect(
        activeAccount?.id,
        activeAccount?.displayName,
        activeAccount?.initials,
        activeAccount?.headerLogoColorHex,
    ) {
        activeAccount ?: return@LaunchedEffect
        container.localSettingsRepository.setSessionIdentityDisplayName(activeAccount.displayName)
        container.localSettingsRepository.setSessionIdentityInitials(activeAccount.initials)
        container.localSettingsRepository.setHeaderLogoColorHex(activeAccount.headerLogoColorHex)
    }

    if (!restoredSessionValidationComplete || !appLockState.isLoaded) {
        HermexTheme(themeMode = themeMode, accentHex = accentHex) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
        }
        return
    }

    val loggedInAuth = authState as? AuthState.LoggedIn
    val sharedSessionList = if (loggedInAuth != null) {
        rememberSharedSessionListViewModel(container, loggedInAuth)
    } else {
        null
    }

    LaunchedEffect(navController, shortcutIntents) {
        shortcutIntents.collect { intent ->
            try {
                // A New Chat control's tap carries the marker (#1894); it counts as widget use
                // even when the route cannot open yet, as iOS `ContentView.handleOpenURL` does.
                if (ShortcutDestination.isFromControl(intent.data?.toString())) {
                    container.usageReports.record(UsageFeature.HomeWidget)
                }
                // A bot deep link (`hermes-agent://bot?...`, iOS `HermesDeepLink.botDestination`):
                // the router decides ignore / wait-for-sign-in / switch-server / open before
                // anything navigates, and only the bot's own canonical chat opens.
                val botDestination = intent.hermexBotDestination()
                var botDeepLinkServerId: String? = null
                val botRoute = botDestination?.let { destination ->
                    val accounts = container.authRepository.servers.value.servers
                    val loggedIn = latestAuthState as? AuthState.LoggedIn
                    val outcome = BotDeepLinkRouter.resolve(
                        destination = destination,
                        accounts = accounts.map { account ->
                            BotDeepLinkAccount(
                                id = account.id,
                                urlString = account.urlString,
                                isHermesServer = account.kind == ServerKind.Dashboard,
                            )
                        },
                        activeServer = loggedIn?.server?.toString(),
                        isLoggedIn = loggedIn != null,
                        isBotModeEnabled = latestBotModeEnabled,
                        savedConnectionId = { server ->
                            val account = accounts.firstOrNull {
                                BotDeepLink.canonicalServer(it.urlString) == server
                            }
                            val store = container.authRepository.botConnectionStore
                            (account?.urlString?.let { runCatching { store.load(it) }.getOrNull() }
                                ?: runCatching { store.load(server) }.getOrNull())?.id
                        },
                    )
                    when (outcome) {
                        BotDeepLinkOutcome.Ignore -> null
                        is BotDeepLinkOutcome.WaitForSignIn -> botDeepLinkRoute(outcome.destination)
                        is BotDeepLinkOutcome.Open -> botDeepLinkRoute(outcome.destination)
                        is BotDeepLinkOutcome.SwitchServer -> {
                            botDeepLinkServerId = outcome.accountId
                            botDeepLinkRoute(outcome.destination)
                        }
                    }
                }
                val route = if (botDestination != null) {
                    botRoute
                } else {
                    intent.hermexRoute()?.let { rawRoute ->
                        // A subagent's push names the child; the user follows the session that
                        // delegated to it (iOS `PushNotificationRouter.hermesDestination`
                        // `opensParent` → `HermesSessionLookup.resolve`). The lookup is a host
                        // read, so it decides the route before any navigation; unproven stays put.
                        val openedRoute = if (intent.hermexOpensParentConversation()) {
                            when (val opened = intent.openPushedParentConversation(container)) {
                                is PushedParentOpening.Chat -> "chat/${Uri.encode(opened.sessionId)}"
                                PushedParentOpening.Unresolved -> return@collect
                            }
                        } else {
                            rawRoute
                        }
                        regularWidthDestinationRoute(openedRoute, usesRegularWidthShell)
                    }
                }
                if (route != null) {
                    // A Bot or Limits widget's tap names its server by URL digest; the link carries
                    // no account id, so the registry resolves it here, and an unknown server opens
                    // nothing (iOS `PendingLinks.open`).
                    val accounts = container.authRepository.servers.value.servers
                    val botWidget = intent.botWidgetDestination()
                    val usageDestination = intent.usageDestination()
                    if (botWidget != null || usageDestination != null) container.usageReports.record(UsageFeature.HomeWidget)
                    val requestedServerId = intent.hermexServerId() ?: botDeepLinkServerId ?: botWidget?.let { destination ->
                        accounts
                            .firstOrNull { BotWidgetDestination.serverKey(it.urlString) == destination.serverKey }
                            ?.id
                    } ?: usageDestination?.let { destination ->
                        accounts
                            .firstOrNull { BotWidgetDestination.serverKey(it.urlString) == destination.serverKey }
                            ?.id
                    }
                    if ((botWidget != null || usageDestination != null) && requestedServerId == null) return@collect
                    val loggedIn = latestAuthState as? AuthState.LoggedIn
                    val isDebugFixture = BuildConfig.DEBUG && route.startsWith("kanban-lab?scenario=")
                    if (isDebugFixture) {
                        navController.navigateSingleTop(route)
                    } else if (loggedIn != null) {
                        // #655: the link's `serverId` is whatever the notification carried (the
                        // account id, `HttpUrl.toString()` of the server, or a relay pairing's
                        // stored key) — resolve it as an address and open the route on the
                        // signed-in account instead of dumping an unmatched server on the
                        // sessions screen.
                        when (val target = linkServerOutcome(requestedServerId, loggedIn.account.id, accounts)) {
                            LinkServerOutcome.Open -> navController.navigateSingleTop(route)
                            is LinkServerOutcome.SwitchTo -> {
                                pendingAuthenticatedRoute = route
                                pendingAuthenticatedServerId = target.accountId
                                container.authRepository.activate(target.accountId)
                            }
                        }
                    } else {
                        pendingAuthenticatedRoute = route
                        // Null waits for whichever account signs in next: a link whose server
                        // cannot be resolved must still open after sign-in (#655).
                        pendingAuthenticatedServerId = LinkServerResolver.resolve(requestedServerId, accounts)?.id
                        navController.navigate("onboarding") {
                            popUpTo(navController.graph.id) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                } else if (latestAuthState is AuthState.LoggedIn) {
                    navController.handleDeepLink(intent)
                }
            } finally {
                latestOnShortcutIntentConsumed(intent)
            }
        }
    }

    LaunchedEffect(activeServerKey) {
        if (activeServerKey == null) {
            if (wasLoggedIn) {
                wasLoggedIn = false
                // #655: a pending route with no account id waits for any account, so only a
                // logout without a pending route clears the waiting state.
                val isWaitingForTargetServerLogin = pendingAuthenticatedRoute != null
                if (!isWaitingForTargetServerLogin) {
                    pendingAuthenticatedRoute = null
                    pendingAuthenticatedServerId = null
                }
                navController.navigate("onboarding") {
                    popUpTo(navController.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
            return@LaunchedEffect
        }

        val previousServerKey = observedServerKey
        val stayedLoggedIn = wasLoggedIn
        observedServerKey = activeServerKey
        val changedServer = stayedLoggedIn && previousServerKey != null && previousServerKey != activeServerKey
        wasLoggedIn = true
        if (changedServer) profileShortcutPublisher.publish(emptyList())
        val pendingRouteForServer = pendingAuthenticatedRoute?.takeIf {
            pendingAuthenticatedServerId == null || pendingAuthenticatedServerId == activeServerKey
        }
        if (changedServer || pendingRouteForServer != null) {
            navController.navigate("sessions") {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
            if (pendingRouteForServer != null) {
                pendingAuthenticatedRoute = null
                pendingAuthenticatedServerId = null
                navController.navigateSingleTop(pendingRouteForServer)
            }
        }
    }

    HermexTheme(themeMode = themeMode, accentHex = accentHex) {
        CompositionLocalProvider(LocalHermexHapticsEnabled provides hapticsEnabled) {
            Box(Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = if (authState is AuthState.LoggedIn) "sessions" else "onboarding",
                modifier = Modifier.fillMaxSize(),
            ) {
                composable("onboarding") {
                    OnboardingRoute(
                        authRepository = container.authRepository,
                        onConnected = {
                            val requestedServerId = pendingAuthenticatedServerId
                            val activeId = (container.authRepository.state.value as? AuthState.LoggedIn)?.account?.id
                            if (requestedServerId != null && requestedServerId != activeId) {
                                val accountExists = container.authRepository.servers.value.servers.any { it.id == requestedServerId }
                                if (accountExists) {
                                    container.authRepository.activate(requestedServerId)
                                    return@OnboardingRoute
                                }
                                pendingAuthenticatedServerId = null
                            }
                            val route = pendingAuthenticatedRoute?.also {
                                pendingAuthenticatedRoute = null
                                pendingAuthenticatedServerId = null
                            }
                                ?: if (container.sharedDraftStore.hasPendingDraft()) {
                                ShortcutDestination.shareRoute()
                            } else {
                                "sessions"
                            }
                            navController.navigate(route) {
                                popUpTo("onboarding") { inclusive = true }
                            }
                        },
                    )
                }
                composable(
                    route = "sessions?shortcutAction={shortcutAction}&shortcutNonce={shortcutNonce}&shortcutProfile={shortcutProfile}&showArchived={showArchived}&openSessionId={openSessionId}&openSessionConsumeShare={openSessionConsumeShare}&openSessionAutoVoice={openSessionAutoVoice}&botWidgetEntity={botWidgetEntity}&botWidgetNonce={botWidgetNonce}&botDestination={botDestination}",
                    arguments = listOf(
                        navArgument("shortcutAction") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("shortcutNonce") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("shortcutProfile") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("showArchived") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("openSessionId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("openSessionConsumeShare") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("openSessionAutoVoice") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("botWidgetEntity") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("botWidgetNonce") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("botDestination") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                    deepLinks = listOf(
                        navDeepLink { uriPattern = ShortcutDestination.SessionsUri },
                        navDeepLink { uriPattern = ShortcutDestination.NewSessionUriPattern },
                    ),
                ) { entry ->
                    val shortcutAction = ShortcutDestination.supportedAction(entry.arguments?.getString("shortcutAction"))
                    val usesRegularWidthLayout = usesRegularWidthSessionLayout(currentWindowWidthDp())
                    val initiallyOpenSessionId = entry.arguments?.getString("openSessionId")
                    val initiallyConsumesShare = entry.arguments?.getBoolean("openSessionConsumeShare") == true
                    val initiallyAutoStartsVoice = entry.arguments?.getBoolean("openSessionAutoVoice") == true
                    var selectedSessionId by rememberSaveable(activeServerKey, initiallyOpenSessionId) {
                        mutableStateOf(initiallyOpenSessionId)
                    }
                    var selectedConsumesShare by rememberSaveable(activeServerKey, initiallyOpenSessionId, initiallyConsumesShare) {
                        mutableStateOf(initiallyConsumesShare)
                    }
                    var selectedAutoStartsVoice by rememberSaveable(activeServerKey, initiallyOpenSessionId, initiallyAutoStartsVoice) {
                        mutableStateOf(initiallyAutoStartsVoice)
                    }
                    var selectedStartingFolder by rememberSaveable(activeServerKey) {
                        mutableStateOf<String?>(null)
                    }
                    // The Profile a bot/session row was opened under (#715): a Hermes host scopes
                    // its sessions to a Profile, so the chat must read under the same one.
                    var selectedProfileHint by rememberSaveable(activeServerKey) {
                        mutableStateOf<String?>(null)
                    }
                    LaunchedEffect(usesRegularWidthLayout, initiallyOpenSessionId) {
                        if (!usesRegularWidthLayout && initiallyOpenSessionId != null) {
                            val suffix = when {
                                selectedConsumesShare -> "?consumeShare=true"
                                selectedAutoStartsVoice -> "?autoStartVoice=true"
                                else -> ""
                            }
                            navController.navigateSingleTop("chat/${Uri.encode(initiallyOpenSessionId)}$suffix")
                        }
                    }
                    val selectSession: (String, Boolean, Boolean) -> Unit = { sessionId, consumeShare, autoStartVoice ->
                        selectedSessionId = sessionId
                        selectedConsumesShare = consumeShare
                        selectedAutoStartsVoice = autoStartVoice
                        selectedStartingFolder = null
                        selectedProfileHint = null
                    }
                    val selectSessionWithFolder: (String, String?, Boolean, Boolean, String?) -> Unit = { sessionId, startingFolder, consumeShare, autoStartVoice, profileHint ->
                        selectedSessionId = sessionId
                        selectedStartingFolder = startingFolder
                        selectedConsumesShare = consumeShare
                        selectedAutoStartsVoice = autoStartVoice
                        selectedProfileHint = profileHint
                    }
                    val chatRoute: (String, String?, String?, Boolean, Boolean) -> String = { sessionId, startingFolder, profileHint, consumeShare, autoStartVoice ->
                        val profile = profileHint?.trim()?.takeIf { it.isNotEmpty() }
                        val folder = startingFolderQuery(startingFolder)
                        val id = Uri.encode(sessionId)
                        when {
                            consumeShare -> "chat/$id?consumeShare=true$folder&profile=${Uri.encode(profile.orEmpty())}"
                            autoStartVoice -> "chat/$id?autoStartVoice=true$folder&profile=${Uri.encode(profile.orEmpty())}"
                            folder.isEmpty() -> "chat/$id?profile=${Uri.encode(profile.orEmpty())}"
                            else -> "chat/$id$folder&profile=${Uri.encode(profile.orEmpty())}"
                        }
                    }
                    val sessionList: @Composable () -> Unit = {
                        SessionListRoute(
                            authState = authState,
                            container = container,
                            shortcutAction = shortcutAction,
                            shortcutNonce = entry.arguments?.getString("shortcutNonce"),
                            shortcutProfile = entry.arguments?.getString("shortcutProfile"),
                            botWidgetEntity = entry.arguments?.getString("botWidgetEntity"),
                            botDestination = entry.arguments?.getString("botDestination"),
                            initialArchived = entry.arguments?.getBoolean("showArchived") == true,
                            selectedSessionId = selectedSessionId.takeIf { usesRegularWidthLayout },
                            onOpenChat = { sessionId, startingFolder, profileHint ->
                                if (usesRegularWidthLayout) {
                                    selectSessionWithFolder(sessionId, startingFolder, false, false, profileHint)
                                } else {
                                    navController.navigateSingleTop(chatRoute(sessionId, startingFolder, profileHint, false, false))
                                }
                            },
                            onOpenVoiceChat = { sessionId, startingFolder ->
                                if (usesRegularWidthLayout) selectSessionWithFolder(sessionId, startingFolder, false, true, null)
                                else navController.navigateSingleTop("chat/${Uri.encode(sessionId)}?autoStartVoice=true${startingFolderQuery(startingFolder)}")
                            },
                            onOpenSharedDraft = { sessionId, startingFolder ->
                                if (usesRegularWidthLayout) selectSessionWithFolder(sessionId, startingFolder, true, false, null)
                                else navController.navigateSingleTop("chat/${Uri.encode(sessionId)}?consumeShare=true${startingFolderQuery(startingFolder)}")
                            },
                            onOpenPanels = { navController.navigateSingleTop("panels") },
                            onOpenPanel = { section -> navController.navigateSingleTop("panels?section=$section") },
                            onOpenKanban = { navController.navigateSingleTop("kanban") },
                            onOpenSettings = { navController.navigateSingleTop(settingsRoute()) },
                            onOpenNotificationSettings = {
                                navController.navigateSingleTop(settingsRoute(openNotifications = true))
                            },
                            onAddServer = { navController.navigateSingleTop(settingsRoute(openAddServer = true)) },
                            onNeedsOnboarding = {
                                navController.navigate("onboarding") {
                                    popUpTo("sessions") { inclusive = true }
                                }
                            },
                            onOpenRoom = { roomId ->
                                navController.navigateSingleTop("room/${Uri.encode(roomId)}")
                            },
                            onOpenRoomWithDraft = { roomId, draft ->
                                navController.navigateSingleTop(
                                    "room/${Uri.encode(roomId)}?draft=${Uri.encode(draft)}",
                                )
                            },
                            onOpenBotScreen = { profile ->
                                navController.navigateSingleTop("screen/${Uri.encode(profile)}")
                            },
                            sharedViewModel = sharedSessionList,
                        )
                    }
                    if (!usesRegularWidthLayout) {
                        sessionList()
                    } else {
                        val server = (authState as? AuthState.LoggedIn)?.server
                        val detailSessionId = selectedSessionId
                        RegularWidthSessionContainer(
                            sidebar = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize(),
                                ) {
                                    sessionList()
                                }
                            },
                            detail = {
                                if (server != null && detailSessionId != null) {
                                    Box(Modifier.fillMaxSize()) {
                                        ChatRoute(
                                            sessionId = detailSessionId,
                                            serverId = activeServerKey ?: server.toString(),
                                            viewModelKey = "chat:$activeServerKey:$detailSessionId",
                                            repository = container.chatRepository(server),
                                            gitRepository = container.gitRepository(server),
                                            workspaceRepository = container.workspaceRepository(server),
                                            localSettingsRepository = container.localSettingsRepository,
                                            activeHeaderColorHex = headerLogoColorHex,
                                            sharedDraftStore = container.sharedDraftStore,
                                            usageReports = container.usageReports,
                                            reviewProgressStore = container.reviewProgressStore,
                                            consumeSharedDraft = selectedConsumesShare,
                                            autoStartVoice = selectedAutoStartsVoice,
                                            appLocked = appLockState.isLocked,
                                            startingFolder = selectedStartingFolder,
                                            initialProfile = selectedProfileHint,
                                            pushSessionFor = pushSessionFor,
                                            onOpenNotificationSettings = {
                                                navController.navigateSingleTop(
                                                    settingsRoute(openNotifications = true),
                                                )
                                            },
                                            onOpenChat = { sessionId -> selectSession(sessionId, false, false) },
                                            onBack = { selectedSessionId = null },
                                            onOpenWorkspace = { navController.navigate("workspace/$detailSessionId") },
                                            onOpenGit = { navController.navigate("git/$detailSessionId") },
                                            onOpenBotScreen = { profile, takesOver ->
                                                navController.navigateSingleTop(
                                                    "screen/${Uri.encode(profile)}?takeover=$takesOver",
                                                )
                                            },
                                        )
                                        CrossChatNeedsYouBanner(
                                            viewModel = sharedSessionList,
                                            currentChatId = detailSessionId,
                                            onOpenChat = { sessionId -> selectSession(sessionId, false, false) },
                                            modifier = Modifier.align(Alignment.TopCenter),
                                        )
                                    }
                                } else {
                                    RegularWidthEmptyDetail(
                                        onNewChat = {
                                            navController.navigateSingleTop(
                                                ShortcutDestination.sessionsRoute(ShortcutDestination.NewSessionAction),
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    }
                }
                composable(
                    route = "chat/{sessionId}?consumeShare={consumeShare}&autoStartVoice={autoStartVoice}&startingFolder={startingFolder}&profile={profile}",
                    arguments = listOf(
                        navArgument("sessionId") { type = NavType.StringType },
                        navArgument("consumeShare") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("autoStartVoice") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("startingFolder") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                        navArgument("profile") {
                            type = NavType.StringType
                            defaultValue = ""
                        },
                    ),
                ) { entry ->
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server == null) {
                        OnboardingRoute(container.authRepository) {}
                    } else {
                        val chatSessionId = requireNotNull(entry.arguments?.getString("sessionId"))
                        Box(Modifier.fillMaxSize()) {
                            ChatRoute(
                                sessionId = chatSessionId,
                                serverId = activeServerKey ?: server.toString(),
                                viewModelKey = "chat:$activeServerKey:${entry.arguments?.getString("sessionId")}",
                                repository = container.chatRepository(server),
                                gitRepository = container.gitRepository(server),
                                workspaceRepository = container.workspaceRepository(server),
                                localSettingsRepository = container.localSettingsRepository,
                                activeHeaderColorHex = headerLogoColorHex,
                                sharedDraftStore = container.sharedDraftStore,
                                usageReports = container.usageReports,
                                reviewProgressStore = container.reviewProgressStore,
                                consumeSharedDraft = entry.arguments?.getBoolean("consumeShare") == true,
                                autoStartVoice = entry.arguments?.getBoolean("autoStartVoice") == true,
                                appLocked = appLockState.isLocked,
                                startingFolder = entry.arguments?.getString("startingFolder")?.takeIf { it.isNotEmpty() },
                                initialProfile = entry.arguments?.getString("profile")?.takeIf { it.isNotEmpty() },
                                pushSessionFor = pushSessionFor,
                                onOpenNotificationSettings = {
                                    navController.navigateSingleTop(
                                        settingsRoute(openNotifications = true),
                                    )
                                },
                                onOpenChat = { sessionId -> navController.navigateSingleTop("chat/$sessionId") },
                                onBack = { navController.popBackStack() },
                                onOpenWorkspace = {
                                    navController.navigate("workspace/$chatSessionId")
                                },
                                onOpenGit = {
                                    navController.navigate("git/$chatSessionId")
                                },
                                onOpenBotScreen = { profile, takesOver ->
                                    navController.navigateSingleTop(
                                        "screen/${Uri.encode(profile)}?takeover=$takesOver",
                                    )
                                },
                            )
                            CrossChatNeedsYouBanner(
                                viewModel = sharedSessionList,
                                currentChatId = chatSessionId,
                                onOpenChat = { sessionId -> navController.navigateSingleTop("chat/${Uri.encode(sessionId)}") },
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                        }
                    }
                }
                composable(
                    route = "workspace/{sessionId}",
                    arguments = listOf(navArgument("sessionId") { type = NavType.StringType }),
                ) { entry ->
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        val sessionId = requireNotNull(entry.arguments?.getString("sessionId"))
                        val fileSearch = remember(server, sessionId) {
                            container.workspaceFileSearch(server, sessionId)
                        }
                        WorkspaceRoute(
                            sessionId = sessionId,
                            viewModelKey = "workspace:$activeServerKey:$sessionId",
                            repository = container.workspaceFiles(server),
                            localSettingsRepository = container.localSettingsRepository,
                            fileSearch = fileSearch,
                            onAddToPrompt = { markdown ->
                                container.sharedDraftStore.appendReviewCommentDraft(markdown)
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
                composable(
                    route = "git/{sessionId}",
                    arguments = listOf(navArgument("sessionId") { type = NavType.StringType }),
                ) { entry ->
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        GitRoute(
                            sessionId = requireNotNull(entry.arguments?.getString("sessionId")),
                            viewModelKey = "git:$activeServerKey:${entry.arguments?.getString("sessionId")}",
                            repository = container.gitRepository(server),
                            reviewProgressStore = container.reviewProgressStore,
                            isHermes = container.isHermesHost(server),
                            onAddToPrompt = { markdown ->
                                container.sharedDraftStore.appendReviewCommentDraft(markdown)
                            },
                            onReturnToChat = { navController.popBackStack() },
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
                composable(
                    route = "room/{roomId}?draft={draft}",
                    arguments = listOf(
                        navArgument("roomId") { type = NavType.StringType },
                        navArgument("draft") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) { entry ->
                    val loggedIn = authState as? AuthState.LoggedIn
                    val rooms = loggedIn?.let { container.botRooms(it.server) }
                    if (loggedIn != null && rooms != null) {
                        BotRoomRoute(
                            roomId = requireNotNull(entry.arguments?.getString("roomId")),
                            rooms = rooms,
                            hostFactory = { container.botRoomHost(loggedIn.server) },
                            initialDraft = entry.arguments?.getString("draft"),
                            // The room's pages are saved per server for the Bots search (#566 S2 residual).
                            history = container.botHistoryCache.recorder(ServerRegistry.normalizedId(loggedIn.server)),
                            // ...and its saved transcript opens the room before the host answers.
                            restore = container.botHistoryCache.restorer(ServerRegistry.normalizedId(loggedIn.server)),
                            onBack = { navController.popBackStack() },
                        )
                    } else {
                        // A host without rooms (a webui) has no screen to show: go back.
                        LaunchedEffect(Unit) { navController.popBackStack() }
                    }
                }
                composable(
                    route = "panels?section={section}",
                    arguments = listOf(
                        navArgument("section") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                    deepLinks = listOf(navDeepLink { uriPattern = ShortcutDestination.PanelsUri }),
                ) { entry ->
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        PanelsRoute(
                            panelsRepository = container.panelsRepository(server),
                            initialSection = entry.arguments?.getString("section"),
                            onBack = { navController.popBackStack() },
                            serverUrl = server.toString(),
                            changeFeed = container.hermesChangeFeed(server),
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            if (!navController.popBackStack()) {
                                navController.navigate("onboarding") {
                                    popUpTo(navController.graph.id) { inclusive = true }
                                }
                            }
                        }
                    }
                }
                composable(route = "kanban") {
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        KanbanLabRoute(
                            repository = container.kanbanRepository(server),
                            viewModelKey = "kanban:$activeServerKey",
                            serverId = ServerRegistry.normalizedId(server),
                            boardSelectionStore = container.localSettingsRepository,
                            backend = if (container.isHermesHost(server)) KanbanBackend.Hermes else KanbanBackend.Webui,
                            onBack = { navController.popBackStack() },
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            navController.navigate("onboarding") {
                                popUpTo(navController.graph.id) { inclusive = true }
                            }
                        }
                    }
                }
                composable(
                    route = "settings?addServer={addServer}&openNotifications={openNotifications}",
                    arguments = listOf(
                        navArgument("addServer") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("openNotifications") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                    ),
                    deepLinks = listOf(navDeepLink { uriPattern = ShortcutDestination.SettingsUri }),
                ) { entry ->
                    val server = (authState as? AuthState.LoggedIn)?.server
                    SettingsRoute(
                        authRepository = container.authRepository,
                        localSettingsRepository = container.localSettingsRepository,
                        cacheMaintenanceRepository = container.cacheMaintenanceRepository,
                        panelsRepository = server?.let { container.panelsRepository(it) },
                        authState = authState,
                        pushSessionFor = pushSessionFor,
                        pushUpdateControllerFor = { serverKey -> container.pushUpdateController(serverKey) },
                        onOpenPushAutomation = { navController.navigateSingleTop("settings/push-automation") },
                        startWithAddServer = entry.arguments?.getBoolean("addServer") == true,
                        openNotifications = entry.arguments?.getBoolean("openNotifications") == true,
                        diagnosticsStore = container.diagnosticsStore,
                        onOpenDiagnostics = { navController.navigateSingleTop("diagnostics") },
                        usageReports = container.usageReports,
                        onOpenUsageReports = { navController.navigateSingleTop("settings/usage-reports") },
                        appLock = container.appLock,
                        onTroubleshootWithHermes = { prompt ->
                            val saved = container.sharedDraftStore.savePendingDraft(prompt, emptyList())
                            if (saved) {
                                navController.navigateSingleTop(ShortcutDestination.shareRoute())
                            }
                            saved
                        },
                        onBack = { navController.popBackStack() },
                        onOpenArchivedSessions = { navController.navigateSingleTop("sessions?showArchived=true") },
                        onOpenMoveToHermes = { sourceId ->
                            navController.navigateSingleTop("move/${Uri.encode(sourceId)}")
                        },
                        onOpenScreen = { profile ->
                            navController.navigateSingleTop("screen/${Uri.encode(profile)}")
                        },
                        onOpenApiKeys = { navController.navigateSingleTop("settings/api-keys") },
                        onOpenPlugins = { navController.navigateSingleTop("settings/plugins") },
                        onOpenConnectedApps = { navController.navigateSingleTop("settings/connected-apps") },
                        onOpenServeEveryProfile = {
                            navController.navigateSingleTop("settings/serve-every-profile")
                        },
                        onBotScreenDisabled = { serverKey ->
                            container.handBackScreens(serverKey)
                        },
                        onSignedOut = {
                            navController.navigate("onboarding") {
                                popUpTo(navController.graph.id) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                    )
                }
                composable(route = "diagnostics") {
                    DiagnosticsRoute(
                        store = container.diagnosticsStore,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(route = "settings/usage-reports") {
                    UsageReportsRoute(
                        usageReports = container.usageReports,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(route = "settings/api-keys") {
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        val model = remember(server.toString()) {
                            APIKeysModel(container.environmentClient(server))
                        }
                        APIKeysRoute(model = model, onBack = { navController.popBackStack() })
                    } else {
                        LaunchedEffect(Unit) { if (!navController.popBackStack()) navController.navigate("settings") }
                    }
                }
                composable(route = "settings/plugins") {
                    val server = (authState as? AuthState.LoggedIn)?.server
                    val servers by container.authRepository.servers.collectAsStateWithLifecycle()
                    val hostVersion = servers.servers
                        .firstOrNull { it.id == servers.activeServerId }
                        ?.serverVersion
                    if (server != null) {
                        val model = remember(server.toString(), hostVersion) {
                            PluginsModel(container.pluginsClient(server, hostVersion))
                        }
                        PluginsRoute(
                            model = model,
                            onBack = { navController.popBackStack() },
                            onOpenScreen = { profile ->
                                navController.navigateSingleTop("screen/${Uri.encode(profile)}")
                            },
                            onOpenNotifications = {
                                navController.navigate(settingsRoute(openNotifications = true)) {
                                    launchSingleTop = true
                                    popUpTo("settings")
                                }
                            },
                        )
                    } else {
                        LaunchedEffect(Unit) { if (!navController.popBackStack()) navController.navigate("settings") }
                    }
                }
                composable(route = "settings/push-automation") {
                    val server = (authState as? AuthState.LoggedIn)?.server
                    val servers by container.authRepository.servers.collectAsStateWithLifecycle()
                    val hostVersion = servers.servers
                        .firstOrNull { it.id == servers.activeServerId }
                        ?.serverVersion
                    if (server != null) {
                        val model = remember(server.toString(), hostVersion) {
                            PluginsModel(container.pluginsClient(server, hostVersion))
                        }
                        HermesPushAutomationRoute(
                            model = model,
                            onBack = { navController.popBackStack() },
                            onOpenScreen = { profile ->
                                navController.navigateSingleTop("screen/${Uri.encode(profile)}")
                            },
                            onOpenNotifications = {
                                navController.navigateSingleTop(settingsRoute(openNotifications = true))
                            },
                        )
                    } else {
                        LaunchedEffect(Unit) { if (!navController.popBackStack()) navController.navigate("settings") }
                    }
                }
                composable(route = "settings/connected-apps") {
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        val model = remember(server.toString()) {
                            ConnectedAppsModel(container.connectedAppsClient(server))
                        }
                        ConnectedAppsRoute(model = model, onBack = { navController.popBackStack() })
                    } else {
                        LaunchedEffect(Unit) { if (!navController.popBackStack()) navController.navigate("settings") }
                    }
                }
                composable(route = "settings/serve-every-profile") {
                    val server = (authState as? AuthState.LoggedIn)?.server
                    if (server != null) {
                        val model = remember(server.toString()) {
                            ServeEveryProfileModel(container.gatewayMigrationClient(server))
                        }
                        ServeEveryProfileRoute(
                            model = model,
                            onBack = { navController.popBackStack() },
                            onAskAgent = { prompt ->
                                val saved = container.sharedDraftStore.savePendingDraft(prompt, emptyList())
                                if (saved) {
                                    navController.navigateSingleTop(ShortcutDestination.shareRoute())
                                }
                                saved
                            },
                        )
                    } else {
                        LaunchedEffect(Unit) { if (!navController.popBackStack()) navController.navigate("settings") }
                    }
                }
                composable(
                    route = "move/{source}",
                    arguments = listOf(navArgument("source") { type = NavType.StringType }),
                ) { entry ->
                    val sourceId = entry.arguments?.getString("source").orEmpty()
                    val servers by container.authRepository.servers.collectAsStateWithLifecycle()
                    MoveToHermesRoute(
                        sourceId = sourceId,
                        servers = servers.servers,
                        environment = remember(sourceId) { container.moveToHermes() },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(
                    route = "screen/{profile}?takeover={takeover}",
                    arguments = listOf(
                        navArgument("profile") { type = NavType.StringType },
                        navArgument("takeover") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                    ),
                ) { entry ->
                    val server = (authState as? AuthState.LoggedIn)?.server
                    val profile = entry.arguments?.getString("profile").orEmpty()
                    if (server != null && profile.isNotBlank()) {
                        ScreenRoute(
                            // iOS builds one `BotClient` per Screen (`ScreenView.swift:30-34`), so
                            // the environment is remembered for the Profile this entry names.
                            environment = remember(server, profile) {
                                container.screenEnvironment(server, profile, title = profile)
                            },
                            onBack = { navController.popBackStack() },
                            takesOverWhenLive = entry.arguments?.getBoolean("takeover") == true,
                        )
                    } else {
                        LaunchedEffect(Unit) {
                            if (!navController.popBackStack()) navController.navigate("settings")
                        }
                    }
                }
                if (BuildConfig.DEBUG) {
                    composable(
                        route = "kanban-lab?scenario={scenario}",
                        arguments = listOf(
                            navArgument("scenario") {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        val scenario = entry.arguments?.getString("scenario")
                        val server = (authState as? AuthState.LoggedIn)?.server
                        val fixture = scenario?.takeIf(supportedKanbanLabScenarios::contains)
                        if (fixture != null) {
                            KanbanLabRoute(
                                repository = remember(fixture) { KanbanLabFixtureDataSource(fixture) },
                                viewModelKey = "kanban-lab-fixture:$fixture",
                                liveTiming = if (fixture == "offline" || fixture == "delayed") {
                                    KanbanLiveTiming(
                                        reconnectDelaysMillis = listOf(50),
                                        failuresBeforePolling = 1,
                                        coalescingDelayMillis = 20,
                                        pollingIntervalMillis = 30_000,
                                        initialPollingDelayMillis = if (fixture == "offline") 50 else null,
                                    )
                                } else {
                                    KanbanLiveTiming()
                                },
                                onBack = { navController.popBackStack() },
                            )
                        } else if (server != null) {
                            KanbanLabRoute(
                                repository = container.kanbanRepository(server),
                                viewModelKey = "kanban-lab:$activeServerKey",
                                serverId = ServerRegistry.normalizedId(server),
                                boardSelectionStore = container.localSettingsRepository,
                                backend = if (container.isHermesHost(server)) KanbanBackend.Hermes else KanbanBackend.Webui,
                                onBack = { navController.popBackStack() },
                            )
                        } else {
                            LaunchedEffect(Unit) {
                                navController.navigate("onboarding") {
                                    popUpTo(navController.graph.id) { inclusive = true }
                                }
                            }
                        }
                    }
                }
            }
            if (appLockState.showsLockWindow) {
                val lockScope = rememberCoroutineScope()
                AppLockScreen(
                    state = appLockState,
                    onUnlock = { lockScope.launch { container.appLock.unlock() } },
                    onContinue = { container.appLock.continueWithoutPasscode() },
                )
            }
            }
        }
    }
}

internal fun usesRegularWidthSessionLayout(screenWidthDp: Int): Boolean = screenWidthDp >= 840

/**
 * The Settings destination, optionally opening its Add Server sheet straight away (#377) or
 * its Notifications section (#863).
 */
internal fun settingsRoute(openAddServer: Boolean = false, openNotifications: Boolean = false): String =
    when {
        openAddServer && openNotifications -> "settings?addServer=true&openNotifications=true"
        openAddServer -> "settings?addServer=true"
        openNotifications -> "settings?openNotifications=true"
        else -> "settings"
    }

@Composable
private fun currentWindowWidthDp(): Int {
    val widthPixels = LocalWindowInfo.current.containerSize.width
    return with(LocalDensity.current) { widthPixels.toDp().value.roundToInt() }
}

internal fun regularWidthDestinationRoute(route: String, usesRegularWidthLayout: Boolean): String {
    if (!usesRegularWidthLayout || !route.startsWith("chat/")) return route
    val destination = route.removePrefix("chat/")
    val encodedSessionId = destination.substringBefore('?').takeIf { it.isNotBlank() } ?: return route
    val query = destination.substringAfter('?', missingDelimiterValue = "")
    val consumeShare = query.split('&').any { it == "consumeShare=true" }
    val autoStartVoice = query.split('&').any { it == "autoStartVoice=true" }
    return "sessions?openSessionId=$encodedSessionId&openSessionConsumeShare=$consumeShare&openSessionAutoVoice=$autoStartVoice"
}

@Composable
internal fun RegularWidthSessionContainer(
    sidebar: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .width(340.dp)
                .widthIn(min = 280.dp, max = 420.dp)
                .fillMaxHeight(),
        ) {
            sidebar()
        }
        VerticalDivider()
        Box(Modifier.weight(1f).fillMaxHeight()) {
            detail()
        }
    }
}

@Composable
private fun RegularWidthEmptyDetail(
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                localizedString("Select a Chat"),
                style = MaterialTheme.typography.headlineSmall,
            )
            Button(onClick = onNewChat) {
                Text(localizedString("New Chat"))
            }
        }
    }
}

@Composable
private fun SecureStorageRecoveryScreen(
    onResetSecureStorage: suspend () -> Result<Unit>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resetFailureMessage = localizedString("Could not reset secure storage.")
    var isResetting by remember { mutableStateOf(false) }
    var resetError by remember { mutableStateOf<String?>(null) }
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 480.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(localizedString("Secure storage needs recovery"), style = MaterialTheme.typography.headlineSmall)
            Text(
                localizedString("Hermex could not open its encrypted account data. Resetting removes saved servers, sign-in cookies, and custom headers from this device."),
                style = MaterialTheme.typography.bodyMedium,
            )
            resetError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                enabled = !isResetting,
                onClick = {
                    isResetting = true
                    resetError = null
                    scope.launch {
                        onResetSecureStorage()
                            .onSuccess { (context as? Activity)?.recreate() }
                            .onFailure { error ->
                                resetError = error.message ?: resetFailureMessage
                                isResetting = false
                            }
                    }
                },
            ) {
                if (isResetting) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                } else {
                    Text(localizedString("Reset secure data"))
                }
            }
        }
    }
}

private fun androidx.navigation.NavHostController.navigateSingleTop(route: String) {
    navigate(route) {
        launchSingleTop = true
        restoreState = true
    }
}

/** The sessions route carrying a validated bot deep link's destination. */
private fun botDeepLinkRoute(destination: BotDestination): String =
    "sessions?botDestination=${Uri.encode(BotDeepLink.routeValue(destination))}"

/** The bot deep link's destination, when this intent is one (`hermes-agent://bot?...`). */
internal fun Intent.hermexBotDestination(): BotDestination? =
    BotDeepLink.destination(data?.toString())

/**
 * The `startingFolder` query for a chat route (#1683): the lane folder a fresh session starts
 * in, URL-encoded because a host path carries `/`, spaces and `?`. Absent when there is none,
 * so an ordinary open keeps today's route.
 */
private fun startingFolderQuery(startingFolder: String?): String =
    if (startingFolder.isNullOrEmpty()) "" else "&startingFolder=${Uri.encode(startingFolder)}"

internal fun Intent.hermexRoute(): String? {
    val uri = data ?: return null
    if (uri.scheme != "hermes-agent") return null
    return when (uri.host?.lowercase()) {
        "share" -> ShortcutDestination.shareRoute()
        "sessions" -> ShortcutDestination.sessionsRoute(uri.getQueryParameter("shortcutAction"))
        "new-chat" -> ShortcutDestination.sessionsRoute(ShortcutDestination.NewSessionAction)
        "new-chat-voice" -> ShortcutDestination.sessionsRoute(ShortcutDestination.NewVoiceSessionAction)
        "new-chat-profile" -> uri.getQueryParameter("profile")
            ?.takeIf { it.isNotBlank() }
            ?.let { profile -> ShortcutDestination.sessionsRoute(ShortcutDestination.NewProfileSessionAction, profile) }
            ?: ShortcutDestination.sessionsRoute(ShortcutDestination.NewSessionAction)
        "chat", "session" -> uri.hermexSessionId()
            ?.let { sessionId -> "chat/${Uri.encode(sessionId)}" }
        "bot-widget" -> BotWidgetDestination.parse(uri.toString())
            ?.let { destination ->
                "sessions?botWidgetEntity=${Uri.encode(destination.entityId)}&botWidgetNonce=${System.currentTimeMillis()}"
            }
        "usage" -> HermesUsageDestination.parse(uri.toString())?.let { "panels?section=insights" }
        "settings" -> "settings"
        "panels" -> uri.getQueryParameter("section")?.takeIf { it.isNotBlank() }?.let { "panels?section=${Uri.encode(it)}" } ?: "panels"
        "kanban-lab" -> if (BuildConfig.DEBUG) {
            uri.getQueryParameter("scenario")
                ?.lowercase()
                ?.takeIf(supportedKanbanLabScenarios::contains)
                ?.let { "kanban-lab?scenario=${Uri.encode(it)}" }
                ?: "kanban-lab"
        } else {
            null
        }
        else -> null
    }
}

internal fun Intent.hermexServerId(): String? = data
    ?.takeIf {
        it.scheme == "hermes-agent" &&
            (it.host.equals("chat", ignoreCase = true) || it.host.equals("session", ignoreCase = true))
    }
    ?.let { uri ->
        sequenceOf("serverId", "server_id")
            .mapNotNull(uri::getQueryParameter)
            .firstOrNull { it.isNotBlank() }
    }

/**
 * The bot a Bot widget's tap names, when this intent is one of its `bot-widget` links
 * (`BotWidgetDestination`); null for every other intent.
 */
internal fun Intent.botWidgetDestination(): BotWidgetDestination? {
    val uri = data ?: return null
    if (!uri.scheme.equals("hermes-agent", ignoreCase = true)) return null
    if (!uri.host.equals(BotWidgetDestination.HOST, ignoreCase = true)) return null
    return BotWidgetDestination.parse(uri.toString())
}

/** The Usage screen a Limits widget's tap names, when this intent is one of its `usage` links. */
internal fun Intent.usageDestination(): HermesUsageDestination? {
    val uri = data ?: return null
    if (!uri.scheme.equals("hermes-agent", ignoreCase = true)) return null
    if (!uri.host.equals(HermesUsageDestination.HOST, ignoreCase = true)) return null
    return HermesUsageDestination.parse(uri.toString())
}

private fun Uri.hermexSessionId(): String? =
    sequenceOf("sessionId", "id", "session_id")
        .mapNotNull(::getQueryParameter)
        .firstOrNull { it.isNotBlank() }

/**
 * Whether this tap asks for the parent of a subagent's session (iOS
 * `PushNotificationRouter.hermesDestination` sets `opensParent` from `is_subagent` and writes it
 * as the `subagent=1` query item on the session link).
 */
internal fun Intent.hermexOpensParentConversation(): Boolean = data?.let { uri ->
    uri.scheme == "hermes-agent" &&
        (uri.host.equals("chat", ignoreCase = true) || uri.host.equals("session", ignoreCase = true)) &&
        uri.getQueryParameter(RelayPushTap.SUBAGENT_PARAMETER) == RelayPushTap.SUBAGENT_VALUE
} == true

/** What a subagent's push resolved to before navigation. */
internal sealed interface PushedParentOpening {
    /** The conversation to open: the session that delegated to the pushed one, or the pushed one. */
    data class Chat(val sessionId: String) : PushedParentOpening

    /**
     * Nothing this tap can prove how to open — no Profile has the key, more than one does, the
     * parent ended in compression, or a read failed (iOS `HermesSessionLookup`'s `.gone`/
     * `.ambiguous`/thrown error). The app stays where it is.
     */
    data object Unresolved : PushedParentOpening
}

/**
 * Resolves a tapped subagent push to its conversation (iOS `HermesSessionLookup.resolve`), on
 * the server the link names. The Profile is the one the preview wrote back; without one every
 * Profile is read, exactly as iOS does with previews off.
 *
 * The server's saved connection is used whatever screen is open — the registry picks the
 * account, never the active server — so a tap from a cold start resolves the same way.
 */
private suspend fun Intent.openPushedParentConversation(container: AppContainer): PushedParentOpening {
    val sessionId = data?.hermexSessionId() ?: return PushedParentOpening.Unresolved
    val serverId = hermexServerId() ?: return PushedParentOpening.Unresolved
    val account = container.authRepository.servers.value.servers.firstOrNull { it.id == serverId }
        ?: return PushedParentOpening.Unresolved
    val baseUrl = account.urlString.toHttpUrlOrNull() ?: return PushedParentOpening.Unresolved
    val resolver = RelayPushConversationResolver(HostRelayPushSessionSource(container.apiClient(baseUrl)))
    val profile = data?.getQueryParameter("profile")
    return try {
        when (val target = resolver.resolve(sessionId, profile = profile, opensParent = true)) {
            is RelayPushOpenTarget.Session -> PushedParentOpening.Chat(target.sessionId)
            RelayPushOpenTarget.Unresolved -> PushedParentOpening.Unresolved
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        // A Profile that couldn't be read leaves the link unproven; nothing opens.
        PushedParentOpening.Unresolved
    }
}

private fun ShortcutDestination.sessionsRoute(action: String? = null, profile: String? = null): String {
    val supportedAction = supportedAction(action) ?: return "sessions"
    val profileQuery = profile?.takeIf { it.isNotBlank() }?.let { "&shortcutProfile=${Uri.encode(it)}" }.orEmpty()
    return "sessions?shortcutAction=$supportedAction&shortcutNonce=${System.currentTimeMillis()}$profileQuery"
}

private fun ShortcutDestination.shareRoute(): String =
    sessionsRoute(ShortcutDestination.ShareAction)
