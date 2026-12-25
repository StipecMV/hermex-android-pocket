package com.uzairansar.hermex

import android.app.Application
import com.uzairansar.hermex.data.usage.AndroidUsageDevice
import com.uzairansar.hermex.data.usage.AndroidUsageReportDefaults
import com.uzairansar.hermex.data.usage.UsageReport
import com.uzairansar.hermex.data.usage.UsageReportSender
import com.uzairansar.hermex.data.usage.UsageReports
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesKanbanEventStreamingClient
import com.uzairansar.hermex.core.network.HttpKanbanEventStreamingClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.db.HermexDatabase
import com.uzairansar.hermex.data.db.MoveJournalDatabase
import com.uzairansar.hermex.data.db.RoomMoveJournalStorage
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.diagnostics.AndroidDiagnosticsLog
import com.uzairansar.hermex.data.diagnostics.DiagnosticsStore
import com.uzairansar.hermex.data.move.ProductionMoveToHermesEnvironment
import com.uzairansar.hermex.data.preferences.LocalSettingsRepository
import com.uzairansar.hermex.data.preferences.SessionDraftIndex
import com.uzairansar.hermex.data.security.AndroidAppLockAuthenticator
import com.uzairansar.hermex.data.security.AppLock
import androidx.fragment.app.FragmentActivity
import com.uzairansar.hermex.push.PushPresence
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.repository.BotCanonicalSessions
import com.uzairansar.hermex.data.repository.BotModelRepository
import com.uzairansar.hermex.data.repository.BotRoomHost
import com.uzairansar.hermex.data.repository.BotRooms
import com.uzairansar.hermex.data.repository.CacheMaintenanceRepository
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.GitRepository
import com.uzairansar.hermex.data.repository.KanbanRepository
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.data.repository.SessionRepository
import com.uzairansar.hermex.data.repository.WorkspaceRepository
import com.uzairansar.hermex.data.screen.BitmapRfbJpegDecoder
import com.uzairansar.hermex.data.screen.BotScreenSettings
import com.uzairansar.hermex.data.screen.OkHttpRfbSocket
import com.uzairansar.hermex.data.screen.ScreenEnvironment
import com.uzairansar.hermex.data.screen.ScreenHoldStore
import com.uzairansar.hermex.data.screen.ScreenHostCalls
import com.uzairansar.hermex.data.screen.ScreenHostClient
import com.uzairansar.hermex.data.screen.ScreenHolds
import com.uzairansar.hermex.data.settings.HermesHostRpc
import com.uzairansar.hermex.data.settings.HermesSocketHostRpc
import com.uzairansar.hermex.data.secure.AndroidSecretStore
import com.uzairansar.hermex.data.secure.HermesGatewayKind
import com.uzairansar.hermex.data.secure.ServerRegistry
import com.uzairansar.hermex.data.secure.UnavailableSecretStore
import com.uzairansar.hermex.data.share.SharedDraftStore
import com.uzairansar.hermex.data.transport.AndroidNetworkPaths
import com.uzairansar.hermex.data.transport.ChatHostDecision
import com.uzairansar.hermex.data.transport.ChatHostSessionPolicy
import com.uzairansar.hermex.data.transport.ChatHostTransport
import com.uzairansar.hermex.data.transport.HermesSocketBotCanonicalSessions
import com.uzairansar.hermex.data.transport.HermesSocketBotModelCalls
import com.uzairansar.hermex.data.transport.HermesSocketBotRooms
import com.uzairansar.hermex.data.transport.HermesSocketChangeFeed
import com.uzairansar.hermex.data.transport.HermesSocketChatConfig
import com.uzairansar.hermex.data.transport.HermesSocketSessionRoster
import com.uzairansar.hermex.data.transport.HermesSocketSessionActivity
import com.uzairansar.hermex.data.transport.HermesSocketHostSetup
import com.uzairansar.hermex.data.transport.HermesSocketProjectLanes
import com.uzairansar.hermex.data.transport.HermesSocketSessionWrites
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.data.repository.HermesChangeFeed
import com.uzairansar.hermex.data.repository.HermesProjectLanes
import com.uzairansar.hermex.data.repository.HermesSessionRoster
import com.uzairansar.hermex.data.repository.HermesSessionActivity
import com.uzairansar.hermex.data.repository.HermesHostSetup
import com.uzairansar.hermex.data.repository.HermesWorkspaceFiles
import com.uzairansar.hermex.data.repository.WorkspaceFiles
import com.uzairansar.hermex.data.transport.HermesSocketHostTransport
import com.uzairansar.hermex.data.transport.HostAvatarSource
import com.uzairansar.hermex.data.transport.HostProfileSession
import com.uzairansar.hermex.data.transport.HostWorkspaceFileSearch
import com.uzairansar.hermex.data.transport.WorkspaceSearchContext
import com.uzairansar.hermex.data.transport.OpeningMoveHostCalls
import com.uzairansar.hermex.data.transport.HermesSocketRoomHost
import com.uzairansar.hermex.data.transport.HermesHostSocketRoutes
import com.uzairansar.hermex.data.transport.TicketMintingChatHostTransport
import com.uzairansar.hermex.move.MoveToHermesEnvironment
import com.google.firebase.messaging.FirebaseMessaging
import com.uzairansar.hermex.push.HttpPushHostPreparing
import com.uzairansar.hermex.push.AndroidUpdateOfferStore
import com.uzairansar.hermex.push.HermesPushUpdateController
import com.uzairansar.hermex.push.HermexPushUpdateOffers
import com.uzairansar.hermex.push.PushActivityRegistrar
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.RelayMessagingIntake
import com.uzairansar.hermex.ui.bots.BotAvatarStore
import com.uzairansar.hermex.ui.bots.BotHistoryCache
import com.uzairansar.hermex.ui.chat.ResponseCompletionNotificationPolicy
import com.uzairansar.hermex.ui.chat.StreamRecoveryService
import com.uzairansar.hermex.ui.chat.StreamStatusNotifier
import com.uzairansar.hermex.ui.chat.TurnNotificationWatch
import com.uzairansar.hermex.ui.chat.TurnNotificationWatchRegistry
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.workspace.WorkspaceFileSearch
import com.uzairansar.hermex.ui.createExportDirectory
import com.uzairansar.hermex.ui.git.ReviewProgressStore
import com.uzairansar.hermex.ui.push.HermesPushPairingSession
import com.uzairansar.hermex.ui.settings.currentAndroidAppInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.io.File
import kotlin.coroutines.resume
import com.uzairansar.hermex.widget.BotWidgetProvider
import com.uzairansar.hermex.widget.BotWidgetPublisher
import com.uzairansar.hermex.widget.BotWidgetSnapshotFile
import com.uzairansar.hermex.widget.ProviderLimitsPublisher
import com.uzairansar.hermex.widget.ProviderLimitsSnapshotFile
import com.uzairansar.hermex.widget.ProviderLimitsWidgetProvider

class HermexApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.usageReports.ensureInstallDate()
        installTurnNotificationWatch()
        AppVisibilityTracker.register(
            application = this,
            onForeground = {
                container.onAppBecameActive()
                container.appLock.sceneDidBecomeActive()
            },
            onInactive = { container.appLock.sceneWillResignActive() },
            onBackground = {
                container.appLock.sceneDidEnterBackground()
                container.onAppBackground()
            },
        )
        PushPresence.shared.bindLock { this.container.appLock.isLocked }
        installDiagnosticsLog()
        reportPushToken()
        pushScope.launch { container.localSettingsRepository.migrateLegacyThinkingAndToolCards() }
    }

    /**
     * #648: the app-level turn watch that takes a running turn's card over when its chat screen
     * closes and posts the response-complete notification once the session goes quiet
     * (`TurnNotificationWatch`). The chat surface hands turns to it through
     * `TurnNotificationWatchRegistry`.
     */
    private fun installTurnNotificationWatch() {
        val notifier = StreamStatusNotifier(this)
        TurnNotificationWatchRegistry.watch = TurnNotificationWatch(
            showCard = { card ->
                notifier.show(
                    serverId = card.serverId,
                    sessionId = card.sessionId,
                    streamId = null,
                    recoveryLabel = null,
                    toolActivity = null,
                    preview = null,
                    sessionTitle = card.title,
                    contentOverride = card.content,
                )
            },
            clearCard = { serverId, sessionId -> notifier.clear(serverId, sessionId) },
            showComplete = { serverId, sessionId -> notifier.showResponseComplete(serverId, sessionId) },
            activityFor = { url -> url.toHttpUrlOrNull()?.let { container.sessionActivity(it) } },
            completionAllowed = {
                ResponseCompletionNotificationPolicy.shouldSchedule(
                    preferenceEnabled = container.localSettingsRepository
                        .responseCompletionNotificationsEnabled.first(),
                    canPostNotifications = notifier.canPostCompletionNotifications(),
                    completedNormally = true,
                    appIsActive = AppVisibilityTracker.isActive(),
                )
            },
            label = { template, argument ->
                val text = this.localizedString(template)
                if (argument == null) text else text.replace("%@", argument)
            },
        )
    }

    /**
     * Keeps uncaught exceptions for About -> Diagnostics (#1397). The store is the container's
     * single one, so the settings page and this handler read and write the same files.
     */
    private fun installDiagnosticsLog() {
        AndroidDiagnosticsLog.install(
            store = container.diagnosticsStore,
            appVersion = { currentAndroidAppInfo().version.takeUnless { it == "Unknown" } },
            appBuildVersion = { currentAndroidAppInfo().build.takeUnless { it == "Unknown" } },
        )
    }

    /**
     * The intake a [com.uzairansar.hermex.push.RelayMessagingService] callback uses. It is the
     * container's single [AppContainer.relayMessagingIntake], so a callback and the connection
     * screen hold the same registrar and serialize on the same lock (#282).
     */
    fun relayMessagingIntake(): RelayMessagingIntake? = container.relayMessagingIntake()

    /**
     * Ask FCM for this install's token at launch, so a device that was paired before the token
     * existed still registers (iOS refreshes at launch for the same reason). A build without
     * `google-services.json` has no initialised FirebaseApp; `getInstance` throws and the
     * silent catch leaves push off instead of failing startup.
     */
    private fun reportPushToken() {
        val messaging = runCatching { FirebaseMessaging.getInstance() }.getOrNull() ?: return
        messaging.token.addOnCompleteListener { task ->
            val token = if (task.isSuccessful) task.result?.takeIf { it.isNotBlank() } else null
            val intake = token?.let { relayMessagingIntake() } ?: return@addOnCompleteListener
            pushScope.launch { intake.onNewToken(token) }
        }
    }

    private val pushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun resetSecureStorage(): Result<Unit> {
        val replacement = withContext(Dispatchers.IO) {
            runCatching {
                AndroidSecretStore.reset(this@HermexApplication)
                AppContainer(this@HermexApplication)
            }
        }
        replacement.onSuccess { container = it }
        return replacement.map { }
    }
}

class AppContainer(private val application: Application) {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The device's network path for the host socket (#158, iOS `NWPathMonitor`). Cold: a
     * callback exists only while a chat's host session is collecting it.
     */
    private val networkPaths by lazy { AndroidNetworkPaths(application) }
    private val secretStoreResult = runCatching { AndroidSecretStore(application) }
    private val secretStore = secretStoreResult.getOrElse(::UnavailableSecretStore)
    val registry = ServerRegistry(secretStore)
    val secureStorageFailure: Throwable? = secretStoreResult.exceptionOrNull() ?: registry.loadFailure
    val localSettingsRepository = LocalSettingsRepository(application)

    /**
     * The phone-local saved room history (#566 S2 residual, iOS `BotHistoryCache.shared`):
     * every room this phone has opened, bounded and keyed per server, read by the Bots search.
     */
    val botHistoryCache = BotHistoryCache(File(application.filesDir, "bot-history"))
    /** The app-wide lock (iOS `AppLock.shared`, #885); its persisted flag loads asynchronously. */
    val appLockAuthenticator = AndroidAppLockAuthenticator(application)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val appLock = AppLock(
        authenticator = appLockAuthenticator,
        scope = mainScope,
        persistEnabled = { enabled ->
            applicationScope.launch { localSettingsRepository.setAppLockEnabled(enabled) }
        },
    )

    init {
        mainScope.launch {
            val enabled = runCatching { localSettingsRepository.appLockEnabled.first() }.getOrDefault(false)
            appLock.loadEnabled(enabled)
        }
    }

    /** The foreground activity that hosts `BiometricPrompt`; MainActivity sets and clears it. */
    fun attachAppLockHost(activity: FragmentActivity) {
        appLockAuthenticator.host = activity
    }

    fun detachAppLockHost(activity: FragmentActivity) {
        if (appLockAuthenticator.host === activity) appLockAuthenticator.host = null
    }

    private val usageReportSender by lazy { UsageReportSender() }
    /**
     * Device-wide usage reports (#373, iOS `UsageReports.shared`): one consent, one week's
     * tallies and the weekly send, posted to the collector only from release builds.
     */
    val usageReports: UsageReports by lazy {
        UsageReports(
            defaults = AndroidUsageReportDefaults.forContext(application),
            servers = { registry.snapshot.value.servers },
            readSettings = { servers ->
                val paired = pushStore?.all()?.keys.orEmpty()
                UsageReport.Settings(
                    pushEnabled = servers.any { server -> server.id in paired || server.urlString in paired },
                    appLock = appLock.isEnabled,
                )
            },
            device = { AndroidUsageDevice.current(application) },
            send = { body -> usageReportSender.send(body) },
            buildSends = !BuildConfig.DEBUG,
        )
    }
    val sharedDraftStore = SharedDraftStore(application)
    /** Phone-local index of sessions with an unsent draft, for the Draft filter (#1767). */
    val sessionDraftIndex = SessionDraftIndex(application)

    /** Each foreground counts today and sends the week that just ended, once (iOS `UsageReports.appBecameActive`). */
    fun onAppBecameActive() {
        applicationScope.launch { usageReports.appBecameActive() }
    }

    /**
     * The app left the foreground: the active Hermes host's next socket attempt re-reads its
     * public socket shape (iOS `HermesGateway.closeForBackground` → `noteSocketDropped`, #1931).
     * The chat's own socket closes when its screen goes; a host restart while the app sleeps is
     * noticed on the first reconnect.
     */
    fun onAppBackground() {
        val account = registry.activeServer() ?: return
        val url = runCatching { account.urlString.toHttpUrlOrNull() }.getOrNull() ?: return
        authRepository.noteSocketDropped(url)
    }
    /** Per-file folds and viewed marks for the open git review, in memory (iOS `ReviewProgressStore`). */
    val reviewProgressStore = ReviewProgressStore()
    val diagnosticsStore = DiagnosticsStore(java.io.File(application.filesDir, "diagnostics"))
    private val cookieJar = PersistentCookieJar(secretStore)
    private val okHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * The one registrar for the process. The connection screen and the messaging service share
     * it so a token rotation and a user-initiated enable/disable serialize on the same lock
     * (ADR-18: one writer). Lazy: a session that never touches push builds nothing.
     */
    private val pushRegistrar: PushDeviceRegistrar by lazy {
        PushDeviceRegistrar.create(secretStore, okHttpClient)
    }

    /**
     * The relay activity-token leg behind the foreground-service card (#383). It is the
     * one [PushActivityRegistrar] the device registrar refreshes on a token rotation and
     * forgets on a teardown, so the card's route is shared with the same lock and the
     * same pairing document. Null when this build cannot open its secure storage.
     */
    val pushActivities: PushActivityRegistrar?
        get() = runCatching { pushRegistrar.activities }.getOrNull()

    private val database = HermexDatabase.create(application)
    private val cacheOwnership = ServerCacheOwnership()
    val cacheMaintenanceRepository = CacheMaintenanceRepository(database.cacheDao(), cacheOwnership)

    private val providerLimitsPublisher = ProviderLimitsPublisher(
        file = ProviderLimitsSnapshotFile(application.filesDir),
        reloadWidget = { ProviderLimitsWidgetProvider.requestUpdate(application) },
    )

    val authRepository = AuthRepository(
        registry = registry,
        clientFactory = ::apiClient,
        probeClientFactory = { baseUrl, headers ->
            HermesApiClient(
                baseUrl = baseUrl,
                client = okHttpClient,
                customHeaders = { headers },
            )
        },
        cookieJar = cookieJar,
        clearCachedServer = { serverUrl ->
            StreamRecoveryService.clearServer(application, serverUrl)
            TurnNotificationWatchRegistry.watch?.stopAll(clearCards = true)
            cacheOwnership.invalidateAndClear(serverUrl) { database.cacheDao().clearServer(serverUrl) }
        },
        onServerForgotten = { serverUrl ->
            // iOS `removeBotConnection` drops the server's Bot Screen switch and saved holds
            // (`AuthManager.swift:687-689`).
            val serverKey = serverUrl.toHttpUrlOrNull()?.let(ServerRegistry::normalizedId) ?: serverUrl
            BotScreenSettings.remove(BotScreenSettings.preferences(application), serverKey)
            // iOS `removeBotConnection` drops the server's saved room history (`AuthManager.swift:389`).
            runCatching { botHistoryCache.removeServer(serverKey) }
            screenHolds.removeAll(serverKey)
            runCatching { pushUpdateOffers.clear(serverKey) }
            BotWidgetPublisher(
                file = BotWidgetSnapshotFile(application.filesDir),
                reloadWidget = { BotWidgetProvider.requestUpdate(application) },
            ).remove(serverUrl)
            providerLimitsPublisher.invalidate(serverUrl)
        },
        onSignedOut = { serverUrl -> providerLimitsPublisher.invalidate(serverUrl) },
    )

    fun apiClient(baseUrl: HttpUrl): HermesApiClient {
        val authGeneration = authRepository.currentAuthGeneration(baseUrl)
        return HermesApiClient(
            baseUrl = baseUrl,
            client = okHttpClient,
            customHeaders = {
                val serverId = ServerRegistry.normalizedId(baseUrl)
                registry.customHeaders(serverId)
            },
            onUnauthorized = { server ->
                applicationScope.launch { authRepository.handleUnauthorized(server, authGeneration) }
            },
            onProfileChanged = { server, _ ->
                val serverUrl = server.toString()
                cacheOwnership.invalidateAndClear(serverUrl) { database.cacheDao().clearServer(serverUrl) }
            },
            credentialProvider = { authRepository.credentialFor(baseUrl) },
            isHermesHost = { registry.kindOf(ServerRegistry.normalizedId(baseUrl)) == ServerKind.Dashboard },
        )
    }

    fun sessionRepository(baseUrl: HttpUrl): SessionRepository =
        SessionRepository(
            apiClient(baseUrl),
            database.cacheDao(),
            cacheOwnership,
            exportDirectoryProvider = { application.createExportDirectory("session") },
        )

    fun chatRepository(baseUrl: HttpUrl): ChatRepository {
        val client = apiClient(baseUrl)
        val authGeneration = authRepository.currentAuthGeneration(baseUrl)
        val serverId = ServerRegistry.normalizedId(baseUrl)
        val server = registry.snapshot.value.servers.firstOrNull { it.id == serverId }
        // Which transport this host's chat gets: the `/api/ws` gateway on a dashboard, the SSE
        // stream on a webui or a host nobody classified (#158).
        val decision = ChatHostSessionPolicy.forKind(registry.kindOf(serverId))
        val hostSocket = decision is ChatHostDecision.HostSocket
        return ChatRepository(
            client = client,
            cacheDao = database.cacheDao(),
            cacheOwnership = cacheOwnership,
            sse = SseStreamClient(
                baseUrl = baseUrl,
                client = okHttpClient,
                onUnauthorized = { server ->
                    applicationScope.launch { authRepository.handleUnauthorized(server, authGeneration) }
                },
                customHeaders = {
                    registry.customHeaders(serverId)
                },
            ),
            hostTransport = if (hostSocket) profileScopedHostSocketTransport(client, baseUrl) else null,
            hostSocketsEnabled = hostSocket,
            networkPaths = networkPaths.paths(),
            isHermesHost = registry.kindOf(serverId) == ServerKind.Dashboard,
            isHermesWebapp = server?.hermesGateway == HermesGatewayKind.Webapp,
            sessionWrites = if (hostSocket) {
                HermesSocketSessionWrites(openTransport = { hostSocketTransport(client, baseUrl) })
            } else {
                null
            },
            chatConfig = if (hostSocket) {
                HermesSocketChatConfig(openTransport = { hostSocketTransport(client, baseUrl) })
            } else {
                null
            },
            onSocketDropped = { authRepository.noteSocketDropped(baseUrl) },
        )
    }

    /** Builds every host socket from the one routing table iOS `HermesConnection` owns. */
    private val hostSocketRoutes: HermesHostSocketRoutes by lazy {
        HermesHostSocketRoutes(registry, authRepository, okHttpClient, applicationScope)
    }

    /**
     * The dashboard's host socket: a fresh ws-ticket per attempt, presented as the upgrade's
     * subprotocol (iOS `HermesConnection.gatewayUpgrade` → `HermesREST.gatewayUpgrade`). A Webapp
     * binds a Profile ticket; a relayed host (`session_relay`) takes the plain ticket plus
     * `/api/ws?profile=` (#1907).
     */
    private fun hostSocketTransport(client: HermesApiClient, baseUrl: HttpUrl, profile: String? = null): ChatHostTransport =
        hostSocketRoutes.transport(client, baseUrl, profile)

    /**
     * The dashboard's host socket for [profile], or the shared one when null: a Webapp binds a
     * Profile ticket and a relayed `hermes serve` takes the plain ticket plus `/api/ws?profile=`
     * (iOS `HermesConnection.gatewayUpgrade(profile:)`, #1907). The socket's relays answer is
     * re-read from public `/api/status` after a drop (#1931).
     */
    private fun profileScopedHostSocketTransport(client: HermesApiClient, baseUrl: HttpUrl): ChatHostTransport =
        hostSocketRoutes.profileScoped(client, baseUrl)

    /**
     * Whether this host carries the `profiles.describe` / `profiles.configure` gateway calls the
     * persona editor writes with: a dashboard does, a webui has no `/api/ws` at all.
     */
    fun canEditBotProfiles(baseUrl: HttpUrl): Boolean =
        ChatHostSessionPolicy.forKind(registry.kindOf(ServerRegistry.normalizedId(baseUrl))) is
            ChatHostDecision.HostSocket

    /**
     * The one Desktop-avatar cache for the process (iOS `BotAvatarStore.shared`): the Bots roster
     * paints from it, and [botAvatarSource] feeds it one host's `profiles.get_asset` answers.
     */
    val botAvatarStore = BotAvatarStore()

    /**
     * The Bots roster's avatar source for [baseUrl] (#295): `profiles.get_asset` over the host
     * socket, the read iOS makes from `BotAvatarStore.refresh`. Null for a host with no
     * `/api/ws` gateway (a webui), so the roster never asks for a face it cannot carry.
     */
    fun botAvatarSource(baseUrl: HttpUrl): BotAvatarStore.Source? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HostAvatarSource({ hostSocketTransport(apiClient(baseUrl), baseUrl) })
    }

    /**
     * The Bot Mode persona editor's socket to this host, or null when the host has no `/api/ws`
     * gateway (a webui) — the roster then offers no Edit action, because a save nothing can
     * carry must never look available.
     *
     * The editor owns the returned session and closes it when the sheet goes away; the socket
     * dials on the first `profiles.describe`, not here.
     */
    fun botProfileEditor(baseUrl: HttpUrl): HostProfileSession? = when {
        !canEditBotProfiles(baseUrl) -> null
        else -> HostProfileSession(hostSocketTransport(apiClient(baseUrl), baseUrl))
    }

    /**
     * The Bots roster's canonical chats (#174): `profiles.list` with `include_sessions` on the
     * host socket, the read iOS makes when its inbox opens (`BotInbox.reload`). The REST
     * `/api/profiles` row never carries `canonical_session`, so this is the only carrier.
     * Null for a server whose chat is SSE only — a webui has no `/api/ws` to read them from.
     */
    fun botCanonicalSessions(baseUrl: HttpUrl): BotCanonicalSessions? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketBotCanonicalSessions(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The Bots roster's group rooms (#225 S1): `groups.capabilities` and paged `groups.list` on
     * the host socket, the reads iOS makes alongside its roster (`BotInbox.refreshRooms`). Null
     * for a server whose chat is SSE only — a webui has no `/api/ws` gateway to read them from.
     */
    fun botRooms(baseUrl: HttpUrl): BotRooms? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketBotRooms(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * A Profile's project lanes (#1052): one `projects.tree` read on the host socket, the read
     * iOS makes beside its session list. Null for a server whose chat is SSE only — a webui has
     * no `/api/ws` gateway to read them from, and its REST projects carry no folder.
     */
    fun projectLanes(baseUrl: HttpUrl): HermesProjectLanes? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketProjectLanes(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The session list's `subagent.roster` read (#1766): which chats still run delegated
     * children or background processes. Null on a host with no `/api/ws` gateway.
     */
    fun sessionRoster(baseUrl: HttpUrl): HermesSessionRoster? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketSessionRoster(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The session list's `session.active_list` read (#1874): which chats are working or waiting.
     * Null on a host with no `/api/ws` gateway.
     */
    fun sessionActivity(baseUrl: HttpUrl): HermesSessionActivity? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketSessionActivity(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The session list's `setup.status` read (#1893): whether the active Profile has a working
     * model provider. Null on a host with no `/api/ws` gateway.
     */
    fun hostSetup(baseUrl: HttpUrl): HermesHostSetup? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketHostSetup(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The session list's writes (`session.create` / `session.title` / `session.delete` /
     * `session.branch`) over the host socket (iOS `HermesSessionActions`): a Hermes host has
     * no webui `/api/session/…` routes. Null on a host with no `/api/ws` gateway.
     */
    fun sessionWrites(baseUrl: HttpUrl): HermesSessionWriteWire? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketSessionWrites(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The host's change events (#1885, iOS `HermesChangeFeed`): Tasks, Skills and the session
     * list's projects follow `cron.changed`, `skills.changed`, `projects.changed` and
     * `sessions.changed`. Null on a host with no `/api/ws` gateway.
     */
    fun hermesChangeFeed(baseUrl: HttpUrl): HermesChangeFeed? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketChangeFeed(
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * One group room's own socket (#225 S2): its own `/api/ws` connection, minted the same way
     * the chat's is, so a room screen owns exactly the socket iOS `BotRoomReader` owns. The
     * screen that opens the room closes it when it goes away; the socket dials on `open`, not
     * here. Null for a server whose chat is SSE only — a webui has no `/api/ws` gateway.
     */
    fun botRoomHost(baseUrl: HttpUrl): BotRoomHost? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        return HermesSocketRoomHost(hostSocketTransport(apiClient(baseUrl), baseUrl))
    }

    fun panelsRepository(baseUrl: HttpUrl): PanelsRepository =
        PanelsRepository(apiClient(baseUrl), settingsRpc(baseUrl))

    /**
     * The dashboard-only Settings pages' clients (#374/#375), on the active server's own sign-in
     * and host socket. Each opens its own socket per call, as iOS `BotClient` does.
     */
    private fun settingsRpc(baseUrl: HttpUrl): HermesHostRpc =
        HermesSocketHostRpc({ hostSocketTransport(apiClient(baseUrl), baseUrl) })

    fun environmentClient(baseUrl: HttpUrl): com.uzairansar.hermex.data.settings.HermesEnvironmentClient =
        com.uzairansar.hermex.data.settings.HermesEnvironmentClient(apiClient(baseUrl))

    fun pluginsClient(
        baseUrl: HttpUrl,
        hostVersion: String?,
    ): com.uzairansar.hermex.data.settings.HermesPluginsClient =
        com.uzairansar.hermex.data.settings.HermesPluginsClient(apiClient(baseUrl), settingsRpc(baseUrl), hostVersion)

    fun connectedAppsClient(baseUrl: HttpUrl): com.uzairansar.hermex.data.settings.HermesConnectedAppsClient =
        com.uzairansar.hermex.data.settings.HermesConnectedAppsClient(apiClient(baseUrl), settingsRpc(baseUrl))

    fun gatewayMigrationClient(baseUrl: HttpUrl): com.uzairansar.hermex.data.settings.HermesGatewayMigrationClient =
        com.uzairansar.hermex.data.settings.HermesGatewayMigrationClient(apiClient(baseUrl), settingsRpc(baseUrl))

    /**
     * Whether the Add Server probe classified this address as a Hermes dashboard (iOS
     * `ServerKind.hermes`): the host whose sessions list, search and writes travel the
     * Hermes-native routes. False for the webui and for an unclassified record.
     */
    fun isHermesHost(baseUrl: HttpUrl): Boolean =
        registry.kindOf(ServerRegistry.normalizedId(baseUrl)) == ServerKind.Dashboard

    /**
     * The bot Default Model sheet's host (#155): its own `/api/ws` socket per sheet, minted the
     * same way the chat's is, so `profiles.describe` / `profiles.configure` travel exactly as
     * iOS `BotProfileEditor`'s `BotClient` carries them. The screen that opens the sheet closes
     * the repository when it goes away ([com.uzairansar.hermex.data.repository.BotModelRepository.close]).
     */
    fun botModelRepository(baseUrl: HttpUrl): BotModelRepository {
        val client = apiClient(baseUrl)
        return BotModelRepository(
            HermesSocketBotModelCalls(
                TicketMintingChatHostTransport(
                    scope = applicationScope,
                    mintTicket = { client.wsTicket().ticket?.takeIf { ticket -> ticket.isNotBlank() } },
                    build = { ticket ->
                        HermesSocketHostTransport.forTicket(baseUrl.toString(), okHttpClient, ticket)
                    },
                ),
            ),
        )
    }

    fun workspaceRepository(baseUrl: HttpUrl): WorkspaceRepository = WorkspaceRepository(apiClient(baseUrl))

    /**
     * The Files screen's source for [baseUrl] (#651): a Hermes host reads its own workspace file
     * routes (`/api/fs/list`, `/api/fs/read-text`, `/api/fs/download`) rooted at the chat's cwd;
     * a webui keeps the workspace REST API.
     */
    fun workspaceFiles(baseUrl: HttpUrl): WorkspaceFiles {
        val client = apiClient(baseUrl)
        return if (isHermesHost(baseUrl)) HermesWorkspaceFiles(client) else WorkspaceRepository(client)
    }

    /**
     * Files' workspace-wide search for [sessionId] (#352, iOS `ChatView.workspaceFileSearch` →
     * `HermesChatTurnCoordinator.searchWorkspaceFiles`): a Hermes host's `complete.path` addressed
     * by the chat's folder (`cwd` + `profile`), on a socket of its own so the screen never attaches
     * the chat. Null on a webui, which has no `complete.path` and filters the loaded folder only.
     */
    fun workspaceFileSearch(baseUrl: HttpUrl, sessionId: String): WorkspaceFileSearch? {
        val kind = registry.kindOf(ServerRegistry.normalizedId(baseUrl))
        if (ChatHostSessionPolicy.forKind(kind) !is ChatHostDecision.HostSocket) return null
        val client = apiClient(baseUrl)
        return HostWorkspaceFileSearch(
            loadContext = { workspaceSearchContext(client, sessionId) },
            openTransport = { hostSocketTransport(apiClient(baseUrl), baseUrl) },
        )
    }

    /**
     * The folder, Profile and stored key `complete.path` searches for one session (#651): the
     * host's own session row (`GET /api/sessions/{key}` — the webui's `/api/session` does not
     * exist on a Hermes host). The key travels so the gateway's `complete.path` resolves the
     * session's folder and answers rows; its cwd-only form returns an empty list.
     */
    private suspend fun workspaceSearchContext(
        client: HermesApiClient,
        sessionId: String,
    ): WorkspaceSearchContext? {
        val row = client.sessionRow(profile = "", key = sessionId) ?: return null
        val cwd = row.cwd?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val profile = row.profile?.trim()?.takeIf { it.isNotEmpty() }
            ?: client.hermesActiveProfileName()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        return WorkspaceSearchContext(cwd = cwd, profile = profile, sessionId = sessionId)
    }
    fun kanbanRepository(baseUrl: HttpUrl): KanbanRepository {
        val authGeneration = authRepository.currentAuthGeneration(baseUrl)
        val client = apiClient(baseUrl)
        val hermesHost = isHermesHost(baseUrl)
        return KanbanRepository(
            client = client,
            streamingClient = if (hermesHost) {
                // The Hermes dashboard's bundled Kanban plugin streams over its own WebSocket,
                // gated by the same single-use ws-ticket the chat socket mints (#532).
                HermesKanbanEventStreamingClient(
                    baseUrl = baseUrl,
                    client = okHttpClient,
                    onUnauthorized = { server ->
                        applicationScope.launch { authRepository.handleUnauthorized(server, authGeneration) }
                    },
                    customHeaders = {
                        registry.customHeaders(ServerRegistry.normalizedId(baseUrl))
                    },
                    mintTicket = { client.wsTicket().ticket?.takeIf { it.isNotBlank() } },
                )
            } else {
                HttpKanbanEventStreamingClient(
                    baseUrl = baseUrl,
                    client = okHttpClient,
                    onUnauthorized = { server ->
                        applicationScope.launch { authRepository.handleUnauthorized(server, authGeneration) }
                    },
                    customHeaders = {
                        registry.customHeaders(ServerRegistry.normalizedId(baseUrl))
                    },
                )
            },
        )
    }
    fun gitRepository(baseUrl: HttpUrl): GitRepository = GitRepository(apiClient(baseUrl))

    /**
     * The Move to Hermes screen's dependencies (#147): the source's webui client, the destination's
     * dashboard client and host socket, and the Move journal's Room storage. One instance per
     * screen, so `release` closes only the sockets that screen opened.
     */
    fun moveToHermes(): MoveToHermesEnvironment = ProductionMoveToHermesEnvironment(
        apiFor = { server -> apiClient(moveServerUrl(server)) },
        journal = moveJournalStorage,
        hostCallsFor = { server ->
            val url = moveServerUrl(server)
            OpeningMoveHostCalls(hostSocketTransport(apiClient(url), url))
        },
    )

    private fun moveServerUrl(server: com.uzairansar.hermex.data.secure.ServerAccount): HttpUrl =
        server.urlString.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("${server.id} is not a server URL.")

    /**
     * The Screen route's dependencies for one Profile on [baseUrl] (#157): the host socket iOS's
     * `BotClient` gives `ScreenSession`, the dashboard's own screen routes, the platform JPEG
     * decoder, the encrypted holds and the stream's socket. One instance per screen, so the
     * screen it opens closes only its own socket.
     *
     * [title] is what the header calls the desktop: the Profile's name, as `PluginsView` passes
     * `profile.name` to iOS `ScreenView` (`PluginsView.swift:75`).
     */
    internal fun screenEnvironment(baseUrl: HttpUrl, profile: String, title: String): ScreenEnvironment {
        val client = apiClient(baseUrl)
        return ScreenEnvironment(
            profile = profile,
            title = title,
            serverKey = ServerRegistry.normalizedId(baseUrl),
            holds = screenHolds,
            socketFactory = { url -> OkHttpRfbSocket.open(okHttpClient, url) },
            callsFactory = { onLeaseEvent ->
                screenHostClient(baseUrl, profile, onLeaseEvent, client)
            },
        )
    }

    /**
     * The host calls one Screen makes (#157): one gateway socket and the dashboard's script
     * routes, with the Profile the screen names. Shared by the Screen route and the Bot Screen
     * switch's hand-back (#376).
     */
    private fun screenHostClient(
        baseUrl: HttpUrl,
        profile: String,
        onLeaseEvent: (kotlinx.serialization.json.JsonObject) -> Unit = {},
        client: HermesApiClient = apiClient(baseUrl),
    ): ScreenHostCalls = ScreenHostClient(
        transport = hostSocketTransport(client, baseUrl),
        api = client,
        baseUrl = baseUrl.toString(),
        profile = profile,
        jpegDecoder = BitmapRfbJpegDecoder,
        onLeaseEvent = onLeaseEvent,
    )

    /**
     * Hands back every Bot Screen hold on [serverKey] (#376), as iOS
     * `ScreenHolds.handBackAll(server:)` does when the Bot Screen switch is turned off
     * (`SettingsServerPage.swift:473-476`).
     */
    internal suspend fun handBackScreens(serverKey: String) {
        val baseUrl = serverKey.toHttpUrlOrNull() ?: return
        val normalizedKey = ServerRegistry.normalizedId(baseUrl)
        ScreenHolds.handBackAll(
            serverKey = normalizedKey,
            holds = screenHolds,
            clientFor = { profile -> screenHostClient(baseUrl, profile) },
        )
    }

    /** One hold store for the app, as iOS `ScreenHoldStore.shared` (`ScreenControl.swift:49`). */
    private val screenHolds by lazy { ScreenHoldStore(secretStore) }

    /** The Move journal's own database: a cache prune must never discard a resume journal. */
    private val moveJournalDatabase by lazy { MoveJournalDatabase.create(application) }
    private val moveJournalStorage by lazy { RoomMoveJournalStorage(moveJournalDatabase) }

    /**
     * The push pairing document, or null when secure storage could not be opened at all.
     *
     * Built once from the container's [secretStore] and never inside a screen: each
     * `AndroidSecretStore` caches its own map, so a second instance would let a screen write
     * resurrect pairing keys another instance already deleted (ADR-18).
     */
    private val pushStore: PushPairingStore? = runCatching { PushPairingStore(secretStore) }.getOrNull()

    /** Per-server dismissal of a hermex-push update card (#1807). */
    private val pushUpdateOffers: HermexPushUpdateOffers by lazy {
        HermexPushUpdateOffers(AndroidUpdateOfferStore(application))
    }

    /**
     * One server's hermex-push update surface (#1807/#1850): reads the host's loaded and
     * installed plugin versions and GitHub's manifest on the shared hourly slot.
     */
    fun pushUpdateController(serverKey: String): HermesPushUpdateController? {
        val baseUrl = serverKey.toHttpUrlOrNull() ?: return null
        return HermesPushUpdateController(
            serverKey = serverKey,
            host = HttpPushHostPreparing(
                baseUrl = baseUrl,
                client = okHttpClient,
                customHeaders = { registry.customHeaders(ServerRegistry.normalizedId(baseUrl)) },
            ),
            offers = pushUpdateOffers,
            latestRelease = HermesPushUpdateController.latestRelease(),
            isPaired = { pushStore?.pairing(serverKey)?.registeredToken != null },
        )
    }

    /**
     * The session the connection screen drives for [serverKey] (#123): the registrar over the
     * document already on disk, or `Unavailable` when this build cannot read one.
     *
     * A fresh instance per call is deliberate — the screen's `remember(serverKey)` owns its
     * lifetime, and the first frame is the document rather than a cache. The host client is
     * built here too: the enable run prepares the host (relay address, install, enable,
     * gateway restart) through the same signed-in client as every other call, so a server
     * this app already signs in to needs no second credential.
     */
    fun pushSession(serverKey: String): HermesPushPairingSession {
        val baseUrl = serverKey.toHttpUrlOrNull()
        return HermesPushPairingSession.forServer(
            serverKey = serverKey,
            store = pushStore,
            registrar = { pushRegistrar },
            tokenProvider = { fcmDeviceToken() },
            // A server key that is not a URL has no host to prepare, so the row keeps offering
            // no run instead of failing on every tap.
            host = baseUrl?.let { url ->
                HttpPushHostPreparing(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = {
                        registry.customHeaders(ServerRegistry.normalizedId(url))
                    },
                )
            },
        )
    }

    /**
     * This install's FCM token (#141), or null when Firebase never initialised — a clone
     * without `google-services.json` has no default `FirebaseApp`, and the enable run then
     * reports the token as unavailable instead of failing the settings screen.
     *
     * `FirebaseMessaging.token` is a `Task`: the listener is the only callback it offers, so
     * it is bridged to a suspension the enable run can wait on.
     */
    private suspend fun fcmDeviceToken(): String? = suspendCancellableCoroutine { continuation ->
        val messaging = runCatching { FirebaseMessaging.getInstance() }.getOrNull()
        val request = messaging?.let { runCatching { it.token }.getOrNull() }
        if (request == null) {
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        request.addOnCompleteListener { task ->
            val token = if (task.isSuccessful) task.result?.takeIf { it.isNotBlank() } else null
            if (continuation.isActive) continuation.resume(token)
        }
    }

    /**
     * The delivery path a push arrives on (#110): the stored pairings, the Android notification
     * sink, and the shared [pushRegistrar]. Null when secure storage could not be opened, which
     * a messaging callback treats as "this install can hold no pairing" rather than a crash.
     *
     * This is the only factory: `HermexApplication.relayMessagingIntake()` delegates here, so
     * `onNewToken`, the launch refresh and the connection screen's enable/teardown all take the
     * one registrar and its one lock (#282, ADR-18).
     *
     * Built per callback on purpose: the pairing document, not a cache, is what the intake
     * reads, and the container's store is the only writer (ADR-18).
     */
    fun relayMessagingIntake(): RelayMessagingIntake? = pushStore?.let { store ->
        RelayMessagingIntake.create(
            context = application,
            store = store,
            registrar = pushRegistrar,
        )
    }
}
