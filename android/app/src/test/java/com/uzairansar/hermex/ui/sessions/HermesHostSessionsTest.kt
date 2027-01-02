package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.core.model.SessionSummary
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.MainPageDisplaySettings
import com.uzairansar.hermex.data.preferences.SessionListSettingsStore
import com.uzairansar.hermex.data.preferences.SessionRowDisplaySettings
import com.uzairansar.hermex.data.repository.HermesLiveStatus
import com.uzairansar.hermex.data.repository.HermesSessionActivity
import com.uzairansar.hermex.data.repository.HermesSessionActivityResult
import com.uzairansar.hermex.data.repository.PanelsRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.repository.SessionRepository
import com.uzairansar.hermex.data.transport.HermesSessionWriteReply
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.transport.HermesHostCallFailure
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.ui.bots.BotHistoryHit
import com.uzairansar.hermex.ui.bots.BotHistoryMessage
import com.uzairansar.hermex.ui.bots.BotHistorySearcher
import com.uzairansar.hermex.ui.bots.BotHistorySnapshot
import com.uzairansar.hermex.ui.bots.BotRosterRoomLayoutFlags
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A Hermes host (dashboard/webapp) session list: Profile scope stays on the client (iOS
 * `selectHermesProfile` / `showAllHermesProfiles`), and `createSession` / rename / delete /
 * branch travel over the `/api/ws` wire rather than hermes-webui's missing REST routes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesHostSessionsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private lateinit var server: MockWebServer
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val settings = FakeSessionListSettings()
    private val dao = RecordingCacheDao()
    private val baseUrl get() = server.url("/").toString()

    /** What the host holds pinned, by key: a PATCH writes it, the listing reads it. */
    private val hostPins = ConcurrentHashMap<String, Boolean>()

    /** The rows `/api/sessions` lists for the pin tests, or null for none. */
    private var listedRows: (() -> String)? = null

    private var sessionsBody = """{"sessions":[]}"""

    /** The roster `/api/profiles` answers, or null for the default two Profiles. */
    private var profilesBody: String? = null

    /** The `/api/sessions/search` answer for the Bots message search test. */
    private var searchBody: String? = null

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath
                if (request.method == "PATCH" && path.startsWith("/api/sessions/")) {
                    val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
                    val key = path.removePrefix("/api/sessions/")
                    body["pinned"]?.jsonPrimitive?.booleanOrNull?.let { hostPins[key] = it }
                    return json("""{"ok":true,"id":"$key"}""")
                }
                return when (path) {
                    "/api/profiles" -> json(
                        profilesBody
                            ?: """{"profiles":[{"name":"default","is_default":true,"is_active":true},{"name":"personal","display_name":"Personal"}],"active":"default"}""",
                    )
                    "/api/sessions/search" -> json(searchBody ?: """{"results":[]}""")
                    "/api/sessions" -> if (request.url.queryParameter("sources") == "cron") {
                        json("""{"sessions":[]}""")
                    } else {
                        json(listedRows?.invoke() ?: sessionsBody)
                    }
                    "/api/projects" -> json("""{"projects":[]}""")
                    "/api/profile/switch" -> json("""{"active":"personal"}""")
                    "/api/session/new" -> json("""{"session":{"session_id":"webui-1"}}""")
                    "/api/session/pin" -> {
                        val body = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
                        json("""{"ok":true,"session_id":"${body["session_id"]?.jsonPrimitive?.contentOrNull.orEmpty()}"}""")
                    }
                    else -> json("{}")
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun hermesHostSwitchProfileStaysLocalAndReloadsTheChosenProfile() = runTest {
        val wire = FakeSessionWriteWire { error("no write expected") }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.activeProfileName == "default" }

        viewModel.switchProfile(ProfileSummary(name = "personal", displayName = "Personal"))

        awaitUntil {
            viewModel.state.value.activeProfileName == "personal" &&
                requests.any {
                    it.url.encodedPath == "/api/sessions" && it.url.queryParameter("profile") == "personal"
                }
        }
        val state = viewModel.state.value
        assertEquals("personal", state.activeProfileName)
        assertFalse(state.showsAllProfiles)
        assertEquals("Profile set to Personal.", state.notice)
        assertEquals("personal", settings.selectedProfile.value)
        assertFalse(requests.any { it.url.encodedPath == "/api/profile/switch" })
        assertTrue(wire.requests.isEmpty())
    }

    @Test
    fun hermesHostCreateSessionWritesSessionCreateAndOpensTheStoredId() = runTest {
        val wire = FakeSessionWriteWire {
            HermesSessionWriteReply.Answered(
                buildJsonObject {
                    put("session_id", "rt-1")
                    put("stored_session_id", "key-1")
                },
            )
        }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.activeProfileName == "default" }

        viewModel.createSession()

        awaitUntil { wire.requests.isNotEmpty() && viewModel.state.value.notice == "Session created." }
        val sent = wire.requests.single()
        assertEquals("session.create", sent.method)
        assertEquals("default", sent.params["profile"]?.jsonPrimitive?.contentOrNull)
        val event = withTimeout(1_000) { viewModel.events.first() }
        assertEquals(SessionListEvent.OpenSession("key-1", SessionOpenDestination.Chat, profile = "default"), event)
        assertFalse(requests.any { it.url.encodedPath == "/api/session/new" })
    }

    @Test
    fun hermesHostNewChatUsesTheHostActiveProfileNotTheDefaultRow() = runTest {
        // hermes-agent 1.0.6 /api/profiles marks only `is_default` (no active / is_active);
        // /api/profiles/active names the profile the dashboard is scoped to (#552).
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.url.encodedPath) {
                    "/api/profiles" -> json(
                        """{"profiles":[{"name":"default","is_default":true,"model":"deepseek-v4.1-flash","provider":"opencode-go"},{"name":"personal","display_name":"Personal","model":"personal-go","provider":"opencode-go"}]}""",
                    )
                    "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                    "/api/sessions" -> json("""{"sessions":[]}""")
                    "/api/projects" -> json("""{"projects":[]}""")
                    else -> json("{}")
                }
            }
        }
        val wire = FakeSessionWriteWire {
            HermesSessionWriteReply.Answered(
                buildJsonObject {
                    put("session_id", "rt-1")
                    put("stored_session_id", "key-1")
                },
            )
        }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.activeProfileName == "personal" }

        viewModel.createSession()

        awaitUntil { wire.requests.isNotEmpty() && viewModel.state.value.notice == "Session created." }
        val sent = wire.requests.single()
        assertEquals("session.create", sent.method)
        assertEquals("personal", sent.params["profile"]?.jsonPrimitive?.contentOrNull)
        assertFalse(requests.any { it.url.encodedPath == "/api/session/new" })
    }

    @Test
    fun webuiHostKeepsRestCreateAndProfileSwitch() = runTest {
        val wire = FakeSessionWriteWire { error("no wire expected on a webui") }
        val viewModel = viewModel(isHermesHost = false, wire = wire)

        viewModel.createSession()
        awaitUntil { requests.any { it.url.encodedPath == "/api/session/new" } }
        awaitUntil { viewModel.state.value.notice == "Session created." }
        assertTrue(wire.requests.isEmpty())

        viewModel.switchProfile(ProfileSummary(name = "personal"))
        awaitUntil { requests.any { it.url.encodedPath == "/api/profile/switch" } }
        assertTrue(wire.requests.isEmpty())
    }

    @Test
    fun showAllHermesProfilesReadsEveryListedProfile() = runTest {
        val wire = FakeSessionWriteWire { error("no write expected") }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.activeProfileName == "default" }

        viewModel.showAllHermesProfiles()

        awaitUntil {
            viewModel.state.value.showsAllProfiles &&
                requests.any { request ->
                    request.url.encodedPath == "/api/sessions" &&
                        request.url.queryParameter("profile") == "personal"
                }
        }
        val profilesRead = requests
            .filter { it.url.encodedPath == "/api/sessions" && it.url.queryParameter("sources") == null }
            .mapNotNull { it.url.queryParameter("profile") }
            .toSet()
        assertTrue(profilesRead.containsAll(setOf("default", "personal")))
        assertTrue(settings.showsAll.value)
    }

    @Test
    fun hermesHostRenameAndDeleteGoOverTheSocket() = runTest {
        val wire = FakeSessionWriteWire {
            HermesSessionWriteReply.Answered(buildJsonObject {})
        }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.activeProfileName == "default" }
        val session = SessionSummary(sessionId = "key-1", title = "Old title")

        viewModel.requestRename(session)
        viewModel.updateRenameDraft("New title")
        viewModel.confirmRename()

        awaitUntil { wire.requests.any { it.method == "session.title" } }
        val rename = wire.requests.first { it.method == "session.title" }
        assertEquals("key-1", rename.params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("New title", rename.params["title"]?.jsonPrimitive?.contentOrNull)
        awaitUntil { viewModel.state.value.notice == "Session renamed." }
        assertTrue(wire.requests.none { it.method == "session.create" })

        viewModel.requestDelete(session)
        viewModel.confirmDelete()

        awaitUntil { wire.requests.any { it.method == "session.delete" } }
        val delete = wire.requests.first { it.method == "session.delete" }
        assertEquals("key-1", delete.params["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals("default", delete.params["profile"]?.jsonPrimitive?.contentOrNull)
        awaitUntil { viewModel.state.value.notice == "Session deleted." }
    }

    @Test
    fun hermesHostPinPatchesTheRowUnderItsProfileAndUnpinReversesIt() = runTest {
        val wire = FakeSessionWriteWire { error("no write expected") }
        listedRows = {
            """{"sessions":[""" +
                """{"id":"key-1","title":"Older chat","profile":"default","last_active":100.0,"message_count":3,"pinned":${hostPins["key-1"] == true},"runtime_revision":5,"runtime_generation":1},""" +
                """{"id":"key-2","title":"Newer chat","profile":"default","last_active":200.0,"message_count":2,"pinned":false,"runtime_revision":2}""" +
                """]}"""
        }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.sessions.size == 2 }
        // Newest first until a pin says otherwise.
        assertEquals(listOf("key-2", "key-1"), viewModel.state.value.visibleSessions.map { it.sessionId })

        viewModel.togglePin(viewModel.state.value.sessions.first { it.sessionId == "key-1" })

        awaitUntil { requests.any { it.method == "PATCH" && it.url.encodedPath == "/api/sessions/key-1" } }
        val patch = requests.first { it.method == "PATCH" }
        assertEquals("/api/sessions/key-1", patch.url.encodedPath)
        assertEquals(null, patch.url.queryParameter("profile"))
        val patchBody = Json.parseToJsonElement(patch.body?.utf8().orEmpty()).jsonObject
        assertEquals(true, patchBody["pinned"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("default", patchBody["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals(5, patchBody["expected_revision"]?.jsonPrimitive?.intOrNull)
        assertEquals(1, patchBody["expected_generation"]?.jsonPrimitive?.intOrNull)
        assertTrue(patchBody["request_id"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true)
        assertFalse(patchBody.containsKey("session_id"))
        assertFalse(requests.any { it.url.encodedPath == "/api/session/pin" })
        assertTrue(wire.requests.isEmpty())
        awaitUntil { dao.pinnedUpdates.isNotEmpty() }
        assertEquals(listOf(Triple(baseUrl, "key-1", true)), dao.pinnedUpdates)

        awaitUntil { viewModel.state.value.notice == "Pin updated." && !viewModel.state.value.isMutating }
        // The row carries the pin, so the icon shows and the pinned row sorts first.
        assertEquals(true, viewModel.state.value.sessions.first { it.sessionId == "key-1" }.pinned)
        assertEquals("key-1", viewModel.state.value.visibleSessions.first().sessionId)
        assertEquals(true, hostPins["key-1"])

        // Unpin reverses it: the same PATCH with false, and the newest row is back on top.
        viewModel.togglePin(viewModel.state.value.sessions.first { it.sessionId == "key-1" })

        awaitUntil { requests.count { it.method == "PATCH" } == 2 }
        val unpinBody = Json.parseToJsonElement(
            requests.last { it.method == "PATCH" }.body?.utf8().orEmpty(),
        ).jsonObject
        assertEquals(false, unpinBody["pinned"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("default", unpinBody["profile"]?.jsonPrimitive?.contentOrNull)
        assertEquals(5, unpinBody["expected_revision"]?.jsonPrimitive?.intOrNull)
        assertTrue(unpinBody["request_id"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true)
        awaitUntil { viewModel.state.value.sessions.first { it.sessionId == "key-1" }.pinned == false }
        awaitUntil { viewModel.state.value.visibleSessions.first().sessionId == "key-2" }
        assertEquals(false, dao.pinnedUpdates.last().third)
        assertFalse(requests.any { it.url.encodedPath == "/api/session/pin" })
    }

    @Test
    fun webuiHostPinStillPostsTheWebuiPinRoute() = runTest {
        val wire = FakeSessionWriteWire { error("no wire expected on a webui") }
        listedRows = {
            """{"sessions":[{"session_id":"webui-1","title":"Web chat","last_message_at":10.0,"pinned":false}]}"""
        }
        val viewModel = viewModel(isHermesHost = false, wire = wire)
        awaitUntil { viewModel.state.value.sessions.any { it.sessionId == "webui-1" } }

        viewModel.togglePin(viewModel.state.value.sessions.first { it.sessionId == "webui-1" })

        awaitUntil { requests.any { it.url.encodedPath == "/api/session/pin" } }
        val pin = requests.first { it.url.encodedPath == "/api/session/pin" }
        assertEquals("POST", pin.method)
        val body = Json.parseToJsonElement(pin.body?.utf8().orEmpty()).jsonObject
        assertEquals("webui-1", body["session_id"]?.jsonPrimitive?.contentOrNull)
        assertEquals(true, body["pinned"]?.jsonPrimitive?.booleanOrNull)
        assertTrue(requests.none { it.method == "PATCH" })
        assertTrue(wire.requests.isEmpty())
        awaitUntil { dao.pinnedUpdates.isNotEmpty() }
        assertEquals(listOf(Triple(baseUrl, "webui-1", true)), dao.pinnedUpdates)
        awaitUntil { viewModel.state.value.notice == "Pin updated." }
    }

    @Test
    fun refreshProfilesDoesNotOverwriteTheChosenHermesProfile() = runTest {
        val wire = FakeSessionWriteWire { error("no write expected") }
        val viewModel = viewModel(isHermesHost = true, wire = wire)
        awaitUntil { viewModel.state.value.activeProfileName == "default" }

        viewModel.switchProfile(ProfileSummary(name = "personal"))
        awaitUntil {
            viewModel.state.value.activeProfileName == "personal" &&
                requests.any {
                    it.url.encodedPath == "/api/sessions" && it.url.queryParameter("profile") == "personal"
                }
        }
        val profilesBefore = requests.count { it.url.encodedPath == "/api/profiles" }

        viewModel.refreshProfiles()
        awaitUntil {
            requests.count { it.url.encodedPath == "/api/profiles" } > profilesBefore &&
                !viewModel.state.value.isLoadingProfiles
        }

        assertEquals("personal", viewModel.state.value.activeProfileName)
    }

    @Test
    fun refusalCopyCoversHostRejectionsAndFenceReasons() {
        assertEquals(
            "Pick another title.",
            hermesSessionWriteError(HermesHostCallFailure(code = 4022, detail = "Pick another title.")),
        )
        assertEquals(
            "This chat changed while you were editing it. Reload and try again.",
            hermesSessionWriteError(HermesHostCallFailure(reason = "revision_conflict")),
        )
        assertEquals(
            "This chat is still responding. Try again when it finishes.",
            hermesSessionWriteError(HermesHostCallFailure(reason = "session_busy")),
        )
        assertEquals(
            "Update the host or the app to make this change.",
            hermesSessionWriteError(HermesHostCallFailure(reason = "mutation_identity_required")),
        )
        assertEquals(
            "Another device is running this chat. Try again there.",
            hermesSessionWriteError(HermesHostCallFailure(code = 4023)),
        )
        assertEquals(
            "The host refused that change.",
            hermesSessionWriteError(HermesHostCallFailure(reason = "permission_denied")),
        )
    }

    @Test
    fun hermesHostListReadsActiveListSoTheWorkingRowShowsAndFilters() = runTest {
        sessionsBody = """{"sessions":[{"id":"live-1","title":"Working chat","last_active":100.0,"message_count":4,"profile":"default"}]}"""
        var reads = 0
        val activity = HermesSessionActivity {
            reads += 1
            if (reads == 1) {
                HermesSessionActivityResult.Ready(
                    states = mapOf("live-1" to HermesLiveStatus.Working),
                    waiting = emptyList(),
                )
            } else {
                HermesSessionActivityResult.Ready(emptyMap(), emptyList())
            }
        }
        val viewModel = viewModel(
            isHermesHost = true,
            wire = FakeSessionWriteWire { error("no write expected") },
            sessionActivity = activity,
        )

        awaitUntil {
            viewModel.state.value.sessions.any { it.sessionId == "live-1" } &&
                viewModel.state.value.attentionStates["live-1"] == SessionRowAttentionState.Working
        }
        // The webui REST probe must not wipe the Hermes host's live states.
        viewModel.refreshAttentionStates()
        val state = viewModel.state.value
        val row = state.sessions.single { it.sessionId == "live-1" }
        assertEquals(SessionRowAttentionState.Working, state.attentionStateFor(row))

        viewModel.selectStatusFilter(HermesSessionStatusFilter.Working)

        assertEquals(listOf("live-1"), viewModel.state.value.visibleSessions.map { it.sessionId })
    }

    @Test
    fun botsRosterReadsLiveStatusFromActiveListAndMarksItStaleOnAFailedRead() = runTest {
        profilesBody = """{"profiles":[{"name":"alpha","bot_title":"Chief","is_active":true,
            "canonical_session":{"id":"root-a","resolved_id":"tip-a","last_active":100.0}}],"active":"alpha"}"""
        var reply: HermesSessionActivityResult =
            HermesSessionActivityResult.Ready(states = mapOf("tip-a" to HermesLiveStatus.Waiting), waiting = emptyList())
        var reads = 0
        val activity = HermesSessionActivity {
            reads += 1
            reply
        }
        val viewModel = viewModel(
            isHermesHost = true,
            wire = FakeSessionWriteWire { error("no write expected") },
            sessionActivity = activity,
        )
        viewModel.refreshProfiles()
        awaitUntil { viewModel.state.value.profileOptions.any { it.name == "alpha" } }

        viewModel.refreshBotLiveStatuses()

        awaitUntil { viewModel.state.value.botLiveStatuses["alpha"] == HermesLiveStatus.Waiting }
        assertFalse(viewModel.state.value.botLiveStatusesStale)

        // The next poll fails: the last known status stays and reads as stale.
        reply = HermesSessionActivityResult.Failed
        val before = reads
        mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(5_500)
        awaitUntil { viewModel.state.value.botLiveStatusesStale }
        assertTrue(reads > before)
        assertEquals(HermesLiveStatus.Waiting, viewModel.state.value.botLiveStatuses["alpha"])

        viewModel.stopBotLiveStatuses()
    }

    @Test
    fun botsInboxShowsRouteAdviceAfterThreeRouteFailuresAndReconnects() = runTest {
        var failProfiles: Int? = null
        val defaultDispatcher = server.dispatcher!!
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/api/profiles") {
                    failProfiles?.let { code ->
                        requests += request
                        return MockResponse.Builder()
                            .code(code)
                            .setHeader("Content-Type", "application/json")
                            .body("down")
                            .build()
                    }
                }
                return defaultDispatcher.dispatch(request)
            }
        }
        profilesBody = """{"profiles":[],"active":"default"}"""
        val viewModel = viewModel(isHermesHost = true, wire = FakeSessionWriteWire { error("no write expected") })
        awaitUntil { viewModel.state.value.botLink == com.uzairansar.hermex.ui.bots.BotInboxLink.Live }
        assertTrue(viewModel.state.value.profileOptions.isEmpty())

        failProfiles = 502
        repeat(3) { attempt ->
            val before = requests.count { it.url.encodedPath == "/api/profiles" }
            viewModel.refreshProfiles()
            awaitUntil {
                requests.count { it.url.encodedPath == "/api/profiles" } > before &&
                    !viewModel.state.value.isLoadingProfiles
            }
            if (attempt < 2) assertTrue(viewModel.state.value.botRouteAdvice == null)
        }
        val failed = viewModel.state.value
        assertEquals(com.uzairansar.hermex.ui.bots.BotInboxLink.Disconnected, failed.botLink)
        assertEquals(
            "Your proxy answered, but Hermes didn't. Check that the dashboard is running on the host.",
            failed.botRouteAdvice,
        )
        assertTrue(failed.botNeedsSignIn.not())
        // No rows are on screen, so the advice replaces the reconnecting banner (iOS drop()).
        assertTrue(failed.botIsReconnecting.not())

        failProfiles = null
        profilesBody = """{"profiles":[{"name":"alpha","bot_title":"Chief","is_active":true}],"active":"alpha"}"""
        viewModel.reconnectBots()
        awaitUntil {
            viewModel.state.value.botLink == com.uzairansar.hermex.ui.bots.BotInboxLink.Live &&
                viewModel.state.value.profileOptions.any { it.name == "alpha" }
        }
        assertTrue(viewModel.state.value.botRouteAdvice == null)
        assertTrue(viewModel.state.value.botNeedsSignIn.not())
        assertTrue(viewModel.state.value.botIsReconnecting.not())
        viewModel.stopBotReconnect()
    }

    @Test
    fun botsInboxSignInRefusalAsksForSignInAndStopsRetrying() = runTest {
        var unauthorized = false
        val defaultDispatcher = server.dispatcher!!
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/api/profiles" && unauthorized) {
                    requests += request
                    return MockResponse.Builder()
                        .code(401)
                        .setHeader("Content-Type", "application/json")
                        .body("down")
                        .build()
                }
                return defaultDispatcher.dispatch(request)
            }
        }
        val viewModel = viewModel(isHermesHost = true, wire = FakeSessionWriteWire { error("no write expected") })
        awaitUntil { viewModel.state.value.profileOptions.isNotEmpty() }

        unauthorized = true
        viewModel.refreshProfiles()
        awaitUntil { viewModel.state.value.botNeedsSignIn }

        val failed = viewModel.state.value
        assertEquals(com.uzairansar.hermex.ui.bots.BotInboxLink.Disconnected, failed.botLink)
        assertEquals("Hermes didn't accept the username or password.", failed.profileError)
        assertTrue(failed.botRouteAdvice == null)
        assertTrue(failed.botIsReconnecting.not())
        // A non-retryable refusal schedules no retry: the roster stays put until the user acts.
        mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(31_000)
        mainDispatcherRule.dispatcher.scheduler.runCurrent()
        assertTrue(viewModel.state.value.botNeedsSignIn)
    }

    @Test
    fun botsMessageSearchFindsEachBotsOwnChatHitThroughProfiles() = runTest {
        profilesBody = """{"profiles":[
            {"name":"alpha","bot_title":"Alpha","is_active":true,"canonical_session":{"id":"root-a","resolved_id":"tip-a"}},
            {"name":"beta","bot_title":"Beta","canonical_session":{"id":"root-b","resolved_id":"tip-b"}}
        ],"active":"alpha"}"""
        val viewModel = viewModel(isHermesHost = true, wire = FakeSessionWriteWire { error("no write expected") })
        awaitUntil { viewModel.state.value.profileOptions.size == 2 }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val profile = request.url.queryParameter("profile")
                val body = when (profile) {
                    "alpha" -> """{"results":[{"session_id":"tip-a","lineage_root":"root-a","title":"Bot Chat","snippet":">>>deploy<<< alpha","role":"assistant"}]}"""
                    "beta" -> """{"results":[{"session_id":"root-b","title":"Bot Chat","snippet":">>>deploy<<< beta","role":"user"}]}"""
                    else -> """{"results":[]}"""
                }
                return json(body)
            }
        }

        viewModel.searchBotMessages("deploy")
        mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(250)
        awaitUntil { viewModel.state.value.botMessageHits.size == 2 }

        val state = viewModel.state.value
        assertEquals(listOf("alpha", "beta"), state.botMessageHits.map { it.profileId })
        assertEquals(">>>deploy<<< alpha", state.botMessageHits[0].snippet)
        assertEquals(false, state.botMessageHits[0].isFromUser)
        assertEquals(true, state.botMessageHits[1].isFromUser)
        assertTrue(state.botMessageSearchError == null)
        assertTrue(state.isSearchingBotMessages.not())
        assertTrue(
            requests
                .filter { it.url.encodedPath == "/api/sessions/search" }
                .mapNotNull { it.url.queryParameter("profile") }
                .containsAll(listOf("alpha", "beta")),
        )

        viewModel.searchBotMessages("")
        assertEquals(emptyList<com.uzairansar.hermex.ui.bots.BotChatHit>(), viewModel.state.value.botMessageHits)
    }

    @Test
    fun botsSearchIncludesSavedRoomMessageHitsBesideHostChatSearch() = runTest {
        var askedQuery: String? = null
        var askedRooms: Set<String>? = null
        val saved = BotHistoryHit(
            snapshot = BotHistorySnapshot(
                id = "snap-1",
                serverKey = "server",
                roomId = "room-1",
                roomName = "Deploy room",
                savedAtMillis = 1_000L,
                messages = emptyList(),
                cursor = 3,
            ),
            message = BotHistoryMessage(id = "1", role = "message.member", text = "Deploy is green", seq = 1, sender = "Ops"),
            excerpt = "Deploy is green",
        )
        val viewModel = viewModel(
            isHermesHost = true,
            wire = FakeSessionWriteWire { error("no write expected") },
            botHistory = BotHistorySearcher { query, roomIds ->
                askedQuery = query
                askedRooms = roomIds
                listOf(saved)
            },
        )

        viewModel.searchBotMessages("deploy")
        mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(250)
        awaitUntil { viewModel.state.value.botRoomMessageHits.size == 1 }

        val state = viewModel.state.value
        assertEquals("deploy", askedQuery)
        assertTrue("no room list loaded searches every saved room", askedRooms == null)
        assertEquals(listOf(saved), state.botRoomMessageHits)
        assertEquals("message.member", state.botRoomMessageHits.single().message.role)
        assertEquals("Ops", state.botRoomMessageHits.single().message.sender)
        assertFalse(state.isSearchingRoomMessages)
        assertFalse(state.botRoomMessageSearchError)

        viewModel.searchBotMessages("")
        assertTrue(viewModel.state.value.botRoomMessageHits.isEmpty())
        assertFalse(viewModel.state.value.botRoomMessageSearchError)
    }

    @Test
    fun botsSearchReportsAFailedSavedHistoryRead() = runTest {
        val viewModel = viewModel(
            isHermesHost = true,
            wire = FakeSessionWriteWire { error("no write expected") },
            botHistory = BotHistorySearcher { _, _ -> error("history disk unreadable") },
        )

        viewModel.searchBotMessages("deploy")
        mainDispatcherRule.dispatcher.scheduler.advanceTimeBy(250)
        awaitUntil { viewModel.state.value.botRoomMessageSearchError }

        assertTrue(viewModel.state.value.botRoomMessageHits.isEmpty())
        assertFalse(viewModel.state.value.isSearchingRoomMessages)
    }

    @Test
    fun hermesHostCoveredChatStillReadsActiveListForAnotherChat() = runTest {
        sessionsBody = """{"sessions":[
            {"id":"chat-1","title":"Open chat","last_active":100.0,"profile":"default"},
            {"id":"chat-2","title":"Other chat","last_active":90.0,"profile":"default"}]}"""
        var reads = 0
        val activity = HermesSessionActivity {
            reads += 1
            if (reads == 2) {
                HermesSessionActivityResult.Ready(
                    states = mapOf("chat-2" to HermesLiveStatus.Waiting),
                    waiting = emptyList(),
                )
            } else {
                HermesSessionActivityResult.Ready(emptyMap(), emptyList())
            }
        }
        val viewModel = viewModel(
            isHermesHost = true,
            wire = FakeSessionWriteWire { error("no write expected") },
            sessionActivity = activity,
        )
        awaitUntil { viewModel.state.value.sessions.any { it.sessionId == "chat-2" } }
        awaitUntil { reads == 1 }

        viewModel.resumeCoveredHermes(byChat = setOf("chat-1"))

        awaitUntil { viewModel.sessionNeedingYou.value?.sessionId == "chat-2" }
    }

    private fun viewModel(
        isHermesHost: Boolean,
        wire: HermesSessionWriteWire,
        sessionActivity: HermesSessionActivity? = null,
        botHistory: BotHistorySearcher? = null,
    ): SessionListViewModel {
        val url = server.url("/")
        val client = HermesApiClient(url, OkHttpClient())
        return SessionListViewModel(
            repository = SessionRepository(client, dao, ServerCacheOwnership()),
            panelsRepository = PanelsRepository(client),
            localSettingsRepository = settings,
            serverId = url.toString(),
            isHermesHost = isHermesHost,
            sessionActivity = sessionActivity,
            sessionWrites = wire,
            botHistory = botHistory,
        ).also { mainDispatcherRule.trackViewModel(it) }
    }

    private fun awaitUntil(condition: () -> Boolean) {
        val scheduler = mainDispatcherRule.dispatcher.scheduler
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
        assertTrue("the awaited state did not arrive", condition())
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}

private class FakeSessionWriteWire(
    private val respond: (HermesHostRequest) -> HermesSessionWriteReply,
) : HermesSessionWriteWire {
    val requests = CopyOnWriteArrayList<HermesHostRequest>()
    override suspend fun call(request: HermesHostRequest): HermesSessionWriteReply {
        requests += request
        return respond(request)
    }
}

/** In-memory [SessionListSettingsStore] mirroring the two Hermes preference keys. */
private class FakeSessionListSettings : SessionListSettingsStore {
    private val cli = MutableStateFlow(true)
    private val claudeCode = MutableStateFlow(true)
    private val rowSettings = MutableStateFlow(SessionRowDisplaySettings())
    private val mainSettings = MutableStateFlow(MainPageDisplaySettings())
    private val tint = MutableStateFlow(false)
    private val botMode = MutableStateFlow(false)
    private val botSeenFlow = MutableStateFlow<Map<String, Double>>(emptyMap())
    private val roomFlags = MutableStateFlow(BotRosterRoomLayoutFlags())
    private val sectionOrder = MutableStateFlow<List<String>>(emptyList())
    private val seenFlow = MutableStateFlow<Map<String, Double>>(emptyMap())

    val selectedProfile = MutableStateFlow<String?>(null)
    val showsAll = MutableStateFlow(false)

    override fun showCliSessions(serverId: String): Flow<Boolean> = cli
    override fun showClaudeCodeSessions(serverId: String): Flow<Boolean> = claudeCode
    override val sessionRowDisplaySettings: Flow<SessionRowDisplaySettings> = rowSettings
    override val mainPageDisplaySettings: Flow<MainPageDisplaySettings> = mainSettings
    override val tintPrimaryActionsWithThemeColor: Flow<Boolean> = tint
    override val botModeEnabled: Flow<Boolean> = botMode
    override fun botSeen(serverId: String): Flow<Map<String, Double>> = botSeenFlow
    override fun botRoomFlags(serverId: String): Flow<BotRosterRoomLayoutFlags> = roomFlags
    override fun botSectionOrder(serverId: String): Flow<List<String>> = sectionOrder
    override fun sessionSeen(serverId: String): Flow<Map<String, Double>> = seenFlow
    override suspend fun saveBotSeen(serverId: String, watermarks: Map<String, Double>) {
        botSeenFlow.value = watermarks
    }

    override suspend fun saveBotRoomFlags(serverId: String, flags: BotRosterRoomLayoutFlags) {
        roomFlags.value = flags
    }

    override suspend fun saveBotSectionOrder(serverId: String, ids: List<String>) {
        sectionOrder.value = ids
    }

    override suspend fun saveSessionSeen(serverId: String, watermarks: Map<String, Double>) {
        seenFlow.value = watermarks
    }

    override fun hermesSelectedProfile(serverId: String): Flow<String?> = selectedProfile
    override suspend fun saveHermesSelectedProfile(serverId: String, profile: String?) {
        selectedProfile.value = profile
    }

    override fun hermesShowsAllProfiles(serverId: String): Flow<Boolean> = showsAll
    override suspend fun saveHermesShowsAllProfiles(serverId: String, showsAll: Boolean) {
        this.showsAll.value = showsAll
    }
}
