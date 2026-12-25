package com.uzairansar.hermex.core.network

import com.uzairansar.hermex.core.model.*
import com.uzairansar.hermex.transport.HermesSessionRefusal
import com.uzairansar.hermex.transport.HermesSessionRevision
import com.uzairansar.hermex.transport.HermesSessionWrites
import com.uzairansar.hermex.transport.HermesTicketRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import java.io.File
import java.io.IOException
import java.net.InetAddress
import kotlin.time.Duration.Companion.seconds

/**
 * One answer from the public `GET /api/status`, its status code kept beside the body so the Add
 * Server probe can tell the webui's auth gate (a 401 whose body is a JSON object) from something
 * in front of Hermes (iOS `HermesConnection.publicStatus`). Only a 401 travels this way: a 403,
 * a 5xx and every other failed status is a refusal and surfaces as [ApiError.Http], never as the
 * webui path. Every other read hands its body to the typed decoder and hides a same-origin 401
 * behind [ApiError.Unauthorized] (#170).
 */
data class HostStatusReply(val statusCode: Int, val body: String)

class HermesApiClient(
    val baseUrl: HttpUrl,
    client: OkHttpClient,
    private val json: Json = HermesJson,
    private val customHeaders: () -> List<CustomHeader> = { emptyList() },
    private val onUnauthorized: (HttpUrl) -> Unit = {},
    private val onProfileChanged: suspend (HttpUrl, String) -> Unit = { _, _ -> },
    private val publicMediaDns: Dns = PublicNetworkDns,
    private val credentialProvider: () -> ServerCredential? = { null },
    /** True for a Hermes dashboard whose workspace file routes strip trailing whitespace (#1780). */
    private val isHermesHost: () -> Boolean = { false },
) {
    private val jsonMediaType = "application/json".toMediaType()
    /** Whether this client talks to a Hermes dashboard (iOS `ServerKind.hermes`) rather than a webui. */
    val isHermesDashboard: Boolean = isHermesHost()
    @OptIn(ExperimentalSerializationApi::class)
    private val projectMutationJson = Json(json) { explicitNulls = true }
    @OptIn(ExperimentalSerializationApi::class)
    private val cronMutationJson = Json(json) {
        explicitNulls = true
        encodeDefaults = true
    }
    private val rawClient: OkHttpClient = client
    private val client: OkHttpClient = client.newBuilder()
        .addNetworkInterceptor(ServerTransportPolicyInterceptor())
        .addNetworkInterceptor(SameOriginCustomHeaderInterceptor(baseUrl, customHeaders))
        .addNetworkInterceptor(SameOriginCredentialInterceptor(baseUrl, credentialProvider))
        .build()
    private val publicMediaClient: OkHttpClient = this.client.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .dns(publicMediaDns)
        .build()

    init {
        requireAllowedServerTransport(baseUrl)
    }

    /** A copy of this client that presents one fixed credential (browser sign-in / page-token verification). */
    fun withCredential(credential: ServerCredential?): HermesApiClient = HermesApiClient(
        baseUrl = baseUrl,
        client = rawClient,
        json = json,
        customHeaders = customHeaders,
        onUnauthorized = onUnauthorized,
        onProfileChanged = onProfileChanged,
        publicMediaDns = publicMediaDns,
        credentialProvider = { credential },
        isHermesHost = isHermesHost,
    )

    suspend fun health(): HealthResponse = get(Endpoint.Health)
    suspend fun authStatus(): AuthStatusResponse = get(Endpoint.AuthStatus)
    suspend fun login(password: String): LoginResponse = postLoginWithoutCredentialLeak(LoginRequest(password))

    /**
     * The public `GET /api/status` a Hermes dashboard answers without credentials (iOS
     * `HermesREST.status`). The path is a constant here, not an [Endpoint], because the vendored
     * `Endpoints.swift` keeps it in `HermesREST.swift` and endpoint parity compares path sets.
     *
     * The status code travels with the body for a 401 only: that is the one status
     * `HermesConnection.publicStatus` classifies by its body shape (a JSON object is the webui's
     * auth gate, anything else comes from something in front of Hermes), and the client-wide rule
     * that turns a same-origin 401 into [ApiError.Unauthorized] before its body is read would hide
     * it (#170). A 403, a 5xx and every other failed status is a refusal and stays an
     * [ApiError.Http] carrying the server's answer, as `case let code: throw
     * BotFailure.rejected(code)` does (#176).
     */
    suspend fun hostStatus(): HostStatusReply {
        val request = Request.Builder()
            .url(pathUrl(HOST_STATUS_PATH))
            .get()
            .header("Accept", "application/json")
            .build()
        return executeHostStatus(client.newCall(request))
    }

    private suspend fun executeHostStatus(call: Call): HostStatusReply {
        val response = call.awaitResponse()
        try {
            return withContext(Dispatchers.IO) {
                val body = if (response.isSuccessful) {
                    response.body.readLimited(MAX_JSON_RESPONSE_BYTES, failOnOverflow = true)
                } else {
                    response.body.readLimited(MAX_ERROR_RESPONSE_BYTES, failOnOverflow = false)
                }
                val bytes = body.bytes
                // Only a 401 is body-classified (iOS `HermesConnection.publicStatus`); a 403, a
                // 5xx and every other failed status is a refusal, not a candidate webui (#176).
                val refused = response.code == 401 && response.request.url.isSameOriginAs(baseUrl)
                if (refused) {
                    HostStatusReply(response.code, bytes.decodeToString())
                } else if (!response.isSuccessful) {
                    val suffix = if (body.truncated) "\n[response truncated]" else ""
                    throw ApiError.Http(response.code, bytes.decodeToString() + suffix)
                } else {
                    HostStatusReply(response.code, bytes.decodeToString())
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { response.close() }
        }
    }

    /** `POST /auth/password-login`: the dashboard account sign-in (iOS `HermesREST.login`). */
    suspend fun dashboardLogin(username: String, password: String): LoginResponse =
        postCredentialsWithoutLeak(
            DASHBOARD_LOGIN_PATH,
            json.encodeToString(
                DashboardLoginRequest.serializer(),
                DashboardLoginRequest(
                    provider = "basic",
                    username = username,
                    password = password,
                ),
            ),
        )

    /** `GET /api/auth/me`: the account a dashboard session cookie belongs to. */
    suspend fun authIdentity(): AuthIdentityResponse = requestPath(AUTH_IDENTITY_PATH, "GET", null)

    /**
     * `GET /` (iOS `HermesREST.dashboardPage`, #1314): the dashboard's own page, whose script
     * carries the session token an open dashboard checks on every `/api/` route
     * (`DashboardPageToken.tokenIn`). Public, without the credential this client would attach.
     */
    suspend fun dashboardPage(): String {
        val request = Request.Builder()
            .url(pathUrl(""))
            .get()
            .header("Accept", "text/html")
            .build()
        return executePublicJson(client.newCall(request))
    }

    /**
     * `POST /auth/native/token` (iOS `HermesREST.nativeToken`, #708): trades a browser sign-in's
     * single-use loopback `code` and its PKCE `code_verifier` for tokens. A refused code is a 400.
     */
    suspend fun nativeToken(code: String, verifier: String): NativeTokenResponse =
        requestPath(
            NATIVE_TOKEN_PATH,
            "POST",
            json.encodeToString(NativeTokenRequest.serializer(), NativeTokenRequest(code, verifier))
                .toRequestBody(jsonMediaType),
        )

    /**
     * `POST /auth/native/refresh` (iOS `HermesREST.nativeRefresh`, #708): trades the rotated
     * refresh token and its provider for a new access token (and usually a rotated refresh token).
     * 401 means the host no longer accepts the refresh token.
     */
    suspend fun nativeRefresh(refreshToken: String, provider: String): NativeTokenResponse =
        requestPath(
            NATIVE_REFRESH_PATH,
            "POST",
            json.encodeToString(NativeRefreshRequest.serializer(), NativeRefreshRequest(refreshToken, provider))
                .toRequestBody(jsonMediaType),
        )

    /**
     * `GET /api/profiles/active` (iOS `HermesREST.profilesActive`): a gated read an open
     * dashboard's page token is proven against before the server is saved (#1314).
     */
    suspend fun profilesActive(): String = requestPathText(PROFILES_ACTIVE_PATH, "GET", null)

    /**
     * `POST /api/auth/ws-ticket`: mints one single-use ticket for the `/api/ws` upgrade, the
     * same call iOS `HermesConnection.gatewayUpgrade` makes before every socket (#158). The
     * response's `ticket` is presented as the `hermes-gateway-ticket.<ticket>` subprotocol.
     *
     * A hermes-webui host has no such route and answers 404, which surfaces as
     * [ApiError.Http]; callers treat any failure as "no socket on this host".
     */
    suspend fun wsTicket(): WsTicketResponse =
        requestPath(WS_TICKET_PATH, "POST", EMPTY_JSON.toRequestBody(jsonMediaType))

    /**
     * `POST /api/webapp/socket-ticket?socket=gateway&profile=<profile>` with **no body** (iOS
     * `HermesREST.profileTicket(profile:)`, #1906): the Webapp's gateway ticket bound to one
     * Profile (#1606). Hermes 1.0.0 reads any non-empty body as a batched-ticket request and
     * refuses `{}` with `400 Batch ticket needs {sockets: [...]} or {socket, count}`, so the
     * request must stay body-less, the single-ticket form both 0.23.1 and 1.0.0 accept
     * (`Self.bare("POST", url)` in iOS).
     *
     * A 400 whose `detail` is not the `Invalid Host header` refusal throws
     * [HostSocketTicketRefused] carrying the host's words; any other failed status stays
     * [ApiError.Http].
     */
    suspend fun webappSocketTicket(profile: String): WsTicketResponse {
        val request = Request.Builder()
            .url(pathUrl(WEBAPP_SOCKET_TICKET_PATH, listOf("socket" to "gateway", "profile" to profile)))
            .method("POST", ByteArray(0).toRequestBody())
            .header("Accept", "application/json")
            .build()
        return try {
            executeAndDecode(client.newCall(request))
        } catch (error: ApiError.Http) {
            val refusal = socketTicketRefusal(error.statusCode, error.body)
            if (refusal != null) throw refusal
            throw error
        }
    }

    /**
     * The ticket route a Profile's socket mints (iOS `HermesConnection.gatewayUpgrade(profile:)`):
     * the plain ticket for a shared or relayed socket, the Webapp's Profile ticket otherwise.
     */
    suspend fun socketTicket(route: HermesTicketRoute): WsTicketResponse =
        when (route) {
            HermesTicketRoute.WsTicket -> wsTicket()
            is HermesTicketRoute.WebappTicket -> webappSocketTicket(route.profile)
        }

    /** Client that never follows a redirect on its own, so credentials stay on one origin. */
    private val noRedirectClient: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Sign-in carries a password, so a 307/308 must never replay it on another origin
     * (iOS f1ab1186 / #1282). Redirects are followed manually and only within the
     * configured server origin; anything else surfaces as an explicit refusal.
     */
    private suspend fun postLoginWithoutCredentialLeak(body: LoginRequest): LoginResponse =
        postCredentialsWithoutLeak(Endpoint.Login.path, json.encodeToString(LoginRequest.serializer(), body))

    private suspend fun postCredentialsWithoutLeak(path: String, encodedBody: String): LoginResponse {
        var request = Request.Builder().url(pathUrl(path))
            .method("POST", encodedBody.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()

        repeat(MAX_LOGIN_REDIRECTS + 1) {
            val response = noRedirectClient.newCall(request).awaitResponse()
            try {
                if (!response.isRedirect) return decodeLoginResponse(response)

                val location = response.header("Location")
                    ?: throw ApiError.InvalidResponse("The server answered ${response.code} without a Location header.")
                val target = response.request.url.resolve(location)
                    ?: throw ApiError.InvalidResponse("The server redirected sign-in to an invalid address.")
                if (!target.isSameOriginAs(baseUrl)) {
                    // Diagnose an insecure target first: a redirect to public plain HTTP is
                    // rejected as a transport problem, not merely as an off-origin redirect.
                    requireAllowedServerTransport(target)
                    throw ApiError.InvalidResponse(
                        "The server redirected sign-in to ${target.host}. Refusing to send the password to another host.",
                    )
                }
                request = request.newBuilder().url(target).build()
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { response.close() }
            }
        }
        throw ApiError.InvalidResponse("The server redirected sign-in too many times.")
    }

    private suspend fun decodeLoginResponse(response: Response): LoginResponse =
        withContext(Dispatchers.IO) {
            val body = if (response.isSuccessful) {
                response.body.readLimited(MAX_JSON_RESPONSE_BYTES, failOnOverflow = true)
            } else {
                response.body.readLimited(MAX_ERROR_RESPONSE_BYTES, failOnOverflow = false)
            }
            if (response.code == 401) {
                onUnauthorized(baseUrl)
                throw ApiError.Unauthorized
            }
            if (!response.isSuccessful) {
                throw ApiError.Http(response.code, body.bytes.decodeToString())
            }
            try {
                json.decodeFromString<LoginResponse>(body.bytes.decodeToString())
            } catch (error: Throwable) {
                throw ApiError.Decoding(error)
            }
        }
    /**
     * `POST /api/logout`, bounded by [timeoutMillis] when given.
     *
     * iOS `attemptBestEffortServerLogout` cancels the logout *task* after `logoutTimeout`
     * (`AuthManager.swift:706-725`). Cancelling the coroutine alone is not enough: the pending
     * `awaitResponse()` only resumes after the body read, so a slow server would still block
     * sign-out. OkHttp's `callTimeout` cancels the call itself, the same mechanism.
     */
    suspend fun logout(timeoutMillis: Long? = null): LoginResponse =
        post(Endpoint.Logout, EmptyBody(), timeoutMillis = timeoutMillis)
    suspend fun sessions(includeArchived: Boolean = false, archivedLimit: Int? = null): SessionsResponse =
        get(Endpoint.Sessions(includeArchived, archivedLimit))

    /**
     * Move to Hermes's webui listing (#1213): every chat across Profiles, archived included. The
     * reply's `all_profiles` says whether the server honoured it or listed one Profile.
     */
    suspend fun moveScanListing(): SessionsResponse =
        get(Endpoint.Sessions(includeArchived = true, allProfiles = true))

    /** One destination-Profile page of a Move to Hermes scan: `order=created`, archived included. */
    suspend fun scanSessionsPage(profile: String, offset: Int, limit: Int = 100): SessionsResponse =
        get(
            Endpoint.Sessions(
                profile = profile,
                order = "created",
                archivedMode = "include",
                limit = limit,
                offset = offset,
            ),
        )

    /** One session's row on the Hermes host; null when the host has no such session (404). */
    suspend fun sessionRow(profile: String, key: String): SessionRowResponse? = try {
        get<SessionRowResponse>(Endpoint.SessionRow(key, profile))
    } catch (error: ApiError.Http) {
        if (error.statusCode == 404) null else throw error
    }

    /**
     * Sets one stored session's title, `PATCH /api/sessions/{key}` with `{"title": …, "profile": …}`
     * and the host's fence (#558, iOS `HermesREST.updateSession(.title)`): the row is addressed
     * by its key under `profile`, not the dashboard's active session, so a chat the server never
     * opened can still be written. A 400 carries the host's own `detail`, such as a title already
     * in use.
     */
    suspend fun setHostSessionTitle(
        profile: String,
        key: String,
        title: String,
        revision: HermesSessionRevision? = null,
    ) = patchHostSession(profile, key, buildJsonObject { put("title", title) }, revision)

    /**
     * Pins or unpins one stored session, `PATCH /api/sessions/{key}` with
     * `{"pinned": …, "profile": …}` and the host's fence (#558, iOS
     * `HermesREST.updateSession(.pinned)`). `pinned: true` also unhides the row host-side, so only
     * a visible chat is ever pinned.
     */
    suspend fun setHostSessionPinned(
        profile: String,
        key: String,
        pinned: Boolean,
        revision: HermesSessionRevision? = null,
    ) = patchHostSession(profile, key, buildJsonObject { put("pinned", pinned) }, revision)

    /**
     * Marks one stored session read or unread on the host, `PATCH /api/sessions/{key}` with
     * `{"unread": …, "profile": …}` and the host's fence (#558, iOS
     * `HermesREST.updateSession(.unread)`, #1767). The host's read mark is what Desktop agrees
     * with, so Mark All as Read and a single toggle use it.
     */
    suspend fun setHostSessionUnread(
        profile: String,
        key: String,
        unread: Boolean,
        revision: HermesSessionRevision? = null,
    ) = patchHostSession(profile, key, buildJsonObject { put("unread", unread) }, revision)

    /**
     * Archives or restores one stored session, `PATCH /api/sessions/{key}` with
     * `{"archived": …, "profile": …}` and the host's fence (#558): the fourth sidebar flag, on the
     * same fenced route as pin, unread and title.
     */
    suspend fun setHostSessionArchived(
        profile: String,
        key: String,
        archived: Boolean,
        revision: HermesSessionRevision? = null,
    ) = patchHostSession(profile, key, buildJsonObject { put("archived", archived) }, revision)

    /**
     * The one write route every stored-session flag and title takes: `PATCH /api/sessions/{key}`
     * with the flag, the Profile and the host's fence (#558) — a fresh `request_id` and the row's
     * `runtime_revision` (and its `runtime_generation` when the row carried one). [revision] is
     * the row the screen already read; without it the row is read here first, and a host whose
     * row carries neither counter predates the fence and gets the plain body it always did.
     *
     * A 409 whose words name a session refusal travels as [ApiError.SessionWriteRefused]: the UI
     * shows the refusal's copy instead of a raw code. A revision that moved under the write
     * wrote nothing, so the row is read again and the write retried once under a fresh request id.
     */
    private suspend fun patchHostSession(
        profile: String,
        key: String,
        payload: JsonObject,
        revision: HermesSessionRevision? = null,
    ) {
        var known = revision
        var attempt = 0
        while (true) {
            val request = patchRequest(profile, key, payload, known ?: readSessionRevision(profile, key))
            val reply = try {
                executeData(client.newCall(request), MAX_JSON_RESPONSE_BYTES)
                return
            } catch (error: ApiError.Http) {
                error
            }
            val refusal = HermesSessionWrites.httpRefusal(reply.statusCode, reply.body)
            if (refusal is HermesSessionRefusal.Changed && attempt == 0) {
                known = null
                attempt += 1
                continue
            }
            if (refusal != null) {
                throw ApiError.SessionWriteRefused(reply.statusCode, refusal, reply.body)
            }
            throw reply
        }
    }

    /** The PATCH for one attempt: the flag, its Profile, and the fence when [revision] is known. */
    private fun patchRequest(
        profile: String,
        key: String,
        payload: JsonObject,
        revision: HermesSessionRevision?,
    ): Request {
        val body = buildJsonObject {
            payload.forEach { (name, value) -> put(name, value) }
            put("profile", profile)
            if (revision != null) {
                HermesSessionWrites.patchFence(revision).forEach { (name, value) -> put(name, value) }
            }
        }
        return requestBuilder(Endpoint.SessionPatch(key))
            .method("PATCH", json.encodeToString(body).toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()
    }

    /**
     * The row's fence counters (`GET /api/sessions/{key}?profile=`), nil for a row without them (a
     * host that predates the fence) or a row the host does not have (404).
     */
    private suspend fun readSessionRevision(profile: String, key: String): HermesSessionRevision? =
        sessionRow(profile, key)?.let { row ->
            row.runtimeRevision?.let { revision -> HermesSessionRevision(revision, row.runtimeGeneration) }
        }
    /**
     * One page of `profile`'s sessions on a Hermes host (iOS `BotClient.sessionPage` /
     * `scheduledSessionPage`, `BotClient.swift:174-191`): the Sessions list's ordinary or
     * scheduled page, or with [archived] the Archived screen's page.
     */
    suspend fun hermesSessionPage(
        profile: String,
        offset: Int,
        archived: Boolean = false,
        scheduled: Boolean = false,
        limit: Int = HERMES_SESSION_PAGE_SIZE,
    ): HermesSessionPage =
        get(Endpoint.HermesSessionList(profile, offset, archived, scheduled, limit))

    suspend fun searchSessions(query: String, content: Boolean, depth: Int): SessionSearchResponse =
        get(Endpoint.SessionsSearch(query, content, depth))

    /**
     * One Profile's session search on a Hermes host (iOS `BotClient.searchSessions` /
     * `searchScheduledSessions`, `BotClient.swift:206,322`): the rows it matched, each with the
     * FTS `snippet()` of the message that matched. Never an id-only answer: the host needs a
     * non-empty `q` and `profile`.
     */
    suspend fun hermesSearchSessions(
        query: String,
        profile: String,
        limit: Int = HERMES_SESSION_SEARCH_LIMIT,
        scheduled: Boolean = false,
    ): List<HermesSessionSearchResult> =
        get<HermesSessionSearch>(
            Endpoint.HermesSessionsSearch(query, profile, limit, scheduled),
        ).results
    suspend fun hermesSessionMessages(
        key: String,
        profile: String,
        limit: Int = HERMES_TRANSCRIPT_PAGE_SIZE,
        offset: Int? = null,
        beforeCursor: String? = null,
        order: String = "latest",
        includeCompacted: Boolean = true,
    ): HermesSessionMessagePage =
        get(
            Endpoint.HermesSessionMessages(
                key = key,
                profile = profile,
                order = order,
                limit = limit,
                offset = offset,
                includeCompacted = includeCompacted,
                beforeCursor = beforeCursor,
            ),
        )

    /** `GET /api/profiles/active` decoded as the profile the running dashboard is scoped to. */
    suspend fun hermesActiveProfile(): String? {
        val body = runCatching { profilesActive() }.getOrNull() ?: return null
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        fun text(key: String): String? =
            (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        return text("current") ?: text("active")
    }

    suspend fun session(id: String, includeMessages: Boolean = true, limit: Int? = 50, before: Int? = null): SessionResponse =
        get(Endpoint.Session(id, includeMessages, limit, before))
    suspend fun sessionStatus(id: String): SessionStatusResponse = get(Endpoint.SessionStatus(id))
    suspend fun importCliSession(sessionId: String): SessionResponse =
        post(Endpoint.ImportCliSession, SessionIdRequest(sessionId))
    suspend fun sessionUsage(sessionId: String): SessionUsageResponse = get(Endpoint.SessionUsage(sessionId))
    suspend fun newSession(request: NewSessionRequest = NewSessionRequest()): SessionMutationResponse = post(Endpoint.NewSession, request)
    suspend fun renameSession(sessionId: String, title: String): SessionMutationResponse = post(Endpoint.RenameSession, RenameSessionRequest(sessionId, title))
    suspend fun deleteSession(sessionId: String): SessionMutationResponse = post(Endpoint.DeleteSession, SessionIdRequest(sessionId))
    suspend fun clearSession(sessionId: String): SessionClearResponse = post(Endpoint.ClearSession, SessionIdRequest(sessionId))
    suspend fun pinSession(sessionId: String, pinned: Boolean): SessionMutationResponse = post(Endpoint.PinSession, PinSessionRequest(sessionId, pinned))
    suspend fun archiveSession(sessionId: String, archived: Boolean): SessionMutationResponse = post(Endpoint.ArchiveSession, ArchiveSessionRequest(sessionId, archived))
    suspend fun moveSession(sessionId: String, projectId: String?): SessionMutationResponse = post(Endpoint.MoveSession, MoveSessionRequest(sessionId, projectId))
    suspend fun branchSession(sessionId: String, keepCount: Int? = null, title: String? = null): SessionBranchResponse =
        post(Endpoint.BranchSession, BranchSessionRequest(sessionId, keepCount, title))

    /**
     * Copies a session. Answers with the whole duplicated session, so no follow-up fetch is
     * needed (iOS `APIClient.duplicateSession`, `APIClient+Sessions.swift:127-133`).
     */
    suspend fun duplicateSession(sessionId: String): SessionResponse =
        post(Endpoint.DuplicateSession, SessionIdRequest(sessionId))
    suspend fun sessionYolo(sessionId: String): SessionYoloResponse = get(Endpoint.SessionYolo(sessionId))
    suspend fun setSessionYolo(sessionId: String, enabled: Boolean): SessionYoloResponse =
        post(Endpoint.SessionYolo(null), SessionYoloRequest(sessionId, enabled))
    suspend fun exportSession(
        sessionId: String,
        format: SessionExportFormat,
        fallbackTitle: String? = null,
        destinationDirectory: File? = null,
    ): SessionExportFile {
        val ownsDirectory = destinationDirectory == null
        val directory = destinationDirectory ?: createTemporaryExportDirectory()
        check(directory.mkdirs() || directory.isDirectory) { "Could not prepare the export directory." }
        val temporaryFile = File.createTempFile("download-", ".tmp", directory)
        try {
            val request = requestBuilder(Endpoint.ExportSession(sessionId, format.wireValue))
                .get()
                .header("Accept", "*/*")
                .build()
            val response = executeFileWithHeaders(
                client.newCall(request),
                destination = temporaryFile,
                headers = listOf("Content-Disposition"),
                maxResponseBytes = MAX_BINARY_RESPONSE_BYTES,
            )
            val filename = sessionExportFilename(
                contentDisposition = response.headers["Content-Disposition"],
                fallbackTitle = fallbackTitle,
                sessionId = sessionId,
                format = format,
            )
            val exportedFile = File(directory, filename)
            if (!temporaryFile.renameTo(exportedFile)) {
                temporaryFile.copyTo(exportedFile, overwrite = true)
                temporaryFile.delete()
            }
            return SessionExportFile(
                file = exportedFile,
                filename = filename,
                mimeType = format.mimeType,
            )
        } catch (error: Throwable) {
            temporaryFile.delete()
            if (ownsDirectory) directory.delete()
            throw error
        }
    }
    suspend fun compressSession(sessionId: String, focusTopic: String? = null): SessionCompressResponse =
        post(Endpoint.CompressSession, CompressSessionRequest(sessionId, focusTopic), timeoutSeconds = 120)
    suspend fun undoSession(sessionId: String): SessionUndoResponse = post(Endpoint.UndoSession, SessionIdRequest(sessionId))
    suspend fun retrySession(sessionId: String): SessionRetryResponse = post(Endpoint.RetrySession, SessionIdRequest(sessionId))
    suspend fun truncateSession(sessionId: String, keepCount: Int): SessionResponse =
        post(Endpoint.TruncateSession, TruncateSessionRequest(sessionId, keepCount))
    suspend fun updateSession(
        sessionId: String,
        workspace: String? = null,
        model: String? = null,
        modelProvider: String? = null,
    ): SessionResponse = post(Endpoint.UpdateSession, UpdateSessionRequest(sessionId, workspace, model, modelProvider))
    suspend fun projects(): ProjectsResponse = get(Endpoint.Projects)
    suspend fun createProject(name: String, color: String?): ProjectMutationResponse =
        post(Endpoint.CreateProject, CreateProjectRequest(name, color), bodyJson = projectMutationJson)
    suspend fun renameProject(projectId: String, name: String, color: String?): ProjectMutationResponse =
        post(Endpoint.RenameProject, RenameProjectRequest(projectId, name, color), bodyJson = projectMutationJson)
    suspend fun deleteProject(projectId: String): ProjectMutationResponse = post(Endpoint.DeleteProject, DeleteProjectRequest(projectId))
    suspend fun chatStart(request: ChatStartRequest): ChatStartResponse = post(Endpoint.ChatStart, request)
    suspend fun chatCancel(streamId: String): ChatCancelResponse = get(Endpoint.ChatCancel(streamId))
    suspend fun chatStreamStatus(streamId: String): SessionStatusResponse = get(Endpoint.ChatStreamStatus(streamId))
    suspend fun chatSteer(sessionId: String, text: String): ChatSteerResponse = post(Endpoint.ChatSteer, ChatSteerRequest(sessionId, text))
    suspend fun startBtw(sessionId: String, question: String): BtwStartResponse = post(Endpoint.Btw, BtwRequest(sessionId, question))
    suspend fun startBackground(sessionId: String, prompt: String): BackgroundStartResponse =
        post(Endpoint.Background, BackgroundRequest(sessionId, prompt))
    suspend fun backgroundStatus(sessionId: String): BackgroundStatusResponse = get(Endpoint.BackgroundStatus(sessionId))
    suspend fun submitGoal(
        sessionId: String,
        args: String,
        workspace: String? = null,
        model: String? = null,
        modelProvider: String? = null,
        profile: String? = null,
    ): GoalSubmissionResponse = post(
        Endpoint.SubmitGoal,
        GoalRequest(
            sessionId = sessionId,
            args = args,
            workspace = workspace,
            model = model,
            modelProvider = modelProvider,
            profile = profile,
        ),
        timeoutSeconds = 120,
    )
    suspend fun approvalPending(sessionId: String): ApprovalPendingResponse = get(Endpoint.ApprovalPending(sessionId))
    suspend fun respondApproval(sessionId: String, choice: ApprovalChoice, approvalId: String?): ApprovalRespondResponse =
        post(Endpoint.ApprovalRespond, ApprovalRespondRequest(sessionId, choice, approvalId))
    suspend fun clarifyPending(sessionId: String): ClarificationPendingResponse = get(Endpoint.ClarifyPending(sessionId))
    suspend fun respondClarification(sessionId: String, response: String, clarifyId: String?): ClarificationRespondResponse =
        post(Endpoint.ClarifyRespond, ClarifyRespondRequest(sessionId, clarifyId, response))
    suspend fun workspaces(): WorkspacesResponse = get(Endpoint.Workspaces)
    suspend fun workspaceSuggestions(prefix: String): WorkspaceSuggestionsResponse = get(Endpoint.WorkspaceSuggestions(prefix))
    suspend fun addWorkspace(path: String, name: String? = null, create: Boolean? = null): WorkspaceMutationResponse =
        post(Endpoint.WorkspaceAdd, AddWorkspaceRequest(path, name, create))
    suspend fun removeWorkspace(path: String): WorkspaceMutationResponse =
        post(Endpoint.WorkspaceRemove, RemoveWorkspaceRequest(path))
    suspend fun renameWorkspace(path: String, name: String): WorkspaceMutationResponse =
        post(Endpoint.WorkspaceRename, RenameWorkspaceRequest(path, name))
    suspend fun reorderWorkspaces(paths: List<String>): WorkspaceMutationResponse =
        post(Endpoint.WorkspaceReorder, ReorderWorkspacesRequest(paths))
    suspend fun directoryList(sessionId: String, path: String?): DirectoryListResponse {
        requireHostSafeWorkspacePath(path)
        return get(Endpoint.DirectoryList(sessionId, path))
    }
    suspend fun file(sessionId: String, path: String): FileResponse {
        requireHostSafeWorkspacePath(path)
        return get(Endpoint.File(sessionId, path))
    }
    suspend fun rawFile(sessionId: String, path: String): ByteArray {
        requireHostSafeWorkspacePath(path)
        return data(Endpoint.RawFile(sessionId, path), "GET", maxResponseBytes = MAX_PREVIEW_RESPONSE_BYTES)
    }

    private fun requireHostSafeWorkspacePath(path: String?) {
        if (path == null || !isHermesHost() || !HermesWorkspacePathPolicy.hostWouldTrim(path)) return
        throw ApiError.InvalidResponse("This file is unavailable.")
    }
    /**
     * The request a local transcript media path is read from: a Hermes dashboard serves the file
     * through `/api/fs/download` under the chat's Profile (iOS `HermesREST.downloadArtifact`),
     * while a webui keeps the legacy `/api/media` route. The same request feeds both in-memory
     * thumbnails and the streaming/export file path (#571, iOS e70feb0a / #1942).
     */
    internal fun mediaDownloadRequest(
        sessionId: String,
        path: String,
        profile: String? = null,
    ): Request {
        requireHostSafeWorkspacePath(path)
        if (path.isEmpty() || '\u0000' in path || path.startsWith("//")) {
            throw ApiError.InvalidResponse("This reference does not name a file.")
        }
        val url = if (isHermesDashboard) {
            val resolvedProfile = profile?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw ApiError.InvalidResponse("A Profile is needed to read this file.")
            plusSafeUrl(
                pathUrl(
                    HERMES_FS_DOWNLOAD_PATH,
                    listOf(
                        "path" to path,
                        "profile" to resolvedProfile,
                        "session_id" to sessionId.takeIf { it.isNotBlank() },
                    ),
                ),
            )
        } else {
            Endpoint.Media(sessionId, path).url(baseUrl)
        }
        return Request.Builder()
            .url(url)
            .get()
            .header("Accept", "*/*")
            .build()
    }

    /** A streaming media handle for a local transcript path (`HermesMediaFile` in iOS, #571). */
    internal fun mediaFile(
        path: String,
        sessionId: String,
        profile: String? = null,
    ): HermesMediaFile {
        val request = mediaDownloadRequest(sessionId, path, profile)
        return HermesMediaFile(request, path.substringAfterLast('.', missingDelimiterValue = ""), this)
    }

    internal fun newMediaCall(request: Request): Call = client.newCall(request)

    internal fun handleMediaUnauthorized(response: Response) {
        if (response.code == 401 && response.request.url.isSameOriginAs(baseUrl)) {
            onUnauthorized(baseUrl)
            throw ApiError.Unauthorized
        }
    }

    suspend fun media(
        sessionId: String,
        path: String,
        allowsEmpty: Boolean = false,
        maxBytes: Long = MAX_MEDIA_RESPONSE_BYTES,
        profile: String? = null,
    ): ByteArray =
        requireNonEmptyMedia(
            executeData(client.newCall(mediaDownloadRequest(sessionId, path, profile)), maxBytes),
            allowsEmpty,
        )
    suspend fun transcriptMediaData(
        reference: TranscriptMediaReference,
        sessionId: String,
        allowsEmpty: Boolean = false,
        maxBytes: Long = MAX_MEDIA_RESPONSE_BYTES,
        profile: String? = null,
    ): ByteArray =
        when (val source = reference.source) {
            is TranscriptMediaSource.LocalPath -> media(sessionId, source.path, allowsEmpty, maxBytes, profile)
            is TranscriptMediaSource.RemoteUrl -> remoteTranscriptMediaData(source.url, allowsEmpty, maxBytes)
        }

    /**
     * A Hermes reply's HTML report for its inline render (#1623, iOS
     * `ChatViewModel.transcriptHTMLReportData`): a host path reads the session's media endpoint
     * bounded at [maxBytes], and a remote URL is a public, cookie-less fetch with no server's
     * credentials, as the document sheet's is. A larger file fails with [ApiError.ResponseTooLarge].
     */
    suspend fun transcriptHTMLReportData(
        reference: TranscriptMediaReference,
        sessionId: String,
        maxBytes: Long,
        profile: String? = null,
    ) : ByteArray = when (val source = reference.source) {
        is TranscriptMediaSource.LocalPath ->
            requireNonEmptyMedia(
                executeData(
                    client.newCall(mediaDownloadRequest(sessionId, source.path, profile)),
                    maxBytes,
                ),
                allowsEmpty = false,
            )
        is TranscriptMediaSource.RemoteUrl -> {
            val requestUrl = rebaseLoopbackMediaUrl(source.url, baseUrl)
            val request = Request.Builder()
                .url(requestUrl)
                .get()
                .header("Accept", "*/*")
                .build()
            requireNonEmptyMedia(executeData(publicMediaClient.newCall(request), maxBytes), allowsEmpty = false)
        }
    }
    suspend fun remoteTranscriptMediaData(
        url: HttpUrl,
        allowsEmpty: Boolean = false,
        maxBytes: Long = MAX_REMOTE_MEDIA_RESPONSE_BYTES,
    ): ByteArray {
        val requestUrl = rebaseLoopbackMediaUrl(url, baseUrl)
        val request = Request.Builder()
            .url(requestUrl)
            .get()
            .header("Accept", "*/*")
            .build()
        val callClient = if (requestUrl.isSameOriginAs(baseUrl)) client else publicMediaClient
        return requireNonEmptyMedia(
            executeData(callClient.newCall(request), maxBytes),
            allowsEmpty,
        )
    }

    /** An empty 200 is a real file only for a whole-file export; previews refuse it (#1118). */
    private fun requireNonEmptyMedia(bytes: ByteArray, allowsEmpty: Boolean): ByteArray {
        if (!allowsEmpty && bytes.isEmpty()) throw ApiError.InvalidResponse("The server returned an empty media file.")
        return bytes
    }
    suspend fun models(): ModelCatalogResponse = get(Endpoint.Models)
    suspend fun modelsLive(): ModelsLiveResponse = get(Endpoint.ModelsLive)
    suspend fun commands(): CommandsResponse = get(Endpoint.Commands)
    suspend fun profiles(): ProfilesResponse = get(Endpoint.Profiles)
    suspend fun switchProfile(profile: String): ProfileSwitchResponse {
        val response: ProfileSwitchResponse = post(Endpoint.SwitchProfile, SwitchProfileRequest(profile))
        if (response.error.isNullOrBlank()) onProfileChanged(baseUrl, profile)
        return response
    }
    suspend fun createProfile(
        name: String,
        cloneConfig: Boolean = false,
        defaultModel: String? = null,
        modelProvider: String? = null,
        baseUrl: String? = null,
        apiKey: String? = null,
    ): ProfileCreateResponse = post(
        Endpoint.CreateProfile,
        ProfileCreateRequest(
            name = name,
            cloneConfig = cloneConfig,
            defaultModel = defaultModel,
            modelProvider = modelProvider,
            baseUrl = baseUrl,
            apiKey = apiKey,
        ),
    )

    /**
     * Deletes one Profile on the host (iOS `BotClient.deleteProfile`,
     * `BotClient.swift:114-119`): `DELETE /api/profiles/{name}`, whose body iOS
     * reads only for `ok` true. The caller classifies a non-`ok` reply, so this
     * hands the decoded body back rather than pretending the delete happened.
     */
    suspend fun deleteProfile(name: String): ProfileDeleteResponse =
        request(Endpoint.DeleteProfile(name), "DELETE", encodedBody = null)
    suspend fun providers(): ProvidersResponse = get(Endpoint.Providers)
    suspend fun settings(): SettingsResponse = get(Endpoint.Settings)
    suspend fun updateSettings(showCliSessions: Boolean): SettingsResponse =
        post(Endpoint.Settings, UpdateSettingsRequest(showCliSessions = showCliSessions))
    suspend fun updateClaudeCodeSessionVisibility(enabled: Boolean): SettingsResponse =
        post(Endpoint.Settings, UpdateSettingsRequest(showClaudeCodeSessions = enabled))
    /**
     * The host update flow's raw reads and writes (#211). iOS keeps these paths in
     * `HermesREST.swift`'s `request(base:)` switch (`:418,423,431`), not in `Endpoints.swift`, so
     * they are constants here rather than [Endpoint]s: `ci/endpoint_parity.py` compares
     * `Endpoint.kt` with the vendored catalogue, and a route the catalogue does not list would
     * read as Android-only. [HermesUpdateClient] decodes the bodies.
     */
    suspend fun hermesUpdateCheckBody(force: Boolean): String = requestPathText(
        HERMES_UPDATE_CHECK_PATH,
        "GET",
        null,
        if (force) listOf("force" to "true") else emptyList(),
    )

    /** `POST api/hermes/update`, body-less as iOS `Self.bare("POST", url)` sends it. */
    suspend fun hermesUpdateStartBody(): String =
        requestPathText(HERMES_UPDATE_PATH, "POST", ByteArray(0).toRequestBody())

    /** `POST api/hermes/update/cancel {action_id}` (#1910, iOS `HermesREST.updateCancel`). */
    suspend fun hermesUpdateCancelBody(actionID: String?): String =
        hermesUpdateJsonPost(
            HERMES_UPDATE_CANCEL_PATH,
            buildJsonObject {
                if (actionID != null) put("action_id", actionID)
            },
        )

    /** `POST api/hermes/update {escalate: true, action_id}` (#1910, iOS `HermesREST.updateForce`). */
    suspend fun hermesUpdateForceBody(actionID: String?): String =
        hermesUpdateJsonPost(
            HERMES_UPDATE_PATH,
            buildJsonObject {
                put("escalate", true)
                if (actionID != null) put("action_id", actionID)
            },
        )

    private suspend fun hermesUpdateJsonPost(path: String, payload: JsonObject): String =
        requestPathText(
            path,
            "POST",
            json.encodeToString(JsonObject.serializer(), payload).toRequestBody(jsonMediaType),
        )

    suspend fun hermesUpdateStatusBody(): String =
        requestPathText(HERMES_UPDATE_STATUS_PATH, "GET", null, listOf("lines" to "40"))

    suspend fun hermesUpdateReceiptBody(): String =
        requestPathText(HERMES_UPDATE_RECEIPT_PATH, "GET", null)

    /**
     * The release the running dashboard reports, read without this client's 401 sign-out rule
     * (iOS `HermesConnection.publicData(.health)`): the dashboard's session key is new after the
     * restart the update performs, so a health read that refuses credentials must read as "not
     * back yet", not as the user's session having expired (#211).
     */
    suspend fun publicHealthBody(): String {
        val request = Request.Builder()
            .url(pathUrl(HERMES_HEALTH_PATH))
            .get()
            .header("Accept", "application/json")
            .build()
        return executePublicJson(client.newCall(request))
    }

    suspend fun updatesCheck(): UpdatesCheckResponse = get(Endpoint.UpdatesCheck)
    suspend fun updatesCheckForced(): UpdatesCheckResponse = post(Endpoint.UpdatesCheck, UpdatesCheckForceRequest(force = true))
    suspend fun applyUpdate(target: String = "webui"): UpdatesApplyResponse = post(Endpoint.UpdatesApply, UpdatesApplyRequest(target))
    suspend fun reasoning(model: String? = null, provider: String? = null): ReasoningResponse = get(Endpoint.Reasoning(model, provider))
    suspend fun setReasoning(
        effort: String,
        sessionId: String,
        model: String? = null,
        provider: String? = null,
    ): ReasoningResponse =
        post(
            Endpoint.Reasoning(model, provider),
            ReasoningRequest(effort = effort, sessionId = sessionId, model = model, provider = provider),
        )
    suspend fun setReasoningDisplay(display: String): ReasoningResponse =
        post(Endpoint.Reasoning(), ReasoningRequest(display = display))
    suspend fun personalities(): PersonalitiesResponse = get(Endpoint.Personalities)
    suspend fun setPersonality(sessionId: String, name: String): PersonalitySetResponse =
        post(Endpoint.SetPersonality, SetPersonalityRequest(sessionId, name))
    suspend fun defaultModel(model: String, provider: String? = null): DefaultModelResponse =
        post(Endpoint.DefaultModel, DefaultModelRequest(model, provider))
    suspend fun insights(days: Int): InsightsResponse = get(Endpoint.Insights(days))

    // --- Hermes dashboard Panels endpoints (iOS HermesCronClient / HermesSkillsClient /
    // HermesInsightsClient / HermesMemoryClient). Paths live here, not in Endpoint, because the
    // vendored iOS Endpoints.swift does not list them and endpoint parity compares Endpoint.kt. ---

    suspend fun hermesActiveProfileName(): String? {
        val element = hermesRequestJson(pathUrl(PROFILES_ACTIVE_PATH), "GET")
        val row = element as? JsonObject ?: return null
        return row["current"].hermesTextOrNull() ?: row["active"].hermesTextOrNull()
    }

    suspend fun hermesCronJobsJson(): JsonElement =
        hermesRequestJson(pathUrl(HERMES_CRON_JOBS_PATH), "GET")

    suspend fun hermesCreateCronJson(request: CronCreateRequest, profile: String?): JsonElement {
        val payload = buildJsonObject {
            put("schedule", request.schedule)
            put("prompt", request.prompt)
            put("name", request.name ?: "")
            put("deliver", request.deliver ?: "local")
            put("skills", JsonArray(request.skills.map { JsonPrimitive(it) }))
            request.model?.let { put("model", it) }
            request.provider?.let { put("provider", it) }
            request.catchUp?.let { put("catch_up", it) }
        }
        return hermesRequestJson(
            segmentsUrl(
                listOf("api", "cron", "jobs"),
                profile?.takeIf { it.isNotBlank() }?.let { listOf("profile" to it) }.orEmpty(),
            ),
            "POST",
            payload,
        )
    }

    suspend fun hermesUpdateCronJson(request: CronUpdateRequest, profile: String?): JsonElement {
        val updates = buildJsonObject {
            request.prompt?.let { put("prompt", it) }
            request.schedule?.let { put("schedule", it) }
            request.name?.let { put("name", it) }
            request.deliver?.let { put("deliver", it) }
            request.skills?.let { skills ->
                put("skills", JsonArray(skills.map { JsonPrimitive(it) }))
            }
            request.model?.let { put("model", it) }
            request.provider?.let { put("provider", it) }
            if (request.sendsCatchUp) {
                val catchUp = request.catchUp
                if (catchUp != null) put("catch_up", catchUp) else put("catch_up", JsonNull)
            }
        }
        val payload = buildJsonObject { put("updates", updates) }
        return hermesCronJobJson(request.jobId, action = null, method = "PUT", profile = profile, payload = payload)
    }

    suspend fun hermesPauseCronJson(jobId: String, profile: String?): JsonElement =
        hermesCronJobJson(jobId, "pause", "POST", profile, payload = null)

    suspend fun hermesResumeCronJson(jobId: String, profile: String?): JsonElement =
        hermesCronJobJson(jobId, "resume", "POST", profile, payload = null)

    suspend fun hermesRunCronJson(jobId: String, profile: String?): JsonElement =
        hermesCronJobJson(jobId, "trigger", "POST", profile, payload = null)

    suspend fun hermesDeleteCronJson(jobId: String, profile: String?): JsonElement =
        hermesCronJobJson(jobId, action = null, method = "DELETE", profile = profile, payload = null)

    suspend fun hermesCancelCronJson(jobId: String, profile: String?): JsonElement =
        hermesCronJobJson(jobId, "cancel", "POST", profile, payload = null)

    suspend fun hermesCronHistoryJson(
        jobId: String,
        profile: String?,
        offset: Int?,
        limit: Int?,
    ): JsonElement {
        val query = buildList {
            add("limit" to (limit ?: 100).coerceIn(1, 100).toString())
            profile?.takeIf { it.isNotBlank() }?.let { add("profile" to it) }
        }
        return hermesRequestJson(hermesCronJobUrl(jobId, "runs", query), "GET")
    }

    suspend fun hermesCronDeliveryTargetsJson(profile: String?): JsonElement =
        hermesRequestJson(
            pathUrl(
                HERMES_CRON_DELIVERY_TARGETS_PATH,
                profile?.takeIf { it.isNotBlank() }?.let { listOf("profile" to it) }.orEmpty(),
            ),
            "GET",
        )

    suspend fun hermesSkillsJson(profile: String?): JsonElement =
        hermesRequestJson(
            pathUrl(
                Endpoint.Skills.path,
                profile?.takeIf { it.isNotBlank() }?.let { listOf("profile" to it) }.orEmpty(),
            ),
            "GET",
        )

    suspend fun hermesSkillContentJson(name: String, file: String?, profile: String?): JsonElement {
        val query = buildList {
            add("name" to name)
            profile?.takeIf { it.isNotBlank() }?.let { add("profile" to it) }
        }
        val element = hermesRequestJson(pathUrl(Endpoint.SkillContent(name).path, query), "GET")
        if (file.isNullOrBlank()) return element
        val contentPath = (element as? JsonObject)?.get("path").hermesTextOrNull() ?: return element
        val folder = contentPath.removeSuffix("/SKILL.md").removeSuffix("\\SKILL.md")
        val parts = file.split('/', '\\')
        if (parts.isEmpty() || parts.any { it.isEmpty() || it == "." || it == ".." }) return element
        val fullPath = folder.trimEnd('/', '\\') + "/" + parts.joinToString("/")
        val fileElement = hermesRequestJson(
            plusSafeUrl(pathUrl(HERMES_FS_READ_TEXT_PATH, listOf("path" to fullPath))),
            "GET",
        )
        val row = fileElement as? JsonObject ?: return element
        val binary = row["binary"].hermesBooleanOrNull() == true
        val truncated = row["truncated"].hermesBooleanOrNull() == true
        return buildJsonObject {
            put("name", name)
            if (!binary) put("content", row["text"].hermesTextOrNull().orEmpty())
            if (truncated) put("truncated", true)
        }
    }

    suspend fun hermesToggleSkillJson(name: String, enabled: Boolean, profile: String?): JsonElement {
        val payload = buildJsonObject {
            put("name", name)
            put("enabled", enabled)
            profile?.takeIf { it.isNotBlank() }?.let { put("profile", it) }
        }
        return hermesRequestJson(pathUrl(Endpoint.ToggleSkill.path), "PUT", payload)
    }

    suspend fun hermesConfigJson(profile: String?): JsonObject {
        val element = hermesRequestJson(
            pathUrl(
                HERMES_CONFIG_PATH,
                profile?.takeIf { it.isNotBlank() }?.let { listOf("profile" to it) }.orEmpty(),
            ),
            "GET",
        )
        return element as? JsonObject
            ?: throw ApiError.Decoding(IllegalArgumentException("Expected JSON object from /api/config."))
    }

    suspend fun hermesProfileSoulContent(profile: String): String {
        val element = hermesRequestJson(
            segmentsUrl(listOf("api", "profiles", profile, "soul")),
            "GET",
        )
        return (element as? JsonObject)?.get("content").hermesTextOrNull().orEmpty()
    }

    suspend fun hermesSetProfileSoul(profile: String, content: String) {
        hermesRequestJson(
            segmentsUrl(listOf("api", "profiles", profile, "soul")),
            "PUT",
            buildJsonObject { put("content", content) },
        )
    }

    suspend fun hermesReadFile(path: String): String? {
        val element = try {
            hermesRequestJson(
                plusSafeUrl(pathUrl(HERMES_FILES_READ_PATH, listOf("path" to path))),
                "GET",
            )
        } catch (error: ApiError.Http) {
            if (error.statusCode == 404) return null
            throw error
        }
        val dataUrl = (element as? JsonObject)?.get("data_url").hermesTextOrNull()
            ?: throw ApiError.Decoding(IllegalArgumentException("Expected data_url from /api/files/read."))
        val comma = dataUrl.indexOf(',')
        if (comma < 0) throw ApiError.Decoding(IllegalArgumentException("Invalid data_url from /api/files/read."))
        val bytes = try {
            java.util.Base64.getDecoder().decode(dataUrl.substring(comma + 1))
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
        return bytes.decodeToString()
    }

    suspend fun hermesWriteFile(path: String, content: String) {
        val encoded = java.util.Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
        val payload = buildJsonObject {
            put("path", path)
            put("overwrite", true)
            put("data_url", "data:text/plain;base64,$encoded")
        }
        hermesRequestJson(plusSafeUrl(pathUrl(HERMES_FILES_UPLOAD_PATH)), "POST", payload)
    }

    /**
     * Files' folder listing on a Hermes host (#651): `GET /api/fs/list?path=` (iOS
     * `HermesREST.fsList`, `HermesWorkspaceFileClient.directoryList`) for one absolute folder —
     * the host answers `{"entries": [{"name", "path", "isDirectory"}]}`.
     */
    suspend fun hermesFsList(path: String): JsonObject {
        val element = hermesRequestJson(
            plusSafeUrl(pathUrl(HERMES_FS_LIST_PATH, listOf("path" to path))),
            "GET",
        )
        return element as? JsonObject
            ?: throw ApiError.Decoding(IllegalArgumentException("Expected JSON object from /api/fs/list."))
    }

    /**
     * One file's text preview on a Hermes host (#651): `GET /api/fs/read-text?path=` (iOS
     * `HermesREST.fsReadText`, `HermesWorkspaceFileClient.file`) —
     * `{binary, byteSize, language, mimeType, path, text, truncated}`.
     */
    suspend fun hermesFsReadText(path: String): JsonObject {
        val element = hermesRequestJson(
            plusSafeUrl(pathUrl(HERMES_FS_READ_TEXT_PATH, listOf("path" to path))),
            "GET",
        )
        return element as? JsonObject
            ?: throw ApiError.Decoding(IllegalArgumentException("Expected JSON object from /api/fs/read-text."))
    }

    /**
     * One file's bytes on a Hermes host (#651): `GET /api/fs/download?path=&profile=` (iOS
     * `HermesREST.downloadArtifact`, `HermesWorkspaceFileClient.rawFileData`).
     */
    suspend fun hermesFsDownload(path: String, profile: String): ByteArray =
        executeData(client.newCall(mediaDownloadRequest("", path, profile)), MAX_PREVIEW_RESPONSE_BYTES)

    suspend fun hermesAnalyticsUsageJson(days: Int, profile: String?): JsonObject =
        hermesAnalyticsJson(HERMES_ANALYTICS_USAGE_PATH, days, profile)

    suspend fun hermesAnalyticsModelsJson(days: Int, profile: String?): JsonObject =
        hermesAnalyticsJson(HERMES_ANALYTICS_MODELS_PATH, days, profile)

    private suspend fun hermesAnalyticsJson(path: String, days: Int, profile: String?): JsonObject {
        val query = buildList {
            add("days" to days.toString())
            profile?.takeIf { it.isNotBlank() }?.let { add("profile" to it) }
        }
        val element = hermesRequestJson(pathUrl(path, query), "GET")
        return element as? JsonObject
            ?: throw ApiError.Decoding(IllegalArgumentException("Expected JSON object from $path."))
    }

    private suspend fun hermesCronJobJson(
        jobId: String,
        action: String?,
        method: String,
        profile: String?,
        payload: JsonObject?,
    ): JsonElement = hermesRequestJson(
        hermesCronJobUrl(
            jobId,
            action,
            profile?.takeIf { it.isNotBlank() }?.let { listOf("profile" to it) }.orEmpty(),
        ),
        method,
        payload,
    )

    private fun hermesCronJobUrl(
        jobId: String,
        action: String?,
        query: List<Pair<String, String?>> = emptyList(),
    ): HttpUrl {
        val segments = buildList {
            add("api")
            add("cron")
            add("jobs")
            add(jobId)
            if (!action.isNullOrBlank()) add(action)
        }
        return segmentsUrl(segments, query)
    }

    private suspend fun hermesRequestJson(
        url: HttpUrl,
        method: String,
        payload: JsonObject? = null,
    ): JsonElement {
        val body = when {
            payload != null -> json.encodeToString(JsonObject.serializer(), payload).toRequestBody(jsonMediaType)
            method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody()
            else -> null
        }
        val request = Request.Builder()
            .url(url)
            .method(method, body)
            .header("Accept", "application/json")
            .build()
        val bytes = executeData(client.newCall(request), MAX_JSON_RESPONSE_BYTES)
        val text = bytes.decodeToString()
        if (text.isBlank()) return JsonNull
        return try {
            json.parseToJsonElement(text)
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
    }

    private fun segmentsUrl(
        segments: List<String>,
        query: List<Pair<String, String?>> = emptyList(),
    ): HttpUrl {
        val basePath = baseUrl.encodedPath.trimEnd('/')
        val builder = baseUrl.newBuilder().encodedQuery(null)
        builder.encodedPath(basePath.ifEmpty { "/" })
        segments.forEach(builder::addPathSegment)
        query.forEach { (name, value) ->
            if (!value.isNullOrBlank()) builder.addQueryParameter(name, value)
        }
        return plusSafeUrl(builder.build())
    }

    private fun plusSafeUrl(url: HttpUrl): HttpUrl {
        val encoded = url.encodedQuery ?: return url
        if ('+' !in encoded) return url
        return url.newBuilder().encodedQuery(encoded.replace("+", "%2B")).build()
    }


    /** One provider's quota, iOS `APIClient.providerQuota` (#415/#433). */
    suspend fun providerQuota(provider: String, refresh: Boolean = false): ProviderQuotaResponse =
        get(Endpoint.ProviderQuota(provider, refresh))
    suspend fun crons(): CronsResponse = get(Endpoint.Crons)
    suspend fun createCron(request: CronCreateRequest): CronMutationResponse = post(Endpoint.CronCreate, request)
    suspend fun updateCron(request: CronUpdateRequest): CronMutationResponse {
        val encoded = cronMutationJson.encodeToJsonElement(request) as JsonObject
        val payload = if (request.sendsCatchUp) encoded else JsonObject(encoded - "catch_up")
        return request(
            Endpoint.CronUpdate,
            "POST",
            json.encodeToString(payload).toRequestBody(jsonMediaType),
        )
    }
    suspend fun deleteCron(jobId: String): CronMutationResponse = post(Endpoint.CronDelete, CronJobIdRequest(jobId))
    suspend fun runCron(jobId: String): CronMutationResponse = post(Endpoint.CronRun, CronJobIdRequest(jobId))
    suspend fun cronRunDetail(jobId: String, filename: String): CronRunDetailResponse =
        get(Endpoint.CronRunDetail(jobId, filename))
    suspend fun pauseCron(jobId: String, reason: String? = null): CronMutationResponse = post(Endpoint.CronPause, CronJobIdRequest(jobId, reason))
    suspend fun resumeCron(jobId: String): CronMutationResponse = post(Endpoint.CronResume, CronJobIdRequest(jobId))
    /** `POST /api/cron/jobs/{id}/cancel`: stops a live run and keeps the schedule (iOS `HermesREST.cronCancel`). */
    suspend fun cancelCron(jobId: String): CronCancelResponse =
        request(Endpoint.CronCancel(jobId), "POST", ByteArray(0).toRequestBody())
    suspend fun cronStatus(jobId: String? = null): CronStatusResponse = get(Endpoint.CronStatus(jobId))
    suspend fun cronOutput(jobId: String, limit: Int? = 5): CronOutputResponse = get(Endpoint.CronOutput(jobId, limit))
    suspend fun cronHistory(jobId: String, offset: Int? = null, limit: Int? = 50): CronHistoryResponse =
        get(Endpoint.CronHistory(jobId, offset, limit))
    suspend fun cronDeliveryOptions(): CronDeliveryOptionsResponse = get(Endpoint.CronDeliveryOptions)
    suspend fun kanbanConfiguration(): KanbanConfiguration =
        if (isHermesDashboard) {
            try {
                hostKanbanRead(listOf("config"))
            } catch (error: ApiError.Http) {
                // The bundled plugin answers under /api/plugins/kanban (iOS `HermesKanbanClient
                // .kanbanConfiguration` maps a 404 to `KanbanCapabilityError.kanbanUnavailable`).
                if (error.statusCode == 404) throw KanbanCapabilityUnavailable
                throw error
            }
        } else {
            get(Endpoint.KanbanConfig)
        }
    suspend fun kanbanBoards(): KanbanBoardsResponse =
        if (isHermesDashboard) hostKanbanRead(listOf("boards")) else get(Endpoint.KanbanBoards)
    suspend fun createKanbanBoard(body: KanbanCreateBoardRequest): KanbanBoardMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("boards"),
                "POST",
                body = buildJsonObject {
                    put("slug", body.slug)
                    put("name", body.name)
                    put("description", body.description)
                    put("icon", body.icon)
                    put("color", body.color)
                },
            )
        } else {
            post(Endpoint.KanbanBoards, body)
        }
    suspend fun editKanbanBoard(body: KanbanEditBoardRequest): KanbanBoardMutationEnvelope {
        val payload = buildJsonObject {
            put("name", body.name)
            put("description", body.description)
            put("icon", body.icon)
            put("color", body.color)
        }
        if (isHermesDashboard) return hostKanbanWrite(listOf("boards", body.slug), "PATCH", body = payload)
        return request(
            Endpoint.KanbanBoardBySlug(body.slug),
            "PATCH",
            json.encodeToString(payload).toRequestBody(jsonMediaType),
        )
    }
    suspend fun archiveKanbanBoard(slug: String): KanbanBoardMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(listOf("boards", slug), "DELETE", query = listOf("delete" to "false"))
        } else {
            request(Endpoint.KanbanBoardBySlug(slug), "DELETE", null)
        }
    suspend fun makeKanbanBoardActive(slug: String): KanbanBoardMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(listOf("boards", slug, "switch"), "POST", body = buildJsonObject { })
        } else {
            request(Endpoint.KanbanBoardSwitch(slug), "POST", ByteArray(0).toRequestBody())
        }
    suspend fun dispatchKanban(board: String, dryRun: Boolean): KanbanDispatchResult =
        if (isHermesDashboard) {
            hostKanbanWrite<KanbanDispatchResult>(
                listOf("dispatch"),
                "POST",
                query = listOf(
                    "board" to board,
                    "dry_run" to dryRun.toString(),
                    "max" to 8.toString(),
                ),
                body = buildJsonObject { },
            ).also { if (!it.hasKnownCategory) throw KanbanContractViolation.MissingDispatchResult }
        } else {
            request<KanbanDispatchResult>(Endpoint.KanbanDispatch(board, dryRun, maximum = 8), "POST", ByteArray(0).toRequestBody())
                .also { if (!it.hasKnownCategory) throw KanbanContractViolation.MissingDispatchResult }
        }
    suspend fun kanbanBoard(
        board: String,
        tenant: String? = null,
        assignee: String? = null,
        includeArchived: Boolean = false,
        onlyMine: Boolean = false,
        since: Int? = null,
    ): KanbanBoardSnapshot =
        if (isHermesDashboard) {
            val snapshot: KanbanBoardSnapshot = hostKanbanRead(
                listOf("board"),
                listOf(
                    "board" to board,
                    "tenant" to tenant,
                    "include_archived" to includeArchived.takeIf { it }?.toString(),
                ),
            )
            // The plugin has no assignee/only_mine filter (iOS filters the snapshot by assignee
            // client-side, `HermesKanbanClient.swift:35-58`); the profile filter stays local.
            if (assignee.isNullOrBlank()) {
                snapshot
            } else {
                val wanted = assignee.trim()
                snapshot.copy(
                    columns = snapshot.columns?.map { column ->
                        column.copy(cards = column.cards?.filter { it.assignee?.trim() == wanted })
                    },
                )
            }
        } else {
            get(Endpoint.KanbanBoard(board, tenant, assignee, includeArchived, onlyMine, since))
        }
    suspend fun kanbanStats(board: String): KanbanStats =
        if (isHermesDashboard) {
            hostKanbanRead(listOf("stats"), listOf("board" to board))
        } else {
            get(Endpoint.KanbanStats(board))
        }
    suspend fun kanbanAssignees(board: String): KanbanAssigneeHistory =
        if (isHermesDashboard) {
            hostKanbanRead(listOf("assignees"), listOf("board" to board))
        } else {
            get(Endpoint.KanbanAssignees(board))
        }
    suspend fun kanbanEvents(board: String, since: Int, limit: Int = 200): KanbanEventsEnvelope =
        if (isHermesDashboard) {
            // The plugin serves events only over its `/events` WebSocket; the repository covers
            // the polling fallback by re-reading the board snapshot.
            throw UnsupportedOperationException("Hermes Kanban events are served over WebSocket.")
        } else {
            get(Endpoint.KanbanEvents(board, since, limit))
        }
    fun kanbanEventsStreamUrl(board: String, since: Int): HttpUrl =
        if (isHermesDashboard) {
            // OkHttp's WebSocket upgrade takes the http(s) URL and negotiates ws(s) itself; the
            // path is the plugin's event socket (iOS `HermesREST.kanbanEventsUpgrade`).
            segmentsUrl(
                listOf("api", "plugins", "kanban", "events"),
                listOf("board" to board, "since" to since.coerceAtLeast(0).toString()),
            )
        } else {
            Endpoint.KanbanEventsStream(board, since).url(baseUrl)
        }
    suspend fun kanbanCardDetail(cardId: String, board: String): KanbanCardDetailEnvelope =
        if (isHermesDashboard) {
            try {
                hostKanbanRead(listOf("tasks", cardId), listOf("board" to board))
            } catch (error: ApiError.Http) {
                if (error.statusCode != 404) throw error
                // A 404 names a missing Card when the plugin answers `/config`; when `/config`
                // also 404s the plugin itself is absent and the screen shows its unavailable state.
                try {
                    kanbanConfiguration()
                } catch (capability: KanbanCapabilityUnavailable) {
                    throw capability
                } catch (cancellation: kotlinx.coroutines.CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    // The probe could not answer; keep the Card's own 404.
                }
                throw error
            }
        } else {
            get(Endpoint.KanbanCard(cardId, board))
        }
    suspend fun kanbanWorkerLog(cardId: String, board: String, tailBytes: Int = 65_536): KanbanWorkerLog =
        if (isHermesDashboard) {
            hostKanbanRead(
                listOf("tasks", cardId, "log"),
                listOf("board" to board, "tail" to tailBytes.coerceIn(1, 2_000_000).toString()),
            )
        } else {
            get(Endpoint.KanbanCardLog(cardId, board, tailBytes))
        }
    /**
     * `GET /api/plugins/kanban/model-options` on a Hermes dashboard (iOS
     * `HermesKanbanClient.kanbanModelOptions`), or `GET /api/kanban/model-options` against a
     * webui mount. The host answer carries plain model ids and provider rows with `label`; it is
     * read raw (not run through [adaptHostKanbanJson]) and mapped into provider groups by
     * [parseKanbanModelOptions].
     */
    suspend fun kanbanModelOptions(): List<KanbanModelGroup> {
        val payload: JsonElement = if (isHermesDashboard) {
            hermesRequestJson(kanbanHostUrl(listOf("model-options")), "GET")
        } else {
            get<JsonObject>(Endpoint.KanbanModelOptions)
        }
        return parseKanbanModelOptions(payload)
    }
    suspend fun addKanbanComment(cardId: String, board: String, body: String): KanbanAddCommentResponse =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("tasks", cardId, "comments"),
                "POST",
                query = listOf("board" to board),
                body = buildJsonObject { put("body", body) },
            )
        } else {
            post(Endpoint.KanbanCardComments(cardId, board), KanbanCommentRequest(body))
        }
    suspend fun createKanbanCard(board: String, body: KanbanCreateCardRequestBody): KanbanCardMutationEnvelope =
        if (isHermesDashboard) {
            // The plugin creates triage tasks through its `triage` flag and has no `status` field
            // (iOS `HermesKanbanClient.createKanbanCard`, `HermesKanbanClient.swift:76-90`).
            hostKanbanWrite(
                listOf("tasks"),
                "POST",
                query = listOf("board" to board),
                body = buildJsonObject {
                    put("title", body.title)
                    put("body", body.body?.let(::JsonPrimitive) ?: JsonNull)
                    put("assignee", body.assignee?.let(::JsonPrimitive) ?: JsonNull)
                    put("tenant", body.tenant?.let(::JsonPrimitive) ?: JsonNull)
                    body.priority?.let { put("priority", it) }
                    put("workspace_kind", body.workspaceKind)
                    body.workspacePath?.let { put("workspace_path", it) }
                    body.skills?.let { skills -> put("skills", JsonArray(skills.map(::JsonPrimitive))) }
                    body.maxRuntimeSeconds?.let { put("max_runtime_seconds", it) }
                    body.parents?.let { parents -> put("parents", JsonArray(parents.map(::JsonPrimitive))) }
                    body.modelOverride?.let { put("model_override", it) }
                    body.providerOverride?.let { put("provider_override", it) }
                    body.reasoningEffort?.let { put("reasoning_effort", it) }
                    put("triage", body.status.trim().lowercase() == "triage")
                    put("idempotency_key", body.idempotencyKey)
                },
            )
        } else {
            // The webui body has no model override fields (iOS `KanbanCreateCardBody`); they are
            // offered on Hermes hosts only, so keep them out of this wire shape.
            post(
                Endpoint.KanbanCards(board),
                body.copy(modelOverride = null, providerOverride = null, reasoningEffort = null),
            )
        }
    suspend fun editKanbanCard(cardId: String, board: String, body: KanbanEditCardRequestBody): KanbanCardMutationEnvelope {
        if (isHermesDashboard) {
            // The plugin's UpdateTaskBody takes no tenant; omit an absent assignee so an edit
            // never unassigns the Card (iOS only sends assignee when it changed).
            return hostKanbanWrite(
                listOf("tasks", cardId),
                "PATCH",
                query = listOf("board" to board),
                body = buildJsonObject {
                    put("title", body.title)
                    put("body", body.body)
                    put("priority", body.priority)
                    body.assignee?.let { put("assignee", it) }
                    body.status?.let { put("status", it) }
                    body.modelOverride?.let { change ->
                        val model = change.value
                        if (model == null) {
                            put("clear_model_override", true)
                        } else {
                            put("model_override", model.id)
                            model.providerId?.let { put("provider_override", it) }
                        }
                    }
                    body.reasoningEffort?.let { change ->
                        val level = change.value
                        if (level == null) {
                            put("clear_reasoning_effort", true)
                        } else {
                            put("reasoning_effort", level)
                        }
                    }
                },
            )
        }
        val payload = buildJsonObject {
            put("title", body.title)
            put("body", body.body)
            put("tenant", body.tenant?.let(::JsonPrimitive) ?: JsonNull)
            put("priority", body.priority)
            put("assignee", body.assignee?.let(::JsonPrimitive) ?: JsonNull)
            body.status?.let { put("status", it) }
        }
        return request(
            Endpoint.KanbanCard(cardId, board),
            "PATCH",
            json.encodeToString(payload).toRequestBody(jsonMediaType),
        )
    }
    suspend fun setKanbanCardStatus(
        cardId: String,
        board: String,
        status: String,
        result: String? = null,
    ): KanbanCardMutationEnvelope {
        require(status.trim().lowercase() != "running") { "Running status requires the dispatcher." }
        if (isHermesDashboard) {
            return hostKanbanWrite(
                listOf("tasks", cardId),
                "PATCH",
                query = listOf("board" to board),
                body = buildJsonObject {
                    put("status", status)
                    result?.let { put("result", it) }
                },
            )
        }
        return request(
            Endpoint.KanbanCard(cardId, board),
            "PATCH",
            json.encodeToString(KanbanStatusRequestBody(status, result)).toRequestBody(jsonMediaType),
        )
    }
    suspend fun blockKanbanCard(cardId: String, board: String, reason: String?): KanbanCardMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("tasks", cardId),
                "PATCH",
                query = listOf("board" to board),
                body = buildJsonObject {
                    put("status", "blocked")
                    reason?.let { put("block_reason", it) }
                },
            )
        } else {
            post(Endpoint.KanbanCardBlock(cardId, board), KanbanCardActionRequestBody(reason))
        }
    suspend fun unblockKanbanCard(cardId: String, board: String): KanbanCardMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("tasks", cardId),
                "PATCH",
                query = listOf("board" to board),
                body = buildJsonObject { put("status", "ready") },
            )
        } else {
            post(Endpoint.KanbanCardUnblock(cardId, board), KanbanCardActionRequestBody())
        }
    /** `POST /api/kanban/tasks/{id}/reclaim`, Hermes hosts only (iOS `HermesKanbanClient.reclaimKanbanCard`). */
    suspend fun reclaimKanbanCard(cardId: String, board: String): KanbanWorkerStopResult =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("tasks", cardId, "reclaim"),
                "POST",
                query = listOf("board" to board),
                body = buildJsonObject { put("reason", "Reclaimed from Hermex") },
            )
        } else {
            post(Endpoint.KanbanCardReclaim(cardId, board), KanbanReasonRequest("Reclaimed from Hermex"))
        }
    /** `POST /api/kanban/runs/{id}/terminate`, Hermes hosts only (iOS `terminateKanbanRun`). */
    suspend fun terminateKanbanRun(runId: Int, board: String): KanbanWorkerStopResult =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("runs", runId.toString(), "terminate"),
                "POST",
                query = listOf("board" to board),
                body = buildJsonObject { put("reason", "Run stopped from Hermex") },
            )
        } else {
            post(Endpoint.KanbanRunTerminate(runId, board), KanbanReasonRequest("Run stopped from Hermex"))
        }
    suspend fun addKanbanDependency(board: String, body: KanbanDependencyRequestBody): KanbanDependencyMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("links"),
                "POST",
                query = listOf("board" to board),
                body = buildJsonObject {
                    put("parent_id", body.prerequisiteId)
                    put("child_id", body.dependentId)
                },
                filling = kanbanDependencyFilling(body),
            )
        } else {
            post(Endpoint.KanbanLinks(board), body)
        }
    suspend fun removeKanbanDependency(board: String, body: KanbanDependencyRequestBody): KanbanDependencyMutationEnvelope =
        if (isHermesDashboard) {
            hostKanbanWrite(
                listOf("links"),
                "DELETE",
                query = listOf(
                    "board" to board,
                    "parent_id" to body.prerequisiteId,
                    "child_id" to body.dependentId,
                ),
                filling = kanbanDependencyFilling(body),
            )
        } else {
            post(Endpoint.KanbanLinksDelete(board), body)
        }
    suspend fun performKanbanBulkAction(
        board: String,
        body: KanbanBulkActionRequestBody,
    ): KanbanBulkActionEnvelope {
        require(body.ids.isNotEmpty() && body.ids.none(String::isBlank)) { "Bulk Actions require Card IDs." }
        val actionCount = listOf(
            body.archive == true,
            body.status != null,
            body.assignee != null,
            body.priority != null,
        ).count { it }
        require(actionCount == 1) { "Bulk Actions require exactly one action." }
        require(body.status?.trim()?.lowercase() != "running") { "Running status requires the dispatcher." }
        if (isHermesDashboard) {
            return hostKanbanWrite(
                listOf("tasks", "bulk"),
                "POST",
                query = listOf("board" to board),
                body = buildJsonObject {
                    put("ids", JsonArray(body.ids.map(::JsonPrimitive)))
                    body.archive?.let { put("archive", it) }
                    body.status?.let { put("status", it) }
                    body.assignee?.let { put("assignee", it) }
                    body.priority?.let { put("priority", it) }
                },
            )
        }
        return post(Endpoint.KanbanCardsBulk(board), body)
    }

    /**
     * The Hermes dashboard's bundled Kanban plugin mount (`/api/plugins/kanban`), the base iOS's
     * `HermesREST.kanban` composes (`HermesREST.swift:536-538`). The paths stay private rather
     * than [Endpoint] entries because `ci/endpoint_parity.py` compares the webui catalogue.
     */
    private fun kanbanHostUrl(
        segments: List<String>,
        query: List<Pair<String, String?>> = emptyList(),
    ): HttpUrl = segmentsUrl(listOf("api", "plugins", "kanban") + segments, query)

    private suspend inline fun <reified Response : Any> hostKanbanRead(
        segments: List<String>,
        query: List<Pair<String, String?>> = emptyList(),
    ): Response {
        val request = Request.Builder()
            .url(kanbanHostUrl(segments, query))
            .get()
            .header("Accept", "application/json")
            .build()
        val bytes = executeData(client.newCall(request), MAX_JSON_RESPONSE_BYTES)
        val adapted = adaptHostKanbanJson(bytes.decodeToString())
        return try {
            json.decodeFromString<Response>(adapted)
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
    }

    private suspend inline fun <reified Response : Any> hostKanbanWrite(
        segments: List<String>,
        method: String,
        query: List<Pair<String, String?>> = emptyList(),
        body: JsonObject? = null,
        filling: JsonObject? = null,
    ): Response {
        val encodedBody = when {
            body != null -> json.encodeToString(JsonObject.serializer(), body).toRequestBody(jsonMediaType)
            method == "POST" || method == "PATCH" || method == "PUT" -> ByteArray(0).toRequestBody()
            else -> null
        }
        val request = Request.Builder()
            .url(kanbanHostUrl(segments, query))
            .method(method, encodedBody)
            .header("Accept", "application/json")
            .build()
        val bytes = executeData(client.newCall(request), MAX_JSON_RESPONSE_BYTES)
        val adapted = adaptHostKanbanJson(bytes.decodeToString(), filling)
        return try {
            json.decodeFromString<Response>(adapted)
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
    }

    /**
     * iOS `HermesKanbanClient.adapted` (`HermesKanbanClient.swift:205-232`): the plugin omits
     * `read_only` and sends host-only filesystem/worker keys. Drop those keys recursively and
     * inject `read_only: false` so the host's writable board decodes with the same contract as
     * the webui; a response with a different top-level shape is a decoding refusal, as in iOS.
     */
    private fun adaptHostKanbanJson(text: String, filling: JsonObject? = null): String {
        val parsed = try {
            json.parseToJsonElement(text)
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
        val payload = parsed as? JsonObject
            ?: throw ApiError.Decoding(IllegalArgumentException("A Kanban plugin response must be a JSON object."))
        val adapted = buildJsonObject {
            payload.filterKeys { it !in KANBAN_HOST_ONLY_KEYS }.forEach { (key, value) ->
                put(key, stripKanbanHostOnlyKeys(value))
            }
            filling?.forEach { (key, value) -> put(key, value) }
            put("read_only", false)
        }
        return json.encodeToString(JsonObject.serializer(), adapted)
    }

    private fun stripKanbanHostOnlyKeys(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.filterKeys { it !in KANBAN_HOST_ONLY_KEYS }
                .mapValues { (_, value) -> stripKanbanHostOnlyKeys(value) },
        )
        is JsonArray -> JsonArray(element.map(::stripKanbanHostOnlyKeys))
        else -> element
    }

    private fun kanbanDependencyFilling(body: KanbanDependencyRequestBody): JsonObject = buildJsonObject {
        put("ok", true)
        put("parent_id", body.prerequisiteId)
        put("child_id", body.dependentId)
    }
    suspend fun skills(): SkillsResponse = get(Endpoint.Skills)
    suspend fun skillContent(name: String, file: String? = null): SkillContentResponse = get(Endpoint.SkillContent(name, file))
    suspend fun toggleSkill(name: String, enabled: Boolean): ToggleSkillResponse = post(Endpoint.ToggleSkill, ToggleSkillRequest(name, enabled))
    suspend fun memory(): MemoryResponse = get(Endpoint.Memory)
    suspend fun writeMemory(section: String, content: String): MemoryWriteResponse = post(Endpoint.MemoryWrite, MemoryWriteRequest(section, content))
    suspend fun gitInfo(sessionId: String): GitInfoResponse = get(Endpoint.GitInfo(sessionId))
    suspend fun gitStatus(sessionId: String): GitStatusResponse {
        val response: GitStatusEnvelope = get(Endpoint.GitStatus(sessionId))
        return response.git ?: throw ApiError.InvalidResponse(response.error ?: "The server did not return Git status.")
    }
    suspend fun gitBranches(sessionId: String): GitBranchesResponse = get(Endpoint.GitBranches(sessionId))
    suspend fun gitDiff(sessionId: String, path: String, kind: String = "unstaged"): GitDiffResponse {
        val response: GitDiffEnvelope = get(Endpoint.GitDiff(sessionId, path, kind))
        return response.diff ?: throw ApiError.InvalidResponse(response.error ?: "The server did not return a Git diff.")
    }
    suspend fun gitHostStatus(repository: String): GitStatusResponse = get(Endpoint.GitHostStatus(repository))
    suspend fun gitReviewList(repository: String, scope: String): GitReviewListResponse =
        get(Endpoint.GitReviewList(repository, scope))
    suspend fun gitReviewDiff(repository: String, file: String, scope: String): GitDiffResponse =
        get(Endpoint.GitReviewDiff(repository, file, scope))
    suspend fun gitFetch(sessionId: String): GitRemoteActionResponse = post(Endpoint.GitFetch, GitSessionRequest(sessionId))
    suspend fun gitPull(sessionId: String): GitRemoteActionResponse = post(Endpoint.GitPull, GitSessionRequest(sessionId))
    suspend fun gitPush(sessionId: String): GitRemoteActionResponse = post(Endpoint.GitPush, GitSessionRequest(sessionId))
    suspend fun gitCheckout(
        sessionId: String,
        ref: String,
        mode: String,
        newBranch: String? = null,
        track: Boolean? = null,
    ): GitCheckoutResponse = post(
        Endpoint.GitCheckout,
        GitCheckoutRequest(
            sessionId = sessionId,
            ref = ref,
            mode = if (mode == "local" && newBranch != null) "new" else mode,
            newBranch = newBranch,
            track = if (track == true) true else null,
            dirtyMode = "block",
        ),
    )
    suspend fun gitStashCheckout(
        sessionId: String,
        ref: String,
        mode: String,
        newBranch: String? = null,
        track: Boolean? = null,
    ): GitCheckoutResponse = post(
        Endpoint.GitStashCheckout,
        GitCheckoutRequest(
            sessionId = sessionId,
            ref = ref,
            mode = if (mode == "local" && newBranch != null) "new" else mode,
            newBranch = newBranch,
            track = if (track == true) true else null,
        ),
    )
    suspend fun gitStage(sessionId: String, paths: List<String>): GitMutationResponse = post(Endpoint.GitStage, GitPathsRequest(sessionId, paths))
    suspend fun gitUnstage(sessionId: String, paths: List<String>): GitMutationResponse = post(Endpoint.GitUnstage, GitPathsRequest(sessionId, paths))
    suspend fun gitDiscard(sessionId: String, paths: List<String>, deleteUntracked: Boolean): GitMutationResponse =
        post(Endpoint.GitDiscard, GitDiscardRequest(sessionId, paths, deleteUntracked))
    suspend fun gitCommit(sessionId: String, message: String): GitCommitResponse = post(Endpoint.GitCommit, GitCommitRequest(sessionId, message), timeoutSeconds = 120)
    suspend fun gitCommitSelected(sessionId: String, message: String, paths: List<String>): GitCommitResponse =
        post(Endpoint.GitCommitSelected, GitCommitSelectedRequest(sessionId, message, paths), timeoutSeconds = 120)
    suspend fun gitCommitMessage(sessionId: String): GitCommitMessageResponse = post(Endpoint.GitCommitMessage, GitSessionRequest(sessionId), timeoutSeconds = 120)
    suspend fun gitCommitMessageSelected(sessionId: String, paths: List<String>): GitCommitMessageResponse =
        post(Endpoint.GitCommitMessageSelected, GitPathsRequest(sessionId, paths), timeoutSeconds = 120)
    suspend fun gitShipInfo(repository: String): GitShipInfoResponse = get(Endpoint.GitShipInfo(repository))
    suspend fun gitCreatePullRequest(repository: String): GitCreatePullRequestResponse =
        post(
            Endpoint.GitCreatePullRequest,
            GitRepositoryRequest(repository),
            timeoutSeconds = 120,
        )
    suspend fun synthesizeSpeech(text: String, voice: String): ByteArray =
        data(
            endpoint = Endpoint.Tts,
            method = "POST",
            encodedBody = json.encodeToString(TtsSynthesisRequest(text, voice)).toRequestBody(jsonMediaType),
            accept = "audio/mpeg",
            maxResponseBytes = MAX_MEDIA_RESPONSE_BYTES,
        )

    suspend fun upload(sessionId: String, file: File, mimeType: String?): UploadResponse {
        val mediaType = (mimeType ?: "application/octet-stream").toMediaType()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("session_id", sessionId)
            .addFormDataPart("file", file.name, file.asRequestBody(mediaType))
            .build()
        val request = requestBuilder(Endpoint.Upload)
            .post(body)
            .header("Accept", "application/json")
            .build()
        return executeAndDecode(request)
    }

    /**
     * `POST /api/chat/image-upload?profile=` (iOS `HermesREST.uploadImage`): stores a photo in that
     * Profile's image folder and answers its absolute path and type (#1644/#404).
     */
    suspend fun uploadChatImage(profile: String, filename: String, dataUrl: String): ChatImageUploadResponse =
        post(Endpoint.ChatImageUpload(profile), ChatImageUploadRequest(filename = filename, dataUrl = dataUrl), timeoutSeconds = 120)

    suspend fun transcribe(file: File, mimeType: String? = "audio/mp4"): TranscribeResponse {
        val mediaType = (mimeType ?: "application/octet-stream").toMediaType()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(mediaType))
            .build()
        val request = requestBuilder(Endpoint.Transcribe)
            .post(body)
            .header("Accept", "application/json")
            .build()
        return executeAndDecode(request)
    }

    fun streamUrl(streamId: String, replayAfterSeq: Int? = null): HttpUrl =
        Endpoint.ChatStream(streamId, replayAfterSeq).url(baseUrl)

    /**
     * One hermex-screen REST call (#157): [endpoint] answered with [httpMethod], its body read as
     * a JSON object when it is one. iOS's `ScreenSource` sends these with `client.http.data(rest)`
     * and reads the object out (`Features/Screen/ScreenSession.swift:114-222`); a route the
     * dashboard refuses stays an [ApiError.Http] carrying its status and body, because a plugin's
     * four `/capabilities` states are classified from a 404's own words (`ScreenPlugin.State`).
     *
     * Null when the body is absent or not a JSON object: a mounted plugin's route can answer an
     * empty 204, and the caller reads that as "nothing said" the way iOS `BotJSON.null` does.
     */
    suspend fun screenCall(
        endpoint: Endpoint,
        httpMethod: String,
        body: JsonObject? = null,
    ): JsonObject? {
        val encodedBody = body?.toString()?.toRequestBody(jsonMediaType)
        val bytes = data(endpoint, httpMethod, encodedBody, accept = "application/json")
        return runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
    }

    /**
     * `GET /api/env?profile=` (iOS `HermesREST.environment`): one Profile's `.env` variables as the
     * host lists them, set or not. A key's value is never returned, only the host's mask.
     */
    suspend fun hermesEnvironment(profile: String): JsonObject =
        hermesSettingsObject(ENVIRONMENT_PATH, "GET", query = listOf("profile" to profile))

    /** `PUT /api/env` `{key, value, profile}` (iOS `HermesREST.setEnvironment`). */
    suspend fun setHermesEnvironment(key: String, value: String, profile: String) {
        val body = buildJsonObject {
            put("key", key)
            put("value", value)
            if (profile.isNotEmpty()) put("profile", profile)
        }
        hermesSettingsData(ENVIRONMENT_PATH, "PUT", body = body)
    }

    /** `DELETE /api/env` `{key, profile}` (iOS `HermesREST.removeEnvironment`). */
    suspend fun removeHermesEnvironment(key: String, profile: String) {
        val body = buildJsonObject {
            put("key", key)
            put("profile", profile)
        }
        hermesSettingsData(ENVIRONMENT_PATH, "DELETE", body = body)
    }

    /** `GET /api/dashboard/plugins/catalog` (iOS `HermesREST.pluginCatalog`): the host's catalog. */
    suspend fun pluginCatalog(): JsonObject = hermesSettingsObject(PLUGIN_CATALOG_PATH, "GET")

    /** `GET /api/messaging/platforms?profile=` (iOS `HermesREST.messagingPlatforms`). */
    suspend fun messagingPlatforms(profile: String): JsonObject =
        hermesSettingsObject(MESSAGING_PLATFORMS_PATH, "GET", query = listOf("profile" to profile))

    /** `GET /api/memory?profile=` (iOS `HermesREST.memoryStatus`): its `active` names the provider. */
    suspend fun memoryStatus(profile: String): JsonObject =
        hermesSettingsObject(MEMORY_STATUS_PATH, "GET", query = listOf("profile" to profile))

    /** `POST /api/gateway/restart?profile=` `{}` (iOS `HermesREST.restartGateway`). */
    suspend fun restartGateway(profile: String? = null) {
        hermesSettingsData(
            GATEWAY_RESTART_PATH,
            "POST",
            query = listOf("profile" to profile),
            body = JsonObject(emptyMap()),
        )
    }

    /** `GET /api/gateway/migrate/plan` (iOS `HermesREST.migrationPlan`). */
    suspend fun gatewayMigrationPlan(): JsonObject = hermesSettingsObject(GATEWAY_MIGRATE_PLAN_PATH, "GET")

    /** `POST /api/dashboard/agent-plugins/install` (iOS `HermesREST.installPlugin`), true when 2xx. */
    suspend fun dashboardInstallPlugin(identifier: String, ref: String? = null): Boolean = runCatching {
        val body = buildJsonObject {
            put("identifier", identifier)
            put("enable", true)
            put("force", true)
            if (ref != null) put("ref", ref)
        }
        hermesSettingsData("/api/dashboard/agent-plugins/install", "POST", body = body)
        true
    }.getOrDefault(false)

    /** `GET /api/plugins/hermex-push/capabilities`: its `routes` carry `POST /restart`. */
    suspend fun hermesPushCapabilities(): JsonObject? = runCatching {
        hermesSettingsObject("/api/plugins/hermex-push/capabilities", "GET")
    }.getOrNull()

    /** `POST /api/gateway/migrate` with no body (iOS `HermesREST.migrateGateway`). */
    suspend fun migrateGateway() {
        hermesSettingsData(GATEWAY_MIGRATE_PATH, "POST")
    }

    /**
     * The signed-in `GET /api/status` body as JSON (iOS `HermesProfileServing.read(on:)`), null when
     * the host refused it. A Webapp's status names `multiplex_standalone_reason`; a dashboard's
     * omits it and serves every Profile itself.
     */
    suspend fun signedInStatus(): JsonObject? {
        val reply = hostStatus()
        if (reply.statusCode !in 200..299) return null
        return runCatching { json.parseToJsonElement(reply.body) as? JsonObject }.getOrNull()
    }

    /** One settings-page REST call whose body is JSON; a body-less POST or DELETE sends no body. */
    private suspend fun hermesSettingsData(
        path: String,
        method: String,
        query: List<Pair<String, String?>> = emptyList(),
        body: JsonObject? = null,
    ): ByteArray {
        val requestBody = when {
            body != null -> json.encodeToString(JsonObject.serializer(), body).toRequestBody(jsonMediaType)
            method == "POST" || method == "DELETE" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val request = Request.Builder()
            .url(pathUrl(path, query))
            .method(method, requestBody)
            .header("Accept", "application/json")
            .build()
        return executeData(client.newCall(request), MAX_JSON_RESPONSE_BYTES)
    }

    private suspend fun hermesSettingsObject(
        path: String,
        method: String,
        query: List<Pair<String, String?>> = emptyList(),
        body: JsonObject? = null,
    ): JsonObject {
        val text = hermesSettingsData(path, method, query, body).decodeToString()
        if (text.isEmpty()) return JsonObject(emptyMap())
        val parsed = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw ApiError.Decoding(IllegalArgumentException("Expected a JSON object from $path."))
        return parsed
    }

    private suspend inline fun <reified Response : Any> get(endpoint: Endpoint): Response =
        request<Response>(endpoint, "GET", encodedBody = null)

    private suspend inline fun <reified Response : Any, reified Body : Any> post(
        endpoint: Endpoint,
        body: Body,
        timeoutSeconds: Long? = null,
        bodyJson: Json = json,
        timeoutMillis: Long? = null,
    ): Response = request(
        endpoint = endpoint,
        method = "POST",
        encodedBody = bodyJson.encodeToString(body).toRequestBody(jsonMediaType),
        timeoutSeconds = timeoutSeconds,
        timeoutMillis = timeoutMillis,
    )

    private suspend inline fun <reified Response : Any> request(
        endpoint: Endpoint,
        method: String,
        encodedBody: okhttp3.RequestBody?,
        timeoutSeconds: Long? = null,
        timeoutMillis: Long? = null,
    ): Response {
        val builder = requestBuilder(endpoint)
            .method(method, encodedBody)
            .header("Accept", "application/json")
        val request = builder.build()
        val callClient = when {
            timeoutMillis != null ->
                client.newBuilder().callTimeout(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS).build()
            timeoutSeconds != null ->
                client.newBuilder().callTimeout(timeoutSeconds * 1_000L, java.util.concurrent.TimeUnit.MILLISECONDS).build()
            else -> client
        }
        return executeAndDecode(callClient.newCall(request))
    }

    private suspend fun data(
        endpoint: Endpoint,
        method: String,
        encodedBody: okhttp3.RequestBody? = null,
        accept: String = "*/*",
        maxResponseBytes: Long = MAX_BINARY_RESPONSE_BYTES,
    ): ByteArray {
        val request = requestBuilder(endpoint)
            .method(method, encodedBody)
            .header("Accept", accept)
            .build()
        return executeData(client.newCall(request), maxResponseBytes)
    }

    private fun requestBuilder(endpoint: Endpoint): Request.Builder {
        return Request.Builder().url(endpoint.url(baseUrl))
    }

    /** A path the vendored `Endpoints.swift` keeps outside [Endpoint], resolved like one. */
    private fun pathUrl(path: String, query: List<Pair<String, String?>> = emptyList()): HttpUrl {
        val basePath = baseUrl.encodedPath.trimEnd('/')
        val endpointPath = path.trimStart('/')
        val resolvedPath = if (basePath.isEmpty()) "/$endpointPath" else "$basePath/$endpointPath"
        val resolved = baseUrl.newBuilder().encodedPath(resolvedPath).encodedQuery(null)
        query.forEach { (name, value) ->
            if (value != null) resolved.addQueryParameter(name, value)
        }
        return resolved.build()
    }

    private suspend inline fun <reified Response : Any> requestPath(
        path: String,
        method: String,
        encodedBody: okhttp3.RequestBody?,
        query: List<Pair<String, String?>> = emptyList(),
    ): Response {
        val request = Request.Builder()
            .url(pathUrl(path, query))
            .method(method, encodedBody)
            .header("Accept", "application/json")
            .build()
        return executeAndDecode(client.newCall(request))
    }

    /** A JSON read whose body stays text, so the caller can decode it tolerantly. */
    private suspend fun requestPathText(
        path: String,
        method: String,
        encodedBody: okhttp3.RequestBody?,
        query: List<Pair<String, String?>> = emptyList(),
    ): String {
        val request = Request.Builder()
            .url(pathUrl(path, query))
            .method(method, encodedBody)
            .header("Accept", "application/json")
            .build()
        return executeData(client.newCall(request), MAX_JSON_RESPONSE_BYTES).decodeToString()
    }

    /**
     * A read that never turns a 401 into this app's session expiry: the host's own refusal
     * travels as [ApiError.Http] with its status, so a caller can tell "not answering yet" from
     * "this sign-in is gone" (iOS `publicData`, which does not sign in).
     */
    private suspend fun executePublicJson(call: Call): String {
        val response = call.awaitResponse()
        try {
            return withContext(Dispatchers.IO) {
                val body = if (response.isSuccessful) {
                    response.body.readLimited(MAX_JSON_RESPONSE_BYTES, failOnOverflow = true)
                } else {
                    response.body.readLimited(MAX_ERROR_RESPONSE_BYTES, failOnOverflow = false)
                }
                if (!response.isSuccessful) throw ApiError.Http(response.code, body.bytes.decodeToString())
                body.bytes.decodeToString()
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { response.close() }
        }
    }

    private suspend inline fun <reified Response : Any> executeAndDecode(request: Request): Response =
        executeAndDecode(client.newCall(request))

    private suspend inline fun <reified Response : Any> executeAndDecode(call: Call): Response {
        val bytes = executeData(call, MAX_JSON_RESPONSE_BYTES)
        return try {
            json.decodeFromString<Response>(bytes.decodeToString())
        } catch (error: Throwable) {
            throw ApiError.Decoding(error)
        }
    }

    private suspend fun executeData(call: Call, maxResponseBytes: Long): ByteArray {
        return executeDataWithHeaders(call, maxResponseBytes = maxResponseBytes).bytes
    }

    private suspend fun executeDataWithHeaders(
        call: Call,
        headers: List<String> = emptyList(),
        maxResponseBytes: Long = MAX_JSON_RESPONSE_BYTES,
    ): RawResponse {
        val response = call.awaitResponse()
        try {
            return withContext(Dispatchers.IO) {
                val body = if (response.isSuccessful) {
                    response.body.readLimited(maxResponseBytes, failOnOverflow = true)
                } else {
                    response.body.readLimited(MAX_ERROR_RESPONSE_BYTES, failOnOverflow = false)
                }
                val bytes = body.bytes
                if (response.code == 401 && response.request.url.isSameOriginAs(baseUrl)) {
                    onUnauthorized(baseUrl)
                    throw ApiError.Unauthorized
                }
                if (!response.isSuccessful) {
                    val suffix = if (body.truncated) "\n[response truncated]" else ""
                    throw ApiError.Http(response.code, bytes.decodeToString() + suffix)
                }
                RawResponse(
                    bytes = bytes,
                    headers = headers.associateWith { name -> response.header(name) }
                        .filterValues { value -> value != null }
                        .mapValues { entry -> requireNotNull(entry.value) },
                )
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { response.close() }
        }
    }

    private suspend fun executeFileWithHeaders(
        call: Call,
        destination: File,
        headers: List<String>,
        maxResponseBytes: Long,
    ): FileDownloadResponse {
        val response = call.awaitResponse()
        try {
            return withContext(Dispatchers.IO) {
                if (response.code == 401 && response.request.url.isSameOriginAs(baseUrl)) {
                    onUnauthorized(baseUrl)
                    throw ApiError.Unauthorized
                }
                if (!response.isSuccessful) {
                    val body = response.body.readLimited(MAX_ERROR_RESPONSE_BYTES, failOnOverflow = false)
                    val suffix = if (body.truncated) "\n[response truncated]" else ""
                    throw ApiError.Http(response.code, body.bytes.decodeToString() + suffix)
                }
                if (response.body.contentLength() > maxResponseBytes) {
                    throw ApiError.ResponseTooLarge(maxResponseBytes)
                }
                var completed = false
                try {
                    var total = 0L
                    response.body.byteStream().use { input ->
                        destination.outputStream().buffered().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                total += count
                                if (total > maxResponseBytes) throw ApiError.ResponseTooLarge(maxResponseBytes)
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    completed = true
                } finally {
                    if (!completed) destination.delete()
                }
                FileDownloadResponse(
                    headers = headers.associateWith { name -> response.header(name) }
                        .filterValues { value -> value != null }
                        .mapValues { entry -> requireNotNull(entry.value) },
                )
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { response.close() }
        }
    }

    private data class RawResponse(
        val bytes: ByteArray,
        val headers: Map<String, String> = emptyMap(),
    )

    private data class FileDownloadResponse(
        val headers: Map<String, String> = emptyMap(),
    )

    companion object {
        /**
         * Paths the vendored `Endpoints.swift` does not enumerate: `/api/status` lives in
         * `HermesREST.swift` there, and `/auth/password-login` + `/api/auth/me` + the ws-ticket
         * beside it. They stay constants so `ci/endpoint_parity.py`'s path-set equality still
         * holds — an `Endpoint` entry for any of them fails the gate.
         */
        private const val HOST_STATUS_PATH = "/api/status"
        private const val DASHBOARD_LOGIN_PATH = "/auth/password-login"
        private const val AUTH_IDENTITY_PATH = "/api/auth/me"
        private const val NATIVE_TOKEN_PATH = "/auth/native/token"
        private const val NATIVE_REFRESH_PATH = "/auth/native/refresh"
        private const val PROFILES_ACTIVE_PATH = "/api/profiles/active"

        /** The host update flow (#211): paths iOS builds in `HermesREST.swift`, not `Endpoints.swift`. */
        private const val HERMES_UPDATE_CHECK_PATH = "/api/hermes/update/check"
        private const val HERMES_UPDATE_PATH = "/api/hermes/update"
        private const val HERMES_UPDATE_CANCEL_PATH = "/api/hermes/update/cancel"
        private const val HERMES_UPDATE_STATUS_PATH = "/api/actions/hermes-update/status"
        private const val HERMES_UPDATE_RECEIPT_PATH = "/api/hermes/update/receipt"
        private const val HERMES_HEALTH_PATH = "/api/health"

        /** `HermesUpgrade.TICKET_PATH`: the single-use ticket a dashboard hands out. */
        private const val WS_TICKET_PATH = "/api/auth/ws-ticket"

        /** `HermesREST.profileTicket`: the Webapp's Profile-bound gateway ticket (#1606/#1906). */
        private const val WEBAPP_SOCKET_TICKET_PATH = "/api/webapp/socket-ticket"

        /**
         * iOS `HermesConnection.upgrade`: a 400 without the `Invalid Host header` detail is a
         * ticket refusal carrying the host's words; the host-header refusal keeps its own advice.
         */
        private fun socketTicketRefusal(status: Int, body: String?): HostSocketTicketRefused? {
            if (status != 400) return null
            val parsed = body?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            val detail = (parsed?.get("detail") as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
            val refusal = HostSocketTicketRefused(detail)
            return if (refusal.isInvalidHostHeader) null else refusal
        }

        /**
         * The settings pages' REST routes (#374/#375), built in iOS `HermesREST.swift` rather than
         * `Endpoints.swift`. They stay constants so `ci/endpoint_parity.py`'s path-set equality
         * holds: an [Endpoint] entry for any of them fails the gate.
         */
        private const val ENVIRONMENT_PATH = "/api/env"
        private const val PLUGIN_CATALOG_PATH = "/api/dashboard/plugins/catalog"
        private const val MESSAGING_PLATFORMS_PATH = "/api/messaging/platforms"
        private const val MEMORY_STATUS_PATH = "/api/memory"
        private const val GATEWAY_RESTART_PATH = "/api/gateway/restart"
        private const val GATEWAY_MIGRATE_PLAN_PATH = "/api/gateway/migrate/plan"
        private const val GATEWAY_MIGRATE_PATH = "/api/gateway/migrate"

        /**
         * Host-only Kanban plugin keys iOS strips before decoding (`HermesKanbanClient
         * .hostOnlyKeys`, `HermesKanbanClient.swift:202-204`): on-disk paths and worker claim
         * internals that the webui contract never carries.
         */
        private val KANBAN_HOST_ONLY_KEYS: Set<String> = setOf(
            "workspace_path",
            "stored_path",
            "path",
            "db_path",
            "default_workdir",
            "new_path",
            "worker_pid",
            "claim_lock",
        )

        /** Hermes dashboard panel routes absent from iOS `Endpoints.swift` (HermesREST.swift). */
        private const val HERMES_CONFIG_PATH = "/api/config"
        private const val HERMES_CRON_JOBS_PATH = "/api/cron/jobs"
        private const val HERMES_CRON_DELIVERY_TARGETS_PATH = "/api/cron/delivery-targets"
        private const val HERMES_ANALYTICS_USAGE_PATH = "/api/analytics/usage"
        private const val HERMES_ANALYTICS_MODELS_PATH = "/api/analytics/models"
        private const val HERMES_FILES_READ_PATH = "/api/files/read"
        private const val HERMES_FILES_UPLOAD_PATH = "/api/files/upload"
        private const val HERMES_FS_LIST_PATH = "/api/fs/list"
        private const val HERMES_FS_READ_TEXT_PATH = "/api/fs/read-text"
        private const val HERMES_FS_DOWNLOAD_PATH = "/api/fs/download"

        /** `HermesREST.sessionSearchLimit`: the page size iOS searches every Profile at. */
        private const val HERMES_SESSION_SEARCH_LIMIT = 50

        /** What iOS sends for a body-less POST (`Self.send("POST", url, [:])`): a JSON object. */
        private const val EMPTY_JSON = "{}"

        private const val MAX_JSON_RESPONSE_BYTES = 16L * 1024L * 1024L
        private const val MAX_PREVIEW_RESPONSE_BYTES = 16L * 1024L * 1024L
        private const val MAX_MEDIA_RESPONSE_BYTES = 20L * 1024L * 1024L
        private const val MAX_REMOTE_MEDIA_RESPONSE_BYTES = 16L * 1024L * 1024L
        private const val MAX_BINARY_RESPONSE_BYTES = 64L * 1024L * 1024L
        private const val MAX_ERROR_RESPONSE_BYTES = 64L * 1024L
        private const val MAX_LOGIN_REDIRECTS = 3
    }
}

private fun JsonElement?.hermesTextOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private fun JsonElement?.hermesBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    primitive.booleanOrNull?.let { return it }
    return when (primitive.contentOrNull?.trim()?.lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }
}

private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val error = (e as? InsecureTransportIOException)?.apiError ?: ApiError.Network(e)
                if (continuation.isActive) continuation.resumeWith(Result.failure(error))
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) {
                    continuation.resumeWith(Result.success(response))
                } else {
                    response.close()
                }
            }
        },
    )
}

private data class LimitedResponseBody(
    val bytes: ByteArray,
    val truncated: Boolean,
)

private fun okhttp3.ResponseBody.readLimited(limitBytes: Long, failOnOverflow: Boolean): LimitedResponseBody {
    if (contentLength() > limitBytes) {
        if (failOnOverflow) throw ApiError.ResponseTooLarge(limitBytes)
        return LimitedResponseBody(ByteArray(0), truncated = true)
    }

    val source = source()
    val buffer = Buffer()
    var total = 0L
    while (true) {
        val read = source.read(buffer, minOf(8L * 1024L, limitBytes - total + 1L))
        if (read == -1L) return LimitedResponseBody(buffer.readByteArray(), truncated = false)
        total += read
        if (total > limitBytes) {
            if (failOnOverflow) throw ApiError.ResponseTooLarge(limitBytes)
            return LimitedResponseBody(buffer.readByteArray(limitBytes), truncated = true)
        }
    }
}

private fun sessionExportFilename(
    contentDisposition: String?,
    fallbackTitle: String?,
    sessionId: String,
    format: SessionExportFormat,
): String {
    filenameParameter(contentDisposition)?.toSafeFilename()?.let { return it }
    fallbackTitle?.toSafeFilenameStem()?.let { return "$it.${format.fileExtension}" }
    val safeId = sessionId.toSafeFilenameStem() ?: "session"
    return "hermes-$safeId.${format.fileExtension}"
}

private fun filenameParameter(contentDisposition: String?): String? {
    if (contentDisposition.isNullOrBlank()) return null
    return contentDisposition
        .split(";")
        .drop(1)
        .firstNotNullOfOrNull { parameter ->
            val parts = parameter.split("=", limit = 2)
            if (parts.size != 2) return@firstNotNullOfOrNull null
            val key = parts[0].trim().lowercase()
            if (key != "filename") return@firstNotNullOfOrNull null
            parts[1].trim().removeSurrounding("\"").takeIf { it.isNotBlank() }
        }
}

private fun String.toSafeFilename(): String? {
    val lastComponent = replace('\\', '/').substringAfterLast('/')
    val cleaned = lastComponent.replaceUnsafeFilenameCharacters()
    return cleaned.takeIf { it.isNotBlank() && it != "." && it != ".." }
}

private fun String.toSafeFilenameStem(): String? =
    replaceUnsafeFilenameCharacters()
        .take(80)
        .takeIf { it.isNotBlank() }

private fun String.replaceUnsafeFilenameCharacters(): String =
    map { char ->
        if (char == '/' || char == '\\' || char == ':' || char.code < 32) ' ' else char
    }
        .joinToString("")
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .joinToString(" ")

private fun HttpUrl.isSameOriginAs(other: HttpUrl): Boolean =
    scheme == other.scheme && host.equals(other.host, ignoreCase = true) && port == other.port

internal fun rebaseLoopbackMediaUrl(url: HttpUrl, serverBaseUrl: HttpUrl): HttpUrl {
    if (!url.host.isLoopbackReferenceHost()) return url
    val basePath = serverBaseUrl.encodedPath.trimEnd('/')
    val mediaPath = url.encodedPath.trimStart('/')
    val resolvedPath = if (basePath.isEmpty()) "/$mediaPath" else "$basePath/$mediaPath"
    return serverBaseUrl.newBuilder()
        .encodedPath(resolvedPath)
        .encodedQuery(url.encodedQuery)
        .fragment(url.fragment)
        .build()
}

private fun createTemporaryExportDirectory(): File {
    val root = File(System.getProperty("java.io.tmpdir") ?: ".")
    val marker = File.createTempFile("hermex-session-export-", ".tmp", root)
    check(marker.delete() && marker.mkdir()) { "Could not prepare the export directory." }
    return marker
}

private fun String.isLoopbackReferenceHost(): Boolean {
    val normalized = trim().trimEnd('.').lowercase()
    if (normalized == "localhost" || normalized.endsWith(".localhost")) return true
    val isAddressLiteral = ':' in normalized || normalized.all { it.isDigit() || it == '.' }
    if (!isAddressLiteral) return false
    return runCatching { InetAddress.getByName(normalized) }
        .getOrNull()
        ?.let { it.isLoopbackAddress || it.isAnyLocalAddress }
        ?: false
}
