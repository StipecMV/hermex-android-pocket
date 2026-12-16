package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.AuthStatusResponse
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
import com.uzairansar.hermex.core.network.isPrivateNetworkHost
import com.uzairansar.hermex.core.network.requireAllowedServerTransport
import com.uzairansar.hermex.data.secure.ServerAccount
import com.uzairansar.hermex.data.secure.ServerRegistry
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
)

class AuthRepository(
    private val registry: ServerRegistry,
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
        val url = normalizeServerUrl(serverUrlString)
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
                val host = detectDashboardHost(client)
                if (username.isBlank() || password.isBlank()) {
                    return@withAuthMutation AddServerResult.NeedsDashboardSignIn(host)
                }
                signInDashboard(client, url, generation, username, password)
                accountSelectionGeneration.incrementAndGet()
                val account = withSecureStorage {
                    registry.activate(
                        url = url,
                        displayName = displayName,
                        initials = initials,
                        headerLogoColorHex = headerLogoColorHex,
                        customHeaders = customHeaders,
                        loggedOut = false,
                        serverVersion = host.version,
                        // The probe said dashboard, so chat may open the `/api/ws` gateway (#158).
                        kind = ServerKind.Dashboard,
                    )
                }
                _state.value = AuthState.LoggedIn(url, account)
                _sessionExpired.value = false
                AddServerResult.Added(account)
            } catch (error: Throwable) {
                // The address never became a server, so no cookie may outlive this attempt.
                cookieJar.clear(url)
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
    ): AddServerResult {
        val url = normalizeServerUrl(serverUrlString)
        val generation = advanceAuthGeneration(url)
        return withAuthMutation(url) {
            ensureCurrentAuthGeneration(url, generation)
            val serverId = ServerRegistry.normalizedId(url)
            val saved = registry.snapshot.value.servers.firstOrNull { it.id == serverId }
            if (saved == null || saved.kind == ServerKind.Dashboard) {
                throw IllegalArgumentException("This server is already configured.")
            }
            val webuiCookies = cookieJar.loadForRequest(url)
            var cookiesCleared = false
            val client = probeClientFactory(url, customHeaders)
            try {
                val host = detectDashboardHost(client)
                if (username.isBlank() || password.isBlank()) {
                    return@withAuthMutation AddServerResult.NeedsDashboardSignIn(host)
                }
                // The webui server's cookies go now, not after the add: the shared cookie jar
                // would otherwise clear the fresh dashboard session along with them.
                cookieJar.clear(url)
                cookiesCleared = true
                signInDashboard(client, url, generation, username, password)
                ensureCurrentAuthGeneration(url, generation)
                // As `forget` removes a server (iOS `removeServer`): its cached data, record,
                // custom headers and bot hooks. Its cookies already went above.
                clearCachedServer(url.toString())
                ensureCurrentAuthGeneration(url, generation)
                accountSelectionGeneration.incrementAndGet()
                val account = withSecureStorage {
                    registry.remove(serverId)
                    registry.activate(
                        url = url,
                        displayName = saved.displayName,
                        initials = saved.initials,
                        headerLogoColorHex = saved.headerLogoColorHex,
                        customHeaders = customHeaders,
                        loggedOut = false,
                        serverVersion = host.version,
                        kind = ServerKind.Dashboard,
                    )
                }
                onServerForgotten(url.toString())
                _state.value = AuthState.LoggedIn(url, account)
                _sessionExpired.value = false
                AddServerResult.Added(account)
            } catch (error: Throwable) {
                cookieJar.clear(url)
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
     * as a dashboard, its release is one Hermex supports, and it takes the password sign-in
     * (iOS `beginSignIn`, HermesConnection.swift:257, #626). A release older than
     * [HermesCompatibility.minimumVersion] is refused before any password goes out.
     */
    private suspend fun detectDashboardHost(client: HermesApiClient): DetectedHost {
        val host = probeHost(client)
            ?: throw ApiError.InvalidResponse("This server is not a Hermes dashboard.")
        val reportedVersion = host.version
        if (reportedVersion != null && !HermesCompatibility.isSupported(reportedVersion)) {
            throw IllegalStateException(
                "This Hermes host runs $reportedVersion. Hermex needs Hermes " +
                    "${HermesCompatibility.minimumVersion} or later. Update Hermes on the host, then try again.",
            )
        }
        if (SignInMethod.Password !in host.signInMethods) {
            val unsupported = if (SignInMethod.Browser in host.signInMethods) {
                SignInCopy.BrowserOnly
            } else {
                SignInCopy.OpenDashboard
            }
            throw IllegalStateException(unsupported)
        }
        return host
    }

    /** `POST /auth/password-login` and the `GET /api/auth/me` check that it signed in `basic`. */
    private suspend fun signInDashboard(
        client: HermesApiClient,
        url: okhttp3.HttpUrl,
        generation: Long,
        username: String,
        password: String,
    ) {
        val login = client.dashboardLogin(username.trim(), password)
        if (login.ok != true) throw ApiError.Unauthorized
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
            if (restored is AuthState.LoggedIn) _sessionExpired.value = false
        }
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
        val account = registry.snapshot.value.servers.firstOrNull { it.id == id }
        val url = account?.let { runCatching { it.urlString.toHttpUrl() }.getOrNull() }
        if (url == null) {
            _state.value = withSecureStorage {
                registry.remove(id)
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
        // A 401 on a Hermes dashboard is never its own sign-in expiring: a late reply from a
        // webui screen a switch left behind must not sign the Hermes server out (iOS #899).
        if (registry.kindOf(active.account.id) == ServerKind.Dashboard) return
        invalidateRestoredSession(active.server, requestGeneration)
        if (_state.value is AuthState.LoggedOut) _sessionExpired.value = true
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
            registry.activeServer()
        }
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
