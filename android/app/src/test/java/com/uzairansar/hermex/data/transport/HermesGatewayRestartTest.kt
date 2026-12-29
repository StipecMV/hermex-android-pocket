package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.PersistentCookieJar
import com.uzairansar.hermex.data.repository.AuthRepository
import com.uzairansar.hermex.data.secure.SecretStore
import com.uzairansar.hermex.data.secure.ServerRegistry
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `HermesGatewayTests.testAHostThatStartsRelayingAfterARestartGivesEachProfileItsOwnSocketOnReconnect`
 * (#1931): a host restart that changes its public `/api/status` socket shape must be re-detected
 * after the gateway socket drops, so each Profile reconnects on the socket routing of the new
 * shape instead of holding the old process-wide `session_relay` answer until relaunch.
 */
class HermesGatewayRestartTest {

    @Test
    fun aHostThatStartsRelayingAfterARestartGivesEachProfileItsOwnSocketOnReconnect() {
        val fixture = HostFixture()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            fixture.signInDashboard()
            val (personal, work) = fixture.openTwoProfiles(scope)

            assertEquals("no Profile query on a shared-socket host", 2, fixture.socketProfiles.size)
            assertTrue(fixture.socketProfiles.all { it == null })
            assertEquals("sign-in read the public status once", 1, fixture.statusReads.get())
            assertEquals("one password sign-in", 1, fixture.logins.get())
            assertFalse(fixture.registry.activeServer()!!.relaysSessions)

            // The host restarts relaying sessions on the same auth secret: the existing sockets
            // drop, and the next attempt must re-read public /api/status and sign in again.
            fixture.relays = true
            fixture.closeLiveSockets()

            fixture.awaitUntil("both Profiles reconnect on the relayed host") {
                fixture.socketProfiles.size >= 4 &&
                    personal.state.value is HostSessionState.Attached &&
                    work.state.value is HostSessionState.Attached
            }

            assertEquals(
                "each Profile must reconnect with its own ?profile= socket",
                setOf("personal", "work"),
                fixture.socketProfiles.drop(2).toSet(),
            )
            // The saved relay answer is written back by the re-read's own coroutine, so it
            // follows the reconnected sockets rather than landing before them: await it.
            fixture.awaitUntil("the saved relay answer follows the restart") {
                fixture.registry.activeServer()?.relaysSessions == true
            }
            assertEquals("one shape re-read after the drop", 2, fixture.statusReads.get())
            assertEquals("the changed shape signs in again", 2, fixture.logins.get())

            personal.close()
            work.close()
        } finally {
            scope.cancel()
            fixture.close()
        }
    }

    @Test
    fun anUnchangedSocketShapeKeepsTheSignIn() {
        val fixture = HostFixture()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            fixture.signInDashboard()
            val (personal, work) = fixture.openTwoProfiles(scope)

            fixture.closeLiveSockets()
            fixture.awaitUntil("both Profiles reconnect after a plain drop") {
                fixture.socketProfiles.size >= 4 &&
                    personal.state.value is HostSessionState.Attached &&
                    work.state.value is HostSessionState.Attached
            }

            assertEquals("the shape was re-read once", 2, fixture.statusReads.get())
            assertEquals("an unchanged shape keeps the sign-in", 1, fixture.logins.get())
            assertTrue(
                "the shared-socket route stays in place",
                fixture.socketProfiles.drop(2).all { it == null },
            )
            assertFalse(fixture.registry.activeServer()!!.relaysSessions)

            personal.close()
            work.close()
        } finally {
            scope.cancel()
            fixture.close()
        }
    }

    @Test
    fun aFailedShapeReadFailsTheAttemptAndTheNextCheckRetries() {
        val fixture = HostFixture()
        try {
            fixture.signInDashboard()
            val client = fixture.apiClient()
            fixture.authRepository.noteSocketDropped(fixture.baseUrl)

            fixture.statusFailure = true
            val failed = runBlocking { runCatching { fixture.authRepository.hostSocketRelays(client, fixture.baseUrl) } }
            assertNotNull("a failed status read must fail the socket check", failed.exceptionOrNull())
            assertEquals(2, fixture.statusReads.get())
            assertEquals("a failed re-check must not sign in again", 1, fixture.logins.get())
            assertFalse(fixture.registry.activeServer()!!.relaysSessions)

            fixture.statusFailure = false
            fixture.relays = true
            val relays = runBlocking { fixture.authRepository.hostSocketRelays(client, fixture.baseUrl) }
            assertTrue("the retried check picks up the new relay", relays)
            assertEquals("the retry reads status again", 3, fixture.statusReads.get())
            assertEquals("the changed shape signs in once", 2, fixture.logins.get())
            assertTrue(fixture.registry.activeServer()!!.relaysSessions)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun aPublicInstallIdChangeSignsInAgainEvenWhenTheRelayIsUnchanged() {
        val fixture = HostFixture()
        try {
            fixture.signInDashboard()
            val client = fixture.apiClient()
            fixture.authRepository.noteSocketDropped(fixture.baseUrl)

            fixture.namesInstall = false
            val relays = runBlocking { fixture.authRepository.hostSocketRelays(client, fixture.baseUrl) }

            assertFalse("the relay answer itself did not change", relays)
            assertEquals("the public install_id change signs in again", 2, fixture.logins.get())
            assertEquals(
                "one re-check read plus the signed-in Webapp answer",
                3,
                fixture.statusReads.get(),
            )
        } finally {
            fixture.close()
        }
    }

    private class HostFixture : Closeable {
        val server = MockWebServer()
        val secretStore = MemoryStore()
        val registry = ServerRegistry(secretStore)
        val cookieJar = PersistentCookieJar(secretStore)
        val okHttpClient = OkHttpClient.Builder().cookieJar(cookieJar).build()
        lateinit var authRepository: AuthRepository
        val baseUrl: HttpUrl
            get() = server.url("/")

        @Volatile var relays = false
        @Volatile var namesInstall = true
        @Volatile var statusFailure = false
        val statusReads = AtomicInteger()
        val logins = AtomicInteger()
        val dropNotes = AtomicInteger()
        val tickets = AtomicInteger()
        val socketProfiles = CopyOnWriteArrayList<String?>()
        private val sockets = CopyOnWriteArrayList<WebSocket>()

        /**
         * Holds the reconnect policy's retry until every socket a [closeLiveSockets] call closed
         * has reported its drop. The app's real backoff leaves time for a whole host restart's
         * sockets to drop before any recheck starts; with a zero delay here the first profile
         * could finish its strict recheck before the second drop was even noted, which is a
         * separate drop that legitimately re-reads.
         */
        @Volatile private var reconnectGate: CompletableDeferred<Unit>? = null

        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when (request.url.encodedPath) {
                        "/api/status" -> status()
                        "/auth/password-login" -> passwordLogin()
                        "/api/auth/me" -> json("""{"provider":"basic","user_id":"ada"}""")
                        "/api/webapp/socket-ticket" -> MockResponse.Builder().code(404).build()
                        "/api/auth/ws-ticket" -> {
                            val ticket = tickets.incrementAndGet()
                            json("""{"ticket":"ticket-$ticket"}""")
                        }
                        "/api/ws" -> socketUpgrade(request)
                        else -> MockResponse.Builder().code(404).build()
                    }
            }
            server.start()
            authRepository = AuthRepository(
                registry = registry,
                clientFactory = { url -> apiClient(url) },
                probeClientFactory = { url, headers ->
                    HermesApiClient(baseUrl = url, client = okHttpClient, customHeaders = { headers })
                },
                cookieJar = cookieJar,
            )
        }

        fun apiClient(url: HttpUrl = baseUrl): HermesApiClient =
            HermesApiClient(
                baseUrl = url,
                client = okHttpClient,
                credentialProvider = { authRepository.credentialFor(url) },
                isHermesHost = { true },
            )

        fun signInDashboard() {
            runBlocking {
                authRepository.addDashboardServer(
                    serverUrlString = baseUrl.toString(),
                    username = "me",
                    password = "secret",
                )
            }
        }

        fun openTwoProfiles(scope: CoroutineScope): Pair<HostChatSession, HostChatSession> {
            val routes = HermesHostSocketRoutes(registry, authRepository, okHttpClient, scope)
            val drop: () -> Unit = {
                authRepository.noteSocketDropped(baseUrl)
                dropNotes.incrementAndGet()
            }
            val personalTransport = routes.profileScoped(apiClient(), baseUrl)
            val workTransport = routes.profileScoped(apiClient(), baseUrl)
            val retryDelay: suspend (Long) -> Unit = { reconnectGate?.await() }
            val personal = HostChatSession(personalTransport, scope, retryDelay = retryDelay, onSocketDropped = drop)
            val work = HostChatSession(workTransport, scope, retryDelay = retryDelay, onSocketDropped = drop)
            scope.launch { personal.open("session-1", "personal") }
            scope.launch { work.open("session-2", "work") }
            awaitUntil("both Profiles attach their first socket") {
                socketProfiles.size == 2 &&
                    personal.state.value is HostSessionState.Attached &&
                    work.state.value is HostSessionState.Attached
            }
            return personal to work
        }

        fun closeLiveSockets() {
            val live = sockets.toList()
            val reported = dropNotes.get()
            val gate = CompletableDeferred<Unit>()
            reconnectGate = gate
            live.forEach { runCatching { it.close(1000, "host restart") } }
            awaitUntil("every closed Profile socket reported its drop") {
                dropNotes.get() >= reported + live.size
            }
            gate.complete(Unit)
        }

        fun awaitUntil(description: String, timeoutMillis: Long = 10_000, condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (System.currentTimeMillis() < deadline) {
                if (condition()) return
                Thread.sleep(20)
            }
            if (!condition()) throw AssertionError("Timed out waiting for: $description")
        }

        private fun status(): MockResponse {
            statusReads.incrementAndGet()
            if (statusFailure) return json("""{"error":"unavailable"}""", code = 500)
            val fields = mutableListOf(
                "\"auth_required\":true",
                "\"auth_providers\":[\"basic\"]",
                "\"version\":\"1.0.6\"",
            )
            if (namesInstall) fields += "\"install_id\":\"install-1\""
            if (relays) fields += "\"session_relay\":{\"mode\":\"gateway\",\"state\":\"ready\"}"
            return json("{" + fields.joinToString(",") + "}")
        }

        private fun passwordLogin(): MockResponse {
            val login = logins.incrementAndGet()
            return MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "session=dashboard-$login; Path=/")
                .body("""{"ok":true,"next":"/"}""")
                .build()
        }

        private fun socketUpgrade(request: RecordedRequest): MockResponse {
            val profile = request.url.queryParameter("profile")
            socketProfiles += profile
            return MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            sockets += webSocket
                            webSocket.send(READY_FRAME)
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            sockets.remove(webSocket)
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            sockets.remove(webSocket)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val id = Regex("\"id\":(\\d+)").find(text)?.groupValues?.get(1) ?: return
                            when {
                                text.contains("\"method\":\"client.capabilities\"") ->
                                    webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":{}}""")

                                text.contains("\"method\":\"session.resume\"") -> {
                                    val sessionId = Regex("\"session_id\":\"([^\"]+)\"")
                                        .find(text)?.groupValues?.get(1) ?: "session-1"
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","id":$id,"result":{"session_id":"$sessionId","subscription_id":"sub-$id"}}""",
                                    )
                                }
                            }
                        }
                    },
                )
                .build()
        }

        private fun json(body: String, code: Int = 200): MockResponse =
            MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build()

        override fun close() {
            runCatching { server.close() }
        }

        private companion object {
            const val READY_FRAME =
                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"replay_epoch":"e-1","session_authority":true}}}"""
        }
    }

    private class MemoryStore : SecretStore {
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
}
