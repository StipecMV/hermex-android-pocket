package com.uzairansar.hermex

import android.app.Application
import android.content.Context
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HttpKanbanEventStreamingClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.core.network.SameOriginCustomHeaderInterceptor
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.HermexDatabase
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.LocalSettingsRepository
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.repository.CacheMaintenanceRepository
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.GitRepository
import com.uzairansar.hermex.data.repository.KanbanRepository
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.data.repository.SessionRepository
import com.uzairansar.hermex.data.repository.WorkspaceRepository
import com.uzairansar.hermex.data.secure.AndroidSecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import com.uzairansar.hermex.data.secure.UnavailableSecretStore
import com.uzairansar.hermex.data.share.SharedDraftStore
import com.uzairansar.hermex.data.transport.AndroidNetworkPaths
import com.uzairansar.hermex.data.transport.ChatHostDecision
import com.uzairansar.hermex.data.transport.ChatHostSessionPolicy
import com.uzairansar.hermex.data.transport.ChatHostTransport
import com.uzairansar.hermex.data.transport.HermesSocketHostTransport
import com.uzairansar.hermex.data.transport.TicketMintingChatHostTransport
import com.google.firebase.messaging.FirebaseMessaging
import com.uzairansar.hermex.push.PushDeviceRegistrar
import com.uzairansar.hermex.push.PushPairingHostApi
import com.uzairansar.hermex.push.PushPairingRead
import com.uzairansar.hermex.push.PushPairingStore
import com.uzairansar.hermex.push.RelayMessagingIntake
import com.uzairansar.hermex.ui.chat.StreamRecoveryService
import com.uzairansar.hermex.ui.createExportDirectory
import com.uzairansar.hermex.ui.push.HermesPushPairingSession
import com.uzairansar.hermex.ui.push.RELAY_UNREACHED_STATUS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class HermexApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AppVisibilityTracker.register(this)
        container = AppContainer(this)
        reportPushToken()
    }

    /** The intake a [com.uzairansar.hermex.push.RelayMessagingService] callback uses. */
    fun relayMessagingIntake(): RelayMessagingIntake? = container.relayMessagingIntake(this)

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
    val sharedDraftStore = SharedDraftStore(application)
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

    private val database = HermexDatabase.create(application)
    private val cacheOwnership = ServerCacheOwnership()
    val cacheMaintenanceRepository = CacheMaintenanceRepository(database.cacheDao(), cacheOwnership)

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
            cacheOwnership.invalidateAndClear(serverUrl) { database.cacheDao().clearServer(serverUrl) }
        },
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
        // Which transport this host's chat gets: the `/api/ws` gateway on a dashboard, the SSE
        // stream on a webui or a host nobody classified (#158).
        val decision = ChatHostSessionPolicy.forKind(registry.kindOf(ServerRegistry.normalizedId(baseUrl)))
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
                    registry.customHeaders(ServerRegistry.normalizedId(baseUrl))
                },
            ),
            hostTransport = if (hostSocket) hostSocketTransport(client, baseUrl) else null,
            hostSocketsEnabled = hostSocket,
            networkPaths = networkPaths.paths(),
        )
    }

    /**
     * The dashboard's host socket: a fresh ws-ticket per attempt, presented as the upgrade's
     * subprotocol (iOS `HermesConnection.gatewayUpgrade` → `HermesREST.gatewayUpgrade`).
     */
    private fun hostSocketTransport(client: HermesApiClient, baseUrl: HttpUrl): ChatHostTransport =
        TicketMintingChatHostTransport(
            scope = applicationScope,
            mintTicket = { client.wsTicket().ticket?.takeIf { ticket -> ticket.isNotBlank() } },
            build = { ticket -> HermesSocketHostTransport.forTicket(baseUrl.toString(), okHttpClient, ticket) },
        )

    fun panelsRepository(baseUrl: HttpUrl): PanelsRepository = PanelsRepository(apiClient(baseUrl))
    fun workspaceRepository(baseUrl: HttpUrl): WorkspaceRepository = WorkspaceRepository(apiClient(baseUrl))
    fun kanbanRepository(baseUrl: HttpUrl): KanbanRepository {
        val authGeneration = authRepository.currentAuthGeneration(baseUrl)
        return KanbanRepository(
            client = apiClient(baseUrl),
            streamingClient = HttpKanbanEventStreamingClient(
                baseUrl = baseUrl,
                client = okHttpClient,
                onUnauthorized = { server ->
                    applicationScope.launch { authRepository.handleUnauthorized(server, authGeneration) }
                },
                customHeaders = {
                    registry.customHeaders(ServerRegistry.normalizedId(baseUrl))
                },
            ),
        )
    }
    fun gitRepository(baseUrl: HttpUrl): GitRepository = GitRepository(apiClient(baseUrl))

    /**
     * The push pairing document, or null when secure storage could not be opened at all.
     *
     * Built once from the container's [secretStore] and never inside a screen: each
     * `AndroidSecretStore` caches its own map, so a second instance would let a screen write
     * resurrect pairing keys another instance already deleted (ADR-18).
     */
    private val pushStore: PushPairingStore? = runCatching { PushPairingStore(secretStore) }.getOrNull()

    /**
     * The session the connection screen drives for [serverKey] (#123): the registrar over the
     * document already on disk, or `Unavailable` when this build cannot read one.
     *
     * A fresh instance per call is deliberate — the screen's `remember(serverKey)` owns its
     * lifetime, and the first frame is the document rather than a cache.
     */
    /**
     * What a messaging callback needs, built from the same store the connection screen uses.
     * Null when secure storage never opened, so a callback can do nothing instead of crashing.
     */
    fun relayMessagingIntake(context: Context): RelayMessagingIntake? {
        val store = pushStore ?: return null
        return runCatching {
            RelayMessagingIntake.create(
                context = context,
                store = store,
                registrar = PushDeviceRegistrar.create(secretStore),
            )
        }.getOrNull()
    }

    fun pushSession(serverKey: String): HermesPushPairingSession {
        val baseUrl = serverKey.toHttpUrlOrNull()
        return HermesPushPairingSession.forServer(
            serverKey = serverKey,
            store = pushStore,
            registrar = { pushRegistrar },
            tokenProvider = { fcmDeviceToken() },
            // A server key that is not a URL has no host to read, so the row keeps offering no
            // run instead of failing on every tap.
            hostPairing = baseUrl?.let { url -> suspend { readHostPairing(url) } },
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
     * `GET api/plugins/hermex-push/pairing` for the server at [baseUrl] (#141), classified by
     * [PushPairingHostApi.readPairing]. The app's own client makes the call, so the saved
     * session cookie and the server's custom headers apply exactly as they do elsewhere.
     *
     * A host that never answers has no HTTP status; it is reported as
     * [RELAY_UNREACHED_STATUS], which the row renders as "could not be reached".
     */
    private suspend fun readHostPairing(baseUrl: HttpUrl): PushPairingRead =
        withContext(Dispatchers.IO) {
            val url = pairingRequestUrl(baseUrl)
            if (url == null) return@withContext PushPairingRead.Refused(RELAY_UNREACHED_STATUS)
            val client = okHttpClient.newBuilder()
                .addNetworkInterceptor(
                    SameOriginCustomHeaderInterceptor(baseUrl) {
                        registry.customHeaders(ServerRegistry.normalizedId(baseUrl))
                    },
                )
                .build()
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    PushPairingHostApi.readPairing(response.code, response.body.string())
                }
            } catch (transport: IOException) {
                PushPairingRead.Refused(RELAY_UNREACHED_STATUS)
            }
        }

    /**
     * The plugin's `pairing` URL as an [HttpUrl], built with [HttpUrl.Builder] on purpose:
     * under K2 the `String.toHttpUrl()` extension does not type-check against
     * [PushPairingHostApi.pairingUrl]'s `String` argument (#141). The server key may carry a
     * path prefix (`https://host/hermes/`), which the encoded path keeps.
     */
    private fun pairingRequestUrl(baseUrl: HttpUrl): HttpUrl? = runCatching {
        val uri = URI(PushPairingHostApi.pairingUrl(baseUrl.toString()))
        val scheme = requireNotNull(uri.scheme) { "The server URL has no scheme." }
        HttpUrl.Builder()
            .scheme(scheme)
            .host(requireNotNull(uri.host) { "The server URL has no host." }.removeSurrounding("[", "]"))
            .port(if (uri.port == -1) HttpUrl.defaultPort(scheme) else uri.port)
            .encodedPath(uri.rawPath ?: "/")
            .build()
    }.getOrNull()

    /**
     * The delivery path a push arrives on (#110): the stored pairings, the Android notification
     * sink, and the shared [pushRegistrar]. Null when secure storage could not be opened, which
     * a messaging callback treats as "this install can hold no pairing" rather than a crash.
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
