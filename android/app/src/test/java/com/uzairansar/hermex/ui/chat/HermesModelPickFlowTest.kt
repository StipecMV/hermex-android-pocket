package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.ModelSummary
import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.preferences.SavedCustomModelResolver
import com.uzairansar.hermex.data.repository.ChatRepository
import com.uzairansar.hermex.data.repository.RecordingCacheDao
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HermesSessionWriteReply
import com.uzairansar.hermex.data.transport.HermesSessionWriteWire
import com.uzairansar.hermex.data.transport.HermesSocketChatConfig
import com.uzairansar.hermex.transport.HermesHostCallFailure
import com.uzairansar.hermex.transport.HermesHostRequest
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Issue #563: a model/provider pick on a Hermes host (hermes-agent 1.0.6) must be the fenced
 * `session.mutate {operation: "model", payload: {model, provider}}` on the chat's own host socket
 * (iOS `BotChatControls.apply(.model)` → `HermesConversation.mutate`), never the legacy
 * `config.set {key: "model"}` hermes-agent refuses with `use_session_mutation_model`.
 *
 * Every wire assertion here fails on the pre-#563 code, which sent `config.set` for the pick.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesModelPickFlowTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @Test
    fun modelPickOnACanonicalHostIsAFencedSessionMutate() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeRevision = 4, resumeGeneration = 2)
            val viewModel = harness.viewModel
            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))

            awaitUntil {
                harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } &&
                    viewModel.state.value.selectedModel?.id == "deepseek-v4.1-flash"
            }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            assertEquals("personal", mutate.text("profile"))
            assertEquals("session-1", mutate.text("session_id"))
            assertEquals("model", mutate.text("operation"))
            assertEquals(4, mutate.int("expected_revision"))
            assertEquals(2, mutate.int("expected_generation"))
            assertFalse("the request_id is a fresh id", mutate.text("request_id").isNullOrBlank())
            val payload = mutate["payload"] as JsonObject
            assertEquals("deepseek-v4.1-flash", payload.text("model"))
            assertEquals("opencode-go", payload.text("provider"))

            assertTrue(
                "the legacy config.set picker verb must not go out: ${harness.hostTransport.sent.map { it.method }}",
                harness.hostTransport.sent.none { it.method == HermesMethod.ConfigSet },
            )
            assertTrue("no legacy session write socket is used", harness.writes.requests.isEmpty())

            val state = viewModel.state.value
            assertEquals("deepseek-v4.1-flash", state.selectedModel?.id)
            assertEquals("opencode-go", state.selectedModel?.provider)
            assertEquals("deepseek-v4.1-flash", state.sessionModel)
            assertEquals("opencode-go", state.sessionModelProvider)
            // The receipt's counters become the chat's fence.
            assertEquals(5, state.hostSessionRevision)
            assertEquals(2, state.hostSessionGeneration)
            assertEquals(null, state.error)
            assertTrue(state.notice.orEmpty().contains("Model set to"))
        } finally {
            server.close()
        }
    }

    @Test
    fun modelPickWorksOnABrandNewEmptySession() = runTest {
        // A brand-new (empty) chat: its first resume snapshot names revision 0 at generation 1.
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeRevision = 0, resumeGeneration = 1)
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } }
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            assertEquals("model", mutate.text("operation"))
            assertEquals(0, mutate.int("expected_revision"))
            assertEquals(1, mutate.int("expected_generation"))
            assertEquals("deepseek-v4.1-flash", viewModel.state.value.selectedModel?.id)
            assertEquals(null, viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aPickOnAnUnattachedCanonicalChatAttachesFirstAndSendsTheFencedMutate() = runTest {
        // Issue #663: the chat's socket attach has not succeeded yet (no fence in state), so the
        // pick used to fall back to the legacy `config.set` picker that hermes-agent 1.0.6
        // refuses with `use_session_mutation_model` ("Update the host or the app to change
        // models."). The pick must attach the chat, adopt the resume fences and mutate.
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 6,
                resumeGeneration = 4,
                attachOnLoad = false,
            )
            val viewModel = harness.viewModel
            awaitUntil { !viewModel.state.value.hostAttached && viewModel.state.value.hostSessionRevision == null }

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { harness.hostTransport.opened > 0 }
            harness.hostTransport.ready(canonical = true)

            awaitUntil { harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } }
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            assertEquals("model", mutate.text("operation"))
            assertEquals("deepseek-v4.1-flash", (mutate["payload"] as JsonObject).text("model"))
            assertEquals("opencode-go", (mutate["payload"] as JsonObject).text("provider"))
            assertEquals(6, mutate.int("expected_revision"))
            assertEquals(4, mutate.int("expected_generation"))
            assertTrue(
                "the legacy config.set verb must never go out: ${harness.hostTransport.sent.map { it.method }}",
                harness.hostTransport.sent.none { it.method == HermesMethod.ConfigSet },
            )
            assertTrue("no legacy session write socket is used", harness.writes.requests.isEmpty())
            val state = viewModel.state.value
            assertEquals(null, state.error)
            assertEquals("deepseek-v4.1-flash", state.selectedModel?.id)
            assertEquals("opencode-go", state.selectedModel?.provider)
            assertEquals(7, state.hostSessionRevision)
            assertEquals(4, state.hostSessionGeneration)
        } finally {
            server.close()
        }
    }

    @Test
    fun modelPickOnARunningSessionIsTheSameFencedMutateAndTheDeferredPickIsAccepted() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 9,
                resumeGeneration = 3,
                resumeRunning = true,
                mutateAnswer = { _, _ ->
                    // hermes-agent defers a pick on a running turn: the next turn runs it.
                    HermesServerFrame.Response(
                        id = 0,
                        result = buildJsonObject {
                            put("operation", "model")
                            put("status", "deferred")
                            put("model", "deepseek-v4.1-flash")
                        },
                    )
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } }
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            assertEquals(9, mutate.int("expected_revision"))
            assertEquals(3, mutate.int("expected_generation"))
            assertEquals("deepseek-v4.1-flash", viewModel.state.value.selectedModel?.id)
            assertEquals(null, viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aRevisionConflictRetriesThePickOnceUnderTheHostsFreshFence() = runTest {
        val server = MockWebServer()
        try {
            val mutateCalls = CopyOnWriteArrayList<JsonObject>()
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, sent ->
                    mutateCalls += sent
                    if (mutateCalls.size == 1) {
                        HermesServerFrame.Failure(
                            id = id,
                            error = buildJsonObject {
                                put("code", 4001)
                                put("message", "revision_conflict")
                                put(
                                    "data",
                                    buildJsonObject {
                                        put("reason", "revision_conflict")
                                        put("revision", 7)
                                        put("execution_generation", 3)
                                    },
                                )
                            },
                        )
                    } else {
                        HermesServerFrame.Response(
                            id = id,
                            result = buildJsonObject {
                                put("operation", "model")
                                put("model", "deepseek-v4.1-flash")
                                put("provider", "opencode-go")
                                put("revision", 8)
                                put("execution_generation", 3)
                            },
                        )
                    }
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }

            assertEquals(2, mutateCalls.size)
            assertEquals(4, mutateCalls[0].int("expected_revision"))
            assertEquals(7, mutateCalls[1].int("expected_revision"))
            assertEquals(3, mutateCalls[1].int("expected_generation"))
            assertNotEquals(
                "each attempt carries its own request_id",
                mutateCalls[0].text("request_id"),
                mutateCalls[1].text("request_id"),
            )
            assertEquals("model", mutateCalls[1].text("operation"))
            val state = viewModel.state.value
            assertEquals("deepseek-v4.1-flash", state.selectedModel?.id)
            assertEquals(8, state.hostSessionRevision)
            assertEquals(3, state.hostSessionGeneration)
            assertEquals(null, state.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aSessionBusyRefusalShowsFriendlyCopyNotTheRawReason() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, _ ->
                    HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 4001)
                            put("message", "session_busy")
                            put("data", buildJsonObject { put("reason", "session_busy") })
                        },
                    )
                },
            )
            val viewModel = harness.viewModel
            val previousModel = viewModel.state.value.selectedModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.error != null }

            val error = viewModel.state.value.error
            assertEquals("This chat is still responding. Try again when it finishes.", error)
            assertFalse(error.orEmpty().contains("session_busy"))
            assertEquals(previousModel?.id, viewModel.state.value.selectedModel?.id)
        } finally {
            server.close()
        }
    }

    @Test
    fun aGuardedPickAsksForConfirmationInsteadOfApplyingOrFailing() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, _ ->
                    HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("status", "confirmation_required")
                            put("confirm", "tok-1")
                            put("confirm_message", "This model costs more per turn.")
                        },
                    )
                },
            )
            val viewModel = harness.viewModel
            val previousModel = viewModel.state.value.selectedModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.pendingModelConfirmation != null }

            val state = viewModel.state.value
            assertEquals("This model costs more per turn.", state.pendingModelConfirmation?.message)
            assertEquals("tok-1", state.pendingModelConfirmation?.token)
            assertEquals("deepseek-v4.1-flash", state.pendingModelConfirmation?.model?.id)
            assertEquals(null, state.error)
            assertEquals(null, state.notice)
            assertEquals(previousModel?.id, state.selectedModel?.id)

            viewModel.dismissModelConfirmation()
            assertEquals(null, viewModel.state.value.pendingModelConfirmation)
            assertEquals(previousModel?.id, viewModel.state.value.selectedModel?.id)
        } finally {
            server.close()
        }
    }

    @Test
    fun confirmingAGuardedPickResendsWithTheHostsTokenAndLands() = runTest {
        val server = MockWebServer()
        try {
            val mutateCalls = CopyOnWriteArrayList<JsonObject>()
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, sent ->
                    mutateCalls += sent
                    val payload = sent["payload"] as JsonObject
                    if (payload.text("confirm") == "tok-1") {
                        HermesServerFrame.Response(
                            id = id,
                            result = buildJsonObject {
                                put("operation", "model")
                                put("model", "deepseek-v4.1-flash")
                                put("provider", "opencode-go")
                                put("revision", 5)
                                put("execution_generation", 2)
                            },
                        )
                    } else {
                        HermesServerFrame.Response(
                            id = id,
                            result = buildJsonObject {
                                put("status", "confirmation_required")
                                put("confirm", "tok-1")
                                put("confirm_message", "This model costs more per turn.")
                            },
                        )
                    }
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.pendingModelConfirmation != null }
            assertTrue((mutateCalls.first()["payload"] as JsonObject).text("confirm") == null)

            viewModel.confirmModelChange()
            awaitUntil { viewModel.state.value.notice != null }

            assertEquals(2, mutateCalls.size)
            assertEquals("tok-1", (mutateCalls[1]["payload"] as JsonObject).text("confirm"))
            assertEquals(null, viewModel.state.value.pendingModelConfirmation)
            assertEquals("deepseek-v4.1-flash", viewModel.state.value.selectedModel?.id)
            assertEquals(null, viewModel.state.value.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun theLegacyConfigModelConfirmResendsWithConfirmExpensiveModel() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                canonical = false,
                writesAnswer = { request ->
                    val params = request.params
                    val confirmed = (params["confirm_expensive_model"] as? JsonPrimitive)?.contentOrNull == "true"
                    if (confirmed) {
                        HermesSessionWriteReply.Answered(
                            buildJsonObject {
                                put("key", "model")
                                put("scope", "session")
                                put("value", "deepseek-v4.1-flash --provider opencode-go --session")
                            },
                        )
                    } else {
                        HermesSessionWriteReply.Answered(
                            buildJsonObject {
                                put("key", "model")
                                put("confirm_required", true)
                                put("confirm_message", "This model costs more per turn.")
                            },
                        )
                    }
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.pendingModelConfirmation != null }
            assertEquals("This model costs more per turn.", viewModel.state.value.pendingModelConfirmation?.message)
            assertEquals(null, viewModel.state.value.pendingModelConfirmation?.token)
            assertEquals("false", harness.writes.requests.last().params.text("confirm_expensive_model"))

            viewModel.confirmModelChange()
            awaitUntil { viewModel.state.value.notice != null }

            assertEquals("true", harness.writes.requests.last().params.text("confirm_expensive_model"))
            assertEquals("deepseek-v4.1-flash", viewModel.state.value.selectedModel?.id)
            assertEquals(null, viewModel.state.value.pendingModelConfirmation)
        } finally {
            server.close()
        }
    }

    @Test
    fun theLegacyConfigRefusalOfAModelPickNeverSurfacesTheRawCode() = runTest {
        // A host with no canonical session keeps the legacy config.set pick; hermes-agent 1.0.6
        // answers it `use_session_mutation_model`. That wire code must never reach the screen.
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                canonical = false,
                writesAnswer = {
                    HermesSessionWriteReply.Refused(
                        HermesHostCallFailure(code = 4001, reason = "use_session_mutation_model"),
                    )
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.error != null }

            val error = viewModel.state.value.error
            assertEquals("Update the host or the app to change models.", error)
            assertFalse(error.orEmpty().contains("use_session_mutation_model"))
            assertTrue(harness.hostTransport.sent.none { it.method == HermesMethod.SessionMutate })
            assertEquals("model", harness.writes.requests.first { it.method == HermesMethod.ConfigSet }.params.text("key"))
        } finally {
            server.close()
        }
    }

    @Test
    fun aHostModelPickNeverCallsTheWebuiReasoningEndpointAndKeepsTheResolvedModelPill() = runTest {
        // Issue #596: on a Hermes dashboard there is no webui `GET /api/reasoning` (hermes-agent
        // 1.0.6 answers 404 `No such API endpoint`). The pick's follow-up refresh must not send it
        // — the 404 became the chat's error state ("Could Not Load Messages") on a healthy chat.
        val server = MockWebServer()
        try {
            val requestPaths = CopyOnWriteArrayList<String>()
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 0,
                resumeGeneration = 1,
                reasoningNotFound = true,
                requestPaths = requestPaths,
            )
            val viewModel = harness.viewModel
            assertTrue(
                "a Hermes host never calls the webui /api/reasoning, not even at load: $requestPaths",
                requestPaths.none { it == "/api/reasoning" },
            )

            viewModel.selectModel(
                ModelSummary(
                    id = "deepseek-v4.1-flash",
                    name = "deepseek-v4.1-flash",
                    label = "deepseek-v4.1-flash",
                    provider = "opencode-go",
                ),
            )
            awaitUntil { viewModel.state.value.notice != null || viewModel.state.value.error != null }
            settle()

            assertTrue(
                "the pick must not send GET /api/reasoning on a Hermes host: $requestPaths",
                requestPaths.none { it == "/api/reasoning" },
            )
            val afterPick = viewModel.state.value
            assertEquals("the 404 never becomes the chat error", null, afterPick.error)
            assertEquals("Model set to deepseek-v4.1-flash.", afterPick.notice)
            assertEquals("deepseek-v4.1-flash", afterPick.selectedModel?.id)
            assertEquals("deepseek-v4.1-flash", afterPick.selectedModel?.label)
            assertEquals("opencode-go", afterPick.selectedModel?.provider)

            // The chat's post-pick snapshot refresh keeps the resolved model on the pill.
            viewModel.load()
            awaitUntil { !viewModel.state.value.isLoading }
            settle()
            val afterRefresh = viewModel.state.value
            assertEquals("deepseek-v4.1-flash", afterRefresh.selectedModel?.id)
            assertEquals("deepseek-v4.1-flash", afterRefresh.selectedModel?.label)
            assertEquals(null, afterRefresh.error)
            assertTrue(
                "no later refresh calls /api/reasoning either: $requestPaths",
                requestPaths.none { it == "/api/reasoning" },
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun aSavedCustomQualifiedIdResolvesToTheHostCatalogModelAndProviderBeforeSending() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeRevision = 4, resumeGeneration = 2)
            val viewModel = harness.viewModel

            viewModel.selectModel(
                ModelSummary(
                    id = "@opencode-go:deepseek-v4.1-flash",
                    name = "@opencode-go:deepseek-v4.1-flash",
                    label = "@opencode-go:deepseek-v4.1-flash",
                    provider = "opencode-go",
                ),
            )
            awaitUntil {
                harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } &&
                    viewModel.state.value.selectedModel?.id == "deepseek-v4.1-flash"
            }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            val payload = mutate["payload"] as JsonObject
            assertEquals("deepseek-v4.1-flash", payload.text("model"))
            assertEquals("opencode-go", payload.text("provider"))
            val state = viewModel.state.value
            assertEquals("deepseek-v4.1-flash", state.selectedModel?.id)
            assertEquals("opencode-go", state.selectedModel?.provider)
            assertEquals(null, state.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun aSavedCustomOmnirouteComboResolvesToTheHostOmnirouteCatalogAndSendsModelAndProvider() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                includesOmnirouteProvider = true,
                mutateAnswer = { id, _ ->
                    HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("operation", "model")
                            put("model", "personal-go")
                            put("provider", "omniroute")
                            put("revision", 5)
                            put("execution_generation", 2)
                        },
                    )
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(
                ModelSummary(
                    id = "personal-go",
                    name = "personal-go",
                    label = "personal-go",
                    provider = "custom:omniroute",
                ),
            )
            awaitUntil {
                harness.hostTransport.sent.any { it.method == HermesMethod.SessionMutate } &&
                    viewModel.state.value.selectedModel?.provider == "omniroute"
            }

            val mutate = harness.hostTransport.sent.last { it.method == HermesMethod.SessionMutate }.params
            val payload = mutate["payload"] as JsonObject
            assertEquals("personal-go", payload.text("model"))
            assertEquals("omniroute", payload.text("provider"))
            val state = viewModel.state.value
            assertEquals("personal-go", state.selectedModel?.id)
            assertEquals("omniroute", state.selectedModel?.provider)
            assertEquals(null, state.error)
        } finally {
            server.close()
        }
    }

    @Test
    fun anUnresolvableSavedCustomComboIsNeverSentToTheHost() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(server, backgroundScope, resumeRevision = 4, resumeGeneration = 2)
            val viewModel = harness.viewModel
            val previousModel = viewModel.state.value.selectedModel

            viewModel.selectModel(ModelSummary(id = "personal-go", provider = "custom:omniroute"))
            awaitUntil { viewModel.state.value.error != null }
            settle()

            val state = viewModel.state.value
            assertEquals(SavedCustomModelResolver.MODEL_RESOLUTION_FAILED_MESSAGE, state.error)
            assertEquals(previousModel?.id, state.selectedModel?.id)
            assertTrue(
                "an unresolvable saved custom entry never reaches the host: ${harness.hostTransport.sent.map { it.method }}",
                harness.hostTransport.sent.none { it.method == HermesMethod.SessionMutate },
            )
            assertTrue(harness.writes.requests.isEmpty())
        } finally {
            server.close()
        }
    }

    @Test
    fun aHostModelRefusalPrefersTheHostsOwnMessage() = runTest {
        val server = MockWebServer()
        try {
            val harness = harness(
                server,
                backgroundScope,
                resumeRevision = 4,
                resumeGeneration = 2,
                mutateAnswer = { id, _ ->
                    HermesServerFrame.Failure(
                        id = id,
                        error = buildJsonObject {
                            put("code", 4001)
                            put("message", "deepseek-v4.1-flash is not available on this profile")
                            put(
                                "data",
                                buildJsonObject {
                                    put("reason", "model_resolution_failed")
                                },
                            )
                        },
                    )
                },
            )
            val viewModel = harness.viewModel

            viewModel.selectModel(ModelSummary(id = "deepseek-v4.1-flash", provider = "opencode-go"))
            awaitUntil { viewModel.state.value.error != null }

            assertEquals(
                "deepseek-v4.1-flash is not available on this profile",
                viewModel.state.value.error,
            )
        } finally {
            server.close()
        }
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────

    private class Harness(
        val viewModel: ChatViewModel,
        val configTransport: FakeChatHostTransport,
        val hostTransport: FakeChatHostTransport,
        val writes: ModelPickWriteWire,
    )

    private fun kotlinx.coroutines.test.TestScope.harness(
        server: MockWebServer,
        scope: CoroutineScope,
        resumeRevision: Int,
        resumeGeneration: Int,
        resumeRunning: Boolean = false,
        canonical: Boolean = true,
        attachOnLoad: Boolean = true,
        mutateAnswer: ((Long, JsonObject) -> HermesServerFrame)? = null,
        writesAnswer: ((HermesHostRequest) -> HermesSessionWriteReply)? = null,
        reasoningNotFound: Boolean = false,
        requestPaths: MutableList<String>? = null,
        includesOmnirouteProvider: Boolean = false,
    ): Harness {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestPaths?.add(request.url.encodedPath)
                return when (request.url.encodedPath) {
                "/api/profiles/active" -> json("""{"active":"personal","current":"personal"}""")
                "/api/profiles" -> json(
                    """{"profiles":[{"name":"default","is_default":true,"model":"deepseek-v4.1-flash","provider":"opencode-go"},""" +
                        """{"name":"personal","display_name":"Personal","model":"personal-go","provider":"opencode-go"}]}""",
                )
                "/api/sessions/key-1/messages" ->
                    json("""{"session_id":"key-1","profile":"personal","messages":[]}""")
                "/api/reasoning" -> if (reasoningNotFound) {
                    MockResponse.Builder().code(404).body("""{"error":"No such API endpoint"}""").build()
                } else {
                    json("""{"effort":"","supported_efforts":[]}""")
                }
                else -> MockResponse.Builder().code(404).body("""{"error":"not found"}""").build()
                }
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
                                        put("name", "default")
                                        put("is_default", true)
                                        put("model", "deepseek-v4.1-flash")
                                        put("provider", "opencode-go")
                                    },
                                    buildJsonObject {
                                        put("name", "personal")
                                        put("display_name", "Personal")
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
                                listOfNotNull(
                                    buildJsonObject {
                                        put("slug", "opencode-go")
                                        put("name", "OpenCode Go")
                                        put("authenticated", true)
                                        put(
                                            "models",
                                            JsonArray(
                                                listOf(
                                                    JsonPrimitive("deepseek-v4.1-flash"),
                                                    JsonPrimitive("personal-go"),
                                                ),
                                            ),
                                        )
                                    },
                                    if (includesOmnirouteProvider) {
                                        buildJsonObject {
                                            put("slug", "omniroute")
                                            put("name", "OmniRoute")
                                            put("authenticated", true)
                                            put(
                                                "models",
                                                JsonArray(
                                                    listOf(
                                                        JsonPrimitive("personal-go"),
                                                        JsonPrimitive("personal-experiment"),
                                                        JsonPrimitive("personal-experiment2"),
                                                    ),
                                                ),
                                            )
                                        }
                                    } else {
                                        null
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
                        put("stored_session_id", "key-1")
                        put("subscription_id", "sub-1")
                        put("running", resumeRunning)
                        put("revision", resumeRevision)
                        put("execution_generation", resumeGeneration)
                        put("messages", JsonArray(emptyList()))
                        put("pending", JsonArray(emptyList()))
                    },
                )
                HermesMethod.SessionMutate -> mutateAnswer?.invoke(id, hostTransport.sent.last { it.id == id }.params)
                    ?: HermesServerFrame.Response(
                        id = id,
                        result = buildJsonObject {
                            put("operation", "model")
                            put("model", "deepseek-v4.1-flash")
                            put("provider", "opencode-go")
                            put("revision", resumeRevision + 1)
                            put("execution_generation", resumeGeneration)
                        },
                    )
                else -> null
            }
        }
        val writes = ModelPickWriteWire(writesAnswer ?: { HermesSessionWriteReply.Answered(buildJsonObject {}) })
        val chatConfig = HermesSocketChatConfig(openTransport = { configTransport })
        val repository = ChatRepository(
            client = HermesApiClient(server.url("/"), OkHttpClient(), isHermesHost = { true }),
            cacheDao = RecordingCacheDao(),
            cacheOwnership = ServerCacheOwnership(),
            sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
            hostTransport = hostTransport,
            hostSocketsEnabled = true,
            hostSessionScope = scope,
            isHermesHost = true,
            sessionWrites = writes,
            chatConfig = chatConfig,
        )
        val viewModel = ChatViewModel("key-1", repository)
            .also { mainDispatcherRule.trackViewModel(it) }

        awaitUntil { configTransport.listeners.isNotEmpty() }
        configTransport.ready(canonical = true)
        awaitUntil { viewModel.state.value.modelOptions.isNotEmpty() && viewModel.state.value.selectedModel != null }
        if (attachOnLoad) {
            awaitUntil { hostTransport.opened > 0 }
            hostTransport.ready(canonical = canonical)
            awaitUntil {
                val state = viewModel.state.value
                state.hostAttached && state.hostSessionId == "session-1" &&
                    state.hostSessionRevision == resumeRevision && state.hostSessionGeneration == resumeGeneration
            }
        }
        return Harness(viewModel, configTransport, hostTransport, writes)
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

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
}

private class ModelPickWriteWire(
    private val respond: (HermesHostRequest) -> HermesSessionWriteReply,
) : HermesSessionWriteWire {
    val requests = CopyOnWriteArrayList<HermesHostRequest>()
    override suspend fun call(request: HermesHostRequest): HermesSessionWriteReply {
        requests += request
        return respond(request)
    }
}