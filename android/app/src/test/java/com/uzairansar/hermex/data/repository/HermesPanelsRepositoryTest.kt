package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.CronCreateRequest
import com.uzairansar.hermex.core.model.CronUpdateRequest
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.settings.HermesHostRpc
import com.uzairansar.hermex.transport.HermesMethod
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #531: Panels on a Hermes dashboard use the host's own endpoints, not hermes-webui's. */
class HermesPanelsRepositoryTest {

    private data class Seen(
        val method: String,
        val path: String,
        val query: String?,
        val profile: String?,
        val queryPath: String?,
        val body: String,
    )

    private class RecordingHostRpc(private val reply: JsonObject) : HermesHostRpc {
        val calls = mutableListOf<Pair<String, JsonObject>>()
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
        queryPath = request.url.queryParameter("path"),
        body = request.body?.utf8().orEmpty(),
    )

    private fun jobJson(id: String, latestStatus: String?, liveExecution: String = "null", state: String = "scheduled"): String =
        """
        {"id":"$id","profile":"research","name":"Digest $id","prompt":"Summarize","skills":[],
         "model":null,"provider":null,"schedule":{"kind":"cron","expr":"0 9 * * *","display":"0 9 * * *"},
         "schedule_display":"0 9 * * *","enabled":true,"state":"$state","deliver":"local",
         "next_run_at":"2026-12-20T09:00:00+01:00","last_run_at":null,"last_status":null,
         "last_error":null,"last_delivery_error":null,
         "latest_execution":${latestStatus?.let { "{\"status\":\"$it\"}" } ?: "null"},
         "live_execution":$liveExecution}
        """.trimIndent()

    @Test
    fun hermesPanelsReadBareArraysFilesAndAnalyticsWithoutWebuiEndpoints() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<Seen>()
        val profileHome = "/Users/a+b/.hermes/profiles/research"
        val notes = "Prefers short PRs\n§\nBuilds in Swift 5"
        val dataUrl = "data:text/markdown;base64," + Base64.getEncoder().encodeToString(notes.toByteArray())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += seen(request)
                return when (request.url.encodedPath) {
                    "/api/profiles/active" -> json("""{"active":"default","current":"research"}""")
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"research","path":"$profileHome/","is_default":false},
                           {"name":"default","path":"/Users/a+b/.hermes","is_default":true}]}""",
                    )
                    "/api/cron/jobs" -> json("[${jobJson("a1", "running")},${jobJson("b2", "completed")}]")
                    "/api/cron/delivery-targets" -> json(
                        """{"targets":[{"id":"local","name":"Local (save only)","home_target_set":true},
                           {"id":"telegram","name":"Telegram","home_target_set":false}]}""",
                    )
                    "/api/skills" -> json(
                        """[{"name":"arxiv","description":"Search papers","category":"research","enabled":true},
                           {"name":"retired","category":"old","enabled":false},
                           {"description":"missing name"}]""",
                    )
                    "/api/config" -> json(
                        """{"memory":{"memory_enabled":true,"user_profile_enabled":true,
                            "memory_char_limit":"3000","user_char_limit":900}}""",
                    )
                    "/api/profiles/research/soul" -> json("""{"content":"Be direct.","exists":true}""")
                    "/api/files/read" -> when (request.url.queryParameter("path")) {
                        "$profileHome/memories/MEMORY.md" -> json("""{"data_url":"$dataUrl","size":${notes.length}}""")
                        else -> json("""{"detail":"File not found"}""", code = 404)
                    }
                    "/api/analytics/usage" -> json(
                        """{"daily":[{"day":"2026-12-19","input_tokens":300,"output_tokens":100,
                             "cache_read_tokens":900,"estimated_cost":1.25,"actual_cost":0,"sessions":4}],
                           "by_model":[],"by_task":[],"period_days":30,
                           "totals":{"total_input":300,"total_output":100,"total_cache_read":900,
                             "total_estimated_cost":1.25,"total_actual_cost":0,"total_sessions":4},
                           "skills":{},"tools":[]}""",
                    )
                    "/api/analytics/models" -> json(
                        """{"models":[{"model":"gpt-5","provider":"openai","input_tokens":300,
                             "output_tokens":100,"cache_read_tokens":900,"estimated_cost":1.25,
                             "sessions":4}],"totals":{},"period_days":30}""",
                    )
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val rpc = RecordingHostRpc(
                HermesJson.parseToJsonElement("""{"days":30,"sessions":4,"messages":37}""").jsonObject,
            )
            val client = HermesApiClient(
                server.url("/"),
                OkHttpClient(),
                isHermesHost = { true },
            )
            val repository = PanelsRepository(client, rpc)

            val crons = repository.crons()
            assertEquals(listOf("a1", "b2"), crons.map { it.jobId })
            assertEquals(listOf("running", "completed"), crons.map { it.latestExecutionStatus })
            assertEquals("Digest a1", crons.first().name)

            val delivery = repository.cronDeliveryOptions()
            assertEquals(listOf("local", "telegram"), delivery.platforms?.map { it.value })
            assertEquals("Local (save only)", delivery.platforms?.first()?.label)

            val skills = repository.skills()
            assertEquals(listOf("arxiv", "retired"), skills.map { it.name })
            assertEquals(listOf(false, true), skills.map { it.disabled })
            assertEquals(listOf(true, false), skills.map { it.enabled })
            assertEquals("Search papers", skills.first().description)

            val memory = repository.memory()
            assertEquals(notes, (memory.memory as kotlinx.serialization.json.JsonPrimitive).content)
            assertEquals("", memory.user)
            assertEquals("Be direct.", memory.soul)

            val insights = repository.insights(30)
            assertEquals(30, insights.periodDays)
            assertEquals(4, insights.totalSessions)
            assertEquals(37, insights.totalMessages)
            assertEquals(300, insights.totalInputTokens)
            assertEquals(100, insights.totalOutputTokens)
            assertEquals(400, insights.totalTokens)
            assertEquals(900, insights.totalCacheReadTokens)
            assertEquals(1.25, insights.totalCost!!, 0.0001)
            assertEquals(75.0, insights.totalCacheHitPercent!!, 0.0001)
            val model = insights.models!!.single()
            assertEquals("gpt-5", model.model)
            assertEquals("openai", model.provider)
            assertEquals(900, model.cacheReadTokens)
            assertEquals(75.0, model.cacheHitPercent!!, 0.0001)
            assertEquals(100, model.sessionShare)
            assertEquals(100, model.tokenShare)
            assertEquals(100, model.costShare)
            val day = insights.dailyTokens!!.first { it.date == "2026-12-19" }
            assertEquals(900, day.cacheReadTokens)
            assertEquals(4, day.sessions)
            assertEquals(1.25, day.cost!!, 0.0001)

            assertEquals(1, rpc.calls.size)
            assertEquals(HermesMethod.InsightsGet, rpc.calls.single().first)
            assertEquals("30", rpc.calls.single().second["days"]?.jsonPrimitive?.content)
            assertEquals("research", rpc.calls.single().second["profile"]?.jsonPrimitive?.content)

            val analyticsReads = seen.filter { it.path.startsWith("/api/analytics/") }
            assertEquals(setOf("/api/analytics/usage", "/api/analytics/models"), analyticsReads.map { it.path }.toSet())
            assertTrue(analyticsReads.all { it.query?.contains("days=30") == true && it.profile == "research" })
            assertTrue(seen.any { it.path == "/api/files/read" && it.queryPath == "$profileHome/memories/MEMORY.md" })
            assertTrue(seen.any { it.path == "/api/files/read" && it.queryPath == "$profileHome/memories/USER.md" })
            assertEquals("research", seen.first { it.path == "/api/config" }.profile)

            val forbidden = setOf(
                "/api/crons",
                "/api/crons/status",
                "/api/crons/delivery-options",
                "/api/sessions",
                "/api/insights",
                "/api/memory",
                "/api/memory/write",
            )
            assertTrue(
                "Webui-only endpoint called on Hermes: ${seen.map { it.path }.filter { it in forbidden }}",
                seen.none { it.path in forbidden },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun hermesCronMutationsUseCronJobsRoutesAndPayloads() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<Seen>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += seen(request)
                val path = request.url.encodedPath
                return when {
                    request.method == "POST" && path == "/api/cron/jobs" -> json(jobJson("new1", "completed"))
                    request.method == "PUT" && path == "/api/cron/jobs/new1" ->
                        json(jobJson("new1", "completed").replace("Digest new1", "Digest"))
                    request.method == "POST" && path == "/api/cron/jobs/new1/pause" ->
                        json(jobJson("new1", "completed", state = "paused"))
                    request.method == "POST" && path == "/api/cron/jobs/new1/resume" -> json(jobJson("new1", "completed"))
                    request.method == "POST" && path == "/api/cron/jobs/new1/trigger" -> json(jobJson("new1", "running"))
                    request.method == "DELETE" && path == "/api/cron/jobs/new1" -> json("""{"ok":true}""")
                    request.method == "POST" && path == "/api/cron/jobs/new1/cancel" ->
                        json("""{"cancelled":true,"detail":"Stopped"}""")
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            )

            val created = repository.createCron(
                CronCreateRequest(
                    prompt = "Summarize",
                    schedule = "0 9 * * *",
                    name = null,
                    deliver = null,
                    skills = listOf("arxiv"),
                    model = "gpt-5",
                    provider = "openai",
                    profile = "research",
                    toastNotifications = true,
                    catchUp = true,
                ),
            )
            assertEquals("new1", created.job?.jobId)
            val createSeen = seen.first { it.path == "/api/cron/jobs" && it.method == "POST" }
            assertEquals("research", createSeen.profile)
            assertEquals(
                HermesJson.parseToJsonElement(
                    """{"schedule":"0 9 * * *","prompt":"Summarize","name":"","deliver":"local",
                        "skills":["arxiv"],"model":"gpt-5","provider":"openai","catch_up":true}""",
                ),
                HermesJson.parseToJsonElement(createSeen.body),
            )

            val updated = repository.updateCron(
                CronUpdateRequest(
                    jobId = "new1",
                    prompt = "Summarize",
                    schedule = "every 30m",
                    name = "Digest",
                    deliver = "local",
                    skills = emptyList(),
                    model = "",
                    provider = "",
                    profile = "research",
                    toastNotifications = false,
                    catchUp = null,
                    sendsCatchUp = true,
                ),
            )
            assertEquals("Digest", updated.job?.name)
            val updateSeen = seen.first { it.path == "/api/cron/jobs/new1" && it.method == "PUT" }
            assertEquals("research", updateSeen.profile)
            val updates = HermesJson.parseToJsonElement(updateSeen.body).jsonObject["updates"]!!.jsonObject
            assertEquals("Summarize", updates["prompt"]?.jsonPrimitive?.content)
            assertEquals("every 30m", updates["schedule"]?.jsonPrimitive?.content)
            assertEquals("Digest", updates["name"]?.jsonPrimitive?.content)
            assertEquals("local", updates["deliver"]?.jsonPrimitive?.content)
            assertEquals(emptyList<Any>(), updates["skills"]?.let { (it as kotlinx.serialization.json.JsonArray).map { e -> e.jsonPrimitive.content } })
            assertEquals("", updates["model"]?.jsonPrimitive?.content)
            assertEquals("", updates["provider"]?.jsonPrimitive?.content)
            assertTrue("catch_up should be sent as null when reset", updates.containsKey("catch_up"))
            assertTrue(updates["catch_up"] is JsonNull)

            assertEquals("paused", repository.pauseCron("new1").job?.state)
            assertEquals("scheduled", repository.resumeCron("new1").job?.state)
            assertEquals("running", repository.runCron("new1").job?.latestExecutionStatus)
            assertTrue(repository.deleteCron("new1").ok == true)
            val cancelled = repository.cancelCron("new1")
            assertTrue(cancelled.cancelled)
            assertEquals("Stopped", cancelled.detail)

            val mutationPaths = seen.map { "${it.method} ${it.path}" }
            assertTrue(mutationPaths.contains("POST /api/cron/jobs"))
            assertTrue(mutationPaths.contains("PUT /api/cron/jobs/new1"))
            assertTrue(mutationPaths.contains("POST /api/cron/jobs/new1/pause"))
            assertTrue(mutationPaths.contains("POST /api/cron/jobs/new1/resume"))
            assertTrue(mutationPaths.contains("POST /api/cron/jobs/new1/trigger"))
            assertTrue(mutationPaths.contains("DELETE /api/cron/jobs/new1"))
            assertTrue(mutationPaths.contains("POST /api/cron/jobs/new1/cancel"))
            assertTrue(seen.none { it.path.startsWith("/api/crons") })
        } finally {
            server.close()
        }
    }

    @Test
    fun hermesMemoryWritesFilesAndSoulThroughHostRoutes() = runBlocking {
        val server = MockWebServer()
        val seen = CopyOnWriteArrayList<Seen>()
        val profileHome = "/Users/a+b/.hermes/profiles/research"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += seen(request)
                return when {
                    request.url.encodedPath == "/api/profiles/active" ->
                        json("""{"active":"default","current":"research"}""")
                    request.url.encodedPath == "/api/profiles" -> json(
                        """{"profiles":[{"name":"research","path":"$profileHome/","is_default":false}]}""",
                    )
                    request.method == "POST" && request.url.encodedPath == "/api/files/upload" -> json("""{"ok":true}""")
                    request.method == "PUT" && request.url.encodedPath == "/api/profiles/research/soul" -> json("""{"ok":true}""")
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val repository = PanelsRepository(
                HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            )

            val saved = repository.writeMemory("memory", "Prefers short PRs\n§\nNew entry")
            assertTrue(saved.ok == true)
            val upload = seen.first { it.path == "/api/files/upload" }
            val uploadBody = HermesJson.parseToJsonElement(upload.body).jsonObject
            assertEquals("$profileHome/memories/MEMORY.md", uploadBody["path"]?.jsonPrimitive?.content)
            assertEquals("true", uploadBody["overwrite"]?.jsonPrimitive?.content)
            val dataUrl = uploadBody["data_url"]!!.jsonPrimitive.content
            val encoded = dataUrl.substringAfter(",")
            assertEquals("Prefers short PRs\n§\nNew entry", String(Base64.getDecoder().decode(encoded)))

            repository.writeMemory("user", "Uses Kotlin")
            val userUpload = seen.last { it.path == "/api/files/upload" }
            assertEquals(
                "$profileHome/memories/USER.md",
                HermesJson.parseToJsonElement(userUpload.body).jsonObject["path"]?.jsonPrimitive?.content,
            )

            repository.writeMemory("soul", "Be direct.")
            val soulPut = seen.first { it.path == "/api/profiles/research/soul" && it.method == "PUT" }
            assertEquals("Be direct.", HermesJson.parseToJsonElement(soulPut.body).jsonObject["content"]?.jsonPrimitive?.content)
            assertTrue(seen.none { it.path == "/api/memory/write" })
        } finally {
            server.close()
        }
    }

    @Test
    fun webuiHostKeepsItsLegacyPanelsEndpoints() = runBlocking {
        val server = MockWebServer()
        val paths = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return when (request.url.encodedPath) {
                    "/api/crons" -> json("""{"crons":[{"job_id":"w1","name":"Web"}]}""")
                    "/api/skills" -> json("""{"skills":[{"name":"web-skill","disabled":false}]}""")
                    "/api/insights" -> json(
                        """{"period_days":7,"total_sessions":2,"total_messages":5,
                            "total_input_tokens":10,"total_output_tokens":20,"total_tokens":30}""",
                    )
                    else -> json("""{"detail":"not found"}""", code = 404)
                }
            }
        }
        server.start()
        try {
            val repository = PanelsRepository(HermesApiClient(server.url("/"), OkHttpClient()))
            assertFalse(repository.isHermesHost)
            assertEquals(listOf("w1"), repository.crons().map { it.jobId })
            assertEquals(listOf("web-skill"), repository.skills().map { it.name })
            assertEquals(2, repository.insights(7).totalSessions)
            assertTrue(paths.contains("/api/crons"))
            assertTrue(paths.contains("/api/skills"))
            assertTrue(paths.contains("/api/insights"))
            assertTrue(paths.none { it.startsWith("/api/cron/") || it.startsWith("/api/analytics/") })
        } finally {
            server.close()
        }
    }
}
