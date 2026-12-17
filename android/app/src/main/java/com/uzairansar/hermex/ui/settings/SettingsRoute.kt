package com.uzairansar.hermex.ui.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.widthIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.uzairansar.hermex.R
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.ui.HermesSignInMethodPicker
import com.uzairansar.hermex.ui.rememberBrowserSignInPresenter
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.parseCustomHeaderLines
import com.uzairansar.hermex.data.preferences.displayModelTitle
import com.uzairansar.hermex.data.preferences.modelIdentifier
import com.uzairansar.hermex.data.preferences.normalizedProvider
import com.uzairansar.hermex.data.preferences.AppThemeMode
import com.uzairansar.hermex.data.preferences.CompletionPosition
import com.uzairansar.hermex.data.preferences.DictationProviderPreference
import com.uzairansar.hermex.data.preferences.LocalSettingsRepository
import com.uzairansar.hermex.data.preferences.StreamingSendBehavior
import com.uzairansar.hermex.data.preferences.ThinkingAndToolCards
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.repository.AuthState
import com.uzairansar.hermex.data.repository.CacheMaintenanceRepository
import com.uzairansar.hermex.ui.push.HermesPushNotificationsController
import com.uzairansar.hermex.push.HermesPushUpdateController
import com.uzairansar.hermex.push.HermexPushPlugin
import com.uzairansar.hermex.push.HermexPushPluginUpdate
import com.uzairansar.hermex.push.HermexPushUpdateOffer
import com.uzairansar.hermex.ui.push.HermesPushNotificationsSection
import com.uzairansar.hermex.ui.push.HermesPushPairingSession
import com.uzairansar.hermex.data.diagnostics.DiagnosticsStore
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.data.screen.BotScreenSettings
import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.data.security.AppLock
import com.uzairansar.hermex.data.security.AppLockMethod
import com.uzairansar.hermex.data.security.AppLockState
import com.uzairansar.hermex.ui.theme.HermexCardShape
import com.uzairansar.hermex.ui.shared.ModelPickerSelection
import com.uzairansar.hermex.ui.shared.ProfilePickerSelection
import com.uzairansar.hermex.ui.shared.SharedModelPickerSurface
import com.uzairansar.hermex.ui.shared.SharedPickerEmptyState
import com.uzairansar.hermex.ui.shared.SharedPickerRow
import com.uzairansar.hermex.ui.shared.SharedPickerSearchField
import com.uzairansar.hermex.ui.theme.HermexGlassShape
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import com.uzairansar.hermex.ui.theme.HermexSurfaceLevel
import com.uzairansar.hermex.ui.theme.HermesHeaderLogo
import com.uzairansar.hermex.ui.theme.hermexColorFromHex
import com.uzairansar.hermex.ui.theme.hermexGlass
import com.uzairansar.hermex.ui.notifications.AndroidNotificationPermissionPolicy
import com.uzairansar.hermex.ui.chat.StreamStatusNotifier
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.SecureContentEffect
import com.uzairansar.hermex.ui.hermes.UntestedHermesVersionNote
import com.uzairansar.hermex.ui.localization.localizedStringFormat

@Composable
fun SettingsRoute(
    authRepository: AuthRepository,
    localSettingsRepository: LocalSettingsRepository,
    cacheMaintenanceRepository: CacheMaintenanceRepository? = null,
    panelsRepository: PanelsRepository?,
    authState: AuthState,
    onBack: () -> Unit,
    onOpenArchivedSessions: () -> Unit = {},
    /** Opens the Move to Hermes screen for one webui server (#147). */
    onOpenMoveToHermes: (String) -> Unit = {},
    /** Opens the Screen for one Profile (#157), as iOS's Plugins page manages hermex-screen. */
    onOpenScreen: (String) -> Unit = {},
    /** Opens the dashboard-only Settings pages (#374/#375), 1:1 with iOS `SettingsServerPage`. */
    onOpenApiKeys: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
    onOpenConnectedApps: () -> Unit = {},
    onOpenServeEveryProfile: () -> Unit = {},
    /**
     * Hands back every Bot Screen hold on the active server when its switch is turned off
     * (#376), as iOS `BotScreenToggleSection` does (`SettingsServerPage.swift:473-476`).
     */
    onBotScreenDisabled: suspend (String) -> Unit = {},
    onSignedOut: () -> Unit,
    /**
     * How this screen gets its push session for one server. `AppContainer` supplies the
     * registrar over the app's one pairing document; the tests that render the screen without
     * a container get the inert session, which explains itself instead of offering a run.
     */
    pushSessionFor: (String) -> HermesPushPairingSession = { HermesPushPairingSession.Unavailable() },
    /** One server's hermex-push update checker (#1807); null in tests renders no callout. */
    pushUpdateControllerFor: (String) -> HermesPushUpdateController? = { null },
    /** Opens the hermex-push plugin's Tasks and Kanban settings (#1837). */
    onOpenPushAutomation: () -> Unit = {},
    /** Opens the Add Server sheet on arrival (the home switcher's Add Server…, #377). */
    startWithAddServer: Boolean = false,
    /** Scrolls to the Notifications section on arrival (the chat's notification offer, #863). */
    openNotifications: Boolean = false,
    /** The app's one diagnostics store (About -> Diagnostics, #1397); null in tests renders no count. */
    diagnosticsStore: DiagnosticsStore? = null,
    onOpenDiagnostics: () -> Unit = {},
    /**
     * The device-wide usage reports store ("Usage Reports" in About, #373); null in tests
     * renders the row as Off without reading prefs.
     */
    usageReports: com.uzairansar.hermex.data.usage.UsageReports? = null,
    onOpenUsageReports: () -> Unit = {},
    /**
     * Queues the triage prompt as a new chat draft on the active Hermes server (#1476).
     * Returns false when the text could not be saved, so About can show the failure alert.
     */
    onTroubleshootWithHermes: (String) -> Boolean = { false },
    /** The app-wide lock the Privacy toggle drives; the production caller passes `container.appLock`. */
    appLock: AppLock? = null,
) {
    val activeServerKey = (authState as? AuthState.LoggedIn)?.server?.toString() ?: "disconnected"
    val viewModel: SettingsViewModel = viewModel(
        key = "settings:$activeServerKey",
        factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return SettingsViewModel(
                    authRepository,
                    localSettingsRepository,
                    cacheMaintenanceRepository,
                    panelsRepository,
                    appLock = appLock,
                ) as T
            }

            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                @Suppress("UNCHECKED_CAST")
                return SettingsViewModel(
                    authRepository,
                    localSettingsRepository,
                    cacheMaintenanceRepository,
                    panelsRepository,
                    extras.createSavedStateHandle(),
                    appLock = appLock,
                ) as T
            }
        },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val appLockStateFlow = remember(appLock) { appLock?.state ?: MutableStateFlow(AppLockState()) }
    val appLockState by appLockStateFlow.collectAsStateWithLifecycle()
    LaunchedEffect(appLock) { appLock?.refreshCapability() }
    var handledStartWithAddServer by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startWithAddServer) {
        if (startWithAddServer && !handledStartWithAddServer) {
            handledStartWithAddServer = true
            viewModel.openAddServer()
        }
    }
    val latestOnSignedOut by rememberUpdatedState(onSignedOut)
    val loggedIn = authState as? AuthState.LoggedIn
    val context = LocalContext.current
    val activeAccount = state.serverSnapshot.servers.firstOrNull { it.id == state.serverSnapshot.activeServerId }
    val botScreenServerKey = activeAccount?.id
    val screenPreferences = remember(context) { BotScreenSettings.preferences(context) }
    var botScreenEnabled by remember(botScreenServerKey, screenPreferences) {
        mutableStateOf(
            botScreenServerKey != null && BotScreenSettings.isEnabled(screenPreferences, botScreenServerKey),
        )
    }
    val botScreenScope = rememberCoroutineScope()
    val appInfo = remember(context) { context.currentAndroidAppInfo() }
    val supportReport = remember(appInfo, state.serverSnapshot) {
        AndroidSupportReport.of(
            server = state.serverSnapshot.servers.firstOrNull { it.id == state.serverSnapshot.activeServerId },
            appInfo = appInfo,
        )
    }
    var showSupportDetails by rememberSaveable { mutableStateOf(false) }
    var troubleshootingCanNotOpen by rememberSaveable { mutableStateOf(false) }
    var diagnosticsCount by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(diagnosticsStore) {
        diagnosticsCount = diagnosticsStore?.let { store ->
            withContext(Dispatchers.IO) { store.entries().size }
        }
    }
    val appIconManager = remember(context) { AppIconManager(context) }
    var selectedAppIcon by remember(appIconManager) {
        mutableStateOf(runCatching(appIconManager::currentChoice).getOrDefault(AppIconChoice.Default))
    }
    var isAppIconPickerExpanded by rememberSaveable { mutableStateOf(false) }
    var showProviders by rememberSaveable { mutableStateOf(false) }
    var appIconErrorMessage by remember { mutableStateOf<String?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.handleResponseCompletionNotificationPermissionResult(granted)
    }
    // One controller per signed-in server. The screen owns no decision — the tap it forwards
    // is answered by `HermesPushNotificationsPolicy` — and it never writes the pairing: the
    // registrar in `push/` is the only writer (ADR-18). The session comes from the container
    // (#123), over the one `AndroidSecretStore` the app holds, so the row seeds from the
    // persisted document on its first frame instead of assuming the phone is unpaired.
    val latestAuthState = rememberUpdatedState(authState)
    val pushControllerHolder = remember { mutableStateOf<HermesPushNotificationsController?>(null) }
    val pushPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pushControllerHolder.value?.onPermissionResult(granted)
    }
    val pushScope = rememberCoroutineScope()
    val pushSession = remember(activeServerKey) { pushSessionFor(activeServerKey) }
    val pushController = remember(pushSession, activeServerKey) {
        HermesPushNotificationsController(
            session = pushSession,
            isSignedIn = { latestAuthState.value is AuthState.LoggedIn },
            notificationsPermissionGranted = { canPostAndroidNotifications(context) },
            scope = pushScope,
            requestNotificationPermission = {
                pushPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    }
    SideEffect { pushControllerHolder.value = pushController }
    val pushSnapshot = pushController.snapshot.collectAsStateWithLifecycle().value
    val pushState by pushController.state.collectAsStateWithLifecycle()
    val pushUpdateController = remember(activeServerKey) { pushUpdateControllerFor(activeServerKey) }
    val pushUpdateOfferFlow = remember(pushUpdateController) {
        pushUpdateController?.offer ?: MutableStateFlow<HermexPushUpdateOffer?>(null)
    }
    val pushUpdateOffer by pushUpdateOfferFlow.collectAsStateWithLifecycle()
    val pushUpdateBusy by (remember(pushUpdateController) {
        pushUpdateController?.isUpdating ?: MutableStateFlow(false)
    }).collectAsStateWithLifecycle()
    var confirmsPushPluginUpdate by rememberSaveable { mutableStateOf(false) }
    var hasAutoOfferedPushUpdate by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pushUpdateController) { pushUpdateController?.checkIfDue() }
    LaunchedEffect(openNotifications, pushUpdateOffer) {
        if (openNotifications && pushUpdateOffer != null && !hasAutoOfferedPushUpdate) {
            hasAutoOfferedPushUpdate = true
            confirmsPushPluginUpdate = true
        }
    }
    // The session owns the state (a registration or teardown can land while the screen is
    // open); the row follows it instead of assuming only this screen changes it.
    LaunchedEffect(pushState) { pushController.refresh() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val settingsListState = rememberLazyListState()
    LaunchedEffect(openNotifications, loggedIn) {
        if (openNotifications && loggedIn != null) {
            settingsListState.scrollToItem(NOTIFICATIONS_SECTION_INDEX)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event == SettingsEvent.SignedOut) latestOnSignedOut()
        }
    }

    DisposableEffect(lifecycleOwner, context, viewModel, appIconManager, pushController, appLock) {
        fun refreshNotificationPermission() {
            viewModel.refreshResponseCompletionNotificationPermission(
                canPostNotifications = canPostAndroidNotifications(context),
            )
            // The screen appearing or returning to the foreground is also when a journaled
            // preference write is retried (iOS `HermexPushProvisioner.reload()`).
            pushController.onResume()
            // The screen lock or biometrics may have changed in Android Settings.
            appLock?.refreshCapability()
        }

        fun refreshAppIcon() {
            appIconManager.ensureValidSelection()
                .onSuccess {
                    selectedAppIcon = it
                    appIconErrorMessage = null
                }
                .onFailure { appIconErrorMessage = it.message ?: "Unable to read the launcher icon." }
        }

        refreshNotificationPermission()
        refreshAppIcon()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshNotificationPermission()
                refreshAppIcon()
                viewModel.refreshProfileServing()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize()) {
            SettingsHeader(onBack)
            LazyColumn(
            state = settingsListState,
            modifier = Modifier
                .weight(1f)
                .navigationBarsPadding()
                .testTag("settings_list"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 36.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                SettingsSection(title = "Identity") {
                    IdentitySummary(
                        displayName = state.sessionIdentitySettings.displayName,
                        initials = state.sessionIdentitySettings.initials,
                        headerColorHex = state.headerLogoColorHex,
                        onDisplayNameChange = viewModel::setSessionIdentityDisplayName,
                        onInitialsChange = viewModel::setSessionIdentityInitials,
                    )
                }
            }
            item {
                SettingsSection(title = "Archived Sessions") {
                    SettingsAccessoryRow(
                        label = localizedString("Archived Sessions"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_archive_box,
                        onClick = onOpenArchivedSessions,
                    )
                }
            }
            item {
                SettingsSection(title = "Appearance") {
                    SettingsPickerRow(
                        label = localizedString("Theme"),
                        value = state.themeMode.label,
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_half_filled_theme_circle,
                        onClick = {
                            val nextIndex = (AppThemeMode.entries.indexOf(state.themeMode) + 1) % AppThemeMode.entries.size
                            viewModel.setThemeMode(AppThemeMode.entries[nextIndex])
                        },
                    )
                    SettingsDivider()
                    HeaderLogoColorSettings(
                        selectedHex = state.headerLogoColorHex,
                        onSelected = viewModel::setHeaderLogoColorHex,
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Tint New Chat & Send"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_paintbrush,
                        value = state.tintPrimaryActionsWithThemeColor,
                        onValueChange = viewModel::setTintPrimaryActionsWithThemeColor,
                    )
                    SettingsFootnote("Apply your header color to these primary buttons.")
                    SettingsDivider()
                    AppIconSettingsPicker(
                        selected = selectedAppIcon,
                        isExpanded = isAppIconPickerExpanded,
                        errorMessage = appIconErrorMessage,
                        onToggleExpanded = { isAppIconPickerExpanded = !isAppIconPickerExpanded },
                        onSelect = { choice ->
                            appIconErrorMessage = null
                            appIconManager.setChoice(choice)
                                .onSuccess {
                                    selectedAppIcon = it
                                    isAppIconPickerExpanded = false
                                }
                                .onFailure { error ->
                                    selectedAppIcon = runCatching(appIconManager::currentChoice)
                                        .getOrDefault(AppIconChoice.Default)
                                    appIconErrorMessage = error.message ?: "Unable to update the launcher icon."
                                    isAppIconPickerExpanded = true
                                }
                        },
                    )
                }
            }
            item {
                SettingsSection(title = "Interaction") {
                    SettingsToggleRow(
                        label = localizedString("Haptic Feedback"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_haptic_phone,
                        value = state.hapticsEnabled,
                        onValueChange = viewModel::setHapticsEnabled,
                    )
                    if (state.hapticsEnabled) {
                        SettingsDivider()
                        SettingsToggleRow(
                            label = localizedString("Pulse While Streaming"),
                            iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_waveform,
                            value = state.streamingPulseEnabled,
                            onValueChange = viewModel::setStreamingPulseEnabled,
                        )
                        SettingsFootnote(localizedString("A light tick as each reply streams in."))
                    }
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Response Complete Alerts"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_bell,
                        value = state.responseCompletionNotificationsEnabled,
                        onValueChange = { enabled ->
                            if (!enabled) {
                                viewModel.setResponseCompletionNotificationsEnabled(false, "Android notifications disabled.")
                            } else if (canPostAndroidNotifications(context)) {
                                viewModel.setResponseCompletionNotificationsEnabled(true, "Android notifications allowed.")
                            } else if (hasPostNotificationPermission(context)) {
                                viewModel.setResponseCompletionNotificationsEnabled(false, "Enable Hermex notifications in Android Settings.")
                                openAndroidAppSettings(context)
                            } else {
                                viewModel.markResponseCompletionNotificationPermissionRequested()
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    )
                    responseCompletionNotificationStatusText(state, context)?.let { SettingsFootnote(it) }
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Show Response Excerpts"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_bell,
                        value = state.chatDisplaySettings.showsStatusNotificationResponseExcerpts,
                        enabled = state.responseCompletionNotificationsEnabled,
                        onValueChange = viewModel::setShowsStatusNotificationResponseExcerpts,
                    )
                    SettingsFootnote("Include the latest response text in Android status and completion notifications.")
                    SettingsDivider()
                    SettingsPickerRow(
                        label = localizedString("Send While Responding"),
                        value = state.streamingSendBehavior.settingsDescription,
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_message_arrow,
                        onClick = {
                            val entries = StreamingSendBehavior.entries
                            val nextIndex = (entries.indexOf(state.streamingSendBehavior) + 1) % entries.size
                            viewModel.setStreamingSendBehavior(entries[nextIndex])
                        },
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Dismiss keyboard after sending"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_chevron_down,
                        value = state.composerPreferences.dismissKeyboardAfterSend,
                        onValueChange = viewModel::setDismissKeyboardAfterSend,
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Send with Return"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_arrow_up,
                        value = state.composerPreferences.returnSends,
                        onValueChange = viewModel::setReturnSends,
                    )
                    SettingsFootnote(localizedString("Shift-Return adds a new line on a hardware keyboard."))
                    SettingsDivider()
                    SettingsPickerRow(
                        label = localizedString("Dictation Provider"),
                        value = localizedString(state.dictationProviderPreference.settingsDescription),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_mic,
                        onClick = {
                            val entries = DictationProviderPreference.entries
                            val nextIndex = (entries.indexOf(state.dictationProviderPreference) + 1) % entries.size
                            viewModel.setDictationProviderPreference(entries[nextIndex])
                        },
                    )
                    SettingsFootnote("On-device only keeps composer dictation audio off your Hermes server.")
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Prompt Cache Timer"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_flame,
                        value = state.composerPreferences.showsPromptCacheTimer,
                        onValueChange = viewModel::setShowsPromptCacheTimer,
                    )
                }
            }
            if (appLock != null) {
                item {
                    SettingsSection(title = "Privacy") {
                        SettingsToggleRow(
                            label = localizedString(appLockTitleKey(appLockState.capability.method)),
                            iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_lock,
                            value = appLockState.isEnabled,
                            // Without a screen lock it can still be turned off: nothing could
                            // unlock it anyway (iOS `AppLockSection`).
                            enabled = !appLockState.isAuthenticating &&
                                (appLockState.capability.hasPasscode || appLockState.isEnabled),
                            onValueChange = viewModel::setAppLockEnabled,
                            switchTestTag = "settings_app_lock_toggle",
                        )
                        SettingsFootnote(
                            if (appLockState.capability.hasPasscode) {
                                localizedString("Notifications, Live Activities and sharing still show content.")
                            } else {
                                localizedString("Set a screen lock in Android Settings to use this.")
                            },
                        )
                    }
                }
            }
            item {
                SettingsSection(title = "Chat") {
                    SettingsToggleRow(
                        label = localizedString("Explain approvals in plain words"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_chat_bubbles,
                        value = state.chatDisplaySettings.explainsApprovals,
                        onValueChange = viewModel::setExplainsApprovals,
                    )
                    SettingsFootnote(
                        localizedString(
                            "Asks the Hermes server’s model for a short summary of each approval. Chats on a webui server don’t show one.",
                        ),
                    )
                    SettingsDivider()
                    // iOS SettingsAppPages.swift:82-105: one three-state picker replaces the
                    // old cards / expand-thinking / expand-tools toggles (#1254).
                    SettingsPickerRow(
                        label = localizedString("Thinking & Tools"),
                        value = localizedString(state.chatDisplaySettings.thinkingAndToolCards.title),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_lucide_brain,
                        onClick = {
                            val entries = ThinkingAndToolCards.entries
                            val nextIndex = (entries.indexOf(state.chatDisplaySettings.thinkingAndToolCards) + 1) % entries.size
                            viewModel.setThinkingAndToolCards(entries[nextIndex])
                        },
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Fold Finished Turns"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_expand_vertical,
                        value = state.chatDisplaySettings.foldsSettledTurns,
                        onValueChange = viewModel::setFoldsSettledTurns,
                    )
                    SettingsFootnote(localizedString("Collapses a finished turn behind one row."))
                    SettingsDivider()
                    SettingsPickerRow(
                        label = localizedString("Position after response completes"),
                        value = localizedString(state.composerPreferences.completionPosition.title),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_align_right,
                        onClick = {
                            val entries = CompletionPosition.entries
                            val nextIndex = (entries.indexOf(state.composerPreferences.completionPosition) + 1) % entries.size
                            viewModel.setCompletionPosition(entries[nextIndex])
                        },
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Streamed Text Animation"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_sparkles,
                        value = state.chatDisplaySettings.streamedTextAnimationEnabled,
                        onValueChange = viewModel::setStreamedTextAnimationEnabled,
                    )
                    SettingsFootnote("Fades words in as a response streams. Turn off to show text instantly.")
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Message Timestamps"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_clock,
                        value = state.chatDisplaySettings.showsAssistantTurnTimestamps,
                        onValueChange = viewModel::setShowsAssistantTurnTimestamps,
                    )
                    SettingsFootnote("Adds a small marker and time above each response.")
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Response Speed"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_lucide_chart_column_increasing,
                        value = state.chatDisplaySettings.showsResponseSpeed,
                        onValueChange = viewModel::setShowsResponseSpeed,
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Wrap Lines"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_wrap_line,
                        value = state.chatDisplaySettings.wrapsCodeBlockLines,
                        onValueChange = viewModel::setWrapsCodeBlockLines,
                    )
                    SettingsFootnote("Wraps long code lines to fit the screen instead of scrolling sideways.")
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Right-to-Left Chat Layout"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_align_right,
                        value = state.chatDisplaySettings.rtlChatLayoutEnabled,
                        onValueChange = viewModel::setRtlChatLayoutEnabled,
                    )
                    SettingsFootnote("Lays out messages and the composer right-to-left while code and tool output stay left-to-right.")
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Hide Attachment Paths"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_eye_slash,
                        value = state.chatDisplaySettings.hidesAttachmentPaths,
                        onValueChange = viewModel::setHidesAttachmentPaths,
                    )
                    SettingsFootnote("Hides appended file paths while keeping attachment previews and server delivery intact.")
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Files Button"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_lucide_folder,
                        value = state.chatDisplaySettings.showsChatFilesButton,
                        onValueChange = viewModel::setShowsChatFilesButton,
                    )
                    SettingsDivider()
                    SettingsToggleRow(
                        label = localizedString("Git Actions"),
                        iconRes = com.uzairansar.hermex.R.drawable.ic_hermex_git_branch,
                        value = state.chatDisplaySettings.showsChatGitControls,
                        onValueChange = viewModel::setShowsChatGitControls,
                    )
                    SettingsFootnote(
                        localizedString(
                            "Hides the git button, the commit controls, and the file changes recap in chat.",
                        ),
                    )
                }
            }
            item {
                SettingsSection(title = "Main Page") {
                    SettingsToggleRow(
                        label = localizedString("Tasks"),
                        value = state.mainPageDisplaySettings.showTasks,
                        onValueChange = viewModel::setShowTasksSection,
                    )
                    SettingsToggleRow(
                        label = localizedString("Kanban"),
                        value = state.mainPageDisplaySettings.showKanban,
                        onValueChange = viewModel::setShowKanbanSection,
                    )
                    SettingsToggleRow(
                        label = localizedString("Skills"),
                        value = state.mainPageDisplaySettings.showSkills,
                        onValueChange = viewModel::setShowSkillsSection,
                    )
                    SettingsToggleRow(
                        label = localizedString("Memory"),
                        value = state.mainPageDisplaySettings.showMemory,
                        onValueChange = viewModel::setShowMemorySection,
                    )
                    SettingsToggleRow(
                        label = localizedString("Insights"),
                        value = state.mainPageDisplaySettings.showInsights,
                        onValueChange = viewModel::setShowInsightsSection,
                    )
                    SettingsToggleRow(
                        label = localizedString("Active Profile"),
                        value = state.mainPageDisplaySettings.showActiveProfile,
                        onValueChange = viewModel::setShowActiveProfileSection,
                    )
                    SettingsToggleRow(
                        label = localizedString("Projects"),
                        value = state.mainPageDisplaySettings.showProjects,
                        onValueChange = viewModel::setShowProjectsSection,
                    )
                    SettingsFootnote("Turn off entries you do not use to shorten the top of the session list.")
                }
            }
            item {
                // iOS "Preview" card (#498): unfinished Bot Mode stays behind a default-off,
                // app-wide switch. Removal rule: the card and its gate go in the release PR
                // that ships Bot Mode.
                SettingsSection(title = "Preview") {
                    SettingsToggleRow(
                        label = localizedString("Bot Mode (beta)"),
                        value = state.botModeEnabled,
                        onValueChange = viewModel::setBotModeEnabled,
                        switchTestTag = "settings_bot_mode_toggle",
                    )
                    SettingsFootnote(
                        "Bot Mode is unfinished. It adds a Sessions/Bots switch to the session list.",
                    )
                }
            }
            item {
                SettingsSection(title = "Servers") {
                    if (state.serverSnapshot.servers.isEmpty()) {
                        Text(localizedString("No servers configured."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                    } else {
                        state.serverSnapshot.servers.forEach { account ->
                            ServerAccountRow(
                                displayName = account.displayName,
                                url = account.urlString,
                                initials = account.initials,
                                headerColorHex = account.headerLogoColorHex,
                                isActive = account.id == state.serverSnapshot.activeServerId,
                                headerCount = state.customHeadersByServer[account.id]?.size ?: 0,
                                reportedVersion = account.serverVersion,
                                onActivate = { viewModel.activateServer(account.id) },
                                onEditIdentity = { viewModel.openIdentityEditor(account) },
                                onEditHeaders = { viewModel.openHeaderEditor(account) },
                                onClearCache = { viewModel.requestClearCache(account) },
                                onForget = { viewModel.requestForgetServer(account) },
                            )
                        }
                    }
                    Spacer(Modifier.height(9.dp))
                    HermexPillButton(
                        label = if (state.isAddingServer) "Adding..." else "Add Server",
                        onClick = viewModel::openAddServer,
                        enabled = !state.isAddingServer,
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(9.dp))
                    Text(
                        localizedString("Server URLs, custom headers, and cookies are stored in Android encrypted storage."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Spacer(Modifier.height(9.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val activeServer = state.serverSnapshot.servers.firstOrNull { it.id == state.serverSnapshot.activeServerId }
                        HermexPillButton(
                            label = if (state.isMaintainingCache) "Cleaning..." else "Clean Expired Cache",
                            onClick = viewModel::runCacheMaintenance,
                            enabled = cacheMaintenanceRepository != null && !state.isMaintainingCache,
                        )
                        HermexPillButton(
                            label = if (state.isClearingCache) "Clearing..." else "Clear Active Cache",
                            onClick = { activeServer?.let(viewModel::requestClearCache) },
                            enabled = activeServer != null && cacheMaintenanceRepository != null && !state.isClearingCache,
                        )
                    }
                }
            }
            item {
                SettingsSection(title = MOVE_TO_HERMES_SECTION) {
                    SettingsMoveToHermes(servers = state.serverSnapshot.servers, onOpen = onOpenMoveToHermes)
                }
            }
            item {
                SettingsSection(title = SCREEN_SECTION) {
                    SettingsScreens(
                        profiles = state.profiles,
                        activeProfile = state.activeProfile,
                        onOpen = onOpenScreen,
                    )
                }
            }
            item {
                SettingsSection(title = "Active Server") {
                    when {
                        panelsRepository == null -> Text(localizedString("Connect to a server to manage active-server settings."), style = MaterialTheme.typography.bodySmall)
                        state.isLoadingServerSettings -> CircularProgressIndicator(strokeWidth = 2.dp)
                        else -> {
                            DetailLine(localizedString("Status"), if (loggedIn != null) "Signed in" else "Signed out")
                            DetailLine(localizedString("URL"), loggedIn?.server?.toString() ?: "Not configured")
                            DetailLine(localizedString("Version"), state.serverSettings?.webuiVersion ?: "Unknown")
                            // The host's update standing (#211), under the Version row as on iOS
                            // (`SettingsServerPage.swift:163`). The version the card shows is the
                            // saved release, and a finished update writes the one it installed back.
                            HermesUpdateSection(
                                host = panelsRepository.updateHost(),
                                serverKey = activeServerKey,
                                version = state.serverSnapshot.servers
                                    .firstOrNull { it.id == state.serverSnapshot.activeServerId }
                                    ?.serverVersion,
                                onUpdated = viewModel::recordHostUpdateVersion,
                            )
                            state.serverSettings?.botName?.takeIf { it.isNotBlank() }?.let { DetailLine(localizedString("Bot Name"), it) }
                            ServerUpdateControls(state, viewModel)
                            if (activeAccount?.kind == ServerKind.Dashboard) {
                                SettingsDivider()
                                // iOS's "Bot Screen (beta)" switch (#1567, #376): per-server, off by
                                // default, and turning it off hands back any control it held.
                                SettingsToggleRow(
                                    label = localizedString("Bot Screen (beta)"),
                                    value = botScreenEnabled,
                                    switchTestTag = "bot_screen_toggle",
                                    onValueChange = { enabled ->
                                        botScreenEnabled = enabled
                                        val serverKey = botScreenServerKey
                                        if (serverKey != null) {
                                            BotScreenSettings.setEnabled(screenPreferences, serverKey, enabled)
                                            if (!enabled) {
                                                botScreenScope.launch { onBotScreenDisabled(serverKey) }
                                            }
                                        }
                                    },
                                )
                                SettingsFootnote(
                                    localizedString(
                                        "Watch and control this host's screen. Anyone with this server's login could do the same.",
                                    ),
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            SettingsPickerSummaryRow(
                                title = localizedString("Default Model"),
                                value = defaultModelLabel(state),
                                onClick = viewModel::openDefaultModelPicker,
                                enabled = !state.isLoadingServerSettings,
                            )
                            Spacer(Modifier.height(12.dp))
                            SettingsPickerSummaryRow(
                                title = localizedString("Default Profile"),
                                value = defaultProfileLabel(state),
                                onClick = viewModel::openDefaultProfilePicker,
                                enabled = !state.isLoadingServerSettings,
                            )
                            Spacer(Modifier.height(12.dp))
                            SettingsPickerSummaryRow(
                                title = localizedString("Providers"),
                                value = providerSummaryLabel(state),
                                onClick = { showProviders = true },
                                enabled = !state.isLoadingServerSettings,
                            )
                            if (activeAccount?.kind == ServerKind.Dashboard) {
                                // The active Hermes server's API keys, plugins and connected apps
                                // (#1318/#1582/#1629), then a Webapp's unserved Profiles (#1611),
                                // as iOS `SettingsServerPage.hermesSections` orders them.
                                SettingsDivider()
                                SettingsActionRow(
                                    label = localizedString("API Keys"),
                                    value = "",
                                    onClick = onOpenApiKeys,
                                )
                                SettingsDivider()
                                SettingsActionRow(
                                    label = localizedString("Plugins"),
                                    value = "",
                                    onClick = onOpenPlugins,
                                )
                                SettingsDivider()
                                SettingsActionRow(
                                    label = localizedString("Connected Apps"),
                                    value = "",
                                    onClick = onOpenConnectedApps,
                                )
                                state.profileServing?.let { serving ->
                                    if (serving.reason != null) {
                                        SettingsDivider()
                                        ProfileServingRow(
                                            serving = serving,
                                            onOpen = onOpenServeEveryProfile,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (loggedIn != null) {
                item {
                    // iOS puts this on the saved connection's own screen (f4b4f147). Android
                    // has one connection per server and no separate bot-connection screen
                    // (ADR-17), so the server it belongs to is the active one, here.
                    SettingsSection(title = "Notifications") {
                        pushUpdateOffer?.let { offer ->
                            PushPluginUpdateCallout(
                                offer = offer,
                                busy = pushUpdateBusy,
                                onUpdate = { confirmsPushPluginUpdate = true },
                            )
                            SettingsDivider()
                        }
                        HermesPushNotificationsSection(
                            snapshot = pushSnapshot,
                            onAction = { action -> pushController.onAction(action) },
                            onDismissDialog = { pushController.dismissDialog() },
                            onPreferenceChanged = { preference, checked ->
                                pushController.onPreferenceChanged(preference, checked)
                            },
                        )
                        if (pushSnapshot.preferences != null) {
                            SettingsDivider()
                            SettingsActionRow(
                                label = localizedString("Tasks and Kanban"),
                                value = "",
                                onClick = onOpenPushAutomation,
                            )
                            SettingsFootnote(localizedString("Set on the host, for every paired device."))
                        }
                    }
                }
            }
            item {
                SettingsSection(title = "Android & Shortcuts") {
                    SettingsActionRow(
                        label = localizedString("Open Hermex Settings"),
                        value = "Permissions, notifications, and app shortcuts",
                        onClick = { openAndroidAppSettings(context) },
                    )
                }
            }
            item {
                SettingsSection(title = "Sessions") {
                    SettingsToggleRow(
                        label = localizedString("Message Count"),
                        value = state.sessionRowDisplaySettings.showMessageCount,
                        onValueChange = viewModel::setSessionRowShowMessageCount,
                    )
                    SettingsToggleRow(
                        label = localizedString("Workspace"),
                        value = state.sessionRowDisplaySettings.showWorkspace,
                        onValueChange = viewModel::setSessionRowShowWorkspace,
                    )
                    SettingsToggleRow(
                        label = localizedString("Cron Sessions"),
                        value = state.sessionRowDisplaySettings.showCronSessions,
                        onValueChange = viewModel::setShowCronSessions,
                    )
                    SettingsToggleRow(
                        label = localizedString("CLI Sessions"),
                        value = state.showCliSessions,
                        enabled = !state.isSavingCliSessions,
                        switchTestTag = "cli_sessions_switch",
                        onValueChange = viewModel::setShowCliSessions,
                    )
                    SettingsToggleRow(
                        label = localizedString("Claude Code Sessions"),
                        value = state.showClaudeCodeSessions,
                        enabled = state.showCliSessions && !state.isSavingClaudeCodeSessions,
                        switchTestTag = "claude_code_sessions_switch",
                        onValueChange = viewModel::setShowClaudeCodeSessions,
                    )
                    SettingsToggleRow(
                        label = localizedString("Subagent Sessions"),
                        value = state.sessionRowDisplaySettings.showSubagentSessions,
                        onValueChange = viewModel::setShowSubagentSessions,
                    )
                    (state.cliSessionsError ?: state.claudeCodeSessionsError)?.let {
                        Text(localizedString(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    } ?: run {
                        if (state.cliSessionsServerSynced || state.claudeCodeSessionsServerSynced) {
                            Text(
                                localizedString("Session visibility is synced with this server, so the WebUI follows it too."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }
            item {
                SettingsSection(title = "Offline Data") {
                    Text(
                        localizedString("Cached sessions and messages are scoped to the active server for offline viewing."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
            item {
                SettingsSection(title = "Troubleshooting") {
                    if (activeAccount?.kind == ServerKind.Dashboard) {
                        SettingsActionRow(
                            label = localizedString("Troubleshoot with Hermes"),
                            value = "",
                            onClick = {
                                if (!onTroubleshootWithHermes(supportReport.troubleshootingPrompt)) {
                                    troubleshootingCanNotOpen = true
                                }
                            },
                        )
                        SettingsFootnote(
                            localizedString("Opens a new chat with your support details for you to review before sending."),
                        )
                        SettingsDivider()
                    }
                    SettingsActionRow(
                        label = localizedString("Copy Support Details"),
                        value = localizedString("Copy"),
                        onClick = { showSupportDetails = true },
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        label = localizedString("Diagnostics"),
                        value = diagnosticsCount?.let(Int::toString).orEmpty(),
                        onClick = onOpenDiagnostics,
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        label = localizedString("Report a Problem"),
                        value = "GitHub",
                        onClick = { openExternalUrl(context, supportReport.issueUrl) },
                    )
                }
            }
            item {
                SettingsSection(title = "App") {
                    SettingsInfoRow(localizedString("Version"), appInfo.version)
                    SettingsInfoRow(localizedString("Build"), appInfo.build)
                    SettingsDivider()
                    SettingsActionRow(
                        label = localizedString("Privacy Policy"),
                        value = "Open in browser",
                        onClick = { openExternalUrl(context, HermexAppLinks.PRIVACY_POLICY_URL) },
                    )
                    SettingsDivider()
                    UsageReportsAboutRow(
                        usageReports = usageReports,
                        onClick = onOpenUsageReports,
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        label = localizedString("Support"),
                        value = "Open in browser",
                        onClick = { openExternalUrl(context, HermexAppLinks.SUPPORT_URL) },
                    )
                }
            }
            state.notice?.let {
                item { StatusText(it, isError = false) }
            }
            state.error?.let {
                item { StatusText(it, isError = true) }
            }
            item {
                SettingsSection(title = "Account") {
                    Text(
                        localizedString("Sign out clears this server's session cookies. The server registry remains available so you can reconnect quickly."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    HermexPillButton(
                        label = if (state.isSigningOut) "Signing out..." else "Sign Out of This Server",
                        onClick = viewModel::signOut,
                        enabled = !state.isSigningOut && loggedIn != null,
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        }
        SettingsDialogs(state, viewModel)
    }
    if (showProviders) {
        ProvidersDialog(state = state, onDismiss = { showProviders = false })
    }
    if (showSupportDetails) {
        SupportDetailsDialog(
            text = supportReport.text,
            onDismiss = { showSupportDetails = false },
        )
    }
    if (troubleshootingCanNotOpen) {
        AlertDialog(
            onDismissRequest = { troubleshootingCanNotOpen = false },
            title = { Text(localizedString("Troubleshooting Can’t Open")) },
            text = { Text(localizedString("Hermex couldn’t save the text. Try again.")) },
            confirmButton = {
                TextButton(onClick = { troubleshootingCanNotOpen = false }) {
                    Text(localizedString("OK"))
                }
            },
        )
    }
    if (confirmsPushPluginUpdate) {
        AlertDialog(
            onDismissRequest = { confirmsPushPluginUpdate = false },
            title = { Text(localizedString("Update the hermex-push plugin?")) },
            text = {
                Text(
                    if (pushSnapshot.preferences != null) {
                        localizedString("Your Hermes host downloads hermex-push again from GitHub and restarts its gateway, interrupting work running there. This device stays paired. To finish, you’ll likely need to restart Hermes on the host yourself.")
                    } else {
                        localizedString("Your Hermes host downloads hermex-push again from GitHub and restarts its gateway, interrupting work running there. To finish, you’ll likely need to restart Hermes on the host yourself.")
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmsPushPluginUpdate = false
                        pushScope.launch { pushUpdateController?.updatePlugin() }
                    },
                    enabled = !pushUpdateBusy,
                ) { Text(localizedString("Update plugin")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmsPushPluginUpdate = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

/** The hermex-push update callout above the push row (#1807/#1850). */
@Composable
private fun PushPluginUpdateCallout(
    offer: HermexPushUpdateOffer,
    busy: Boolean,
    onUpdate: () -> Unit,
) {
    val title = when (offer.kind) {
        is HermexPushUpdateOffer.Kind.Restart -> localizedString("Restart Hermes to finish")
        else -> localizedString("Plugin update available")
    }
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
        HermexPushUpdateOffer.Kind.Restart -> localizedString("Hermes loads the new plugin when it restarts.")
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        if (offer.kind !is HermexPushUpdateOffer.Kind.Restart) {
            TextButton(onClick = onUpdate, enabled = !busy) {
                Text(localizedString("Update plugin…"))
            }
        }
    }
}

/**
 * The exact text Copy puts on the pasteboard, selectable, to read before sharing (iOS
 * `SupportDetailsSheet`, #1396). A server switch while open rebuilds the text, which clears
 * Copied because it no longer describes what Copy would put on the pasteboard.
 */
@Composable
private fun SupportDetailsDialog(
    text: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var isCopied by remember(text) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Support Details")) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    localizedString("Read this before you share it. It has no server address, name or credentials."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Hermex support details", text))
                    isCopied = true
                },
            ) {
                Text(if (isCopied) localizedString("Copied") else localizedString("Copy"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(localizedString("Done"))
            }
        },
    )
}

@Composable
private fun SettingsHeader(onBack: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        HermexIconButton(
            label = localizedString("Back"),
            symbol = "<",
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Text(
            stringResource(R.string.settings_title),
            modifier = Modifier.align(Alignment.Center),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = localizedString(title).uppercase(),
            modifier = Modifier.padding(start = 8.dp, bottom = 7.dp),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.secondary,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hermexGlass(
                    shape = RoundedCornerShape(18.dp),
                    castsShadow = false,
                    surfaceLevel = HermexSurfaceLevel.Raised,
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            content = content,
        )
    }
}

@Composable
private fun Modifier.settingsDialogChrome(): Modifier = hermexGlass(
    shape = HermexGlassShape,
    surfaceLevel = HermexSurfaceLevel.Floating,
    tintEnabled = false,
)

@Composable
private fun ServerAccountRow(
    displayName: String,
    url: String,
    initials: String,
    headerColorHex: String,
    isActive: Boolean,
    headerCount: Int,
    reportedVersion: String?,
    onActivate: () -> Unit,
    onEditIdentity: () -> Unit,
    onEditHeaders: () -> Unit,
    onClearCache: () -> Unit,
    onForget: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServerAvatar(
                initials = displayInitials(displayName, initials, url),
                colorHex = headerColorHex,
                modifier = Modifier.size(34.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            HermexPillButton(
                label = if (isActive) "Active" else "Switch",
                onClick = onActivate,
                enabled = !isActive,
                filled = isActive,
            )
        }
        UntestedHermesVersionNote(
            reportedRelease = reportedVersion,
            modifier = Modifier.padding(top = 4.dp),
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HermexPillButton(localizedString("Edit Identity"), onEditIdentity)
            HermexPillButton("Headers ($headerCount)", onEditHeaders)
            HermexPillButton(localizedString("Clear Cache"), onClearCache)
            HermexPillButton(localizedString("Forget"), onForget)
        }
    }
}

@Composable
private fun IdentitySummary(
    displayName: String,
    initials: String,
    headerColorHex: String,
    onDisplayNameChange: (String) -> Unit,
    onInitialsChange: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ServerAvatar(
            initials = displayInitials(displayName, initials, displayName),
            colorHex = headerColorHex,
            modifier = Modifier.size(56.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(localizedString("Sessions Avatar"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                localizedString("Stored on this device only."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
    SettingsDivider()
    EditableIdentityRow(
        label = "Display Name",
        value = displayName,
        onValueChange = onDisplayNameChange,
    )
    SettingsDivider()
    EditableIdentityRow(
        label = "Initials",
        value = initials,
        onValueChange = { onInitialsChange(it.take(3)) },
    )
}

@Composable
private fun EditableIdentityRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    val usesStackedLayout = LocalConfiguration.current.fontScale >= 1.3f
    val labelContent: @Composable () -> Unit = {
        Text(
            localizedString(label),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
    }
    val fieldContent: @Composable (Modifier) -> Unit = { modifier ->
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.secondary,
                textAlign = if (usesStackedLayout) TextAlign.Start else TextAlign.End,
            ),
            modifier = modifier
                .testTag("identity_${label.lowercase().replace(' ', '_')}"),
        )
    }
    if (usesStackedLayout) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            labelContent()
            fieldContent(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { labelContent() }
            fieldContent(Modifier.widthIn(min = 110.dp, max = 230.dp))
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 6.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f),
    )
}

@Composable
private fun SettingsFootnote(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 2.dp, bottom = 5.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
}

@Composable
private fun SettingsLeadingIcon(
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(iconRes),
        contentDescription = null,
        modifier = modifier.size(24.dp),
        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary),
    )
}

@Composable
private fun SettingsAccessoryRow(
    label: String,
    iconRes: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .padding(vertical = 6.dp)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLeadingIcon(iconRes)
        Text(
            localizedString(label),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Image(
            painter = painterResource(R.drawable.ic_hermex_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)),
        )
    }
}

@Composable
private fun SettingsPickerRow(
    label: String,
    value: String,
    iconRes: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLeadingIcon(iconRes)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                localizedString(label),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Image(
            painter = painterResource(R.drawable.ic_hermex_chevron_down),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
        )
    }
}

private val HeaderLogoColorPresets = listOf(
    "Yellow" to "#FFD700",
    "Blue" to "#5B7CFF",
    "Purple" to "#AF52DE",
    "Red" to "#FF3B30",
    "Green" to "#34C759",
    "White" to "#FFFFFF",
)

@Composable
private fun HeaderLogoColorSettings(
    selectedHex: String,
    onSelected: (String) -> Unit,
) {
    var customDialogVisible by rememberSaveable { mutableStateOf(false) }
    var customHexDraft by rememberSaveable(selectedHex) { mutableStateOf(selectedHex) }
    val selectedName = HeaderLogoColorPresets.firstOrNull { it.second.equals(selectedHex, ignoreCase = true) }?.first ?: "Custom"
    val customHeaderLogoColorDescription = localizedString("Header Logo Color")
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(localizedString("Header Logo Color"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(localizedString(selectedName), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0B0B0C)),
        contentAlignment = Alignment.Center,
    ) {
        HermesHeaderLogo(
            modifier = Modifier.widthIn(max = 250.dp).fillMaxWidth(0.72f),
            tint = hermexColorFromHex(selectedHex) ?: Color(0xFFFFD700),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HeaderLogoColorPresets.forEach { (name, hex) ->
            val isSelected = hex.equals(selectedHex, ignoreCase = true)
            val color = hermexColorFromHex(hex) ?: Color.White
            val colorDescription = localizedStringFormat("%@ header logo color", localizedString(name))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(
                        width = if (isSelected) 2.dp else 0.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                        shape = CircleShape,
                    )
                    .semantics {
                        contentDescription = colorDescription
                        this.selected = isSelected
                    }
                    .clickable { onSelected(hex) },
                contentAlignment = Alignment.Center,
            ) {
                if (isSelected) {
                    Image(
                        painter = painterResource(R.drawable.ic_hermex_check),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        colorFilter = ColorFilter.tint(
                            if (color.luminanceValue() > 0.62f) Color.Black else Color.White,
                        ),
                    )
                }
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("header_custom_color_row")
            .semantics { contentDescription = customHeaderLogoColorDescription }
            .clickable {
                customHexDraft = selectedHex
                customDialogVisible = true
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(localizedString("Custom"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(hermexColorFromHex(selectedHex) ?: Color(0xFFFFD700))
                .border(2.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f), CircleShape),
        )
    }
    if (customDialogVisible) {
        val normalized = normalizeCustomHeaderHex(customHexDraft)
        AlertDialog(
            onDismissRequest = { customDialogVisible = false },
            title = { Text(localizedString("Custom Header Color")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        value = customHexDraft,
                        onValueChange = { customHexDraft = it.take(7) },
                        label = { Text(localizedString("Hex color")) },
                        placeholder = { Text("#FFD700") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("header_custom_color_input"),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                hermexColorFromHex(normalized)
                                    ?: hermexColorFromHex(selectedHex)
                                    ?: Color(0xFFFFD700),
                            ),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSelected(requireNotNull(normalized))
                        customDialogVisible = false
                    },
                    enabled = normalized != null,
                ) {
                    Text(localizedString("Apply"))
                }
            },
            dismissButton = {
                TextButton(onClick = { customDialogVisible = false }) { Text(localizedString("Cancel")) }
            },
        )
    }
}

private fun normalizeCustomHeaderHex(value: String): String? {
    val raw = value.trim().removePrefix("#").uppercase()
    return raw.takeIf { it.matches(Regex("[0-9A-F]{6}")) }?.let { "#$it" }
}

@Composable
private fun AppIconSettingsPicker(
    selected: AppIconChoice,
    isExpanded: Boolean,
    errorMessage: String?,
    onToggleExpanded: () -> Unit,
    onSelect: (AppIconChoice) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onToggleExpanded)
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconPreview(selected)
        Column(Modifier.weight(1f)) {
            Text(localizedString("App Icon"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(selected.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
        Text(
            text = if (isExpanded) "Hide" else "Choose",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
    }

    if (isExpanded) {
        Spacer(Modifier.height(8.dp))
        AppIconChoice.entries.forEach { choice ->
            AppIconChoiceRow(
                choice = choice,
                isSelected = choice == selected,
                onClick = { onSelect(choice) },
            )
        }
    }

    errorMessage?.let {
        Spacer(Modifier.height(6.dp))
        Text(
            text = it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun AppIconChoiceRow(
    choice: AppIconChoice,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { this.selected = isSelected }
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconPreview(choice)
        Column(Modifier.weight(1f)) {
            Text(localizedString(choice.title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(
                localizedString(choice.subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Text(
            text = if (isSelected) "Selected" else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.tertiary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun AppIconPreview(choice: AppIconChoice) {
    val shape = RoundedCornerShape(12.dp)
    Image(
        painter = painterResource(choice.previewDrawableRes),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape),
    )
}

@Composable
private fun ServerAvatar(
    initials: String,
    colorHex: String,
    modifier: Modifier = Modifier,
) {
    val color = colorHex.toComposeColor() ?: MaterialTheme.colorScheme.primary
    val foreground = if (color.luminanceValue() > 0.68f) Color(0xFF111111) else Color.White
    Box(
        modifier = modifier.background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initials.take(3),
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SettingsPickerSummaryRow(
    title: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            DetailLine(title, value)
        }
        Text(
            text = if (enabled) "Choose" else "Loading",
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SettingsToggleRow(
    label: String,
    iconRes: Int? = null,
    value: Boolean,
    enabled: Boolean = true,
    switchTestTag: String? = null,
    onValueChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(switchTestTag?.let { Modifier.testTag(it) } ?: Modifier)
            .toggleable(
                value = value,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onValueChange,
            )
            .heightIn(min = 54.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        iconRes?.let { SettingsLeadingIcon(it) }
        Text(
            localizedString(label),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        Switch(
            checked = value,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF34C759),
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
    }
}

@Composable
private fun SettingsInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(localizedString(label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(
            value,
            modifier = Modifier.padding(start = 12.dp).weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SettingsActionRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(localizedString(label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(
            value,
            modifier = Modifier.padding(start = 12.dp).weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Text(localizedString(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
    Text(
        value,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
    )
}

@Composable
private fun StatusText(text: String, isError: Boolean) {
    Text(
        text = localizedString(text),
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
        style = MaterialTheme.typography.bodySmall,
    )
}

/**
 * iOS `ProfileServingSection` (#1611, `ProfileServingSection.swift:7-48`): what a Webapp says
 * about the Profiles it serves, why in plain words, and the way to serve every Profile. The
 * Settings page shows it only when the host reported a reason, as iOS does.
 */
@Composable
private fun ProfileServingRow(
    serving: com.uzairansar.hermex.data.settings.HermesProfileServing,
    onOpen: () -> Unit,
) {
    var hostReasonExpanded by rememberSaveable { mutableStateOf(false) }
    val reason = serving.reason ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            localizedString("Profiles served: 1 of %lld", serving.profileCount),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            reason.summary?.let { summary ->
                localizedString(summary.key, *summary.args.toTypedArray())
            } ?: localizedString("The host serves only one Profile right now."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(
            localizedString("What the host says"),
            modifier = Modifier.clickable { hostReasonExpanded = !hostReasonExpanded }.padding(vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        if (hostReasonExpanded) {
            Text(
                reason.hostText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
    Text(
        localizedString("This Webapp opens chats only on the Profile it serves. Tap to serve every Profile."),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

@Composable
private fun SettingsDialogs(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val browserPresenter = rememberBrowserSignInPresenter()
    if (state.showDefaultModelPicker) {
        DefaultModelPickerDialog(
            state = state,
            onDismiss = viewModel::dismissDefaultModelPicker,
            onSaveModel = viewModel::saveDefaultModel,
            onSaveCustom = viewModel::saveDefaultModelId,
        )
    }

    if (state.showDefaultProfilePicker) {
        DefaultProfilePickerDialog(
            state = state,
            onDismiss = viewModel::dismissDefaultProfilePicker,
            onSelect = viewModel::saveDefaultProfile,
            onCreateProfile = viewModel::openCreateProfileDialog,
        )
    }

    if (state.showCreateProfileDialog) {
        CreateProfileDialog(
            state = state,
            onDismiss = viewModel::dismissCreateProfileDialog,
            onCreate = viewModel::createProfile,
        )
    }

    if (state.confirmServerUpdate) {
        AlertDialog(
            modifier = Modifier.settingsDialogChrome(),
            shape = HermexGlassShape,
            containerColor = Color.Transparent,
            onDismissRequest = viewModel::cancelServerUpdate,
            title = { Text(localizedString("Update server?")) },
            text = { Text(localizedString("This pulls the latest Hermes server version and restarts it. Active chats may be interrupted briefly; the app reconnects when the server is back.")) },
            confirmButton = { TextButton(onClick = viewModel::applyServerUpdate) { Text(localizedString("Update")) } },
            dismissButton = { TextButton(onClick = viewModel::cancelServerUpdate) { Text(localizedString("Cancel")) } },
        )
    }

    if (state.showForcedUpdateCheckResult) {
        val outcome = state.forcedUpdateCheckOutcome
        AlertDialog(
            modifier = Modifier.settingsDialogChrome(),
            shape = HermexGlassShape,
            containerColor = Color.Transparent,
            onDismissRequest = viewModel::dismissForcedUpdateCheckResult,
            title = { Text(forcedUpdateTitle(outcome)) },
            text = { Text(forcedUpdateMessage(outcome)) },
            confirmButton = {
                if (outcome is ForcedUpdateCheckOutcome.UpdateAvailable) {
                    TextButton(
                        onClick = {
                            viewModel.dismissForcedUpdateCheckResult()
                            viewModel.applyServerUpdate()
                        },
                    ) {
                        Text(localizedString("Update"))
                    }
                } else {
                    TextButton(onClick = viewModel::dismissForcedUpdateCheckResult) { Text(localizedString("OK")) }
                }
            },
            dismissButton = {
                if (outcome is ForcedUpdateCheckOutcome.UpdateAvailable) {
                    TextButton(onClick = viewModel::dismissForcedUpdateCheckResult) { Text(localizedString("Dismiss")) }
                }
            },
        )
    }

    state.identityEditorServer?.let { server ->
        IdentityEditorDialog(
            server = server,
            draft = state.identityDraft,
            onDraftChange = viewModel::updateIdentityDraft,
            onDismiss = viewModel::dismissIdentityEditor,
            onSave = viewModel::saveIdentityDraft,
        )
    }

    state.headerEditorServer?.let { server ->
        HeaderEditorDialog(
            server = server,
            text = state.headerEditorText,
            error = state.headerEditorError,
            onTextChange = viewModel::updateHeaderEditorText,
            onDismiss = viewModel::dismissHeaderEditor,
            onSave = viewModel::saveHeaderEditor,
        )
    }

    if (state.addServerDialogVisible) {
        AddServerDialog(
            state = state,
            onUrlChange = viewModel::updateAddServerUrl,
            onUsernameChange = viewModel::updateAddServerUsername,
            onPasswordChange = viewModel::updateAddServerPassword,
            onHeadersChange = viewModel::updateAddServerHeadersText,
            onAccessClientIdChange = viewModel::updateAddServerAccessClientId,
            onAccessClientSecretChange = viewModel::updateAddServerAccessClientSecret,
            onDisplayNameChange = viewModel::updateAddServerDisplayName,
            onInitialsChange = viewModel::updateAddServerInitials,
            onColorChange = viewModel::updateAddServerHeaderColor,
            onSignInMethodChange = viewModel::updateAddServerSignInMethod,
            onDismiss = viewModel::dismissAddServer,
            onSubmit = { viewModel.submitAddServer(browserPresenter) },
            onReplace = { viewModel.confirmReplaceAddServer(browserPresenter) },
            onUseSavedSignIn = viewModel::useAddServerSavedSignIn,
        )
    }

    state.clearCacheServer?.let { server ->
        AlertDialog(
            modifier = Modifier.settingsDialogChrome(),
            shape = HermexGlassShape,
            containerColor = Color.Transparent,
            onDismissRequest = viewModel::cancelClearCache,
            title = { Text(localizedString("Clear Offline Cache?")) },
            text = { Text(server.displayName) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmClearCache, enabled = !state.isClearingCache) {
                    Text(localizedString("Clear"))
                }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelClearCache) { Text(localizedString("Cancel")) } },
        )
    }

    state.forgetServer?.let { server ->
        AlertDialog(
            modifier = Modifier.settingsDialogChrome(),
            shape = HermexGlassShape,
            containerColor = Color.Transparent,
            onDismissRequest = viewModel::cancelForgetServer,
            title = { Text(localizedString("Forget Server?")) },
            text = { Text(server.displayName) },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmForgetServer,
                    enabled = !state.isForgettingServer,
                ) {
                    Text(localizedString("Forget"))
                }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelForgetServer) { Text(localizedString("Cancel")) } },
        )
    }
}

@Composable
private fun DefaultModelPickerDialog(
    state: SettingsUiState,
    onDismiss: () -> Unit,
    onSaveModel: (com.uzairansar.hermex.core.model.ModelSummary) -> Unit,
    onSaveCustom: (String) -> Unit,
) {
    var searchText by rememberSaveable(state.showDefaultModelPicker) { mutableStateOf("") }
    var customModel by rememberSaveable(state.showDefaultModelPicker) { mutableStateOf("") }
    val groups = remember(state.models, state.modelProviders, searchText) {
        ModelPickerSelection.groups(state.models, state.modelProviders, searchText)
    }

    AlertDialog(
        modifier = Modifier.settingsDialogChrome(),
        shape = HermexGlassShape,
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Default Model")) },
        text = {
            SharedModelPickerSurface(
                query = searchText,
                onQueryChange = { searchText = it },
                groups = groups,
                hasCatalogModels = state.models.isNotEmpty(),
                isSelected = { model ->
                    ModelPickerSelection.isSystemDefault(model, state.defaultModel, state.defaultModelProvider)
                },
                onSelect = onSaveModel,
                enabled = !state.isSavingDefaultModel,
                errorMessage = state.defaultModelPickerError,
                loadingLabel = if (state.isLoadingLiveModels) "Refreshing live models..." else null,
                searchTestTag = "default_model_search",
                listTestTag = "default_model_picker_list",
                header = {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customModel,
                            onValueChange = { customModel = it },
                            modifier = Modifier.fillMaxWidth().testTag("default_model_custom"),
                            singleLine = true,
                            label = { Text(localizedString("Custom model ID")) },
                            supportingText = { Text(localizedString("Type the exact model ID the server expects.")) },
                            enabled = !state.isSavingDefaultModel,
                        )
                        HermexPillButton(
                            label = if (state.isSavingDefaultModel) "Saving..." else "Save Custom Model",
                            onClick = { onSaveCustom(customModel) },
                            enabled = customModel.trim().isNotBlank() && !state.isSavingDefaultModel,
                            filled = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
            )
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !state.isSavingDefaultModel) { Text(localizedString("Done")) } },
    )
}

@Composable
private fun ProvidersDialog(
    state: SettingsUiState,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Providers")) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    state.providers.isEmpty() && state.providersError != null -> {
                        StatusText(localizedString("Could not load providers"), isError = true)
                        Text(
                            localizedString("Try refreshing the Active Server settings."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    state.providers.isEmpty() -> Text(localizedString("No providers reported by this server."))
                    else -> state.providers.forEach { provider ->
                        val providerId = provider.id?.trim().orEmpty()
                        val active = providerId.isNotBlank() &&
                            providerId.equals(state.activeProvider?.trim(), ignoreCase = true)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(HermexCardShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    providerDisplayName(provider),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (active) {
                                    Text(
                                        localizedString("Active"),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            providerCredentialLabel(provider)?.let { label ->
                                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            }
                            provider.authError?.trim()?.takeIf { it.isNotBlank() }?.let { error ->
                                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            val models = provider.models.orEmpty().mapNotNull { model ->
                                model.label?.trim()?.takeIf { it.isNotBlank() }
                                    ?: model.id?.trim()?.takeIf { it.isNotBlank() }
                            }
                            if (models.isNotEmpty()) {
                                Text(
                                    localizedStringFormat("Models (%lld)", (provider.modelsTotal ?: models.size).toLong()),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(
                                    models.take(12).joinToString("\n"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                                if ((provider.modelsTotal ?: models.size) > models.size) {
                                    Text(
                                        localizedStringFormat("Showing %lld of %lld models.", models.size.toLong(), provider.modelsTotal?.toLong() ?: models.size.toLong()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    localizedString("Provider keys are managed on the server. This screen is read-only."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(localizedString("Done")) } },
    )
}

@Composable
internal fun providerDisplayName(provider: com.uzairansar.hermex.core.model.ProviderSummary): String =
    provider.displayName?.trim()?.takeIf { it.isNotBlank() }
        ?: provider.name?.trim()?.takeIf { it.isNotBlank() }
        ?: provider.id?.trim()?.takeIf { it.isNotBlank() }
        ?: localizedString("Unknown provider")

@Composable
internal fun providerCredentialLabel(provider: com.uzairansar.hermex.core.model.ProviderSummary): String? {
    val hasKey = provider.hasKey ?: provider.configured
    return when {
        hasKey == true -> provider.keySource?.trim()?.takeIf { it.isNotBlank() }?.let {
            localizedStringFormat("Key: %@", it.replace('_', ' '))
        } ?: localizedString("Key configured")
        hasKey == false -> localizedString("No key configured")
        provider.isSelfHosted == true -> localizedString("Self-hosted")
        else -> null
    }
}

@Composable
private fun ServerUpdateControls(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val inFlight = state.updateApplyPhase == ServerUpdateApplyPhase.Applying ||
        state.updateApplyPhase == ServerUpdateApplyPhase.Recovering
    Spacer(Modifier.height(10.dp))
    when (val updateState = state.serverUpdateState) {
        WebUiUpdateState.UpToDate -> StatusText(localizedString("Up to date"), isError = false)
        is WebUiUpdateState.UpdateAvailable -> StatusText(
            localizedStringFormat("Update available \u00b7 %lld behind", updateState.behind),
            isError = false,
        )
        WebUiUpdateState.Unavailable,
        null,
        -> Unit
    }
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HermexPillButton(
            label = if (state.isCheckingForUpdates) "Checking..." else "Check for updates",
            onClick = viewModel::checkForUpdatesManually,
            enabled = !state.isCheckingForUpdates && !inFlight,
        )
        if (state.updateApplyPhase == ServerUpdateApplyPhase.Idle && state.serverUpdateState is WebUiUpdateState.UpdateAvailable) {
            HermexPillButton(
                label = localizedString("Update"),
                onClick = viewModel::requestServerUpdate,
                enabled = !state.isCheckingForUpdates,
                filled = true,
            )
        }
        when (state.updateApplyPhase) {
            ServerUpdateApplyPhase.Applying -> UpdateProgressPill("Starting update...")
            ServerUpdateApplyPhase.Recovering -> UpdateProgressPill("Updating & restarting...")
            ServerUpdateApplyPhase.Blocked,
            ServerUpdateApplyPhase.Failed,
            -> HermexPillButton(
                label = localizedString("Retry update"),
                onClick = viewModel::requestServerUpdate,
                enabled = !state.isCheckingForUpdates,
            )
            ServerUpdateApplyPhase.Idle -> Unit
        }
    }
    state.updateApplyMessage?.let {
        Spacer(Modifier.height(8.dp))
        StatusText(it, isError = state.updateApplyPhase == ServerUpdateApplyPhase.Failed)
    }
}

@Composable
private fun UpdateProgressPill(label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
        Text(localizedString(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun DefaultProfilePickerDialog(
    state: SettingsUiState,
    onDismiss: () -> Unit,
    onSelect: (com.uzairansar.hermex.core.model.ProfileSummary) -> Unit,
    onCreateProfile: () -> Unit,
) {
    var searchText by rememberSaveable(state.showDefaultProfilePicker) { mutableStateOf("") }
    val query = searchText.trim()
    val profiles = remember(state.profiles, query) {
        if (query.isBlank()) {
            state.profiles
        } else {
            state.profiles.filter { profile ->
                listOfNotNull(
                    profile.settingsDisplayName(),
                    profile.normalizedProfileName(),
                    profile.model,
                    profile.provider,
                ).any { it.contains(query, ignoreCase = true) }
            }
        }
    }

    AlertDialog(
        modifier = Modifier.settingsDialogChrome(),
        shape = HermexGlassShape,
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Default Profile")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SharedPickerSearchField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    placeholder = "Search profiles",
                    enabled = !state.isSavingDefaultProfile,
                    testTag = "default_profile_search",
                )
                state.defaultProfilePickerError?.let { StatusText(it, isError = true) }
                if (!state.isSingleProfileMode) {
                    SharedPickerRow(
                        title = localizedString("New Profile"),
                        details = null,
                        selected = false,
                        enabled = !state.isSavingDefaultProfile,
                        onClick = onCreateProfile,
                    )
                }
                when {
                    state.profiles.isEmpty() -> SharedPickerEmptyState("No profiles available.")
                    profiles.isEmpty() -> SharedPickerEmptyState("No profiles match the search.")
                    else -> profiles.forEach { profile ->
                        val selected = ProfilePickerSelection.isSelected(profile, state.activeProfile)
                        SharedPickerRow(
                            title = profile.settingsDisplayName(),
                            details = profile.settingsDetails(),
                            selected = selected,
                            enabled = !state.isSavingDefaultProfile && profile.normalizedProfileName() != null,
                            onClick = { onSelect(profile) },
                            trailing = {
                                if (!selected && profile.isDefault == true) {
                                    Text(
                                        localizedString("Server Default"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !state.isSavingDefaultProfile) { Text(localizedString("Done")) } },
    )
}

@Composable
private fun CreateProfileDialog(
    state: SettingsUiState,
    onDismiss: () -> Unit,
    onCreate: (String, Boolean, String, String, String, String) -> Unit,
) {
    var name by rememberSaveable(state.showCreateProfileDialog) { mutableStateOf("") }
    var cloneConfig by rememberSaveable(state.showCreateProfileDialog) { mutableStateOf(false) }
    var defaultModel by rememberSaveable(state.showCreateProfileDialog) { mutableStateOf("") }
    var modelProvider by rememberSaveable(state.showCreateProfileDialog) { mutableStateOf("") }
    var baseUrl by rememberSaveable(state.showCreateProfileDialog) { mutableStateOf("") }
    var apiKey by remember(state.showCreateProfileDialog) { mutableStateOf("") }
    val normalizedName = name.trim().lowercase()
    val invalidBaseUrl = baseUrl.trim().isNotEmpty() && !ProfileNameRules.isValidBaseUrl(baseUrl.trim())
    val canCreate = ProfileNameRules.isValid(normalizedName) && !invalidBaseUrl && !state.isCreatingProfile

    AlertDialog(
        modifier = Modifier.settingsDialogChrome(),
        shape = HermexGlassShape,
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(localizedString("New Profile")) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth().testTag("new_profile_name"),
                    singleLine = true,
                    label = { Text(localizedString("Profile name")) },
                    supportingText = { Text(localizedString("Lowercase letters, numbers, hyphens, and underscores.")) },
                    enabled = !state.isCreatingProfile,
                    isError = name.isNotBlank() && !ProfileNameRules.isValid(normalizedName),
                )
                SettingsToggleRow(
                    label = localizedString("Clone config from active profile"),
                    value = cloneConfig,
                    enabled = !state.isCreatingProfile,
                    onValueChange = { cloneConfig = it },
                )
                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = { defaultModel = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(localizedString("Default model")) },
                    placeholder = { Text(localizedString("Use active profile default")) },
                    enabled = !state.isCreatingProfile,
                )
                OutlinedTextField(
                    value = modelProvider,
                    onValueChange = { modelProvider = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(localizedString("Model provider")) },
                    placeholder = { Text(localizedString("Optional")) },
                    enabled = !state.isCreatingProfile,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(localizedString("Base URL")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = {
                        Text(if (invalidBaseUrl) localizedString("Base URL must start with http:// or https://.") else localizedString("Optional"))
                    },
                    isError = invalidBaseUrl,
                    enabled = !state.isCreatingProfile,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(localizedString("API key")) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !state.isCreatingProfile,
                )
                state.profileCreateError?.let { StatusText(it, isError = true) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name, cloneConfig, defaultModel, modelProvider, baseUrl, apiKey) },
                enabled = canCreate,
            ) {
                Text(localizedString("Create"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !state.isCreatingProfile) { Text(localizedString("Cancel")) } },
    )
}

@Composable
private fun IdentityEditorDialog(
    server: ServerAccount,
    draft: ServerIdentityDraft,
    onDraftChange: (ServerIdentityDraft) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.settingsDialogChrome(),
        shape = HermexGlassShape,
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Server Identity")) },
        text = {
            ServerIdentityFields(
                displayName = draft.displayName,
                initials = draft.initials,
                colorHex = draft.headerLogoColorHex,
                fallbackName = server.displayName.ifBlank { server.urlString },
                onDisplayNameChange = { onDraftChange(draft.copy(displayName = it)) },
                onInitialsChange = { onDraftChange(draft.copy(initials = it)) },
                onColorChange = { onDraftChange(draft.copy(headerLogoColorHex = it)) },
            )
        },
        confirmButton = { TextButton(onClick = onSave) { Text(localizedString("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedString("Cancel")) } },
    )
}

@Composable
private fun HeaderEditorDialog(
    server: ServerAccount,
    text: String,
    error: String?,
    onTextChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    var showsHeaders by remember(server.id) { mutableStateOf(false) }
    SecureContentEffect(showsHeaders)
    AlertDialog(
        modifier = Modifier.settingsDialogChrome(),
        shape = HermexGlassShape,
        containerColor = Color.Transparent,
        onDismissRequest = onDismiss,
        title = { Text(localizedString("Custom Headers")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    server.urlString,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 8,
                    label = { Text(localizedString("Name: Value")) },
                    supportingText = {
                        Text(error?.let { localizedString(it) } ?: "One header per line. Origin, Referer, Host, and Content-Length are blocked.")
                    },
                    isError = error != null,
                    visualTransformation = if (showsHeaders) VisualTransformation.None else PasswordVisualTransformation(),
                )
                TextButton(onClick = { showsHeaders = !showsHeaders }) {
                    Text((if (showsHeaders) "ABC " else "*** ") + localizedString("Custom Headers"))
                }
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(localizedString("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedString("Cancel")) } },
    )
}

@Composable
private fun AddServerDialog(
    state: SettingsUiState,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onAccessClientIdChange: (String) -> Unit,
    onAccessClientSecretChange: (String) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onInitialsChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
    onSignInMethodChange: (SignInMethod) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
    onReplace: () -> Unit,
    onUseSavedSignIn: (com.uzairansar.hermex.data.connection.SavedHermesSignIn) -> Unit,
) {
    // Connection Options is a page of its own inside the sheet, as it is in iOS's
    // NavigationStack (#162): the address and its sign-in stay on the first one.
    var showsConnectionOptions by rememberSaveable { mutableStateOf(false) }
    var showsHeaders by remember { mutableStateOf(false) }
    var isConfirmingReplace by rememberSaveable { mutableStateOf(false) }
    SecureContentEffect(showsHeaders || showsConnectionOptions)
    // What Connection Headers holds right now, for the options row's count; text that does not
    // parse yet counts nothing until Connect reports it.
    val otherHeaders = remember(state.addServerHeadersText) {
        runCatching { parseCustomHeaderLines(state.addServerHeadersText) }.getOrDefault(emptyList())
    }
    AlertDialog(
        modifier = Modifier.settingsDialogChrome(),
        shape = HermexGlassShape,
        containerColor = Color.Transparent,
        onDismissRequest = {
            if (showsConnectionOptions) showsConnectionOptions = false else onDismiss()
        },
        title = {
            Text(
                if (showsConnectionOptions) {
                    localizedString("Connection Options")
                } else {
                    localizedString("Add Server")
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (showsConnectionOptions) {
                    AddServerConnectionOptionsPage(
                        state = state,
                        showsHeaders = showsHeaders,
                        onToggleHeadersVisible = { showsHeaders = !showsHeaders },
                        onHeadersChange = onHeadersChange,
                        onAccessClientIdChange = onAccessClientIdChange,
                        onAccessClientSecretChange = onAccessClientSecretChange,
                        onDisplayNameChange = onDisplayNameChange,
                        onInitialsChange = onInitialsChange,
                        onColorChange = onColorChange,
                    )
                } else {
                    AddServerConnectionPage(
                        state = state,
                        otherHeaders = otherHeaders,
                        onUrlChange = onUrlChange,
                        onUsernameChange = onUsernameChange,
                        onPasswordChange = onPasswordChange,
                        onSignInMethodChange = onSignInMethodChange,
                        onOpenConnectionOptions = { showsConnectionOptions = true },
                        onReplaceClick = { isConfirmingReplace = true },
                        onUseSavedSignIn = onUseSavedSignIn,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onSubmit,
                enabled = !state.isAddingServer && AddServerProbe.canSubmit(
                    detection = state.addServerDetection,
                    address = state.addServerUrl,
                    username = state.addServerUsername,
                    password = state.addServerPassword,
                ),
            ) {
                Text(
                    localizedString(
                        AddServerProbe.submitTitle(
                            detection = state.addServerDetection,
                            webuiNeedsPassword = state.addServerNeedsPassword,
                        ),
                    ),
                )
            }
        },
        dismissButton = {
            if (showsConnectionOptions) {
                TextButton(onClick = { showsConnectionOptions = false }) { Text(localizedString("Back")) }
            } else {
                TextButton(onClick = onDismiss, enabled = !state.isAddingServer) { Text(localizedString("Cancel")) }
            }
        },
    )
    if (isConfirmingReplace) {
        AlertDialog(
            onDismissRequest = { isConfirmingReplace = false },
            title = { Text(localizedString("Replace the webui server?")) },
            text = {
                Text(
                    localizedString(
                        "Its sign-in, cached chats and drafts are removed from this device. Conversations on the host stay.",
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        isConfirmingReplace = false
                        onReplace()
                    },
                ) {
                    Text(localizedString("Replace"))
                }
            },
            dismissButton = {
                TextButton(onClick = { isConfirmingReplace = false }) {
                    Text(localizedString("Cancel"))
                }
            },
        )
    }
}

/**
 * The sheet's first page (iOS `AddServerView`): the address with what answers there, the sign-in
 * it offers, and the one row that opens Connection Options (#162).
 */
@Composable
private fun AddServerConnectionPage(
    state: SettingsUiState,
    otherHeaders: List<CustomHeader>,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSignInMethodChange: (SignInMethod) -> Unit,
    onOpenConnectionOptions: () -> Unit,
    onReplaceClick: () -> Unit,
    onUseSavedSignIn: (com.uzairansar.hermex.data.connection.SavedHermesSignIn) -> Unit,
) {
    OutlinedTextField(
        value = state.addServerUrl,
        onValueChange = onUrlChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(localizedString("Server URL")) },
        placeholder = { Text("100.64.0.1:8787") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        enabled = !state.isAddingServer,
    )
    // The root Connect would use (iOS `addressPreview`): the address as it will be saved, or
    // nothing while the text does not parse.
    AddServerConnectionOptions.addressPreview(
        state.addServerUrl,
        isDashboard = state.addServerDetection.isDashboard,
    )?.let { preview ->
        Text(
            localizedString("Will connect to %@", preview),
            modifier = Modifier.testTag("add_server_address_preview"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
    // What answered at the address (iOS `statusLine`): a dashboard's release, or why
    // this build cannot sign in to it at all (#152).
    state.addServerDetection.versionLine?.let { line ->
        Text(
            line,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
    state.addServerDetection.openDashboardWarning?.let { copy ->
        OpenDashboardWarning(copy)
    }
    state.addServerDetection.unsupportedCopy?.let { copy ->
        Text(
            localizedString(copy),
            modifier = Modifier.testTag("add_server_unsupported"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
    if (state.addServerDetection.offersSignInChoice) {
        HermesSignInMethodPicker(
            selection = state.addServerDetection.signInMethod,
            onSelect = onSignInMethodChange,
        )
    }
    state.addServerDetection.browserHint?.let { copy ->
        Text(
            localizedString(copy),
            modifier = Modifier.testTag("add_server_browser_hint"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
    }
    if (state.addServerDetection.showsUsername) {
        if (state.addServerReusedSignIn != null) {
            Text(
                localizedStringFormat(
                    "Filled in from %@’s Hermes connection.",
                    state.addServerReusedSignIn.serverName,
                ),
                modifier = Modifier.testTag("add_server_reused_signin"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        } else if (state.addServerSavedSignIns.isNotEmpty()) {
            state.addServerSavedSignIns.forEach { saved ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !state.isAddingServer) { onUseSavedSignIn(saved) }
                        .padding(vertical = 4.dp)
                        .testTag("add_server_saved_signin"),
                ) {
                    Text(
                        localizedStringFormat("Use the sign-in saved on %@", saved.serverName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        localizedString("Fills in the username, password and headers."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
        OutlinedTextField(
            value = state.addServerUsername,
            onValueChange = onUsernameChange,
            modifier = Modifier.fillMaxWidth().testTag("add_server_username"),
            singleLine = true,
            label = { Text(localizedString("Username")) },
            placeholder = { Text(localizedString("Dashboard username")) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            enabled = !state.isAddingServer,
        )
    }
    if (state.addServerDetection.showsDashboardPassword || state.addServerNeedsPassword) {
        OutlinedTextField(
            value = state.addServerPassword,
            onValueChange = onPasswordChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(localizedString("Password")) },
            placeholder = {
                Text(
                    if (state.addServerDetection.showsDashboardPassword) {
                        localizedString("Dashboard password")
                    } else {
                        localizedString("Server password")
                    },
                )
            },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            enabled = !state.isAddingServer,
        )
        if (!state.addServerDetection.showsDashboardPassword) {
            Text(
                localizedString("This server requires a password."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
    ConnectionOptionsRow(
        changedOptionCount = AddServerConnectionOptions.changedOptionCount(
            other = otherHeaders,
            clientId = state.addServerAccessClientId,
            clientSecret = state.addServerAccessClientSecret,
            displayName = state.addServerDisplayName,
            initials = state.addServerInitials,
            colorHex = state.addServerHeaderColorHex,
        ),
        enabled = !state.isAddingServer,
        onClick = onOpenConnectionOptions,
    )
    state.addServerError?.let { error ->
        Text(localizedString(error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    if (state.addServerOffersWebuiReplace) {
        // A webui server is saved at the dashboard's address: the confirmed Replace signs in
        // to the dashboard first and swaps the servers (iOS #1027, f56f4df8).
        TextButton(
            onClick = onReplaceClick,
            enabled = !state.isAddingServer,
            modifier = Modifier.testTag("add_server_replace"),
        ) {
            Text(localizedString("Replace…"))
        }
    }
}

/**
 * Connection Options (#162, iOS `AddServerView.ConnectionOptionsPage`): everything Add Server
 * can leave at its default — Cloudflare Access's service token, the other connection headers,
 * and the new server's name, initials and colour.
 */
@Composable
private fun AddServerConnectionOptionsPage(
    state: SettingsUiState,
    showsHeaders: Boolean,
    onToggleHeadersVisible: () -> Unit,
    onHeadersChange: (String) -> Unit,
    onAccessClientIdChange: (String) -> Unit,
    onAccessClientSecretChange: (String) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onInitialsChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
) {
    // iOS keeps this card's title verbatim, so it has no catalogue key.
    Text(
        localizedString("Cloudflare Access"),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
    OutlinedTextField(
        value = state.addServerAccessClientId,
        onValueChange = onAccessClientIdChange,
        modifier = Modifier.fillMaxWidth().testTag("add_server_access_client_id"),
        singleLine = true,
        label = { Text(localizedString("Client ID")) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        enabled = !state.isAddingServer,
    )
    OutlinedTextField(
        value = state.addServerAccessClientSecret,
        onValueChange = onAccessClientSecretChange,
        modifier = Modifier.fillMaxWidth().testTag("add_server_access_client_secret"),
        singleLine = true,
        label = { Text(localizedString("Client Secret")) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        enabled = !state.isAddingServer,
    )
    Text(
        localizedString("Cloudflare Access: paste your service token’s Client ID and Client Secret as the values. Leave both empty if Access is off."),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
    Text(
        localizedString("Connection Headers"),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
    OutlinedTextField(
        value = state.addServerHeadersText,
        onValueChange = onHeadersChange,
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
        maxLines = 6,
        label = { Text(localizedString("Custom Headers")) },
        placeholder = { Text("CF-Access-Client-Id: ...") },
        enabled = !state.isAddingServer,
        visualTransformation = if (showsHeaders) VisualTransformation.None else PasswordVisualTransformation(),
    )
    TextButton(onClick = onToggleHeadersVisible) {
        Text((if (showsHeaders) "ABC " else "*** ") + localizedString("Custom Headers"))
    }
    Text(
        localizedString("Identity"),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
    ServerIdentityFields(
        displayName = state.addServerDisplayName,
        initials = state.addServerInitials,
        colorHex = state.addServerHeaderColorHex,
        fallbackName = state.addServerUrl,
        onDisplayNameChange = onDisplayNameChange,
        onInitialsChange = onInitialsChange,
        onColorChange = onColorChange,
        enabled = !state.isAddingServer,
    )
}

/** The sheet's row into Connection Options, with how many options differ from their default. */
@Composable
private fun ConnectionOptionsRow(
    changedOptionCount: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(HermexGlassShape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("add_server_connection_options")
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            localizedString("Connection Options"),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            if (changedOptionCount == 0) localizedString("Default") else changedOptionCount.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        Image(
            painter = painterResource(R.drawable.ic_hermex_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.secondary),
        )
    }
}

/**
 * The Add Server status line's warning for a dashboard with no password (iOS
 * `HermesSignInMethod.openWarning`, #1314, `AddServerView.statusLine`): an orange
 * exclamation triangle and the sentence the iOS `Label` shows in its place.
 */
@Composable
private fun OpenDashboardWarning(
    copy: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("add_server_open_dashboard_warning"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_hermex_exclamation_triangle),
            contentDescription = null,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(14.dp),
            colorFilter = ColorFilter.tint(WarningOrange),
        )
        Text(
            localizedString(copy),
            style = MaterialTheme.typography.bodySmall,
            color = WarningOrange,
        )
    }
}

/** iOS `.orange` (systemOrange): the warning labels on the connection forms. */
private val WarningOrange = Color(0xFFFF9F0A)

@Composable
private fun ServerIdentityFields(
    displayName: String,
    initials: String,
    colorHex: String,
    fallbackName: String,
    onDisplayNameChange: (String) -> Unit,
    onInitialsChange: (String) -> Unit,
    onColorChange: (String) -> Unit,
    enabled: Boolean = true,
) {
    val previewName = displayName.ifBlank { fallbackName }
    val previewInitials = displayInitials(previewName, initials, fallbackName)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ServerAvatar(
                initials = previewInitials,
                colorHex = colorHex,
                modifier = Modifier.size(42.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(localizedString("Server Avatar"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    previewInitials,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        OutlinedTextField(
            value = displayName,
            onValueChange = onDisplayNameChange,
            modifier = Modifier.fillMaxWidth().testTag("server_identity_display_name"),
            singleLine = true,
            label = { Text(localizedString("Display Name")) },
            placeholder = { Text(fallbackName.ifBlank { "Hermex" }) },
            enabled = enabled,
        )
        OutlinedTextField(
            value = initials,
            onValueChange = onInitialsChange,
            modifier = Modifier.fillMaxWidth().testTag("server_identity_initials"),
            singleLine = true,
            label = { Text(localizedString("Initials")) },
            placeholder = { Text(previewInitials) },
            enabled = enabled,
        )
        Text(localizedString("Header Color"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ServerHeaderColorPresets.forEach { preset ->
                ColorPresetButton(
                    hex = preset,
                    selected = normalizedHeaderColorHex(colorHex) == normalizedHeaderColorHex(preset),
                    enabled = enabled,
                    onClick = { onColorChange(preset) },
                )
            }
        }
    }
}

@Composable
private fun ColorPresetButton(
    hex: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, enabled = enabled) {
        ServerAvatar(
            initials = if (selected) "X" else "",
            colorHex = hex,
            modifier = Modifier.size(24.dp),
        )
    }
}

private fun String.toComposeColor(): Color? {
    val raw = trim().removePrefix("#")
    if (!raw.matches(Regex("[0-9a-fA-F]{6}"))) return null
    val rgb = raw.toLong(16)
    return Color(0xFF000000L or rgb)
}

private fun Color.luminanceValue(): Float =
    0.299f * red + 0.587f * green + 0.114f * blue

private fun defaultModelLabel(state: SettingsUiState): String {
    val modelId = state.defaultModel?.trim()?.takeIf { it.isNotBlank() } ?: return "Server default"
    val model = state.models.firstOrNull {
        it.modelIdentifier == modelId &&
            (state.defaultModelProvider == null || it.normalizedProvider == state.defaultModelProvider)
    }
    return model?.displayModelTitle ?: listOfNotNull(modelId, state.defaultModelProvider?.let { "($it)" }).joinToString(" ")
}

@Composable
private fun providerSummaryLabel(state: SettingsUiState): String =
    when {
        state.providersError != null && state.providers.isEmpty() -> localizedString("Unavailable")
        state.providers.isEmpty() -> localizedString("None reported")
        else -> state.activeProvider?.trim()?.takeIf { it.isNotBlank() }
            ?: localizedStringFormat("%lld providers", state.providers.size.toLong())
    }

private fun defaultProfileLabel(state: SettingsUiState): String {
    val profileName = state.activeProfile?.trim()?.takeIf { it.isNotBlank() } ?: return "Server default"
    return state.profiles.firstOrNull { it.normalizedProfileName() == profileName }?.settingsDisplayName()
        ?: if (profileName == "default") "Default" else profileName
}

private fun forcedUpdateTitle(outcome: ForcedUpdateCheckOutcome?): String =
    when (outcome) {
        is ForcedUpdateCheckOutcome.UpdateAvailable -> "Update available - ${outcome.behind} behind"
        ForcedUpdateCheckOutcome.UpToDate -> "You're up to date"
        ForcedUpdateCheckOutcome.Disabled -> "Update checks are off"
        ForcedUpdateCheckOutcome.Error,
        null,
        -> "Couldn't check for updates"
    }

private fun forcedUpdateMessage(outcome: ForcedUpdateCheckOutcome?): String =
    when (outcome) {
        is ForcedUpdateCheckOutcome.UpdateAvailable -> "This pulls the latest Hermes server version and restarts it. Active chats may be interrupted briefly; the app reconnects when the server is back."
        ForcedUpdateCheckOutcome.UpToDate -> "The Hermes server is running the latest version."
        ForcedUpdateCheckOutcome.Disabled -> "Update checks are turned off on this server."
        ForcedUpdateCheckOutcome.Error,
        null,
        -> "Something went wrong reaching the server. Try again in a moment."
    }

private fun canPostAndroidNotifications(context: Context): Boolean =
    AndroidNotificationPermissionPolicy.canPostNotifications(
        sdkInt = Build.VERSION.SDK_INT,
        permissionGranted = hasPostNotificationPermission(context),
    ) && StreamStatusNotifier(context.applicationContext).canPostCompletionNotifications()

private fun hasPostNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun responseCompletionNotificationStatusText(
    state: SettingsUiState,
    context: Context,
): String? =
    state.responseCompletionNotificationStatusMessage
        ?: when {
            state.responseCompletionNotificationsEnabled && canPostAndroidNotifications(context) -> "Android notifications allowed."
            state.hasRequestedResponseCompletionNotificationPermission && !canPostAndroidNotifications(context) -> "Android notifications disabled."
            else -> null
        }

private fun openAndroidAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/** What the Settings toggle calls the lock for the device's available method (iOS `AppLockSection`). */
private fun appLockTitleKey(method: AppLockMethod): String = when (method) {
    AppLockMethod.Biometric -> "Require Biometrics"
    AppLockMethod.Passcode -> "Require Screen Lock"
}

/** The 13th LazyColumn item when signed in: Identity through Active Server come first. */
private const val NOTIFICATIONS_SECTION_INDEX = 12

private const val MOVE_TO_HERMES_SECTION = "Move to Hermes"

private const val SCREEN_SECTION = "Screen"

/**
 * The Screen entry (#157): one row for each Profile, the way iOS's Plugins page opens the managed
 * hermex-screen plugin's screen for the Profile it is showing (`PluginsView.swift:74-76,186-188`).
 * The row is iOS's "Manage" button; the screen it opens reads the host itself and settles on a
 * notice when there is no desktop to show.
 */
@Composable
private fun SettingsScreens(
    profiles: List<com.uzairansar.hermex.core.model.ProfileSummary>,
    activeProfile: String?,
    onOpen: (String) -> Unit,
) {
    val rows = remember(profiles, activeProfile) {
        profiles.mapNotNull { profile ->
            profile.normalizedProfileName()?.let { profile.settingsDisplayName() to it }
        }.ifEmpty {
            val fallback = activeProfile?.trim()?.takeIf { it.isNotBlank() } ?: "default"
            listOf(fallback to fallback)
        }
    }
    rows.forEach { (name, profile) ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpen(profile) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                // The Profile's own name, which is data rather than copy.
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = localizedString("Screen"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            Text(
                text = localizedString("Manage"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * The Move to Hermes entry (#147): one row for each webui server, as iOS's Settings card lists the
 * servers that can move. The screen it opens reads the move's journal, so a paused or finished
 * move is picked up where it stopped.
 */
@Composable
private fun SettingsMoveToHermes(servers: List<ServerAccount>, onOpen: (String) -> Unit) {
    val webui = servers.filter { it.kind == ServerKind.Webui }
    if (webui.isEmpty()) {
        Text(
            text = localizedString("No webui server is configured to move."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        return
    }
    webui.forEach { server ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpen(server.id) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = localizedString("Move %@ to Hermes", server.displayName.ifBlank { server.urlString }),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    // The screen applies metadata only (no copy step; see #204), so the row says
                    // what travels instead of promising the chats.
                    text = localizedString("Titles, pins and folders"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            Text(
                text = localizedString("Apply"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
    Spacer(Modifier.height(9.dp))
    Text(
        text = localizedString(
            "Titles, pins and folders move from the webui server to the Hermes host. Nothing is deleted.",
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
    )
}

private fun openExternalUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
