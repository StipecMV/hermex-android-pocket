package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.auth.BrowserSignInPresenter
import com.uzairansar.hermex.core.auth.HermesBrowserSignIn
import com.uzairansar.hermex.core.auth.UnavailableBrowserSignInPresenter
import com.uzairansar.hermex.core.model.AuthStatusResponse
import com.uzairansar.hermex.core.model.DashboardOAuth
import com.uzairansar.hermex.core.model.DashboardPageToken
import com.uzairansar.hermex.core.model.HermesCompatibility
import com.uzairansar.hermex.core.model.HostStatusResponse
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInCopy
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.core.model.SignInMethods
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.core.network.ServerCredential
import com.uzairansar.hermex.core.network.isPrivateNetworkHost
import com.uzairansar.hermex.core.network.requireAllowedServerTransport
import com.uzairansar.hermex.core.network.sanitized
import com.uzairansar.hermex.data.connection.BotConnection
import com.uzairansar.hermex.data.connection.BotConnectionAddress
import com.uzairansar.hermex.data.connection.HermesSocketShape
import com.uzairansar.hermex.data.connection.serverLabel
import com.uzairansar.hermex.data.connection.SavedHermesSignIn
import com.uzairansar.hermex.data.connection.SavedHermesSignIns
import com.uzairansar.hermex.data.secure.BotConnectionStore
import com.uzairansar.hermex.data.secure.HermesGatewayKind
import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.data.secure.ServerRegistry
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap

sealed interface AuthState {
    data object Unconfigured : AuthState
    data class LoggedOut(val server: okhttp3.HttpUrl) : AuthState
    data class LoggedIn(val server: okhttp3.HttpUrl, val account: ServerAccount) : AuthState
}

/** `/auth/native/refresh` answered 401 (iOS `BotFailure.signInExpired`). */
private class DashboardSignInExpiredException : Exception(SignInCopy.SignInExpired)

/**
 * What one connection probe learned from the host: the sign-in status the screens act on and
 * the release `/health` reported (iOS `BotClient.serverVersion`). The release is null when the
 * host omits it, so an older host still connects and shows no untested-version note.
 */
data class ServerProbe(
    val status: com.uzairansar.hermex.core.model.AuthStatusResponse,
    val version: String?,
)

/**
 * What the credential-free `GET /api/status` probe found (iOS `BotHostStatus`): a Hermes
 * dashboard, the sign-ins it offers (`SignInMethods.offeredBy`) and the release it reports. A
 * null return from [AuthRepository.probeServer] is the webui path, not a dashboard.
 */
data class DetectedHost(
    val kind: ServerKind,
    val signInMethods: List<SignInMethod>,
    val version: String?,
    val installId: String?,
    /** True when public `/api/status` carries `session_relay` (iOS `HermesConnection.relaysSessions`, #1907). */
    val relaysSessions: Boolean = false,
)

class AuthRepository(
    private val registry: ServerRegistry,
    val botConnectionStore: BotConnectionStore = BotConnectionStore(registry.secretStore),
    private val clientFactory: (okhttp3.HttpUrl) -> HermesApiClient,
    private val probeClientFactory: (okhttp3.HttpUrl, List<CustomHeader>) -> HermesApiClient = { url, _ -> clientFactory(url) },
    private val cookieJar: PersistentCookieJar,
    private val clearCachedServer: suspend (String) -> Unit = {},
    /** A forgotten server leaves the Bot widget's snapshot too (`BotWidgetPublisher.remove`). */
    private val onServerForgotten: (String) -> Unit = {},
    /** Bound on the best-effort server logout (iOS `AuthManager.logoutTimeout`). */
    private val logoutTimeoutMillis: Long = DEFAULT_LOGOUT_TIMEOUT_MILLIS,
    /** A signed-out server leaves the Limits widget's snapshot too (#433, iOS `limitsPublisher.invalidate`). */
    private val onSignedOut: (String) -> Unit = {},
) {
    private val authGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val accountSelectionGeneration = AtomicLong()
    private val authMutationLocks = ConcurrentHashMap<String, Mutex>()
    private val restoredSessionValidationMutex = Mutex()
    @Volatile private var didValidateRestoredSession = false
    private val _state = MutableStateFlow(restoreState())
    val state: StateFlow<AuthState> = _state

    /**
     * A runtime 401 signed the webui server out, so the Connect screen says "Your session
     * expired. Sign in again." (iOS `AuthManager.lastErrorMessage` in `handleAPIError`, #368).
     * In memory like iOS's: cleared by any sign-in or explicit server action.
     */
    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired

    /** Access tokens and open-dashboard page tokens for signed-in dashboards, memory only (iOS `credential`). */
    private val dashboardCredentials = ConcurrentHashMap<String, ServerCredential>()
    private val credentialLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * The public `/api/status` socket shape last seen for each server (iOS
     * `HermesConnection.socketShape`, #1931), and the servers whose next host-socket attempt must
     * re-read it because a gateway socket dropped or the app went to the background.
     */
    private val socketShapes = ConcurrentHashMap<String, HermesSocketShape>()
    private val socketShapeRechecks = ConcurrentHashMap.newKeySet<String>()
    private val socketShapeLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * iOS `HermesConnection.noteSocketDropped`: a gateway socket dropped or closed for the
     * background, so the next host-socket attempt re-reads public `/api/status` before it dials.
     */
    fun noteSocketDropped(serverUrl: okhttp3.HttpUrl) {
        val serverId = ServerRegistry.normalizedId(serverUrl)
        if (registry.snapshot.value.servers.none { it.id == serverId }) return
        socketShapeRechecks.add(serverId)
    }

    /**
     * The `session_relay` answer for [serverUrl]'s host socket (iOS
     * `HermesConnection.relaysSessions` + `recheckShape`, #1907/#1931). Before the first socket
     * of this process it reads public `/api/status` once and records the shape; after a socket
     * drop it re-reads strictly — a failed read throws so no socket opens with the old shape and
     * the next reconnect retries. When `session_relay` or the public `install_id` appeared or
     * went, it signs in again through the existing path after clearing the cached credential
     * (so OAuth refreshes first); an unchanged shape keeps the sign-in. A read that finishes
     * after another sign-in changed the generation is ignored.
     */
    suspend fun hostSocketRelays(client: HermesApiClient, serverUrl: okhttp3.HttpUrl): Boolean {
        val serverId = ServerRegistry.normalizedId(serverUrl)
        return socketShapeLock(serverId).withLock {
            val stored = registry.snapshot.value.servers.firstOrNull { it.id == serverId }
            val known = socketShapes[serverId]
            if (known == null) {
                val status = readSocketStatus(client, strict = false)
                val shape = status?.let(HermesSocketShape::of)
                if (shape == null) return@withLock stored?.relaysSessions ?: false
                socketShapes[serverId] = shape
                socketShapeRechecks.remove(serverId)
                if (stored != null && stored.relaysSessions != shape.relays) {
                    updateServerRelays(stored, shape)
                }
                return@withLock shape.relays
            }
            if (serverId !in socketShapeRechecks) return@withLock known.relays

            val sentGeneration = currentAuthGeneration(serverUrl)
            val status = try {
                readSocketStatus(client, strict = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (!socketShapeStillCurrent(serverId, serverUrl, sentGeneration)) {
                    return@withLock socketShapes[serverId]?.relays ?: stored?.relaysSessions ?: false
                }
                throw error
            } ?: run {
                if (!socketShapeStillCurrent(serverId, serverUrl, sentGeneration)) {
                    return@withLock socketShapes[serverId]?.relays ?: stored?.relaysSessions ?: false
                }
                throw ApiError.InvalidResponse("Hermes did not answer a status object.")
            }
            if (!socketShapeStillCurrent(serverId, serverUrl, sentGeneration)) {
                return@withLock socketShapes[serverId]?.relays ?: stored?.relaysSessions ?: false
            }
            val shape = HermesSocketShape.of(status)
            if (shape == known) {
                socketShapeRechecks.remove(serverId)
                return@withLock known.relays
            }
            signInForSocketShape(client, serverUrl, status, shape, sentGeneration)
            socketShapes[serverId] = shape
            socketShapeRechecks.remove(serverId)
            shape.relays
        }
    }

    private fun socketShapeLock(serverId: String): Mutex =
        socketShapeLocks.getOrPut(serverId) { Mutex() }

    private fun socketShapeStillCurrent(serverId: String, serverUrl: okhttp3.HttpUrl, generation: Long): Boolean {
        if (currentAuthGeneration(serverUrl) != generation) return false
        if (registry.isLoggedOut(serverId)) return false
        return registry.snapshot.value.servers.any { it.id == serverId }
    }

    private suspend fun readSocketStatus(client: HermesApiClient, strict: Boolean): HostStatusResponse? {
        return try {
            val reply = client.hostStatus()
            if (reply.statusCode !in 200..299) {
                if (strict) throw ApiError.Http(reply.statusCode, reply.body)
                return null
            }
            val status = decodeHostStatus(reply.body)
            if (status == null && strict) {
                throw ApiError.InvalidResponse("Hermes did not answer a status object.")
            }
            status
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (strict) throw error
            null
        }
    }

    private suspend fun updateServerRelays(stored: ServerAccount, shape: HermesSocketShape) {
        val updated = withSecureStorage {
            registry.update(stored.copy(relaysSessions = shape.relays))
        } ?: return
        publishUpdatedAccount(updated)
    }

    /**
     * Signs in again after the public socket shape changed (#1931): clears the cached credential
     * first so a browser refresh token is exchanged and an open dashboard re-reads its page,
     * then re-runs the same password sign-in when the saved connection holds one, re-detects
     * whether the sign-in reached a Webapp, and writes the new relay/gateway answer back.
     */
    private suspend fun signInForSocketShape(
        client: HermesApiClient,
        serverUrl: okhttp3.HttpUrl,
        status: HostStatusResponse,
        shape: HermesSocketShape,
        generation: Long,
    ) {
        val serverId = ServerRegistry.normalizedId(serverUrl)
        withAuthMutation(serverUrl) {
            ensureCurrentAuthGeneration(serverUrl, generation)
            val account = registry.snapshot.value.servers.firstOrNull { it.id == serverId }
                ?: throw IllegalStateException("The server is no longer configured.")
            clearCredential(serverUrl)
            when {
                account.oauth != null -> ensureBrowserCredential(account, serverUrl)
                account.openDashboard -> ensureOpenDashboardCredential(account, serverUrl)
                else -> {
                    val saved = runCatching { botConnectionStore.load(serverUrl) }.getOrNull()
                        ?: runCatching { botConnectionStore.load(account.urlString) }.getOrNull()
                    if (saved != null && saved.username.isNotBlank() && saved.password.isNotEmpty()) {
                        signInDashboard(client, serverUrl, generation, saved.username, saved.password)
                    }
                }
            }
            val host = detectedHostOf(status)
            val gateway = signedInGateway(client, serverUrl, host)
            val latest = registry.snapshot.value.servers.firstOrNull { it.id == serverId } ?: account
            val updated = withSecureStorage {
                registry.update(
                    latest.copy(
                        relaysSessions = shape.relays,
                        hermesGateway = gateway,
                        serverVersion = host.version ?: latest.serverVersion,
                    ),
                )
            }
            updated?.let(::publishUpdatedAccount)
        }
    }

    private fun detectedHostOf(status: HostStatusResponse): DetectedHost = DetectedHost(
        kind = ServerKind.Dashboard,
        signInMethods = SignInMethods.offeredBy(status) ?: emptyList(),
        version = status.version?.trim()?.takeIf { it.isNotEmpty() },
        installId = status.installId?.trim()?.takeIf { it.isNotEmpty() },
        relaysSessions = status.sessionRelay != null,
    )

    private fun publishUpdatedAccount(updated: ServerAccount) {
        val current = _state.value
        if (current is AuthState.LoggedIn && current.account.id == updated.id) {
            _state.value = current.copy(account = updated)
        }
    }

    private fun recordSocketShape(serverId: String, host: DetectedHost) {
        socketShapes[serverId] = HermesSocketShape(
            relays = host.relaysSessions,
            namesInstall = host.installId != null,
        )
        socketShapeRechecks.remove(serverId)
    }

    private fun clearSocketShape(serverId: String) {
        socketShapes.remove(serverId)
        socketShapeRechecks.remove(serverId)
    }

    /** The credential every `apiClient` for [serverUrl] attaches to same-origin requests. */
    fun credentialFor(serverUrl: okhttp3.HttpUrl): ServerCredential? =
        dashboardCredentials[ServerRegistry.normalizedId(serverUrl)]

    val servers = registry.snapshot

    suspend fun testConnection(
        serverUrlString: String,
        customHeaders: List<CustomHeader> = emptyList(),
    ): ServerProbe {
        val url = normalizeServerUrl(serverUrlString)
        val client = probeClientFactory(url, customHeaders)
        return testConnection(client)
    }

    private suspend fun testConnection(
        client: HermesApiClient,
    ): ServerProbe {
        val health = client.health()
        if (health.status != "ok") throw ApiError.Http(200, "Unexpected health status.")
        val version = health.version?.trim()?.takeIf { it.isNotEmpty() }
        return ServerProbe(status = client.authStatus(), version = version)
    }

    /**
     * What the Add Server sheet's first tap asks the address: the dashboard it found, or null when
     * the address is not one and the tap must continue on the webui path (iOS
     * `HermesConnection.publicStatus`).
     */
    suspend fun probeServer(
        serverUrlString: String,
        customHeaders: List<CustomHeader> = emptyList(),
    ): DetectedHost? {
        val url = AuthRepository.hermesAddress(serverUrlString)
        return probeHost(probeClientFactory(url, customHeaders))
    }

    /**
     * Reads the credential-free `GET /api/status` the way iOS's Add Server does: a dashboard
     * answers with `auth_required`, anything that serves no such route (a 404, an HTML page) is no
     * dashboard and returns null so the caller stays on the webui path. Only a 401 is classified by
     * its body shape, as iOS `HermesConnection.publicStatus` does (#170): a body that decodes as a
     * JSON object is the webui's own auth gate and also means no dashboard, while a body that is not
     * JSON comes from something in front of Hermes (an access proxy) and is rethrown as
     * [ApiError.Http] carrying the server's reason. A 403, a 5xx or any other refused status is not
     * a webui at all and reaches the caller as [ApiError.Http] (#176, `HermesConnection.swift`
     * 655-665: `case let code: throw BotFailure.rejected(code)`).
     */
    private suspend fun probeHost(client: HermesApiClient): DetectedHost? {
        val reply = try {
            client.hostStatus()
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiError.Http) {
            // iOS `case 404: throw BotFailure.notDashboard`: the address serves no `/api/status`.
            // Every other status is that server's own refusal and must not be mistaken for one.
            if (error.statusCode == 404) return null
            throw error
        } catch (_: Throwable) {
            // Unreachable or timed out: the webui path reports it.
            return null
        }
        val status = decodeHostStatus(reply.body)
        when (reply.statusCode) {
            200 -> Unit
            401 -> {
                status ?: throw ApiError.Http(401, reply.body)
                return null
            }
            // Unreachable: [HermesApiClient.hostStatus] already refused every other status.
            else -> throw ApiError.Http(reply.statusCode, reply.body)
        }
        status ?: return null
        val methods = SignInMethods.offeredBy(status) ?: return null
        return DetectedHost(
            kind = ServerKind.Dashboard,
            signInMethods = methods,
            version = status.version?.trim()?.takeIf { it.isNotEmpty() },
            installId = status.installId?.trim()?.takeIf { it.isNotEmpty() },
            relaysSessions = status.sessionRelay != null,
        )
    }

    /** A stand-in for iOS's `BotJSON` object check: only a JSON object decodes into this type. */
    private fun decodeHostStatus(body: String): HostStatusResponse? =
        runCatching { HermesJson.decodeFromString<HostStatusResponse>(body) }.getOrNull()

    /**
     * Adds a Hermes dashboard: `POST /auth/password-login` with the `basic` provider, then
     * `GET /api/auth/me` to confirm the session belongs to a `basic` account (iOS
     * `HermesConnection.beginSignIn`). Only after that does the server become the active one, so
     * a failed sign-in leaves the active server untouched (#17).
     */
    suspend fun addDashboardServer(
        serverUrlString: String,
        username: String,
        password: String,
        customHeaders: List<CustomHeader> = emptyList(),
        displayName: String? = null,
        initials: String? = null,
        headerLogoColorHex: String? = null,
        signInMethod: SignInMethod = SignInMethod.Password,
        browser: BrowserSignInPresenter? = null,
    ): AddServerResult {
        val url = AuthRepository.hermesAddress(serverUrlString)
        val generation = advanceAuthGeneration(url)
        return withAuthMutation(url) {
            ensureCurrentAuthGeneration(url, generation)
            val serverId = ServerRegistry.normalizedId(url)
            if (registry.snapshot.value.servers.any { it.id == serverId }) {
                throw IllegalArgumentException("This server is already configured.")
            }
            val client = probeClientFactory(url, customHeaders)
            try {
                val host = detectDashboardHost(client, signInMethod)
                var oauth: DashboardOAuth? = null
                var openDashboard = false
                when (signInMethod) {
                    SignInMethod.Password -> {
                        if (username.isBlank() || password.isBlank()) {
                            return@withAuthMutation AddServerResult.NeedsDashboardSignIn(host)
                        }
                        signInDashboard(client, url, generation, username, password)
                    }
                    SignInMethod.Browser -> oauth = signInBrowserDashboard(client, url, generation, browser)
                    SignInMethod.Open -> openDashboard = signInOpenDashboard(client, url, generation)
                }
                val gateway = signedInGateway(client, url, host)
                accountSelectionGeneration.incrementAndGet()
                val account = withSecureStorage {
                    botConnectionStore.save(
                        dashboardConnection(
                            url = url,
                            host = host,
                            displayName = displayName,
                            username = username,
                            password = password,
                            customHeaders = customHeaders,
                        ),
                        server = url,
                    )
                    registry.activate(
                        url = url,
                        displayName = displayName,
                        initials = initials,
                        headerLogoColorHex = headerLogoColorHex,
                        customHeaders = customHeaders,
                        loggedOut = false,
                        serverVersion = host.version,
                        hermesGateway = gateway,
                        // The probe said dashboard, so chat may open the `/api/ws` gateway (#158).
                        kind = ServerKind.Dashboard,
                        oauth = oauth,
                        openDashboard = openDashboard,
                        relaysSessions = host.relaysSessions,
                    )
                }
                recordSocketShape(ServerRegistry.normalizedId(url), host)
                _state.value = AuthState.LoggedIn(url, account)
                _sessionExpired.value = false
                AddServerResult.Added(account)
            } catch (error: Throwable) {
                // The address never became a server, so no cookie or credential may outlive this attempt.
                cookieJar.clear(url)
                clearCredential(url)
                discardSupersededCookies(url, generation)
                throw error
            }
        }
    }

    /**
     * Replaces the webui server saved at [serverUrlString] with a Hermes dashboard (iOS
     * `AuthManager.replaceWebuiServer(with:)`, #1027): the host moved from hermes-webui to the
     * dashboard at the same address. It signs the dashboard in first, so a refused sign-in leaves
     * the saved webui server as it was. Only after that does the webui record, its custom headers,
     * cached data, cookies and bot hooks go, and the dashboard takes the address with the webui
     * server's name, initials and colour. Its cookies go before the dashboard signs in, so the
     * new dashboard session cookie stays. Refuses unless a webui server is saved there. Returns the
     * dashboard it added.
     */
    suspend fun replaceWebuiServer(
        serverUrlString: String,
        username: String,
        password: String,
        customHeaders: List<CustomHeader> = emptyList(),
        signInMethod: SignInMethod = SignInMethod.Password,
        browser: BrowserSignInPresenter? = null,
    ): AddServerResult {
        val url = AuthRepository.hermesAddress(serverUrlString)
        val generation = advanceAuthGeneration(url)
        return withAuthMutation(url) {
            ensureCurrentAuthGeneration(url, generation)
            val serverId = ServerRegistry.normalizedId(url)
            val saved = registry.snapshot.value.servers.firstOrNull { it.id == serverId }
            // A saved dashboard also comes through here: a fresh sign-in replaces its expired
            // session (the onboarding only offers Replace… for a saved webui).
            if (saved == null) {
                throw IllegalArgumentException("This server is already configured.")
            }
            val webuiCookies = cookieJar.loadForRequest(url)
            var cookiesCleared = false
            val client = probeClientFactory(url, customHeaders)
            try {
                val host = detectDashboardHost(client, signInMethod)
                var oauth: DashboardOAuth? = null
                var openDashboard = false
                if (signInMethod == SignInMethod.Password && (username.isBlank() || password.isBlank())) {
                    return@withAuthMutation AddServerResult.NeedsDashboardSignIn(host)
                }
                // The webui server's cookies go now, not after the add: the shared cookie jar
                // would otherwise clear the fresh dashboard session along with them.
                cookieJar.clear(url)
                cookiesCleared = true
                when (signInMethod) {
                    SignInMethod.Password -> signInDashboard(client, url, generation, username, password)
                    SignInMethod.Browser -> oauth = signInBrowserDashboard(client, url, generation, browser)
                    SignInMethod.Open -> openDashboard = signInOpenDashboard(client, url, generation)
                }
                val gateway = signedInGateway(client, url, host)
                ensureCurrentAuthGeneration(url, generation)
                // As `forget` removes a server (iOS `removeServer`): its cached data, record,
                // custom headers and bot hooks. Its cookies already went above.
                clearCachedServer(url.toString())
                ensureCurrentAuthGeneration(url, generation)
                accountSelectionGeneration.incrementAndGet()
                val account = withSecureStorage {
                    registry.remove(serverId)
                    botConnectionStore.remove(url)
                    botConnectionStore.save(
                        dashboardConnection(
                            url = url,
                            host = host,
                            displayName = saved.displayName,
                            username = username,
                            password = password,
                            customHeaders = customHeaders,
                        ),
                        server = url,
                    )
                    registry.activate(
                        url = url,
                        displayName = saved.displayName,
                        initials = saved.initials,
                        headerLogoColorHex = saved.headerLogoColorHex,
                        customHeaders = customHeaders,
                        loggedOut = false,
                        serverVersion = host.version,
                        hermesGateway = gateway,
                        kind = ServerKind.Dashboard,
                        oauth = oauth,
                        openDashboard = openDashboard,
                        relaysSessions = host.relaysSessions,
                    )
                }
                recordSocketShape(serverId, host)
                onServerForgotten(url.toString())
                _state.value = AuthState.LoggedIn(url, account)
                _sessionExpired.value = false
                AddServerResult.Added(account)
            } catch (error: Throwable) {
                cookieJar.clear(url)
                clearCredential(url)
                if (cookiesCleared && currentAuthGeneration(url) == generation && webuiCookies.isNotEmpty()) {
                    cookieJar.saveFromResponse(url, webuiCookies)
                }
                discardSupersededCookies(url, generation)
                throw error
            }
        }
    }

    /**
     * The credential-free checks before a dashboard sign-in: the address answers `/api/status`
     * as a dashboard, its release is one Hermex supports, and it takes the chosen sign-in
     * (iOS `beginSignIn`, `HermesConnection.swift:257`, #626). A release older than
     * [HermesCompatibility.minimumVersion] is refused before any credential goes out.
     */
    private suspend fun detectDashboardHost(client: HermesApiClient, signInMethod: SignInMethod): DetectedHost {
        val host = probeHost(client)
            ?: throw ApiError.InvalidResponse("This server is not a Hermes dashboard.")
        val reportedVersion = host.version
        if (reportedVersion != null && !HermesCompatibility.isSupported(reportedVersion)) {
            throw IllegalStateException(
                "This Hermes host runs $reportedVersion. Hermex needs Hermes " +
                    "${HermesCompatibility.minimumVersion} or later. Update Hermes on the host, then try again.",
            )
        }
        if (signInMethod !in host.signInMethods) {
            val unsupported = when {
                signInMethod == SignInMethod.Password && SignInMethod.Browser in host.signInMethods -> SignInCopy.BrowserOnly
                signInMethod == SignInMethod.Password || SignInMethod.Open in host.signInMethods -> SignInCopy.OpenDashboard
                else -> SignInCopy.BrowserSignInFailed
            }
            throw IllegalStateException(unsupported)
        }
        return host
    }

    /**
     * What this sign-in reached (#1725, iOS `HermesConnection.servesWebapp`): a dashboard that
     * names its install in the public status is the dashboard; one that leaves it out is
     * re-read signed in, where a gateway Webapp names its own install. A failed re-read keeps
     * the dashboard answer rather than inventing a Webapp.
     */
    private suspend fun signedInGateway(
        client: HermesApiClient,
        url: okhttp3.HttpUrl,
        host: DetectedHost,
    ): HermesGatewayKind {
        if (host.installId != null) return HermesGatewayKind.Dashboard
        val reply = runCatching { client.withCredential(credentialFor(url)).hostStatus() }.getOrNull()
            ?: return HermesGatewayKind.Dashboard
        if (reply.statusCode !in 200..299) return HermesGatewayKind.Dashboard
        val status = decodeHostStatus(reply.body) ?: return HermesGatewayKind.Dashboard
        val installId = status.installId?.trim()?.takeIf { it.isNotEmpty() }
        return if (installId != null) HermesGatewayKind.Webapp else HermesGatewayKind.Dashboard
    }

    /**
     * Browser sign-in (#708): PKCE S256 + the loopback listener + Custom Tabs (`HermesBrowserSignIn`),
     * then `/auth/native/token` and `/api/auth/me` with the bearer, exactly as iOS
     * `HermesConnection.signIn(browserCode:verifier:)` does. Leaves the access token in the
     * credential map for the connection's subsequent requests.
     */
    private suspend fun signInBrowserDashboard(
        client: HermesApiClient,
        url: okhttp3.HttpUrl,
        generation: Long,
        browser: BrowserSignInPresenter?,
    ): DashboardOAuth {
        val authorization = HermesBrowserSignIn.authorize(url, browser ?: UnavailableBrowserSignInPresenter)
        ensureCurrentAuthGeneration(url, generation)
        val tokens = try {
            client.nativeToken(authorization.code, authorization.verifier)
        } catch (error: ApiError.Http) {
            if (error.statusCode == 400) throw IllegalStateException(SignInCopy.BrowserSignInFailed)
            throw error
        }
        val access = tokens.accessToken?.takeIf { it.isNotEmpty() }
        val refresh = tokens.refreshToken?.takeIf { it.isNotEmpty() }
        val provider = tokens.provider?.takeIf { it.isNotEmpty() }
        val userId = tokens.userId?.takeIf { it.isNotEmpty() }
        if (access == null || refresh == null || provider == null || userId == null) {
            throw ApiError.InvalidResponse("Hermes did not answer a complete browser sign-in.")
        }
        val oauth = DashboardOAuth(provider = provider, userId = userId, refreshToken = refresh)
        setCredential(url, ServerCredential.Bearer(access))
        try {
            val identity = client.withCredential(ServerCredential.Bearer(access)).authIdentity()
            ensureCurrentAuthGeneration(url, generation)
            if (identity.provider != provider || identity.userId != userId) {
                throw ApiError.InvalidResponse("Hermes signed in a different account than the one expected.")
            }
        } catch (error: Throwable) {
            clearCredential(url)
            throw error
        }
        return oauth
    }

    /**
     * Open dashboard sign-in (#1314): reads the session token from the dashboard's own page
     * (`GET /`), proves it with a gated `/api/profiles/active` read, and holds it in memory as a
     * `X-Hermes-Session-Token` credential for every later `/api/` call. No credentials are saved.
     */
    private suspend fun signInOpenDashboard(
        client: HermesApiClient,
        url: okhttp3.HttpUrl,
        generation: Long,
    ): Boolean {
        val page = client.dashboardPage()
        ensureCurrentAuthGeneration(url, generation)
        val token = DashboardPageToken.tokenIn(page)
            ?: throw IllegalStateException(
                if (DashboardPageToken.withholdsToken(page)) SignInCopy.GatewayListener else SignInCopy.BrowserSignInFailed,
            )
        setCredential(url, ServerCredential.PageToken(token))
        try {
            client.withCredential(ServerCredential.PageToken(token)).profilesActive()
            ensureCurrentAuthGeneration(url, generation)
        } catch (error: Throwable) {
            clearCredential(url)
            throw error
        }
        return true
    }

    /** `POST /auth/password-login` and the `GET /api/auth/me` check that it signed in `basic`. */
    private suspend fun signInDashboard(
        client: HermesApiClient,
        url: okhttp3.HttpUrl,
        generation: Long,
        username: String,
        password: String,
    ) {
        val login = try {
            client.dashboardLogin(username.trim(), password)
        } catch (_: ApiError.Unauthorized) {
            // iOS `APIError.unauthorized.localizedDescription` (AuthManager login): the host said
            // 401 to `/auth/password-login`. Say what to check instead of a bare "Unauthorized."
            throw ApiError.InvalidResponse(SignInCopy.PasswordRejected)
        }
        if (login.ok != true) throw ApiError.InvalidResponse(SignInCopy.PasswordRejected)
        ensureCurrentAuthGeneration(url, generation)
        val identity = client.authIdentity()
        if (identity.provider != "basic") {
            throw ApiError.InvalidResponse("Hermes signed in a different account than the one entered.")
        }
        ensureCurrentAuthGeneration(url, generation)
    }

    suspend fun configure(
        serverUrlString: String,
        password: String,
        customHeaders: List<CustomHeader> = emptyList(),
    ): ServerAccount {
        val url = normalizeServerUrl(serverUrlString)
        val generation = advanceAuthGeneration(url)
        var account: ServerAccount? = null
        withAuthMutation(url) {
            ensureCurrentAuthGeneration(url, generation)
            val client = probeClientFactory(url, customHeaders)
            try {
                val probe = testConnection(client)
                val status = probe.status
                AuthRepository.unsupportedSignInMessage(status)?.let { throw IllegalStateException(it) }
                // `logged_in` means the server already authenticated this client — trusted-header
                // mode does it at the proxy — so there is nothing to log in with and the server is
                // saved as signed in (iOS AuthManager.configure, #3).
                if (status.authEnabled == true && !status.isAlreadySignedIn) {
                    if (password.isBlank()) throw IllegalArgumentException("Enter the server password.")
                    val login = client.login(password)
                    if (login.ok != true) throw ApiError.Unauthorized
                }
                ensureCurrentAuthGeneration(url, generation)
                clearCacheAfterAuthentication(url, client)
                ensureCurrentAuthGeneration(url, generation)
                accountSelectionGeneration.incrementAndGet()
                account = withSecureStorage {
                    registry.activate(
                        url,
                        customHeaders = customHeaders,
                        loggedOut = false,
                        serverVersion = probe.version,
                        // `/api/health` + `/api/auth/status`: the hermes-webui, which is SSE-only.
                        kind = ServerKind.Webui,
                    )
                }
                _state.value = AuthState.LoggedIn(url, account!!)
            _sessionExpired.value = false
            } catch (error: Throwable) {
                discardSupersededCookies(url, generation)
                throw error
            }
        }
        return account ?: registry.activeServer()
            ?: throw IllegalStateException("The server could not be saved.")
    }

    suspend fun addServer(
        serverUrlString: String,
        password: String,
        customHeaders: List<CustomHeader> = emptyList(),
        displayName: String? = null,
        initials: String? = null,
        headerLogoColorHex: String? = null,
    ): AddServerResult {
        val url = normalizeServerUrl(serverUrlString)
        val generation = advanceAuthGeneration(url)
        return withAuthMutation(url) {
            ensureCurrentAuthGeneration(url, generation)
            val serverId = ServerRegistry.normalizedId(url)
            if (registry.snapshot.value.servers.any { it.id == serverId }) {
                throw IllegalArgumentException("This server is already configured.")
            }
            val client = probeClientFactory(url, customHeaders)
            try {
                val probe = testConnection(client)
                val status = probe.status
                AuthRepository.unsupportedSignInMessage(status)?.let { throw IllegalStateException(it) }
                // `logged_in` means the server already authenticated this client — trusted-header
                // mode does it at the proxy — so there is nothing to log in with and the server is
                // saved as signed in (iOS AuthManager.addServer, #3).
                if (status.authEnabled == true && !status.isAlreadySignedIn) {
                    if (password.isBlank()) return@withAuthMutation AddServerResult.NeedsPassword
                    val login = client.login(password)
                    if (login.ok != true) throw ApiError.Unauthorized
                }
                ensureCurrentAuthGeneration(url, generation)
                clearCacheAfterAuthentication(url, client)
                ensureCurrentAuthGeneration(url, generation)
                accountSelectionGeneration.incrementAndGet()
                val account = withSecureStorage {
                    registry.activate(
                        url = url,
                        displayName = displayName,
                        initials = initials,
                        headerLogoColorHex = headerLogoColorHex,
                        customHeaders = customHeaders,
                        loggedOut = false,
                        serverVersion = probe.version,
                        // `/api/health` + `/api/auth/status`: the hermes-webui, which is SSE-only.
                        kind = ServerKind.Webui,
                    )
                }
                _state.value = AuthState.LoggedIn(url, account)
                _sessionExpired.value = false
                AddServerResult.Added(account)
            } catch (error: Throwable) {
                discardSupersededCookies(url, generation)
                throw error
            }
        }
    }

    /**
     * The sign-ins configured webui servers keep for exactly [address] (iOS
     * `AuthManager.savedHermesSignIns(at:)`, `AuthManager.swift:425-444`), matched by parsed
     * address equality and never by `install_id`.
     */
    fun savedHermesSignInsAt(address: okhttp3.HttpUrl): List<SavedHermesSignIn> =
        SavedHermesSignIns.at(address, registry.snapshot.value.servers, botConnectionStore)

    fun savedHermesSignInsAt(addressText: String): List<SavedHermesSignIn> =
        SavedHermesSignIns.at(addressText, registry.snapshot.value.servers, botConnectionStore)

    /**
     * Verifies a dashboard sign-in the connection form enters and returns the record its store
     * commits, without registering a server: the form keeps a side connection on a webui server
     * (iOS `BotConnectionSetup.connect` → `wire.connect()` → `BotConnectionStore.save`). Refuses
     * a host whose live `install_id` contradicts the saved record's before the password goes out
     * (trust on first use: either side missing connects as before). The new record gets its own
     * UUID unless the same install or the same account is kept; a replacement never reuses the
     * old host's identity.
     */
    suspend fun verifyBotConnection(
        serverUrlString: String,
        addressText: String,
        username: String,
        password: String,
        name: String = "",
        customHeaders: List<CustomHeader> = emptyList(),
        replacingHost: Boolean = false,
    ): BotConnection {
        val url = BotConnection.address(addressText)
        val generation = advanceAuthGeneration(url)
        return withAuthMutation(url) {
            ensureCurrentAuthGeneration(url, generation)
            val client = probeClientFactory(url, customHeaders)
            val host = detectDashboardHost(client, SignInMethod.Password)
            val trimmedUsername = username.trim()
            if (trimmedUsername.isEmpty() || password.isEmpty()) {
                throw IllegalArgumentException("Enter the server password.")
            }
            signInDashboard(client, url, generation, trimmedUsername, password)
            val old = runCatching { botConnectionStore.load(serverUrlString) }.getOrNull()
            val sameAddress = old != null &&
                runCatching { BotConnectionAddress.sameAddress(old.address, BotConnectionAddress.absoluteString(url)) }
                    .getOrDefault(false)
            if (!replacingHost && sameAddress && old?.installID != null && host.installId != null &&
                old.installID != host.installId
            ) {
                throw IllegalStateException(
                    "The Hermes host at this address reports a different identity than the one you connected to. " +
                        "Check the address in the Hermes connection.",
                )
            }
            val sameInstall = host.installId != null && host.installId == old?.installID
            val sameAccount = sameAddress && old?.username == trimmedUsername
            val kept = if (replacingHost) null else if (sameInstall || sameAccount) old else null
            val label = name.trim().ifEmpty {
                kept?.name?.takeIf { it.isNotBlank() } ?: url.serverLabel().ifEmpty { "Hermes" }
            }
            val headers = customHeaders.sanitized().takeIf { it.isNotEmpty() }
            BotConnection(
                id = kept?.id ?: UUID.randomUUID().toString(),
                name = label,
                address = BotConnectionAddress.absoluteString(url),
                username = trimmedUsername,
                password = password,
                hermesVersion = host.version,
                installID = host.installId ?: kept?.installID,
                headers = headers,
                oauth = null,
            )
        }
    }

    private fun dashboardConnection(
        url: okhttp3.HttpUrl,
        host: DetectedHost,
        displayName: String?,
        username: String,
        password: String,
        customHeaders: List<CustomHeader>,
    ): BotConnection = BotConnection(
        id = UUID.randomUUID().toString(),
        name = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: url.serverLabel().ifEmpty { "Hermes" },
        address = BotConnectionAddress.absoluteString(url),
        username = username.trim(),
        password = password,
        hermesVersion = host.version,
        installID = host.installId,
        headers = customHeaders.sanitized().takeIf { it.isNotEmpty() },
    )

    suspend fun activate(id: String) {
        val selectionGeneration = accountSelectionGeneration.incrementAndGet()
        registry.snapshot.value.servers.firstOrNull { it.id == id }
            ?.urlString
            ?.let { runCatching { it.toHttpUrl() }.getOrNull() }
            ?.let(::advanceAuthGeneration)
        val restored = withSecureStorage {
            if (accountSelectionGeneration.get() != selectionGeneration) return@withSecureStorage restoreState()
            registry.setActive(id)
            restoreState()
        }
        if (accountSelectionGeneration.get() == selectionGeneration) {
            _state.value = restored
            if (restored is AuthState.LoggedIn) {
                _sessionExpired.value = false
                val account = registry.snapshot.value.servers.firstOrNull { it.id == restored.account.id } ?: restored.account
                try {
                    ensureDashboardCredential(account, restored.server)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: DashboardSignInExpiredException) {
                    invalidateRestoredSession(restored.server, currentAuthGeneration(restored.server))
                } catch (error: ApiError.Unauthorized) {
                    invalidateRestoredSession(restored.server, currentAuthGeneration(restored.server))
                } catch (_: Throwable) {
                    // Offline: the next request's 401 path refreshes, and offline access stays.
                }
            }
        }
    }

    /**
     * Ensures the in-memory credential a browser or open dashboard needs is present, refreshing
     * the rotated token or re-reading the page as iOS's `HermesConnection` does on sign-in.
     * Null for a password dashboard or a server that holds no token sign-in.
     */
    suspend fun ensureDashboardCredential(account: ServerAccount, server: okhttp3.HttpUrl): ServerCredential? =
        when {
            account.kind != ServerKind.Dashboard -> null
            account.oauth != null -> {
                ensureBrowserCredential(account, server)
                credentialFor(server)
            }
            account.openDashboard -> {
                ensureOpenDashboardCredential(account, server)
                credentialFor(server)
            }
            else -> credentialFor(server)
        }

    fun customHeaders(serverId: String): List<CustomHeader> =
        registry.customHeaders(serverId)

    suspend fun saveCustomHeaders(serverId: String, headers: List<CustomHeader>) =
        withSecureStorage { registry.saveCustomHeaders(serverId, headers) }

    suspend fun updateServerIdentity(
        account: ServerAccount,
        displayName: String,
        initials: String,
        headerLogoColorHex: String,
    ): ServerAccount? {
        val updated = withSecureStorage {
            registry.update(
                account.copy(
                    displayName = displayName,
                    initials = initials,
                    headerLogoColorHex = headerLogoColorHex,
                ),
            )
        } ?: return null
        _state.value = withSecureStorage(::restoreState)
        return updated
    }

    /**
     * Re-reads the host release from its public `GET /health` and saves it on the server's record
     * when it changed (#546): a record saved before the pin, or a host upgraded since its last
     * sign-in, would otherwise keep a missing or stale release and Settings' Version row would
     * show `Unknown`. Best-effort: a host that omits `version`, refuses, or can't be reached
     * leaves the saved record as it was; the returned record is the refreshed one, or null when
     * it is gone or the host reported no release.
     */
    suspend fun refreshServerVersion(serverId: String): ServerAccount? {
        val account = registry.snapshot.value.servers.firstOrNull { it.id == serverId } ?: return null
        val url = runCatching { account.urlString.toHttpUrl() }.getOrNull() ?: return null
        val health = try {
            probeClientFactory(url, registry.customHeaders(serverId)).health()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return null
        }
        if (health.status != "ok") return null
        val reported = health.version?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val latest = registry.snapshot.value.servers.firstOrNull { it.id == serverId } ?: return null
        if (latest.serverVersion == reported) return latest
        return updateServerVersion(latest, reported)
    }

    /**
     * Records the release an update installed, so the server's saved version follows it (iOS
     * `AuthManager.hermesServerUpdated(server:to:)`). Null when [version] names nothing, or the
     * registry refused the write.
     */
    suspend fun updateServerVersion(account: ServerAccount, version: String): ServerAccount? {
        val recorded = version.trim().takeIf { it.isNotEmpty() } ?: return null
        if (account.serverVersion == recorded) return account
        val updated = withSecureStorage { registry.update(account.copy(serverVersion = recorded)) } ?: return null
        _state.value = withSecureStorage(::restoreState)
        return updated
    }

    suspend fun logout() {
        val active = _state.value as? AuthState.LoggedIn ?: return
        val server = active.server
        if (registry.kindOf(active.account.id) == ServerKind.Webui) {
            // iOS `AuthManager.signOut` (AuthManager.swift:513-556, #367): a WebUI server is signed
            // out destructively — a best-effort server logout, then its record, cookies and cached
            // data go and the app advances to the next remaining server (or onboarding). A Hermes
            // dashboard stays configured and shows its sign-in form (#899), handled below.
            try {
                clientFactory(server).logout(timeoutMillis = logoutTimeoutMillis)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                // Local sign-out must still complete if the server is unavailable.
            }
            _sessionExpired.value = false
            forget(active.account.id)
            return
        }
        val generation = advanceAuthGeneration(server)
        withAuthMutation(server) {
            if (currentAuthGeneration(server) != generation) return@withAuthMutation
            val client = clientFactory(server)
            var cancellation: CancellationException? = null
            try {
                // Best-effort like iOS `attemptBestEffortServerLogout` (#249): an unreachable or
                // slow server must never block local sign-out, so the request is bounded.
                client.logout(timeoutMillis = logoutTimeoutMillis)
            } catch (error: CancellationException) {
                cancellation = error
            } catch (_: Throwable) {
                // Local sign-out must still complete if the server is unavailable.
            }
            withContext(NonCancellable) {
                if (currentAuthGeneration(server) == generation) {
                    markLoggedOut(server)
                    _sessionExpired.value = false
                } else {
                    // No newer cookie mutation can run until this origin lock is released.
                    cookieJar.clear(server)
                }
            }
            cancellation?.let { throw it }
        }
    }

    suspend fun forget(id: String) {
        clearSocketShape(id)
        val account = registry.snapshot.value.servers.firstOrNull { it.id == id }
        val url = account?.let { runCatching { it.urlString.toHttpUrl() }.getOrNull() }
        if (url == null) {
            _state.value = withSecureStorage {
                registry.remove(id)
                account?.urlString?.let { server -> runCatching { botConnectionStore.remove(server) } }
                restoreState()
            }
            account?.urlString?.let(onServerForgotten)
            return
        }
        withContext(NonCancellable + Dispatchers.IO) {
            withAuthMutation(url) {
                // Keep the configured account and its session intact if durable cache cleanup fails.
                clearCachedServer(url.toString())
                advanceAuthGeneration(url)
                runCatching { botConnectionStore.remove(url) }
                cookieJar.whileClearing(url) { cookieMutation ->
                    registry.remove(id, cookieMutation)
                }
                _state.value = restoreState()
            }
        }
        account?.urlString?.let(onServerForgotten)
        currentCoroutineContext().ensureActive()
    }

    suspend fun validateRestoredSession(): Boolean {
        val restored = _state.value as? AuthState.LoggedIn ?: return false
        val generation = currentAuthGeneration(restored.server)
        if (registry.kindOf(restored.account.id) == ServerKind.Dashboard) {
            val account = registry.snapshot.value.servers.firstOrNull { it.id == restored.account.id } ?: restored.account
            if (account.oauth != null) {
                return try {
                    ensureBrowserCredential(account, restored.server)
                    val identity = clientFactory(restored.server).authIdentity()
                    if (identity.provider != account.oauth.provider || identity.userId != account.oauth.userId) {
                        invalidateRestoredSession(restored.server, generation)
                        false
                    } else {
                        true
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: DashboardSignInExpiredException) {
                    invalidateRestoredSession(restored.server, generation)
                    false
                } catch (error: ApiError.Unauthorized) {
                    invalidateRestoredSession(restored.server, generation)
                    false
                } catch (_: Throwable) {
                    // Preserve offline access when the server cannot be reached.
                    true
                }
            }
            if (account.openDashboard) {
                return try {
                    ensureOpenDashboardCredential(account, restored.server)
                    true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: ApiError.Unauthorized) {
                    invalidateRestoredSession(restored.server, generation)
                    false
                } catch (error: DashboardSignInExpiredException) {
                    invalidateRestoredSession(restored.server, generation)
                    false
                } catch (_: Throwable) {
                    // Preserve offline access when the server cannot be reached.
                    true
                }
            }
        }
        val status = try {
            clientFactory(restored.server).authStatus()
        } catch (_: ApiError.Unauthorized) {
            invalidateRestoredSession(restored.server, generation)
            return false
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            // Preserve offline access when the server cannot be reached.
            return true
        }

        if (status.authEnabled != true || status.loggedIn == true) return true
        invalidateRestoredSession(restored.server, generation)
        return false
    }

    val restoredSessionValidationComplete: Boolean
        get() = didValidateRestoredSession || _state.value !is AuthState.LoggedIn

    suspend fun validateRestoredSessionOnce(): Boolean = restoredSessionValidationMutex.withLock {
        if (didValidateRestoredSession) return@withLock _state.value is AuthState.LoggedIn
        val valid = validateRestoredSession()
        didValidateRestoredSession = true
        valid
    }

    fun currentAuthGeneration(server: okhttp3.HttpUrl): Long = authGeneration(server).get()

    suspend fun handleUnauthorized(server: okhttp3.HttpUrl, requestGeneration: Long) {
        if (currentAuthGeneration(server) != requestGeneration) return
        val active = _state.value as? AuthState.LoggedIn ?: return
        if (ServerRegistry.normalizedId(active.server) != ServerRegistry.normalizedId(server)) return
        if (registry.kindOf(active.account.id) == ServerKind.Dashboard) {
            // A password dashboard's 401 is not its sign-in expiring (iOS #899). A browser or open
            // dashboard refreshes / re-reads its token so the next request succeeds; a refused
            // refresh token signs the server out the way iOS's `.signInExpired` does.
            val account = registry.snapshot.value.servers.firstOrNull { it.id == active.account.id } ?: active.account
            if (account.oauth != null) {
                try {
                    ensureBrowserCredential(account, server, forceRefresh = true)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: DashboardSignInExpiredException) {
                    invalidateRestoredSession(server, requestGeneration)
                    _sessionExpired.value = true
                } catch (error: ApiError.Unauthorized) {
                    invalidateRestoredSession(server, requestGeneration)
                    _sessionExpired.value = true
                } catch (_: Throwable) {
                    // A transport refusal or 5xx leaves the sign-in as it was (iOS).
                }
            } else if (account.openDashboard) {
                clearCredential(server)
                try {
                    ensureOpenDashboardCredential(account, server)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: ApiError.Unauthorized) {
                    invalidateRestoredSession(server, requestGeneration)
                } catch (_: Throwable) {
                    // A transport refusal or 5xx leaves the sign-in as it was (iOS).
                }
            }
            return
        }
        invalidateRestoredSession(active.server, requestGeneration)
        if (_state.value is AuthState.LoggedOut) _sessionExpired.value = true
    }

    private suspend fun ensureBrowserCredential(
        account: ServerAccount,
        server: okhttp3.HttpUrl,
        forceRefresh: Boolean = false,
    ): String = credentialLock(server).withLock {
        val serverId = ServerRegistry.normalizedId(server)
        val existing = dashboardCredentials[serverId]
        if (!forceRefresh && existing is ServerCredential.Bearer) return@withLock existing.token
        val latest = registry.snapshot.value.servers.firstOrNull { it.id == account.id } ?: account
        val oauth = latest.oauth ?: throw DashboardSignInExpiredException()
        val client = probeClientFactory(server, registry.customHeaders(latest.id))
        val response = try {
            client.nativeRefresh(oauth.refreshToken, oauth.provider)
        } catch (error: ApiError.Unauthorized) {
            clearCredential(server)
            throw DashboardSignInExpiredException()
        } catch (error: ApiError.Http) {
            if (error.statusCode == 401) {
                clearCredential(server)
                throw DashboardSignInExpiredException()
            }
            throw error
        }
        val access = response.accessToken?.takeIf { it.isNotEmpty() }
            ?: throw ApiError.InvalidResponse("Hermes did not answer a refreshed access token.")
        val rotated = response.refreshToken?.takeIf { it.isNotEmpty() && it != oauth.refreshToken }
        if (rotated != null) {
            val updated = withSecureStorage {
                val stored = registry.snapshot.value.servers.firstOrNull { it.id == latest.id } ?: latest
                registry.update(stored.copy(oauth = stored.oauth?.copy(refreshToken = rotated)))
            }
            if (updated != null) {
                val current = _state.value
                if (current is AuthState.LoggedIn && current.account.id == updated.id) {
                    _state.value = current.copy(account = updated)
                }
            }
        }
        setCredential(server, ServerCredential.Bearer(access))
        access
    }

    private suspend fun ensureOpenDashboardCredential(
        account: ServerAccount,
        server: okhttp3.HttpUrl,
    ): String = credentialLock(server).withLock {
        val serverId = ServerRegistry.normalizedId(server)
        val existing = dashboardCredentials[serverId]
        if (existing is ServerCredential.PageToken) return@withLock existing.token
        val latest = registry.snapshot.value.servers.firstOrNull { it.id == account.id } ?: account
        val client = probeClientFactory(server, registry.customHeaders(latest.id))
        val page = client.dashboardPage()
        val token = DashboardPageToken.tokenIn(page)
            ?: throw IllegalStateException(
                if (DashboardPageToken.withholdsToken(page)) SignInCopy.GatewayListener else SignInCopy.BrowserSignInFailed,
            )
        setCredential(server, ServerCredential.PageToken(token))
        try {
            client.withCredential(ServerCredential.PageToken(token)).profilesActive()
        } catch (error: Throwable) {
            clearCredential(server)
            throw error
        }
        token
    }

    /**
     * An open dashboard's page token for its gateway socket upgrade (iOS
     * `HermesConnection.upgrade`: `data(.profilesActive)` first, then `?token=`), re-read if a
     * host restart replaced the one held. Null for any other server.
     */
    suspend fun gatewayPageToken(server: okhttp3.HttpUrl): String? {
        val account = registry.snapshot.value.servers.firstOrNull { it.id == ServerRegistry.normalizedId(server) }
            ?: return null
        if (!account.openDashboard) return null
        val held = credentialFor(server)
        if (held !is ServerCredential.PageToken) {
            ensureOpenDashboardCredential(account, server)
            return (credentialFor(server) as? ServerCredential.PageToken)?.token
        }
        return try {
            val client = probeClientFactory(server, registry.customHeaders(account.id))
            client.withCredential(held).profilesActive()
            held.token
        } catch (error: CancellationException) {
            throw error
        } catch (_: ApiError.Unauthorized) {
            clearCredential(server)
            ensureOpenDashboardCredential(account, server)
            (credentialFor(server) as? ServerCredential.PageToken)?.token
        } catch (_: Throwable) {
            null
        }
    }

    private fun credentialLock(server: okhttp3.HttpUrl): Mutex =
        credentialLocks.getOrPut(ServerRegistry.normalizedId(server)) { Mutex() }

    private fun setCredential(server: okhttp3.HttpUrl, credential: ServerCredential) {
        dashboardCredentials[ServerRegistry.normalizedId(server)] = credential
    }

    private fun clearCredential(server: okhttp3.HttpUrl) {
        dashboardCredentials.remove(ServerRegistry.normalizedId(server))
    }

    private suspend fun invalidateRestoredSession(server: okhttp3.HttpUrl, expectedGeneration: Long) {
        if (!authGeneration(server).compareAndSet(expectedGeneration, expectedGeneration + 1)) return
        withAuthMutation(server) {
            withContext(NonCancellable) {
                markLoggedOut(server)
            }
        }
    }

    private suspend fun markLoggedOut(server: okhttp3.HttpUrl) {
        val serverId = ServerRegistry.normalizedId(server)
        val active = withSecureStorage {
            cookieJar.whileClearing(server) { cookieMutation ->
                registry.setLoggedOut(serverId, true, cookieMutation)
            }
            registry.snapshot.value.servers.firstOrNull { it.id == serverId }?.let { account ->
                if (account.kind == ServerKind.Dashboard && (account.oauth != null || account.openDashboard)) {
                    // A signed-out dashboard never keeps a browser refresh token or the open marker.
                    registry.update(account.copy(oauth = null, openDashboard = false))
                }
            }
            registry.activeServer()
        }
        clearSocketShape(serverId)
        clearCredential(server)
        runCatching { clearCachedServer(server.toString()) }
        if (active?.id == serverId) {
            _state.value = AuthState.LoggedOut(server)
            onSignedOut(server.toString())
        }
    }

    private suspend fun clearCacheAfterAuthentication(url: okhttp3.HttpUrl, client: HermesApiClient) {
        try {
            clearCachedServer(url.toString())
        } catch (error: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) {
                try {
                    client.logout()
                } catch (_: Throwable) {
                    // The local cookie is the final rollback authority.
                }
                cookieJar.clear(url)
            }
            throw error
        }
    }

    private fun ensureCurrentAuthGeneration(server: okhttp3.HttpUrl, expectedGeneration: Long) {
        check(currentAuthGeneration(server) == expectedGeneration) {
            "Authentication was superseded by another account change."
        }
    }

    private suspend fun discardSupersededCookies(server: okhttp3.HttpUrl, expectedGeneration: Long) {
        if (currentAuthGeneration(server) != expectedGeneration) withSecureStorage { cookieJar.clear(server) }
    }

    private suspend fun <T> withAuthMutation(server: okhttp3.HttpUrl, block: suspend () -> T): T =
        authMutationLock(server).withLock { block() }

    private suspend fun <T> withSecureStorage(block: () -> T): T =
        withContext(Dispatchers.IO) { block() }

    private fun authMutationLock(server: okhttp3.HttpUrl): Mutex =
        authMutationLocks.getOrPut(ServerRegistry.normalizedId(server)) { Mutex() }

    private fun restoreState(): AuthState {
        val account = registry.activeServer() ?: return AuthState.Unconfigured
        val url = runCatching { account.urlString.toHttpUrl() }.getOrNull() ?: return AuthState.Unconfigured
        return if (registry.isLoggedOut(account.id)) AuthState.LoggedOut(url) else AuthState.LoggedIn(url, account)
    }

    private fun advanceAuthGeneration(server: okhttp3.HttpUrl): Long = authGeneration(server).incrementAndGet()

    private fun authGeneration(server: okhttp3.HttpUrl): AtomicLong =
        authGenerations.getOrPut(ServerRegistry.normalizedId(server)) { AtomicLong(0) }

    companion object {
        /** iOS `AuthManager.logoutTimeout` defaults to five seconds. */
        const val DEFAULT_LOGOUT_TIMEOUT_MILLIS = 5_000L

        /**
         * Shown when a server has auth on but explicitly reports password auth off, i.e. it signs
         * in with passkeys (which we can't do yet). See issue #255.
         */
        const val passkeyOnlyMessage =
            "This server signs in with passkeys, which Hermex doesn't support yet."

        /**
         * Single sign-on. Hermex cannot run the OIDC redirect flow yet, and an external browser's
         * session is not shared with the app.
         */
        const val oidcOnlyMessage =
            "This server signs in with single sign-on, which Hermex doesn't support yet."

        /**
         * Trusted-header mode where the proxy did *not* authenticate this request, so the server
         * reports the mode but not a session.
         */
        const val trustedAuthNotSignedInMessage =
            "This server signs in through an identity proxy, which didn't authorize this request. " +
                "Open the server in a browser, or check the custom headers."

        /**
         * Why the app can't complete sign-in on its own, or null when it can — either there's no
         * auth, the server already signed this client in, or a password login is available.
         *
         * Replaces the "auth on and password auth off ⇒ passkeys" inference that used to live here
         * and in onboarding. `is_auth_enabled()` upstream (`api/auth.py:563`) also covers OIDC and
         * trusted-header, so that inference locked out working deployments and told them the wrong
         * reason (#3). iOS `AuthManager.unsupportedSignInMessage(for:)` (AuthManager.swift:46-55).
         */
        fun unsupportedSignInMessage(status: AuthStatusResponse): String? {
            if (status.authEnabled != true || status.isAlreadySignedIn) return null
            // A missing value means an older server that doesn't report it; fall through to the
            // password path rather than block a working user.
            if (status.passwordAuthEnabled != false) return null

            if (status.oidcEnabled == true) return oidcOnlyMessage
            if (status.trustedAuthEnabled == true) return trustedAuthNotSignedInMessage
            return passkeyOnlyMessage
        }

        /**
         * A Hermes dashboard address as `BotConnection.address` parses it, still subject to the
         * plain-HTTP transport policy `normalizeServerUrl` enforces.
         */
        fun hermesAddress(input: String): okhttp3.HttpUrl =
            BotConnection.address(input).also { requireAllowedServerTransport(it) }

        /**
         * Why an address with a path that is not a Hermes dashboard stops onboarding/Settings
         * instead of trying the webui at the root (iOS `OnboardingViewModel` `.notHermes`,
         * `urlPath` case, #1890): `… isn't a Hermes dashboard. Check the path.` Null for a root
         * address or one that does not parse as a Hermes dashboard address.
         */
        fun pathNotDashboardMessage(input: String): String? {
            val address = runCatching { BotConnection.address(input) }.getOrNull() ?: return null
            val path = address.encodedPath.trimEnd('/')
            if (path.isEmpty() || path == "/") return null
            val shown = "\u2068${BotConnectionAddress.absoluteString(address)}\u2069"
            return "$shown isn't a Hermes dashboard. Check the path."
        }

        fun normalizeServerUrl(input: String): okhttp3.HttpUrl {
            val trimmed = input.trim()
            val withScheme = if (trimmed.contains("://")) {
                trimmed
            } else {
                "${defaultScheme(trimmed)}://$trimmed"
            }
            val parsed = withScheme.toHttpUrl()
            val normalized = parsed.newBuilder()
                .host(normalizedHost(parsed.host))
                .encodedPath("/")
                .encodedQuery(null)
                .fragment(null)
                .build()
            requireAllowedServerTransport(normalized)
            return normalized
        }

        private fun normalizedHost(host: String): String =
            if (host.startsWith("www.webui.", ignoreCase = true)) host.drop(4) else host

        private fun defaultScheme(schemalessServer: String): String {
            val host = runCatching { "http://$schemalessServer".toHttpUrl().host.lowercase() }.getOrNull()
            return if (host != null && shouldDefaultToPlainHttp(host)) "http" else "https"
        }

        private fun shouldDefaultToPlainHttp(host: String): Boolean {
            if (host.endsWith(".test")) return false
            return isPrivateNetworkHost(host)
        }
    }
}

sealed interface AddServerResult {
    data class Added(val account: ServerAccount) : AddServerResult
    data object NeedsPassword : AddServerResult

    /** A dashboard answered; its username and password are still missing (iOS `canSubmit`). */
    data class NeedsDashboardSignIn(val host: DetectedHost) : AddServerResult
}
