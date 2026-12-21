package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInCopy
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositoryTest {
    @Test
    fun normalizeServerUrlDefaultsPrivateAndTailscaleHostsToHttp() {
        val cases = mapOf(
            "localhost:8787/chat?draft=1#composer" to "http://localhost:8787/",
            "127.0.0.1:3000" to "http://127.0.0.1:3000/",
            "10.0.2.2:3000" to "http://10.0.2.2:3000/",
            "172.16.4.20:3000" to "http://172.16.4.20:3000/",
            "192.168.1.50:9119" to "http://192.168.1.50:9119/",
            "100.64.0.0:9119" to "http://100.64.0.0:9119/",
            "100.96.12.34:9119" to "http://100.96.12.34:9119/",
            "100.127.255.255:9119" to "http://100.127.255.255:9119/",
        )

        cases.forEach { (input, expected) ->
            assertEquals(expected, AuthRepository.normalizeServerUrl(input).toString())
        }
    }

    @Test
    fun normalizeServerUrlDefaultsOtherSchemelessHostsToHttps() {
        val cases = mapOf(
            "example.test:9119" to "https://example.test:9119/",
            "100.63.255.255:9119" to "https://100.63.255.255:9119/",
            "100.128.0.0:9119" to "https://100.128.0.0:9119/",
        )

        cases.forEach { (input, expected) ->
            assertEquals(expected, AuthRepository.normalizeServerUrl(input).toString())
        }
    }

    @Test
    fun normalizeServerUrlPreservesExplicitSchemeAndDropsAccidentalWebuiWwwPrefix() {
        val cases = mapOf(
            "https://www.webui.example.test/chat?q=1#result" to "https://webui.example.test/",
            "www.webui.example.test" to "https://webui.example.test/",
            "HTTP://WWW.WEBUI.EXAMPLE.TEST:8080/path" to "http://webui.example.test:8080/",
            "http://example.test/path" to "http://example.test/",
            "https://localhost:8787/path" to "https://localhost:8787/",
            "https://100.96.12.34:9119/path" to "https://100.96.12.34:9119/",
            "https://www.example.com/path" to "https://www.example.com/",
        )

        cases.forEach { (input, expected) ->
            assertEquals(expected, AuthRepository.normalizeServerUrl(input).toString())
        }
    }

    @Test
    fun testConnectionUsesProbeHeadersWithoutRegisteringServer() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            repository.testConnection(
                server.url("/").toString(),
                listOf(CustomHeader("CF-Access-Client-Id", "id")),
            )

            assertTrue(registry.snapshot.value.servers.isEmpty())
            assertEquals("id", server.takeRequest().headers["CF-Access-Client-Id"])
            assertEquals("id", server.takeRequest().headers["CF-Access-Client-Id"])
        } finally {
            server.close()
        }
    }

    @Test
    fun configureCapturesTheReportedHostReleaseAndSurvivesARecordWithoutOne() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok","version":"0.23.0"}"""))
            server.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            repository.configure(server.url("/").toString(), password = "")

            assertEquals("0.23.0", registry.activeServer()?.serverVersion)

            // A host that omits `version` still connects; the record keeps no release and no
            // note is raised.
            val bare = MockWebServer()
            try {
                bare.start()
                bare.enqueue(json("""{"status":"ok"}"""))
                bare.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
                repository.configure(bare.url("/").toString(), password = "")
                assertNull(registry.activeServer()?.serverVersion)
            } finally {
                bare.close()
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun addServerNeedsPasswordDoesNotRegisterUntilPasswordSucceeds() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":true,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val result = repository.addServer(server.url("/").toString(), password = "")

            assertEquals(AddServerResult.NeedsPassword, result)
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun addServerAcceptsATrustedHeaderServerThatAlreadySignedUsIn() = runBlocking {
        // iOS `testAddServerAcceptsAServerThatAlreadySignedUsIn` (#3): trusted-header deployments
        // authenticate at the proxy and answer `logged_in: true` with no password auth. Reading
        // that as "passkeys" shut them out of a server they were already signed in to.
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(
                json(
                    """{"auth_enabled":true,"logged_in":true,"password_auth_enabled":false,""" +
                        """"trusted_auth_enabled":true}""",
                ),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val result = repository.addServer(server.url("/").toString(), password = "")

            assertTrue("expected Added, got $result", result is AddServerResult.Added)
            assertTrue(registry.snapshot.value.servers.isNotEmpty())
            assertEquals(ServerKind.Webui, registry.activeServer()?.kind)
            assertEquals(2, server.requestCount)
            assertEquals(listOf("/health", "/api/auth/status"), (1..2).map { server.takeRequest().url.encodedPath })
        } finally {
            server.close()
        }
    }

    @Test
    fun configureAcceptsATrustedHeaderServerThatAlreadySignedUsIn() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(
                json(
                    """{"auth_enabled":true,"logged_in":true,"password_auth_enabled":false,""" +
                        """"trusted_auth_enabled":true}""",
                ),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            repository.configure(server.url("/").toString(), password = "")

            assertEquals(ServerKind.Webui, registry.activeServer()?.kind)
            assertTrue(repository.state.value is AuthState.LoggedIn)
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun oidcOrTrustedHeaderWithoutASessionExplainsItsModeInsteadOfPasskeys() = runBlocking {
        val oidc = MockWebServer()
        val trusted = MockWebServer()
        try {
            oidc.start()
            oidc.enqueue(json("""{"status":"ok"}"""))
            oidc.enqueue(
                json("""{"auth_enabled":true,"logged_in":false,"password_auth_enabled":false,"oidc_enabled":true}"""),
            )
            trusted.start()
            trusted.enqueue(json("""{"status":"ok"}"""))
            trusted.enqueue(
                json(
                    """{"auth_enabled":true,"logged_in":false,"password_auth_enabled":false,""" +
                        """"trusted_auth_enabled":true}""",
                ),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val oidcError = runCatching {
                repository.addServer(oidc.url("/").toString(), password = "")
            }.exceptionOrNull()
            assertEquals(AuthRepository.oidcOnlyMessage, oidcError?.message)
            assertEquals(2, oidc.requestCount)

            val trustedError = runCatching {
                repository.configure(trusted.url("/").toString(), password = "")
            }.exceptionOrNull()
            assertEquals(AuthRepository.trustedAuthNotSignedInMessage, trustedError?.message)
            assertEquals(2, trusted.requestCount)

            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            oidc.close()
            trusted.close()
        }
    }

    @Test
    fun passkeyOnlyServerStillSaysPasskeysAndMissingPasswordFlagStillLogsIn() = runBlocking {
        val passkey = MockWebServer()
        val older = MockWebServer()
        try {
            passkey.start()
            passkey.enqueue(json("""{"status":"ok"}"""))
            passkey.enqueue(json("""{"auth_enabled":true,"password_auth_enabled":false}"""))
            older.start()
            older.enqueue(json("""{"status":"ok"}"""))
            older.enqueue(json("""{"auth_enabled":true,"logged_in":false}"""))
            older.enqueue(json("""{"ok":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val passkeyError = runCatching {
                repository.addServer(passkey.url("/").toString(), password = "")
            }.exceptionOrNull()
            assertEquals(AuthRepository.passkeyOnlyMessage, passkeyError?.message)

            val added = repository.addServer(older.url("/").toString(), password = "secret")
            assertTrue("expected Added, got $added", added is AddServerResult.Added)
            assertEquals(
                listOf("/health", "/api/auth/status", "/api/auth/login"),
                (1..3).map { older.takeRequest().url.encodedPath },
            )
        } finally {
            passkey.close()
            older.close()
        }
    }

    @Test
    fun updateServerIdentityPersistsAndRefreshesLoggedInAccount() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            repository.configure(server.url("/").toString(), password = "")
            val account = registry.activeServer()
            assertNotNull(account)

            repository.updateServerIdentity(
                account = requireNotNull(account),
                displayName = "Mobile Lab",
                initials = "ML",
                headerLogoColorHex = "#34C759",
            )

            val updated = registry.activeServer()
            assertNotNull(updated)
            requireNotNull(updated)
            assertEquals("Mobile Lab", updated.displayName)
            assertEquals("ML", updated.initials)
            assertEquals("#34C759", updated.headerLogoColorHex)
            val state = repository.state.value as AuthState.LoggedIn
            assertEquals("Mobile Lab", state.account.displayName)
        } finally {
            server.close()
        }
    }

    @Test
    fun forgettingServerClearsItsCookiesAndRestoresUnconfiguredState() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)

            repository.configure(server.url("/").toString(), password = "")
            val account = requireNotNull(registry.activeServer())
            val url = server.url("/")
            cookieJar.saveFromResponse(
                url,
                listOf(
                    Cookie.Builder()
                        .name("session")
                        .value("token")
                        .hostOnlyDomain(url.host)
                        .path("/")
                        .build(),
                ),
            )
            assertTrue(cookieJar.loadForRequest(url).isNotEmpty())

            repository.forget(account.id)

            assertTrue(cookieJar.loadForRequest(url).isEmpty())
            assertTrue(registry.snapshot.value.servers.isEmpty())
            assertTrue(repository.state.value is AuthState.Unconfigured)
        } finally {
            server.close()
        }
    }

    @Test
    fun normalizeServerUrlRejectsPublicPlainHttp() {
        val error = runCatching { AuthRepository.normalizeServerUrl("http://example.com") }.exceptionOrNull()
        assertTrue(error is com.uzairansar.hermex.core.network.ApiError.InsecureTransport)
    }

    @Test
    fun restoredExpiredSessionLogsOutAndClearsServerCache() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_enabled":true,"logged_in":false,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"))
            val cleared = mutableListOf<String>()
            val repository = authRepository(registry, secretStore, clearCachedServer = cleared::add)

            assertFalse(repository.validateRestoredSession())
            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertEquals(listOf(server.url("/").toString()), cleared)
        } finally {
            server.close()
        }
    }

    @Test
    fun restoredSessionValidationRunsOnceAcrossConcurrentUiRecreation() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_enabled":true,"logged_in":true,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"))
            val repository = authRepository(registry, secretStore)

            val first = async { repository.validateRestoredSessionOnce() }
            val second = async { repository.validateRestoredSessionOnce() }

            assertTrue(first.await())
            assertTrue(second.await())
            assertTrue(repository.restoredSessionValidationComplete)
            assertEquals(1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun logoutClearsCookiesAndServerCache() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"))
            val cleared = mutableListOf<String>()
            val repository = authRepository(registry, secretStore, clearCachedServer = cleared::add)

            repository.logout()

            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertEquals(listOf(server.url("/").toString()), cleared)
        } finally {
            server.close()
        }
    }

    @Test
    fun logoutIsBoundedByTheBestEffortTimeout() = runBlocking {
        // iOS `AuthManager.attemptBestEffortServerLogout` waits at most `logoutTimeout`
        // (5 s) so an unreachable server never blocks local sign-out (#249).
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json("""{"ok":true}""").newBuilder()
                    .bodyDelay(3, java.util.concurrent.TimeUnit.SECONDS)
                    .build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"))
            val repository = authRepository(registry, secretStore, logoutTimeoutMillis = 100)

            val started = System.nanoTime()
            repository.logout()
            val elapsedMs = (System.nanoTime() - started) / 1_000_000

            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertTrue("logout took ${elapsedMs}ms; the best-effort request must be bounded", elapsedMs < 2_000)
        } finally {
            server.close()
        }
    }

    @Test
    fun runtimeUnauthorizedLogsOutOnlyMatchingActiveServer() = runBlocking {
        val activeServer = MockWebServer()
        val otherServer = MockWebServer()
        try {
            activeServer.start()
            otherServer.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(activeServer.url("/"))
            val cleared = mutableListOf<String>()
            val repository = authRepository(registry, secretStore, clearCachedServer = { cleared += it })

            val generation = repository.currentAuthGeneration(activeServer.url("/"))
            repository.handleUnauthorized(otherServer.url("/"), generation)
            assertTrue(repository.state.value is AuthState.LoggedIn)

            repository.handleUnauthorized(activeServer.url("/"), generation)
            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertEquals(listOf(activeServer.url("/").toString()), cleared)
        } finally {
            activeServer.close()
            otherServer.close()
        }
    }

    @Test
    fun logoutRemainsLoggedOutAfterRepositoryRecreation() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"))
            val repository = authRepository(registry, secretStore)

            repository.logout()
            val restored = authRepository(ServerRegistry(secretStore), secretStore)

            assertTrue(restored.state.value is AuthState.LoggedOut)
        } finally {
            server.close()
        }
    }

    @Test
    fun logoutStorageFailurePreservesBothLoginMarkerAndCookie() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val secretStore = AtomicFailingSecretStore()
            val registry = ServerRegistry(secretStore)
            val url = server.url("/")
            registry.activate(url)
            val cookieJar = PersistentCookieJar(secretStore)
            cookieJar.saveFromResponse(
                url,
                listOf(Cookie.Builder().name("session").value("token").hostOnlyDomain(url.host).path("/").build()),
            )
            val repository = authRepository(registry, secretStore, cookieJar)
            secretStore.failNextUpdate = true

            val error = runCatching { repository.logout() }.exceptionOrNull()

            assertNotNull(error)
            assertTrue(repository.state.value is AuthState.LoggedIn)
            assertFalse(registry.isLoggedOut(requireNotNull(registry.activeServer()).id))
            assertEquals("token", cookieJar.loadForRequest(url).single { it.name == "session" }.value)
        } finally {
            server.close()
        }
    }

    @Test
    fun forgetStorageFailurePreservesBothAccountAndCookie() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = AtomicFailingSecretStore()
            val registry = ServerRegistry(secretStore)
            val url = server.url("/")
            val account = registry.activate(url)
            val cookieJar = PersistentCookieJar(secretStore)
            cookieJar.saveFromResponse(
                url,
                listOf(Cookie.Builder().name("session").value("token").hostOnlyDomain(url.host).path("/").build()),
            )
            val repository = authRepository(registry, secretStore, cookieJar)
            secretStore.failNextUpdate = true

            val error = runCatching { repository.forget(account.id) }.exceptionOrNull()

            assertNotNull(error)
            assertNotNull(registry.snapshot.value.servers.firstOrNull { it.id == account.id })
            assertTrue(repository.state.value is AuthState.LoggedIn)
            assertEquals("token", cookieJar.loadForRequest(url).single { it.name == "session" }.value)
        } finally {
            server.close()
        }
    }

    @Test
    fun staleUnauthorizedGenerationCannotLogOutReactivatedSession() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val account = registry.activate(server.url("/"))
            val repository = authRepository(registry, secretStore)
            val staleGeneration = repository.currentAuthGeneration(server.url("/"))

            repository.activate(account.id)
            repository.handleUnauthorized(server.url("/"), staleGeneration)

            assertTrue(repository.state.value is AuthState.LoggedIn)
        } finally {
            server.close()
        }
    }

    @Test
    fun supersededLoginCannotLeaveItsCookieBehind() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":true,"password_auth_enabled":true}"""))
            server.enqueue(
                json("""{"ok":true}""").newBuilder()
                    .addHeader("Set-Cookie", "session=obsolete; Path=/")
                    .bodyDelay(2, java.util.concurrent.TimeUnit.SECONDS)
                    .build(),
            )
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":true,"password_auth_enabled":true}"""))
            server.enqueue(
                json("""{"ok":true}""").newBuilder()
                    .addHeader("Set-Cookie", "session=current; Path=/")
                    .build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)

            val obsolete = async(Dispatchers.IO) {
                runCatching { repository.configure(server.url("/").toString(), password = "old") }
            }
            repeat(3) { assertNotNull(server.takeRequest()) }
            val current = async(Dispatchers.IO) {
                repository.configure(server.url("/").toString(), password = "new")
            }

            assertTrue(obsolete.await().exceptionOrNull() is IllegalStateException)
            current.await()

            val sessionCookie = cookieJar.loadForRequest(server.url("/"))
                .single { it.name == "session" }
            assertEquals("current", sessionCookie.value)
            assertTrue(repository.state.value is AuthState.LoggedIn)
        } finally {
            server.close()
        }
    }

    @Test
    fun forgetSurfacesCacheDeletionFailureAndKeepsServerConfigured() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val account = registry.activate(server.url("/"))
            val repository = authRepository(
                registry,
                secretStore,
                clearCachedServer = { throw IllegalStateException("cache unavailable") },
            )

            val error = runCatching { repository.forget(account.id) }.exceptionOrNull()

            assertEquals("cache unavailable", error?.message)
            assertNotNull(registry.snapshot.value.servers.firstOrNull { it.id == account.id })
            assertTrue(repository.state.value is AuthState.LoggedIn)
        } finally {
            server.close()
        }
    }

    @Test
    fun forgetFinishesCacheDeletionAfterCallerCancellation() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val account = registry.activate(server.url("/"))
            val deletionStarted = CompletableDeferred<Unit>()
            val allowDeletion = CompletableDeferred<Unit>()
            var deletionFinished = false
            val repository = authRepository(
                registry,
                secretStore,
                clearCachedServer = {
                    deletionStarted.complete(Unit)
                    allowDeletion.await()
                    deletionFinished = true
                },
            )

            val forget = launch(Dispatchers.Default) { repository.forget(account.id) }
            deletionStarted.await()
            forget.cancel()
            allowDeletion.complete(Unit)
            forget.join()

            assertTrue(forget.isCancelled)
            assertTrue(deletionFinished)
            assertTrue(registry.snapshot.value.servers.isEmpty())
            assertTrue(repository.state.value is AuthState.Unconfigured)
        } finally {
            server.close()
        }
    }

    @Test
    fun probeServerReportsADashboardWithItsSignInMethodsAndRelease() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                json(
                    """{"auth_required":true,"auth_providers":["basic","conduit-local-live"],""" +
                        """"auth_flows":["cookie","native_pkce"],"version":"0.23.5","install_id":"abc"}""",
                ),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val host = requireNotNull(repository.probeServer(server.url("/").toString()))

            assertEquals(ServerKind.Dashboard, host.kind)
            assertEquals(listOf(SignInMethod.Password, SignInMethod.Browser), host.signInMethods)
            assertEquals("0.23.5", host.version)
            assertEquals("abc", host.installId)
            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun probeServerLeavesANonDashboardOnTheWebuiPath() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(404)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"error":"not found"}""")
                    .build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            assertNull(repository.probeServer(server.url("/").toString()))
        } finally {
            server.close()
        }
    }

    @Test
    fun probeServerLeavesAJsonUnauthorizedOnTheWebuiPath() = runBlocking {
        // iOS `HermesConnection.publicStatus` (HermesConnection.swift:655-665) classifies only a 401
        // by its body: `case 401: throw body?.fields != nil ? .notDashboard : .blocked`. A JSON
        // object is the webui's own auth gate, so the address is no dashboard and the tap
        // continues on the webui path.
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(401)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"detail":"Not authenticated"}""")
                    .build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            assertNull(repository.probeServer(server.url("/").toString()))
            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun probeServerRethrowsAForbiddenOrFailedStatusInsteadOfTheWebuiPath() = runBlocking {
        // `HermesConnection.swift:655-665` closes with `case let code: throw BotFailure.rejected(code)`:
        // only a 401 is body-classified, so a 403 or a 5xx is that server's refusal whatever its body
        // says. The tap must show it (#176) and never continue to `addServer` / `addDashboardServer`.
        for (code in listOf(403, 500)) {
            val server = MockWebServer()
            try {
                server.start()
                server.enqueue(
                    MockResponse.Builder()
                        .code(code)
                        .addHeader("Content-Type", "application/json")
                        .body("""{"detail":"Not allowed"}""")
                        .build(),
                )
                val secretStore = InMemorySecretStore()
                val registry = ServerRegistry(secretStore)
                val repository = authRepository(registry, secretStore)

                val error = runCatching { repository.probeServer(server.url("/").toString()) }.exceptionOrNull()

                assertTrue("expected ApiError.Http, got $error", error is ApiError.Http)
                val refusal = error as ApiError.Http
                assertEquals(code, refusal.statusCode)
                assertTrue(refusal.body.orEmpty().contains("Not allowed"))
                // Only the probe ran: no `/health`, no `/api/auth/status`, nothing registered.
                assertEquals(1, server.requestCount)
                assertEquals("/api/status", server.takeRequest().url.encodedPath)
                assertTrue(registry.snapshot.value.servers.isEmpty())
                assertNull(registry.activeServer())
            } finally {
                server.close()
            }
        }
    }

    @Test
    fun aJsonUnauthorizedFallsThroughToTheWebuiAdd() = runBlocking {
        // The Add Server tap that saw the webui's 401 runs `addServer` next, exactly as
        // `SettingsViewModel.detectOrAddServer` does (#170).
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(401)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"detail":"Not authenticated"}""")
                    .build(),
            )
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            assertNull(repository.probeServer(server.url("/").toString()))
            val result = repository.addServer(server.url("/").toString(), password = "")

            assertTrue(result is AddServerResult.Added)
            val paths = (1..3).map { server.takeRequest().url.encodedPath }
            assertEquals(listOf("/api/status", "/health", "/api/auth/status"), paths)
            assertNotNull(registry.activeServer())
        } finally {
            server.close()
        }
    }

    @Test
    fun probeServerRethrowsANonJsonUnauthorizedWithTheServersAnswer() = runBlocking {
        // A body that is not JSON comes from something in front of Hermes (an access proxy), which
        // iOS classifies as `blocked`; the address never becomes a server.
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .code(401)
                    .addHeader("Content-Type", "text/html")
                    .body("<html><body>Cloudflare Access denied</body></html>")
                    .build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val error = runCatching { repository.probeServer(server.url("/").toString()) }.exceptionOrNull()

            assertTrue(error is ApiError.Http)
            val refusal = error as ApiError.Http
            assertEquals(401, refusal.statusCode)
            assertTrue(refusal.body.orEmpty().contains("Cloudflare Access denied"))
            assertTrue(refusal.message.orEmpty().contains("sign-in"))
            assertFalse(refusal.message.orEmpty().contains("HTTP 401"))
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun addDashboardServerSignsInWithTheBasicProviderAndActivatesAfterItsIdentity() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5"}"""))
            server.enqueue(
                json("""{"ok":true,"next":"/"}""").newBuilder()
                    .addHeader("Set-Cookie", "session=dashboard; Path=/")
                    .build(),
            )
            server.enqueue(json("""{"provider":"basic","user_id":"ada"}"""))
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5","install_id":"webapp-1"}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)

            val result = repository.addDashboardServer(server.url("/").toString(), "ada", "secret")

            assertTrue(result is AddServerResult.Added)
            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            val login = server.takeRequest()
            assertEquals("/auth/password-login", login.url.encodedPath)
            assertEquals("POST", login.method)
            assertEquals(
                """{"provider":"basic","username":"ada","password":"secret"}""",
                login.body?.utf8(),
            )
            assertEquals("/api/auth/me", server.takeRequest().url.encodedPath)
            assertEquals("/api/status", server.takeRequest().url.encodedPath)
            assertEquals("0.23.5", registry.activeServer()?.serverVersion)
            assertEquals(
                com.uzairansar.hermex.data.secure.HermesGatewayKind.Webapp,
                registry.activeServer()?.hermesGateway,
            )
            assertEquals(
                "dashboard",
                cookieJar.loadForRequest(server.url("/")).single { it.name == "session" }.value,
            )
            assertTrue(repository.state.value is AuthState.LoggedIn)
        } finally {
            server.close()
        }
    }

    @Test
    fun addDashboardServerThatSignsInAnotherAccountRegistersNothing() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"]}"""))
            server.enqueue(
                json("""{"ok":true}""").newBuilder()
                    .addHeader("Set-Cookie", "session=dashboard; Path=/")
                    .build(),
            )
            server.enqueue(json("""{"provider":"conduit-local-live"}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)

            val error = runCatching {
                repository.addDashboardServer(server.url("/").toString(), "ada", "secret")
            }.exceptionOrNull()

            assertTrue(error is ApiError.InvalidResponse)
            assertTrue(registry.snapshot.value.servers.isEmpty())
            assertTrue(cookieJar.loadForRequest(server.url("/")).isEmpty())
            assertTrue(repository.state.value is AuthState.Unconfigured)
        } finally {
            server.close()
        }
    }

    @Test
    fun addDashboardServerSaysThePasswordWasRejectedOnA401() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"1.0.6"}"""))
            server.enqueue(
                MockResponse.Builder()
                    .code(401)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"detail":"Invalid credentials"}""")
                    .build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)

            val error = runCatching {
                repository.addDashboardServer(server.url("/").toString(), "admin", "wrong")
            }.exceptionOrNull()

            assertTrue("expected the rejected-password copy, got $error", error is ApiError.InvalidResponse)
            assertEquals(
                "The password was rejected. Check the server password and try again.",
                error?.message,
            )
            assertTrue(registry.snapshot.value.servers.isEmpty())
            assertTrue(repository.state.value is AuthState.Unconfigured)
        } finally {
            server.close()
        }
    }

    @Test
    fun addDashboardServerRefusesABrowserOnlyHostWithoutSigningIn() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_required":true,"auth_flows":["native_pkce"]}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val error = runCatching {
                repository.addDashboardServer(server.url("/").toString(), "ada", "secret")
            }.exceptionOrNull()

            assertEquals(SignInCopy.BrowserOnly, error?.message)
            assertEquals(1, server.requestCount)
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun addDashboardServerRefusesAHostOlderThanTheMinimumBeforeSigningIn() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.21.2"}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val error = runCatching {
                repository.addDashboardServer(server.url("/").toString(), "ada", "secret")
            }.exceptionOrNull()

            assertEquals(
                "This Hermes host runs 0.21.2. Hermex needs Hermes 0.21.3 or later. " +
                    "Update Hermes on the host, then try again.",
                error?.message,
            )
            assertEquals(1, server.requestCount)
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun addDashboardServerAsksForItsCredentialsBeforeSigningIn() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5"}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)

            val result = repository.addDashboardServer(server.url("/").toString(), "", "")

            val needsSignIn = result as AddServerResult.NeedsDashboardSignIn
            assertEquals(listOf(SignInMethod.Password), needsSignIn.host.signInMethods)
            assertEquals("0.23.5", needsSignIn.host.version)
            assertEquals(1, server.requestCount)
            assertTrue(registry.snapshot.value.servers.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun runtimeUnauthorizedOnWebuiSetsSessionExpiredAndConfiguringAgainClearsIt() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"))
            val repository = authRepository(registry, secretStore)
            assertFalse(repository.sessionExpired.value)

            repository.handleUnauthorized(server.url("/"), repository.currentAuthGeneration(server.url("/")))

            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertTrue("the Connect screen must say the session expired", repository.sessionExpired.value)

            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"auth_enabled":false,"password_auth_enabled":true}"""))
            repository.configure(server.url("/").toString(), password = "")

            assertTrue(repository.state.value is AuthState.LoggedIn)
            assertFalse("signing in again clears the message", repository.sessionExpired.value)
        } finally {
            server.close()
        }
    }

    @Test
    fun anUnauthorizedOnADashboardDoesNotSignOutNorExpireTheSession() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"), kind = ServerKind.Dashboard)
            val repository = authRepository(registry, secretStore)

            repository.handleUnauthorized(server.url("/"), repository.currentAuthGeneration(server.url("/")))

            assertTrue(repository.state.value is AuthState.LoggedIn)
            assertFalse(repository.sessionExpired.value)
        } finally {
            server.close()
        }
    }

    @Test
    fun signingOutOfAWebuiServerRemovesItsRecordAndReturnsToOnboarding() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"), kind = ServerKind.Webui)
            val cleared = mutableListOf<String>()
            val forgotten = mutableListOf<String>()
            val repository = authRepository(
                registry,
                secretStore,
                clearCachedServer = cleared::add,
                onServerForgotten = forgotten::add,
            )

            repository.logout()

            assertTrue(repository.state.value is AuthState.Unconfigured)
            assertTrue(registry.snapshot.value.servers.isEmpty())
            assertNull(registry.activeServer())
            assertEquals(listOf(server.url("/").toString()), cleared)
            assertEquals(listOf(server.url("/").toString()), forgotten)
        } finally {
            server.close()
        }
    }

    @Test
    fun signingOutOfAHermesDashboardKeepsItsRecordForItsSignInForm() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"ok":true}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"), kind = ServerKind.Dashboard)
            val forgotten = mutableListOf<String>()
            val repository = authRepository(registry, secretStore, onServerForgotten = forgotten::add)

            repository.logout()

            assertTrue(repository.state.value is AuthState.LoggedOut)
            assertEquals(1, registry.snapshot.value.servers.size)
            assertNotNull(registry.activeServer())
            assertTrue(forgotten.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun replacingAWebuiServerSignsInFirstAndKeepsItWhenTheSignInFails() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val cleared = mutableListOf<String>()
            val forgotten = mutableListOf<String>()
            val repository = authRepository(
                registry,
                secretStore,
                cookieJar,
                clearCachedServer = cleared::add,
                onServerForgotten = forgotten::add,
            )
            val url = server.url("/")
            // A saved webui server at the address, with its own identity, headers and cookie.
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(
                json("""{"auth_enabled":false,"password_auth_enabled":true}""").newBuilder()
                    .addHeader("Set-Cookie", "session=webui; Path=/")
                    .build(),
            )
            repository.configure(url.toString(), password = "")
            val webui = requireNotNull(registry.activeServer())
            repository.updateServerIdentity(webui, "Studio Mac", "SM", "#34C759")
            repository.saveCustomHeaders(webui.id, listOf(CustomHeader("X-Webui", "token")))
            cleared.clear()

            // The host now runs the dashboard. The first sign-in is refused: the webui server,
            // its cookie, its headers and its cache stay exactly as they were.
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5"}"""))
            server.enqueue(
                MockResponse.Builder()
                    .code(401)
                    .addHeader("Content-Type", "application/json")
                    .body("""{"error":"invalid_credentials"}""")
                    .build(),
            )
            val refused = runCatching { repository.replaceWebuiServer(url.toString(), "me", "secret") }.exceptionOrNull()
            assertTrue("expected the rejected-password copy, got $refused", refused is ApiError.InvalidResponse)
            assertEquals(
                "The password was rejected. Check the server password and try again.",
                refused?.message,
            )
            assertEquals(listOf(ServerKind.Webui), registry.snapshot.value.servers.map { it.kind })
            assertEquals("Studio Mac", registry.activeServer()?.displayName)
            assertEquals(listOf(CustomHeader("X-Webui", "token")), repository.customHeaders(webui.id))
            assertEquals("webui", cookieJar.loadForRequest(url).single { it.name == "session" }.value)
            assertTrue("a refused sign-in clears no cache", cleared.isEmpty())
            assertTrue("a refused sign-in forgets no server", forgotten.isEmpty())

            // The confirmed Replace signs in once and swaps the servers, keeping the webui's
            // identity while dropping its headers and cookie for the dashboard's session.
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5"}"""))
            server.enqueue(
                json("""{"ok":true,"next":"/"}""").newBuilder()
                    .addHeader("Set-Cookie", "session=dashboard; Path=/")
                    .build(),
            )
            server.enqueue(json("""{"provider":"basic","user_id":"ada"}"""))

            val result = repository.replaceWebuiServer(url.toString(), "me", "secret")

            assertTrue(result is AddServerResult.Added)
            val servers = registry.snapshot.value.servers
            assertEquals(listOf(ServerKind.Dashboard), servers.map { it.kind })
            assertEquals("Studio Mac", servers.single().displayName)
            assertEquals("SM", servers.single().initials)
            assertEquals("#34C759", servers.single().headerLogoColorHex)
            assertEquals("0.23.5", servers.single().serverVersion)
            assertTrue(repository.state.value is AuthState.LoggedIn)
            assertEquals("dashboard", cookieJar.loadForRequest(url).single { it.name == "session" }.value)
            assertTrue("the webui's headers never go to a Hermes server", repository.customHeaders(servers.single().id).isEmpty())
            assertEquals(listOf(url.toString()), cleared)
            assertEquals(listOf(url.toString()), forgotten)
            assertEquals(
                listOf(
                    "/health",
                    "/api/auth/status",
                    "/api/status",
                    "/auth/password-login",
                    "/api/status",
                    "/auth/password-login",
                    "/api/auth/me",
                ),
                (1..7).map { server.takeRequest().url.encodedPath },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun replaceWebuiServerSignsInASavedHermesDashboardAgain() = runBlocking {
        val server = MockWebServer()
        try {
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse = when (request.url.encodedPath) {
                    "/api/status" -> json("""{"auth_required":true,"auth_providers":["basic"],"version":"1.0.6"}""")
                    "/auth/password-login" -> json("""{"ok":true,"next":"/"}""").newBuilder()
                        .addHeader("Set-Cookie", "session=dashboard; Path=/").build()
                    "/api/auth/me" -> json("""{"provider":"basic","user_id":"admin"}""")
                    else -> json("""{}""")
                }
            }
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            registry.activate(server.url("/"), kind = ServerKind.Dashboard)
            val repository = authRepository(registry, secretStore)

            val result = repository.replaceWebuiServer(server.url("/").toString(), "admin", "secret")

            assertTrue("expected the sign-in to run, got $result", result is AddServerResult.Added)
            val paths = (1..server.requestCount).map { server.takeRequest().url.encodedPath }
            assertTrue(paths.contains("/auth/password-login"))
            assertEquals(listOf(ServerKind.Dashboard), registry.snapshot.value.servers.map { it.kind })
        } finally {
            server.close()
        }
    }

    @Test
    fun replaceWebuiServerAsksForItsCredentialsBeforeSigningInOrRemovingTheWebui() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val cookieJar = PersistentCookieJar(secretStore)
            val repository = authRepository(registry, secretStore, cookieJar)
            val url = server.url("/")
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(
                json("""{"auth_enabled":false,"password_auth_enabled":true}""").newBuilder()
                    .addHeader("Set-Cookie", "session=webui; Path=/")
                    .build(),
            )
            repository.configure(url.toString(), password = "")
            server.enqueue(json("""{"auth_required":true,"auth_providers":["basic"],"version":"0.23.5"}"""))

            val result = repository.replaceWebuiServer(url.toString(), "", "")

            assertTrue(result is AddServerResult.NeedsDashboardSignIn)
            assertEquals(listOf(ServerKind.Webui), registry.snapshot.value.servers.map { it.kind })
            assertEquals("webui", cookieJar.loadForRequest(url).single { it.name == "session" }.value)
            val paths = (1..3).map { server.takeRequest().url.encodedPath }
            assertEquals(listOf("/health", "/api/auth/status", "/api/status"), paths)
        } finally {
            server.close()
        }
    }

    @Test
    fun aDashboardUnderAUrlPathIsProbedAndSavedWithItsSessionRelay() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val repository = authRepository(registry, secretStore)
            val status = json(
                """{"auth_required":true,"auth_providers":["basic"],"version":"1.0.6","install_id":"install-1",""" +
                    """"session_relay":{"mode":"gateway","state":"ready"}}""",
            )
            server.enqueue(status)
            val address = server.url("/hermes").toString()

            val host = requireNotNull(repository.probeServer(address))
            assertTrue("the path's /api/status carries session_relay", host.relaysSessions)
            assertEquals("/hermes/api/status", server.takeRequest().url.encodedPath)

            // The add probes the prefixed status again, then signs in under the prefix.
            server.enqueue(status)
            server.enqueue(json("""{"ok":true,"next":"/hermes/"}"""))
            server.enqueue(json("""{"provider":"basic","user_id":"ada"}"""))
            repository.addDashboardServer(address, username = "me", password = "secret")

            val saved = requireNotNull(registry.activeServer())
            assertTrue("the saved server keeps the relay for per-Profile sockets", saved.relaysSessions)
            assertEquals(
                com.uzairansar.hermex.data.secure.HermesGatewayKind.Dashboard,
                saved.hermesGateway,
            )
            assertEquals("http://localhost:${server.port}/hermes", saved.id)
            assertEquals("localhost/hermes", saved.displayName)
            assertEquals("/hermes/api/status", server.takeRequest().url.encodedPath)
            assertEquals("/hermes/auth/password-login", server.takeRequest().url.encodedPath)
            assertEquals("/hermes/api/auth/me", server.takeRequest().url.encodedPath)
        } finally {
            server.close()
        }
    }

    @Test
    fun anAddressWithAPathThatIsNotADashboardNamesThePath() {
        assertEquals(
            "\u2068https://example.com/hermes\u2069 isn't a Hermes dashboard. Check the path.",
            AuthRepository.pathNotDashboardMessage("https://example.com/hermes/sessions/abc"),
        )
        assertNull(AuthRepository.pathNotDashboardMessage("https://example.com"))
        assertNull(AuthRepository.pathNotDashboardMessage("https://example.com/sessions/abc"))
    }

    @Test
    fun refreshServerVersionFillsAMissingReleaseFromHealthWithTheServersHeaders() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok","version":"1.0.6"}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val account = registry.activate(server.url("/"), kind = ServerKind.Dashboard)
            assertNull(account.serverVersion)
            registry.saveCustomHeaders(account.id, listOf(CustomHeader("CF-Access-Client-Id", "id")))
            val repository = authRepository(registry, secretStore)

            val refreshed = repository.refreshServerVersion(account.id)

            assertEquals("1.0.6", refreshed?.serverVersion)
            assertEquals("1.0.6", registry.activeServer()?.serverVersion)
            assertEquals("1.0.6", (repository.state.value as AuthState.LoggedIn).account.serverVersion)
            val request = server.takeRequest()
            assertEquals("/health", request.url.encodedPath)
            assertEquals("id", request.headers["CF-Access-Client-Id"])
        } finally {
            server.close()
        }
    }

    @Test
    fun refreshServerVersionReplacesAStaleReleaseAndKeepsItWhenTheHostOmitsOne() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json("""{"status":"ok","version":"1.0.6"}"""))
            server.enqueue(json("""{"status":"ok"}"""))
            server.enqueue(json("""{"status":"down","version":"9.9.9"}"""))
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val account = registry.activate(
                server.url("/"),
                kind = ServerKind.Dashboard,
                serverVersion = "1.0.5",
            )
            val repository = authRepository(registry, secretStore)

            assertEquals("1.0.6", repository.refreshServerVersion(account.id)?.serverVersion)
            assertEquals("1.0.6", registry.activeServer()?.serverVersion)

            // A host that omits `version`, or reports a non-ok health, leaves the saved release.
            assertNull(repository.refreshServerVersion(account.id))
            assertNull(repository.refreshServerVersion(account.id))
            assertEquals("1.0.6", registry.activeServer()?.serverVersion)
            assertEquals("/health", server.takeRequest().url.encodedPath)
        } finally {
            server.close()
        }
    }

    @Test
    fun refreshServerVersionDoesNothingForAForgottenOrRefusedServer() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(
                MockResponse.Builder().code(503).addHeader("Content-Type", "application/json").body("""{"error":"down"}""").build(),
            )
            val secretStore = InMemorySecretStore()
            val registry = ServerRegistry(secretStore)
            val account = registry.activate(server.url("/"), kind = ServerKind.Dashboard)
            val repository = authRepository(registry, secretStore)

            assertNull(repository.refreshServerVersion("https://gone.example.test/"))
            assertNull(repository.refreshServerVersion(account.id))
            assertNull(registry.activeServer()?.serverVersion)
        } finally {
            server.close()
        }
    }

    private fun authRepository(
        registry: ServerRegistry,
        secretStore: SecretStore,
        cookieJar: PersistentCookieJar = PersistentCookieJar(secretStore),
        clearCachedServer: suspend (String) -> Unit = {},
        logoutTimeoutMillis: Long = AuthRepository.DEFAULT_LOGOUT_TIMEOUT_MILLIS,
        onServerForgotten: (String) -> Unit = {},
    ): AuthRepository {
        val okHttpClient = OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .build()
        return AuthRepository(
            registry = registry,
            clientFactory = { url ->
                HermesApiClient(
                    baseUrl = url,
                    client = okHttpClient,
                    customHeaders = { registry.customHeaders(ServerRegistry.normalizedId(url)) },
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
            clearCachedServer = clearCachedServer,
            onServerForgotten = onServerForgotten,
            logoutTimeoutMillis = logoutTimeoutMillis,
        )
    }

    private fun json(body: String): MockResponse =
        MockResponse.Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()
}

private class InMemorySecretStore : SecretStore {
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

private class AtomicFailingSecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()
    var failNextUpdate = false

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
        if (failNextUpdate) {
            failNextUpdate = false
            error("storage unavailable")
        }
        val updated = transform(values.toMap())
        values.clear()
        values.putAll(updated)
    }
}
