package com.uzairansar.hermex.core.network

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The host update waiting shape (#1910, iOS `HermesUpdateClientTests`): a waiting status names
 * its work, Cancel and Force target that run's `action_id`, and a status without
 * `waiting_for_idle` has no wait at all.
 */
class HermesUpdateWaitClientTest {
    private val waitingJson = """
        {"name": "hermes-update", "running": true, "exit_code": null, "pid": 4242, "lines": [],
         "action_id": "0123456789abcdef0123456789abcdef", "waiting_for_idle": true, "can_cancel": true,
         "cancelling": false, "cancelled": false, "wait_remaining_s": 238,
         "active_work": [{"kind": "chat", "session_key": "agent:main:local:dm:abc", "session_id": "20261208_101500_abc123",
                          "profile": "default", "title": "Release notes draft", "model": "gpt-5", "current_tool": null,
                          "elapsed_s": 312.4, "waiting_for_user": true, "pid": 900, "job_id": null, "work_id": "w1"}]}
    """.trimIndent()

    @Test
    fun aWaitingStatusNamesItsWorkAndCancelOrForceTargetItsRun() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(json(waitingJson))
            server.enqueue(json("""{"ok": true, "cancelled": true, "pending_exit": true}"""))
            server.enqueue(json("""{"ok": true, "pid": 4242, "name": "hermes-update", "already_running": true, "forced": true}"""))
            val client = HermesUpdateClient(HermesApiClient(server.url("/"), OkHttpClient()))

            val status = client.status()
            val wait = requireNotNull(status.wait)
            client.cancel(wait.actionID)
            val forced = client.force(wait.actionID)

            assertTrue(wait.isWaiting)
            assertEquals(238, wait.secondsLeft)
            assertEquals("0123456789abcdef0123456789abcdef", wait.actionID)
            val work = wait.work.single()
            assertEquals("Release notes draft", work.title)
            assertEquals("20261208_101500_abc123", work.sessionID)
            assertEquals("default", work.profile)
            assertEquals(312, work.elapsedSeconds)
            assertTrue(work.waitsForUser)
            assertTrue(forced)

            val statusRequest = server.takeRequest()
            assertEquals("/api/actions/hermes-update/status", statusRequest.url.encodedPath)
            val cancel = server.takeRequest()
            assertEquals("POST", cancel.method)
            assertEquals("/api/hermes/update/cancel", cancel.url.encodedPath)
            val cancelBody = Json.parseToJsonElement(cancel.body!!.utf8()).jsonObject
            assertEquals("0123456789abcdef0123456789abcdef", cancelBody.getValue("action_id").jsonPrimitive.content)
            val force = server.takeRequest()
            assertEquals("POST", force.method)
            assertEquals("/api/hermes/update", force.url.encodedPath)
            val forceBody = Json.parseToJsonElement(force.body!!.utf8()).jsonObject
            assertTrue(forceBody.getValue("escalate").jsonPrimitive.boolean)
            assertEquals("0123456789abcdef0123456789abcdef", forceBody.getValue("action_id").jsonPrimitive.content)
        } finally {
            server.close()
        }
    }

    @Test
    fun aStatusWithoutWaitingForIdleHasNoWait() {
        val status = decodeHermesUpdateStatus("""{"running": true, "pid": 4242, "lines": []}""")
        assertNull(status.wait)
        assertFalse(decodeHermesUpdateStatus("""{"waiting_for_idle": false, "cancelled": true}""").wait?.isWaiting ?: true)
    }

    private fun json(body: String): MockResponse = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
