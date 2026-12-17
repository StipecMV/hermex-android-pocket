package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.auth.BrowserSignInPresenter
import com.uzairansar.hermex.core.auth.Pkce
import com.uzairansar.hermex.core.model.DashboardOAuth
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.core.network.ServerCredential
import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

/**
 * Browser sign-in (#708) and open-dashboard sign-in (#1314) against a MockWebServer:
 * `/auth/native/authorize` -> loopback callback -> `/auth/native/token` -> bearer `/api/` calls,
 * refresh rotation, and the open dashboard's `X-Hermes-Session-Token` page token.
 */
class BrowserAndOpenDashboardSignInTest {

    @Test
    fun openDashboardAddsWithoutCredentialsAndCarriesPageTokenOnApiCalls() = runBlocking {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/status" -> json("""{"auth_required":false,"version":"0.23.5"}""")
                    "/" -> MockResponse.Builder()
                        .code(200)
                        .addHeader("Content-Type", "text/html")
                        .body("""<html><script>window.__HERMES_SESSION_TOKEN__="page-secret";</script></html>""")
                        .build()
                    "/api/profiles/active" -> json("""{"active":"default","current":"default"}""")
                    else -> json("""{"ok":true}""")
                }
            }
            server.start()
            val secretStore = SignInTestSecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
            lateinit var repository: AuthRepository
            val clientFactory: (HttpUrl) -> HermesApiClient = { url ->
                HermesApiClient(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = { registry.customHeaders(ServerRegistry.normalizedId(url)) },
                    credentialProvider = { repository.credentialFor(url) },
                )
            }
            repository = AuthRepository(
                registry = registry,
                clientFactory = clientFactory,
                probeClientFactory = { url, headers ->
                    HermesApiClient(baseUrl = url, client = okHttpClient, customHeaders = { headers })
                },
                cookieJar = cookieJar,
            )
            val added = repository.addDashboardServer(
                serverUrlString = server.url("/").toString(),
                username = "",
                password = "",
                signInMethod = SignInMethod.Open,
            )
            assertTrue(addResultError(added), added is AddServerResult.Added)
            val account = (added as AddServerResult.Added).account
            assertEquals(ServerKind.Dashboard, account.kind)
            assertTrue(account.openDashboard)
            assertNull(account.oauth)
            assertEquals(ServerCredential.PageToken("page-secret"), repository.credentialFor(server.url("/")))

            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            assertEquals("/", server.takeRequest().url.encodedPath)
            val proof = server.takeRequest()
            assertEquals("/api/profiles/active", proof.url.encodedPath)
            assertEquals("page-secret", proof.headers["X-Hermes-Session-Token"])
            assertNull(proof.headers["Authorization"])

            // The signed-in status re-read decides the gateway (#1725): it carries the page token too.
            val signedInStatus = server.takeRequest()
            assertEquals("/api/status", signedInStatus.url.encodedPath)
            assertEquals("page-secret", signedInStatus.headers["X-Hermes-Session-Token"])

            // Every later apiClient for this server gets the same token header.
            clientFactory(server.url("/")).profilesActive()
            val later = server.takeRequest()
            assertEquals("/api/profiles/active", later.url.encodedPath)
            assertEquals("page-secret", later.headers["X-Hermes-Session-Token"])
            assertNull(later.headers["Authorization"])
        } finally {
            server.close()
        }
    }

    @Test
    fun browserSignInExchangesThePkceCodeForBearerTokensAndStoresOauth() = runBlocking {
        val server = MockWebServer()
        val challenge = AtomicReference<String>()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/status" -> json(
                        """{"auth_required":true,"auth_providers":["basic"],"auth_flows":["native_pkce"],"version":"0.23.5"}""",
                    )
                    "/auth/native/token" -> json(
                        """{"access_token":"access-1","refresh_token":"refresh-1","token_type":"Bearer",""" +
                            """"provider":"nous","user_id":"user-1"}""",
                    )
                    "/api/auth/me" -> json("""{"provider":"nous","user_id":"user-1"}""")
                    else -> json("""{"ok":true}""")
                }
            }
            server.start()
            val secretStore = SignInTestSecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)
            val presenter = BrowserSignInPresenter { url ->
                val parsed = url.toHttpUrl()
                assertEquals("/auth/native/authorize", parsed.encodedPath)
                assertEquals("S256", parsed.queryParameter("code_challenge_method"))
                challenge.set(parsed.queryParameter("code_challenge"))
                val state = parsed.queryParameter("state")
                val redirect = requireNotNull(parsed.queryParameter("redirect_uri")).toHttpUrl()
                assertEquals("127.0.0.1", redirect.host)
                Socket(redirect.host, redirect.port).use { socket ->
                    socket.soTimeout = 3_000
                    val output = socket.getOutputStream()
                    output.write(
                        ("GET /callback?code=loopback-code&state=$state HTTP/1.1\r\n" +
                            "Host: ${redirect.host}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.UTF_8),
                    )
                    output.flush()
                    socket.getInputStream().readBytes()
                }
            }

            val added = repository.addDashboardServer(
                serverUrlString = server.url("/").toString(),
                username = "",
                password = "",
                signInMethod = SignInMethod.Browser,
                browser = presenter,
            )

            assertTrue(addResultError(added), added is AddServerResult.Added)
            val account = (added as AddServerResult.Added).account
            assertEquals(ServerKind.Dashboard, account.kind)
            assertFalse(account.openDashboard)
            assertEquals(DashboardOAuth("nous", "user-1", "refresh-1"), account.oauth)
            assertEquals(ServerCredential.Bearer("access-1"), repository.credentialFor(server.url("/")))

            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            val tokenRequest = server.takeRequest()
            assertEquals("/auth/native/token", tokenRequest.url.encodedPath)
            assertEquals("POST", tokenRequest.method)
            val body = HermesJson.parseToJsonElement(tokenRequest.body!!.utf8()).jsonObject
            assertEquals("loopback-code", body.getValue("code").jsonPrimitive.content)
            val verifier = body.getValue("code_verifier").jsonPrimitive.content
            assertEquals(challenge.get(), Pkce.challenge(verifier))

            val identity = server.takeRequest()
            assertEquals("/api/auth/me", identity.url.encodedPath)
            assertEquals("Bearer access-1", identity.headers["Authorization"])
        } finally {
            server.close()
        }
    }

    @Test
    fun aRestoredBrowserSignInRefreshesItsTokenAndSavesTheRotation() = runBlocking {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/auth/native/refresh" -> json(
                        """{"access_token":"access-2","refresh_token":"refresh-2","provider":"nous","user_id":"user-1"}""",
                    )
                    "/api/auth/me" -> json("""{"provider":"nous","user_id":"user-1"}""")
                    else -> json("""{"ok":true}""")
                }
            }
            server.start()
            val secretStore = SignInTestSecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val url = server.url("/")
            registry.activate(
                url,
                kind = ServerKind.Dashboard,
                serverVersion = "0.23.5",
                oauth = DashboardOAuth("nous", "user-1", "refresh-1"),
            )
            val repository = authRepository(registry, secretStore, cookieJar)

            assertTrue(repository.validateRestoredSession())

            assertEquals(ServerCredential.Bearer("access-2"), repository.credentialFor(url))
            assertEquals("refresh-2", registry.activeServer()?.oauth?.refreshToken)

            val refresh = server.takeRequest()
            assertEquals("/auth/native/refresh", refresh.url.encodedPath)
            val body = HermesJson.parseToJsonElement(refresh.body!!.utf8()).jsonObject
            assertEquals("refresh-1", body.getValue("refresh_token").jsonPrimitive.content)
            assertEquals("nous", body.getValue("provider").jsonPrimitive.content)

            val identity = server.takeRequest()
            assertEquals("/api/auth/me", identity.url.encodedPath)
            assertEquals("Bearer access-2", identity.headers["Authorization"])
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedRefreshTokenSignsTheBrowserDashboardOut() = runBlocking {
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/auth/native/refresh" -> MockResponse.Builder()
                        .code(401)
                        .addHeader("Content-Type", "application/json")
                        .body("""{"error":"session_expired"}""")
                        .build()
                    else -> json("{}")
                }
            }
            server.start()
            val secretStore = SignInTestSecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val url = server.url("/")
            registry.activate(
                url,
                kind = ServerKind.Dashboard,
                serverVersion = "0.23.5",
                oauth = DashboardOAuth("nous", "user-1", "expired-refresh"),
            )
            val repository = authRepository(registry, secretStore, cookieJar)

            assertFalse(repository.validateRestoredSession())

            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertTrue(registry.isLoggedOut(ServerRegistry.normalizedId(url)))
            assertNull(registry.activeServer()?.oauth)
            assertNull(repository.credentialFor(url))
        } finally {
            server.close()
        }
    }

    private fun addResultError(result: AddServerResult): String = "expected Added, got $result"

    private fun authRepository(
        registry: ServerRegistry,
        secretStore: SecretStore,
        cookieJar: PersistentCookieJar,
    ): AuthRepository {
        val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
        lateinit var repository: AuthRepository
        repository = AuthRepository(
            registry = registry,
            clientFactory = { url ->
                HermesApiClient(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = { registry.customHeaders(ServerRegistry.normalizedId(url)) },
                    credentialProvider = { repository.credentialFor(url) },
                )
            },
            probeClientFactory = { url, headers ->
                HermesApiClient(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = { headers },
                )
            },
            cookieJar = cookieJar,
        )
        return repository
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
}

private class SignInTestSecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }

    override fun clearPrefix(prefix: String) {
        values.keys.filter { it.startsWith(prefix) }.forEach(values::remove)
    }

    override fun update(transform: (Map<String, String>) -> Map<String, String>) {
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}
