package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.ModelFavoriteKey
import com.uzairansar.hermex.data.preferences.ModelPreset
import com.uzairansar.hermex.data.preferences.ModelPresetPersisting
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HermesSocketChatConfig
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Issue #612: the Hermes host composer's pills and the host's `session.title` event.
 *
 * The phone showed Fast for `deepseek-v4.1-flash` (whose `model.options` capabilities say
 * `fast: false`), a refused Fast switch lost the host's own "fast mode is not available for this
 * model" for a generic line, an empty chat turned that refusal into "Could Not Load Messages", and
 * `session.title {session_id, title}` was parsed but never applied to the open chat's header.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerPillsAndTitleFlowTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun capabilitiesGateTheFastAndReasoningPillsAndAnUnsupportedFastSwitchSendsNothing() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.selectedModel?.id == "personal-go" }

            // `session.info` reports Fast off; personal-go's capability allows Fast, so the pill shows.
            harness.hostTransport.event("session.info", buildJsonObject { put("fast", false) })
            awaitUntil { viewModel.state.value.selectedFast == false }
            assertTrue(viewModel.state.value.showsFastControl)
            assertTrue(viewModel.state.value.showsReasoningControl)

            // Picking deepseek-v4.1-flash brings its own capabilities: fast=false, reasoning=false.
            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.selectedModel?.id == "deepseek-v4.1-flash" }
            awaitUntil { viewModel.state.value.notice != null }

            val state = viewModel.state.value
            assertFalse("fast=false hides the Fast pill", state.showsFastControl)
            assertFalse("reasoning=false hides the Reasoning pill", state.showsReasoningControl)

            // No Fast `config.set` the model cannot accept leaves the composer.
            viewModel.selectFast(true)
            settle()
            assertTrue(
                "an unsupported model never gets config.set fast: ${harness.hostTransport.sent.map { it.method }}",
                harness.hostTransport.sent.none { it.method == HermesMethod.ConfigSet },
            )
            assertNull(state.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRefusedFastSwitchShowsTheHostsMessageAndKeepsTheEmptyChatOutOfTheLoadErrorScreen() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.selectedModel?.id == "personal-go" }
            awaitUntil { !viewModel.state.value.isLoading && viewModel.state.value.messages.isEmpty() }

            harness.hostTransport.event("session.info", buildJsonObject { put("fast", false) })
            awaitUntil { viewModel.state.value.selectedFast == false }
            assertTrue(viewModel.state.value.showsFastControl)

            viewModel.selectFast(true)
            awaitUntil { viewModel.state.value.error != null }

            val state = viewModel.state.value
            assertEquals(
                "the host's own 4002 wording reaches the composer",
                "fast mode is not available for this model",
                state.error,
            )
            assertFalse(state.selectedFast == true)
            val configSet = harness.hostTransport.sent.last { it.method == HermesMethod.ConfigSet }
            assertEquals("fast", configSet.params["key"]?.jsonPrimitive?.content)
            assertEquals("fast", configSet.params["value"]?.jsonPrimitive?.content)
            assertFalse(
                "a refused Fast switch is a composer banner, not 'Could Not Load Messages'",
                ChatTranscriptErrorPolicy.shows(state),
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun aRememberedFastIsNeverSentToAModelWithoutTheCapability() = runTest {
        val server = MockWebServer()
        try {
            val presets = FakeModelPresetStore(
                mutableMapOf(
                    ModelFavoriteKey("personal-go", "opencode-go") to ModelPreset(fast = true),
                    ModelFavoriteKey("deepseek-v4.1-flash", "opencode-go") to ModelPreset(fast = true),
                ),
            )
            val harness = harness(server, backgroundScope, modelPresets = presets)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.selectedModel?.id == "personal-go" }
            harness.hostTransport.event("session.info", buildJsonObject { put("fast", false) })
            awaitUntil { viewModel.state.value.selectedFast == false }

            // deepseek-v4.1-flash says fast=false: its remembered Fast is skipped, no config.set.
            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.selectedModel?.id == "deepseek-v4.1-flash" }
            awaitUntil { viewModel.state.value.notice != null }
            settle()
            assertTrue(
                "a model whose capability says fast=false never gets a remembered config.set: " +
                    harness.hostTransport.sent.map { it.method },
                harness.hostTransport.sent.none { it.method == HermesMethod.ConfigSet },
            )
            assertNull(viewModel.state.value.error)

            // personal-go allows Fast, so its remembered Fast is still applied when picked.
            val originalAnswer = harness.hostTransport.answer
            harness.hostTransport.answer = { method, id ->
                if (method == HermesMethod.ConfigSet) {
                    HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("key", "fast")
                            put("value", "fast")
                        },
                    )
                } else {
                    originalAnswer(method, id)
                }
            }
            viewModel.selectModel(ModelSummary(id = "personal-go", provider = "opencode-go"))
            awaitUntil { harness.hostTransport.sent.any { it.method == HermesMethod.ConfigSet } }
            awaitUntil { viewModel.state.value.selectedFast == true }
            assertNull(viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aSessionTitleEventUpdatesTheOpenChatTitleAndIgnoresAnotherSession() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
            awaitUntil { viewModel.state.value.hostStoredSessionId == "key-1" }
            assertNull(viewModel.state.value.sessionTitle)

            // Another chat's title never changes this one.
            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put("session_id", "another-session")
                    put("title", "Another chat")
                },
            )
            settle()
            assertNull(viewModel.state.value.sessionTitle)

            // The stored key (the chat's session id) applies.
            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put("session_id", "key-1")
                    put("title", "Ahoj test")
                },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "Ahoj test" }

            // The attached runtime id applies too.
            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put("session_id", "session-1")
                    put("title", "Runtime title")
                },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "Runtime title" }

            // An attachment reference title resolves through HermesReferences.title.
            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put(
                        "title",
                        "@file:`/Users/someone/.hermes/attachments/" +
                            "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed-report.pdf`",
                    )
                },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "report.pdf" }
        } finally {
            server.close()
        }
    }

    @Test
    fun aSessionInfoTitleUpdatesTheOpenChatTitle() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
            assertNull(viewModel.state.value.sessionTitle)

            // The canonical host republishes its auto-title inside `session.info` (#637).
            harness.hostTransport.event(
                "session.info",
                buildJsonObject { put("title", "Overiť CI po bug fixoch v hermex pocket") },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "Overiť CI po bug fixoch v hermex pocket" }

            // An info without a title leaves the header alone.
            harness.hostTransport.event("session.info", buildJsonObject { put("fast", false) })
            settle()
            assertEquals(
                "Overiť CI po bug fixoch v hermex pocket",
                viewModel.state.value.sessionTitle,
            )

            // A blank title is ignored too.
            harness.hostTransport.event("session.info", buildJsonObject { put("title", "   ") })
            settle()
            assertEquals(
                "Overiť CI po bug fixoch v hermex pocket",
                viewModel.state.value.sessionTitle,
            )

            // An attachment-reference title resolves through HermesReferences.title.
            harness.hostTransport.event(
                "session.info",
                buildJsonObject {
                    put(
                        "title",
                        "@file:`/Users/someone/.hermes/attachments/" +
                            "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed-report.pdf`",
                    )
                },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "report.pdf" }
        } finally {
            server.close()
        }
    }

    @Test
    fun aResumeReplysInfoTitleShowsOnOpen() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeInfoTitle = "Resumed chat title")
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
            awaitUntil { viewModel.state.value.sessionTitle == "Resumed chat title" }
        } finally {
            server.close()
        }
    }

    @Test
    fun aResumeReplysSessionKeyLetsTheSessionTitleApply() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeSessionKeyOnly = true)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
            awaitUntil { viewModel.state.value.hostStoredSessionId == "agent:personal:local:dm:key-1" }

            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put("session_id", "agent:personal:local:dm:key-1")
                    put("title", "Ahoj test")
                },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "Ahoj test" }
        } finally {
            server.close()
        }
    }

    @Test
    fun aSessionTitleNamingTheLongSessionKeyMatchesByItsRowIdTail() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope)
            val viewModel = harness.viewModel
            awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
            awaitUntil { viewModel.state.value.hostStoredSessionId == "key-1" }

            // A different bot's long key must not touch this chat.
            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put("session_id", "agent:personal:local:dm:another-session")
                    put("title", "Another chat")
                },
            )
            settle()
            assertNull(viewModel.state.value.sessionTitle)

            // The host's live session_key is `agent:<profile>:local:dm:<row id>` (#621).
            harness.hostTransport.event(
                "session.title",
                buildJsonObject {
                    put("session_id", "agent:personal:local:dm:key-1")
                    put("title", "Ahoj test")
                },
            )
            awaitUntil { viewModel.state.value.sessionTitle == "Ahoj test" }
        } finally {
            server.close()
        }
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────

    private class Harness(
        val viewModel: ChatViewModel,
        val configTransport: FakeChatHostTransport,
        val hostTransport: FakeChatHostTransport,
    )

    private fun TestScope.harness(
        server: MockWebServer,
        scope: CoroutineScope,
        modelPresets: ModelPresetPersisting? = null,
        resumeSessionKeyOnly: Boolean = false,
        resumeInfoTitle: String? = null,
    ): Harness {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                "/api/profiles" -> json(
                    """{"profiles":[{"name":"personal","display_name":"Personal","is_active":true,"model":"personal-go","provider":"opencode-go"}]}""",
                )
                "/api/sessions/key-1/messages" ->
                    json("""{"session_id":"key-1","profile":"personal","messages":[]}""")
                "/api/reasoning" -> json("""{"effort":"","supported_efforts":[]}""")
                else -> MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()
            }
        }
        server.start()
        val configTransport = FakeChatHostTransport()
        configTransport.answer = { method, id ->
            when (method) {
                HermesMethod.ProfilesList -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put(
                            "profiles",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("name", "personal")
                                        put("display_name", "Personal")
                                        put("is_active", true)
                                        put("model", "personal-go")
                                        put("provider", "opencode-go")
                                    },
                                ),
                            ),
                        )
                    },
                )
                HermesMethod.ProjectsTree -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject { put("projects", JsonArray(emptyList())) },
                )
                HermesMethod.CommandsCatalog -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject { put("pairs", JsonArray(emptyList())) },
                )
                HermesMethod.ModelOptions -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("model", "personal-go")
                        put("provider", "opencode-go")
                        put(
                            "providers",
                            JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("slug", "opencode-go")
                                        put("name", "OpenCode Go")
                                        put("authenticated", true)
                                        put(
                                            "models",
                                            JsonArray(
                                                listOf(
                                                    JsonPrimitive("personal-go"),
                                                    JsonPrimitive("deepseek-v4.1-flash"),
                                                    JsonPrimitive("personal-no-flags"),
                                                ),
                                            ),
                                        )
                                        put(
                                            "capabilities",
                                            buildJsonObject {
                                                put(
                                                    "personal-go",
                                                    buildJsonObject {
                                                        put("fast", true)
                                                        put("reasoning", true)
                                                    },
                                                )
                                                put(
                                                    "deepseek-v4.1-flash",
                                                    buildJsonObject {
                                                        put("fast", false)
                                                        put("reasoning", false)
                                                    },
                                                )
                                            },
                                        )
                                    },
                                ),
                            ),
                        )
                    },
                )
                else -> null
            }
        }
        val hostTransport = FakeChatHostTransport()
        hostTransport.answer = { method, id ->
            when (method) {
                HermesMethod.SessionResume -> HermesServerFrame.Response(
                    id = id,
                    result = buildJsonObject {
                        put("session_id", "session-1")
                        if (resumeSessionKeyOnly) {
                            // The real `session.resume` reply (`_resume_response`) names the stored
                            // key `session_key`; `session.title` events carry the same key.
                            put("session_key", "agent:personal:local:dm:key-1")
                            put("resumed", "agent:personal:local:dm:key-1")
                        } else {
                            put("stored_session_id", "key-1")
                        }
                        put("subscription_id", "sub-1")
                        if (resumeInfoTitle != null) {
                            put("info", buildJsonObject { put("title", resumeInfoTitle) })
                        }
                        put("running", false)
                        put("revision", 4)
                        put("execution_generation", 2)
                        put("messages", JsonArray(emptyList()))
                        put("pending", JsonArray(emptyList()))
                    },
                )
                HermesMethod.SessionMutate -> {
                    val payload = hostTransport.sent.last { it.id == id }.params["payload"] as? JsonObject
                    HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("operation", "model")
                            put("model", payload?.get("model") as? JsonPrimitive ?: JsonPrimitive("personal-go"))
                            put("provider", payload?.get("provider") as? JsonPrimitive ?: JsonPrimitive("opencode-go"))
                            put("revision", 5)
                            put("execution_generation", 2)
                        },
                    )
                }
                HermesMethod.ConfigSet -> HermesServerFrame.Failure(
                    id = id,
                    error = buildJsonObject {
                        put("code", 4002)
                        put("message", "fast mode is not available for this model")
                    },
                )
                else -> null
            }
        }
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = hostTransport,
            hostSocketsEnabled = true,
            hostSessionScope = scope,
            isHermesHost = true,
            chatConfig = HermesSocketChatConfig(openTransport = { configTransport }),
        )
        val viewModel = ChatViewModel("key-1", repository, modelPresets = modelPresets)
            .also { mainDispatcherRule.trackViewModel(it) }

        awaitUntil { configTransport.listeners.isNotEmpty() }
        configTransport.ready(canonical = true)
        awaitUntil { viewModel.state.value.modelOptions.isNotEmpty() }
        awaitUntil { hostTransport.opened > 0 }
        hostTransport.ready(canonical = true)
        awaitUntil { viewModel.state.value.hostAttached && viewModel.state.value.hostSessionId == "session-1" }
        return Harness(viewModel, configTransport, hostTransport)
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

    /** Lets any follow-up work land (a fire-and-forget refresh, a late state update). */
    private fun settle(millis: Long = 300) {
        val scheduler = mainDispatcherRule.dispatcher.scheduler
        val deadline = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < deadline) {
            scheduler.runCurrent()
            Thread.sleep(5)
        }
        scheduler.runCurrent()
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "application/json")
        .body(body)
        .build()
}

private class FakeModelPresetStore(
    private val presets: MutableMap<ModelFavoriteKey, ModelPreset>,
) : ModelPresetPersisting {
    override fun preset(serverUrl: String, key: ModelFavoriteKey): ModelPreset? = presets[key]

    override fun recordEffort(serverUrl: String, key: ModelFavoriteKey, effort: String) {
        presets[key] = (presets[key] ?: ModelPreset()).copy(effort = effort)
    }

    override fun recordFast(serverUrl: String, key: ModelFavoriteKey, fast: Boolean) {
        presets[key] = (presets[key] ?: ModelPreset()).copy(fast = fast)
    }

    override fun remove(serverUrl: String) {
        presets.clear()
    }
}
