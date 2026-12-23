package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.HermesUpdateCheck
import com.uzairansar.hermex.core.model.HermesUpdateOffer
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.settings.HermesHostRpc
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.ui.settings.ForcedUpdateCheckOutcome
import com.uzairansar.hermex.ui.settings.forcedCheckOutcome
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #533: Hermes host Settings reads host endpoints, never webui's 404 routes. */
class HermesSettingsHostEndpointsTest {

    private data class Seen(
        val method: String,
        val path: String,
        val query: String?,
        val profile: String?,
        val body: String,
    )

    private class RecordingHostRpc(private val reply: JsonObject) : HermesHostRpc {
        val calls = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        override suspend fun call(method: String, params: JsonObject, timeoutMillis: Long): JsonObject {
            calls += method to params
            return reply
        }
    }

    private fun json(body: String, code: Int = 200): MockResponse =
        MockResponse.Builder()
            .code(code)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    private fun seen(request: RecordedRequest) = Seen(
        method = request.method,
        path = request.url.encodedPath,
        query = request.url.query,
        profile = request.url.queryParameter("profile"),
        body = request.body?.utf8().orEmpty(),
    )

    private val modelOptionsPayload = HermesJson.parseToJsonElement(
        """
        {
          "model": "gpt-5.5",
          "provider": "openrouter",
          "providers": [
            {
              "slug": "openrouter",
              "name": "OpenRouter",
              "authenticated": true,
              "total_models": 3,
              "models": ["gpt-5.5", "claude-sonnet", "retired-model"],
              "unavailable_models": ["retired-model"]
            },
            {
              "slug": "nous",
              "name": "Nous Portal",
              "authenticated": false,
              "models": ["hermes-4"]
            }
          ]
        }
        """.trimIndent(),
    ) as JsonObject

    @Test
    fun hermesSettingsLoadConfigAndModelOptionsWithoutWebuiRoutes() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<Seen>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += seen(request)
                return when (request.url.encodedPath) {
                    "/api/profiles/active" -> json("""{"current":"research","active":"default"}""")
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"research","is_default":true}],"active":"research"}""",
                    )
                    "/api/config" -> json(
                        """{"model":"ox-alpha-free","provider":"opencode-go",
                            "show_cli_sessions":false,"show_claude_code_sessions":true,
                            "memory":{"memory_enabled":true}}""",
                    )
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val rpc = RecordingHostRpc(modelOptionsPayload)
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
                rpc,
            )

            val settings = repository.settings()
            assertEquals("ox-alpha-free", settings.defaultModel)
            assertEquals("opencode-go", settings.defaultModelProvider)
            assertEquals(false, settings.showCliSessions)
            assertEquals(true, settings.showClaudeCodeSessions)
            assertEquals("research", seen.single { it.path == "/api/config" }.profile)

            val catalog = repository.models()
            assertEquals("openrouter", catalog.activeProvider)
            assertEquals("gpt-5.5", catalog.defaultModel)
            assertEquals(
                listOf("gpt-5.5", "claude-sonnet"),
                catalog.models?.map { it.id },
            )
            assertEquals(listOf("openrouter", "openrouter"), catalog.models?.map { it.provider })

            val providers = repository.providers()
            assertEquals("openrouter", providers.activeProvider)
            assertEquals(listOf("openrouter", "nous"), providers.providers?.map { it.id })
            val openrouter = providers.providers!!.first()
            assertEquals("OpenRouter", openrouter.displayName)
            assertEquals(true, openrouter.hasKey)
            assertEquals(3, openrouter.modelsTotal)
            assertEquals(listOf("gpt-5.5", "claude-sonnet"), openrouter.models?.map { it.id })
            val nous = providers.providers!!.last()
            assertEquals(false, nous.hasKey)

            val profiles = repository.profiles()
            assertEquals("research", profiles.active)

            // The webui update check is not sent on a Hermes host.
            assertNull(repository.updatesCheck().webui)
            assertTrue(seen.none { it.path.startsWith("/api/updates") })

            // Every provider/model read travelled the host socket's model.options.
            val rpcCalls = rpc.calls.toList()
            assertEquals(2, rpcCalls.size) // models() and providers(), no REST fallback
            assertTrue(rpcCalls.all { it.first == HermesMethod.ModelOptions })
            assertTrue(rpcCalls.all { it.second["profile"]?.jsonPrimitive?.content == "research" })

            val paths = seen.map { it.path }
            assertTrue(paths.contains("/api/config"))
            listOf("/api/settings", "/api/providers", "/api/models", "/api/models/live").forEach { forbidden ->
                assertFalse("Hermes Settings called webui-only $forbidden", paths.contains(forbidden))
            }
            assertTrue(paths.none { it.startsWith("/api/updates") })
        } finally {
            server.close()
        }
    }

    @Test
    fun hermesUpdateReadsAndApplyUseHermesRoutesNeverWebuiUpdates() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<Seen>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += seen(request)
                return when (request.url.encodedPath) {
                    "/api/profiles/active" -> json("""{"current":"research"}""")
                    "/api/hermes/update/check" -> json(
                        """{"install_method":"git","current_version":"1.0.6","behind":3,
                            "update_available":true,"can_apply":true,"update_command":"hermes update"}""",
                    )
                    "/api/hermes/update" -> json("""{"ok":true,"pid":4242}""")
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            )

            val check = repository.updatesCheckForced()
            assertEquals(3, check.webui?.behind)
            val checkSeen = seen.first { it.path == "/api/hermes/update/check" }
            assertEquals("GET", checkSeen.method)
            assertEquals("force=true", checkSeen.query)

            val applied = repository.applyUpdate("webui")
            assertEquals(true, applied.ok)
            assertEquals("hermes", applied.target)
            val startSeen = seen.first { it.path == "/api/hermes/update" }
            assertEquals("POST", startSeen.method)

            assertTrue(seen.none { it.path.startsWith("/api/updates") })
        } finally {
            server.close()
        }
    }

    @Test
    fun webuiSettingsStillUseLegacyEndpoints() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<Seen>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += seen(request)
                return when (request.url.encodedPath) {
                    "/api/settings" -> json("""{"show_cli_sessions":true,"webui_version":"2.0.0"}""")
                    "/api/providers" -> json("""{"providers":[{"id":"openrouter"}],"active_provider":"openrouter"}""")
                    "/api/models" -> json("""{"models":[{"id":"web-model","provider":"openrouter"}]}""")
                    "/api/updates/check" -> json("""{"webui":{"name":"webui","behind":0}}""")
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { false }),
            )
            assertEquals(true, repository.settings().showCliSessions)
            assertEquals("openrouter", repository.providers().activeProvider)
            assertEquals("web-model", repository.models().models?.single()?.id)
            assertEquals(0, repository.updatesCheck().webui?.behind)
            val paths = seen.map { it.path }
            assertTrue(paths.containsAll(listOf("/api/settings", "/api/providers", "/api/models", "/api/updates/check")))
            assertTrue(paths.none { it.startsWith("/api/hermes/") || it == "/api/config" })
        } finally {
            server.close()
        }
    }

    @Test
    fun hermesUpdateCheckMapsToForcedOutcomes() {
        val check = HermesUpdateCheck(
            installMethod = "git",
            currentVersion = "1.0.6",
            behind = 3,
            updateAvailable = true,
            canApply = true,
            updateCommand = null,
            message = null,
            offer = HermesUpdateOffer.Update,
        )
        assertEquals(ForcedUpdateCheckOutcome.UpdateAvailable(3), check.forcedCheckOutcome())
        assertEquals(
            ForcedUpdateCheckOutcome.UpToDate,
            check.copy(behind = 0, updateAvailable = false, offer = HermesUpdateOffer.Nothing).forcedCheckOutcome(),
        )
        // #564: an unknown count (null or the host's -1 sentinel) never becomes 1.
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(null),
            check.copy(behind = null, offer = HermesUpdateOffer.MoveBack).forcedCheckOutcome(),
        )
        assertEquals(
            ForcedUpdateCheckOutcome.UpdateAvailable(null),
            check.copy(behind = -1).forcedCheckOutcome(),
        )
    }

    @Test
    fun hermesUpdateCheckMappingKeepsUnknownCountUncoerced() {
        val check = HermesUpdateCheck(
            installMethod = "git",
            currentVersion = "1.0.6",
            behind = -1,
            updateAvailable = true,
            canApply = true,
            updateCommand = "hermes update",
            message = null,
            offer = HermesUpdateOffer.Update,
        )
        val mapped = hermesUpdateCheckResponse(check)
        assertEquals(-1, mapped.webui?.behind)
        assertEquals(true, mapped.webui?.updateAvailable)
        assertEquals(ForcedUpdateCheckOutcome.UpdateAvailable(null), mapped.forcedCheckOutcome())

        val unknown = hermesUpdateCheckResponse(check.copy(behind = null))
        assertNull(unknown.webui?.behind)
        assertEquals(ForcedUpdateCheckOutcome.UpdateAvailable(null), unknown.forcedCheckOutcome())

        val known = hermesUpdateCheckResponse(check.copy(behind = 2))
        assertEquals(2, known.webui?.behind)
        assertEquals(ForcedUpdateCheckOutcome.UpdateAvailable(2), known.forcedCheckOutcome())

        val current = hermesUpdateCheckResponse(
            check.copy(behind = 0, updateAvailable = false, offer = HermesUpdateOffer.Nothing),
        )
        assertEquals(0, current.webui?.behind)
        assertEquals(ForcedUpdateCheckOutcome.UpToDate, current.forcedCheckOutcome())
    }
}
