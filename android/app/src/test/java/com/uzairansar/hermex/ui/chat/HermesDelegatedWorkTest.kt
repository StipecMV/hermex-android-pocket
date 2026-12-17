package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.data.transport.HostCallReply
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS 2.2.0 `HermesDelegatedWorkTests` (`HermesDelegatedWork.swift:117-398`, #1140), ported:
 * tolerant worker parsing, bounded hierarchy ordering, opt-in tails, generation guards and
 * irreversible interrupt safety.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesDelegatedWorkTest {

    private class FakeCaller {
        data class Call(val method: String, val params: JsonObject)
        val calls = mutableListOf<Call>()
        var handler: suspend (String, JsonObject) -> HostCallReply = { method, _ ->
            HostCallReply.Refused(code = -32601, reason = "unexpected $method")
        }

        suspend fun call(method: String, params: JsonObject): HostCallReply {
            calls += Call(method, params)
            return handler(method, params)
        }
    }

    @Test
    fun subagentCallsCarryTheExactIosParams() {
        assertEquals(
            JsonObject(mapOf("session_id" to JsonPrimitive("runtime"))),
            HermesCalls.subagentList("runtime"),
        )
        val pair = JsonObject(
            mapOf("session_id" to JsonPrimitive("runtime"), "subagent_id" to JsonPrimitive("worker")),
        )
        assertEquals(pair, HermesCalls.subagentTail("runtime", "worker"))
        assertEquals(pair, HermesCalls.subagentInterrupt("runtime", "worker"))
        assertEquals(
            JsonObject(
                mapOf(
                    "session_id" to JsonPrimitive("runtime"),
                    "subagent_id" to JsonPrimitive("worker"),
                    "text" to JsonPrimitive("Use tabs"),
                ),
            ),
            HermesCalls.subagentSteer("runtime", "worker", "  Use tabs\n"),
        )
    }

    @Test
    fun listDecodesTolerantlyOrdersHierarchyAndBoundsRows() = runTest {
        val caller = FakeCaller()
        val rows = mutableListOf(
            worker(
                id = "child",
                parent = "parent",
                depth = 1,
                startedAt = 2.0,
                extra = mapOf("future" to buildJsonObject { put("field", true) }),
            ),
            worker(id = "parent", goal = "Compare APIs", startedAt = 1.0, lastTool = "read_file"),
        )
        rows += (0 until HermesDelegatedWork.MAXIMUM_WORKERS).map {
            buildJsonObject {
                put("subagent_id", "extra-$it")
                put("future", JsonArray(emptyList()))
            }
        }
        caller.handler = { method, _ ->
            assertEquals(HermesMethod.SubagentList, method)
            HostCallReply.Replied(
                buildJsonObject {
                    put("subagents", JsonArray(rows))
                    put("delegations", JsonArray(emptyList()))
                    put("future", true)
                },
            )
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)

        work.connect(context())

        val state = work.state.value
        assertEquals(HermesDelegatedWorkAvailability.Supported, state.availability)
        assertEquals(HermesDelegatedWork.MAXIMUM_WORKERS, state.workers.size)
        assertEquals(2, state.omittedWorkerCount)
        assertEquals(listOf("parent", "child"), state.workers.take(2).map { it.subagentId })
        assertEquals("read_file", state.workers[0].lastTool)
        assertEquals(HermesDelegatedWorker.DEFAULT_GOAL, state.workers[1].goal)
        assertNull(state.workers[1].model)
    }

    @Test
    fun tailIsLoadedOnlyOnDemandAndClientBoundsUnexpectedLargeText() = runTest {
        val caller = FakeCaller()
        val row = worker(id = "child", startedAt = 1.0)
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> HostCallReply.Replied(
                    buildJsonObject { put("subagents", JsonArray(listOf(row))) },
                )
                HermesMethod.SubagentTail -> HostCallReply.Replied(
                    buildJsonObject {
                        put("subagent_id", "child")
                        put("available", true)
                        put("text", "\u00e9".repeat(12_000))
                        put("truncated", false)
                        put("future", "ignored")
                    },
                )
                else -> HostCallReply.Refused(code = -32601)
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        assertEquals(listOf(HermesMethod.SubagentList), caller.calls.map { it.method })

        work.loadTail(work.state.value.workers.first())

        val tail = work.state.value.tail
        assertTrue(tail != null && tail.available && tail.truncated)
        assertTrue(tail!!.text.toByteArray(Charsets.UTF_8).size <= HermesDelegatedWork.MAXIMUM_TAIL_BYTES + 3)
        assertEquals(
            listOf(HermesMethod.SubagentList, HermesMethod.SubagentTail),
            caller.calls.map { it.method },
        )
    }

    @Test
    fun lateListReplyCannotPopulateADisconnectedGeneration() = runTest {
        val caller = FakeCaller()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<HostCallReply>()
        caller.handler = { _, _ ->
            started.complete(Unit)
            release.await()
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        val load = backgroundScope.launch { work.connect(context()) }
        started.await()

        work.disconnect()
        release.complete(
            HostCallReply.Replied(
                buildJsonObject {
                    put("subagents", JsonArray(listOf(worker(id = "late", startedAt = 1.0))))
                },
            ),
        )
        load.join()

        assertEquals(HermesDelegatedWorkAvailability.Unknown, work.state.value.availability)
        assertTrue(work.state.value.workers.isEmpty())
    }

    @Test
    fun subagentLifecycleEventsCoalesceIntoOneListRead() = runTest {
        val caller = FakeCaller()
        var listCount = 0
        caller.handler = { method, _ ->
            assertEquals(HermesMethod.SubagentList, method)
            listCount += 1
            HostCallReply.Replied(
                buildJsonObject {
                    put("subagents", JsonArray(listOf(worker(id = "docs", startedAt = 1.0))))
                },
            )
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        assertEquals(1, listCount)

        work.noteSubagentEvent()
        work.noteSubagentEvent()
        advanceTimeBy(199)
        runCurrent()
        assertEquals(1, listCount)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, listCount)
    }

    @Test
    fun completionAndIdReuseDuringConfirmationNeverInterruptAnotherWorker() = runTest {
        for (replacement in listOf(null, worker(id = "same", goal = "Replacement", startedAt = 2.0))) {
            val caller = FakeCaller()
            var listCount = 0
            caller.handler = { method, _ ->
                when (method) {
                    HermesMethod.SubagentList -> {
                        val rows = if (listCount == 0) {
                            listOf(worker(id = "same", goal = "Original", startedAt = 1.0))
                        } else {
                            replacement?.let { listOf(it) } ?: emptyList()
                        }
                        listCount += 1
                        HostCallReply.Replied(
                            buildJsonObject { put("subagents", JsonArray(rows)) },
                        )
                    }
                    HermesMethod.SubagentInterrupt -> throw AssertionError(
                        "A completed or replaced id must not be interrupted",
                    )
                    else -> HostCallReply.Refused(code = -32601)
                }
            }
            val work = HermesDelegatedWork(caller::call, backgroundScope)
            work.connect(context())
            val action = work.prepareInterrupt(work.state.value.workers.first())!!

            work.interrupt(action)

            assertEquals(0, caller.calls.count { it.method == HermesMethod.SubagentInterrupt })
            assertEquals("This worker is no longer active.", work.state.value.errorMessage)
        }
    }

    @Test
    fun duplicateInterruptTapDispatchesOneIrreversibleCall() = runTest {
        val caller = FakeCaller()
        val row = worker(id = "child", startedAt = 1.0)
        val dispatched = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> HostCallReply.Replied(
                    buildJsonObject { put("subagents", JsonArray(listOf(row))) },
                )
                HermesMethod.SubagentInterrupt -> {
                    dispatched.complete(Unit)
                    release.await()
                    HostCallReply.Replied(
                        buildJsonObject {
                            put("found", true)
                            put("subagent_id", "child")
                        },
                    )
                }
                else -> HostCallReply.Refused(code = -32601)
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareInterrupt(work.state.value.workers.first())!!
        val first = backgroundScope.launch { work.interrupt(action) }
        dispatched.await()

        work.interrupt(action)
        release.complete(Unit)
        first.join()

        assertEquals(1, caller.calls.count { it.method == HermesMethod.SubagentInterrupt })
        assertEquals("child", work.state.value.interruptedWorker?.subagentId)
    }

    @Test
    fun interruptNotFoundKeepsTheInactiveMessageAfterRefreshingTheRoster() = runTest {
        val caller = FakeCaller()
        val row = worker(id = "child", startedAt = 1.0)
        var listCount = 0
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> {
                    val rows = if (listCount < 2) listOf(row) else emptyList()
                    listCount += 1
                    HostCallReply.Replied(
                        buildJsonObject { put("subagents", JsonArray(rows)) },
                    )
                }
                HermesMethod.SubagentInterrupt -> HostCallReply.Replied(
                    buildJsonObject {
                        put("found", false)
                        put("subagent_id", "child")
                    },
                )
                else -> HostCallReply.Refused(code = -32601)
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareInterrupt(work.state.value.workers.first())!!

        work.interrupt(action)

        assertTrue(work.state.value.workers.isEmpty())
        assertEquals("This worker is no longer active.", work.state.value.errorMessage)
        assertEquals(
            listOf(
                HermesMethod.SubagentList,
                HermesMethod.SubagentList,
                HermesMethod.SubagentInterrupt,
                HermesMethod.SubagentList,
            ),
            caller.calls.map { it.method },
        )
    }

    @Test
    fun ownershipRejectionAsksForAReconnectAndSendsNoInterrupt() = runTest {
        val caller = FakeCaller()
        var listCount = 0
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> {
                    if (listCount == 0) {
                        listCount += 1
                        HostCallReply.Replied(
                            buildJsonObject {
                                put("subagents", JsonArray(listOf(worker(id = "child", startedAt = 1.0))))
                            },
                        )
                    } else {
                        listCount += 1
                        HostCallReply.Refused(code = 4001)
                    }
                }
                else -> {
                    assertTrue("Only the roster is read: $method", false)
                    HostCallReply.Refused(code = -32601)
                }
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareInterrupt(work.state.value.workers.first())!!

        work.interrupt(action)

        assertEquals(
            listOf(HermesMethod.SubagentList, HermesMethod.SubagentList),
            caller.calls.map { it.method },
        )
        assertEquals(
            "This Hermes connection no longer owns these workers. Reconnect to inspect them.",
            work.state.value.errorMessage,
        )
        assertEquals(HermesDelegatedWorkAvailability.Supported, work.state.value.availability)
        assertNull(work.state.value.interruptingWorker)
    }

    @Test
    fun steerSendsTheTrimmedTextToTheWorkerOnce() = runTest {
        val caller = FakeCaller()
        val dispatched = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> HostCallReply.Replied(
                    buildJsonObject { put("subagents", JsonArray(listOf(worker(id = "child", startedAt = 1.0)))) },
                )
                HermesMethod.SubagentSteer -> {
                    dispatched.complete(Unit)
                    release.await()
                    HostCallReply.Replied(
                        buildJsonObject {
                            put("status", "queued")
                            put("subagent_id", "child")
                            put("text", "Use tabs")
                        },
                    )
                }
                else -> HostCallReply.Refused(code = -32601)
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareSteer(work.state.value.workers.first())!!
        val first = backgroundScope.launch { work.steer(action, "  Use tabs\n") }
        dispatched.await()

        val second = work.steer(action, "Use tabs")
        release.complete(Unit)
        first.join()

        assertTrue(first.isCompleted)
        assertFalse(second)
        val steers = caller.calls.filter { it.method == HermesMethod.SubagentSteer }
        assertEquals(1, steers.size)
        assertEquals(JsonPrimitive("runtime"), steers.first().params["session_id"])
        assertEquals(JsonPrimitive("child"), steers.first().params["subagent_id"])
        assertEquals(JsonPrimitive("Use tabs"), steers.first().params["text"])
        assertEquals("child", work.state.value.steeredWorker?.subagentId)
    }

    @Test
    fun rejectedSteerNeverShowsSent() = runTest {
        val caller = FakeCaller()
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> HostCallReply.Replied(
                    buildJsonObject { put("subagents", JsonArray(listOf(worker(id = "child", startedAt = 1.0)))) },
                )
                HermesMethod.SubagentSteer -> HostCallReply.Replied(
                    buildJsonObject {
                        put("status", "rejected")
                        put("subagent_id", "child")
                        put("text", "Stop")
                    },
                )
                else -> HostCallReply.Refused(code = -32601)
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareSteer(work.state.value.workers.first())!!

        val sent = work.steer(action, "Stop")

        assertFalse(sent)
        assertNull(work.state.value.steeredWorker)
        assertNull(work.state.value.steeringWorker)
        assertEquals("This worker is no longer taking steering.", work.state.value.errorMessage)
    }

    @Test
    fun steerToAWorkerThatLeftTheRosterSendsNothing() = runTest {
        val caller = FakeCaller()
        var listCount = 0
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> {
                    val rows = if (listCount == 0) listOf(worker(id = "child", startedAt = 1.0)) else emptyList()
                    listCount += 1
                    HostCallReply.Replied(buildJsonObject { put("subagents", JsonArray(rows)) })
                }
                else -> {
                    assertTrue("No steer may be sent: $method", false)
                    HostCallReply.Refused(code = -32601)
                }
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareSteer(work.state.value.workers.first())!!
        work.refresh()

        val sent = work.steer(action, "Left")

        assertFalse(sent)
        assertEquals(0, caller.calls.count { it.method == HermesMethod.SubagentSteer })
        assertEquals("This worker is no longer active.", work.state.value.errorMessage)
    }

    @Test
    fun steerPreparedBeforeReattachDoesNotDispatchAfterReattach() = runTest {
        val caller = FakeCaller()
        caller.handler = { method, _ ->
            when (method) {
                HermesMethod.SubagentList -> HostCallReply.Replied(
                    buildJsonObject { put("subagents", JsonArray(listOf(worker(id = "child", startedAt = 1.0)))) },
                )
                else -> {
                    assertTrue("No steer may be sent: $method", false)
                    HostCallReply.Refused(code = -32601)
                }
            }
        }
        val work = HermesDelegatedWork(caller::call, backgroundScope)
        work.connect(context())
        val action = work.prepareSteer(work.state.value.workers.first())!!
        work.connect(context())

        val sent = work.steer(action, "Wrong attach")

        assertFalse(sent)
        assertEquals(0, caller.calls.count { it.method == HermesMethod.SubagentSteer })
        assertNull(work.state.value.steeringWorker)
        assertNull(work.state.value.errorMessage)
    }

    @Test
    fun unsupportedMethodDegradesWithoutInventingWorkers() = runTest {
        val caller = FakeCaller()
        caller.handler = { _, _ -> HostCallReply.Refused(code = -32601) }
        val work = HermesDelegatedWork(caller::call, backgroundScope)

        work.connect(context())

        assertEquals(HermesDelegatedWorkAvailability.Unsupported, work.state.value.availability)
        assertTrue(work.state.value.workers.isEmpty())
        assertNull(work.state.value.errorMessage)
    }

    private fun context(runtime: String = "runtime", generation: Int = 1) =
        HermesDelegatedWork.Context(runtime = runtime, generation = generation)

    private fun worker(
        id: String,
        parent: String? = null,
        depth: Int = 0,
        goal: String? = null,
        startedAt: Double? = null,
        lastTool: String? = null,
        extra: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    ): JsonObject = buildJsonObject {
        put("subagent_id", id)
        if (parent != null) put("parent_id", parent)
        put("depth", depth)
        if (goal != null) put("goal", goal)
        if (startedAt != null) put("started_at", startedAt)
        if (lastTool != null) put("last_tool", lastTool)
        extra.forEach { (key, value) -> put(key, value) }
    }
}
