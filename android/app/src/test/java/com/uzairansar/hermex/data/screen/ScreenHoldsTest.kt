package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.data.secure.SecretStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Handing back every hold on a server from outside a Screen view, as iOS `ScreenHolds.handBackAll`
 * does (`Features/Screen/ScreenControl.swift:117-125,156-185`).
 */
class ScreenHoldsTest {
    private class MemorySecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
        override fun clearPrefix(prefix: String) {
            values.keys.toList().filter { it.startsWith(prefix) }.forEach(values::remove)
        }
        override fun update(transform: (Map<String, String>) -> Map<String, String>) {
            val updated = transform(values.toMap())
            values.clear()
            values.putAll(updated)
        }
    }

    private class FakeClient(
        private val fail: Boolean = false,
        private val hang: Boolean = false,
    ) : ScreenHostCalls {
        val releases = mutableListOf<Pair<ScreenSource, List<String>>>()
        var closeCount = 0

        override suspend fun release(source: ScreenSource, viewerIds: List<String>): ScreenLease {
            releases += source to viewerIds
            if (hang) delay(60_000)
            if (fail) throw IOException("host unreachable")
            return ScreenLease(ScreenLease.Holder.Agent, null)
        }

        override suspend fun status(source: ScreenSource): ScreenStatus = error("unused")
        override suspend fun observe(source: ScreenSource): ScreenObservation = error("unused")
        override fun streamUrl(source: ScreenSource, ticket: String): String = error("unused")
        override suspend fun acquire(source: ScreenSource, viewerId: String): ScreenLease = error("unused")
        override suspend fun releaseAny(source: ScreenSource): ScreenLease = error("unused")
        override suspend fun start(source: ScreenSource) = error("unused")
        override suspend fun stop(source: ScreenSource, force: Boolean) = error("unused")
        override suspend fun removePlugin() = error("unused")
        override suspend fun pluginState(): ScreenPlugin.State = error("unused")
        override fun jpegDecoder(): RfbJpegDecoder = RfbJpegDecoder { null }
        override fun close() {
            closeCount += 1
        }
    }

    private val holds = ScreenHoldStore(MemorySecrets())

    private fun hold(ids: List<String> = listOf("v-1"), source: ScreenSource = ScreenSource.BotDesktop) =
        ScreenHold(ids, true, 1_000L, source)

    @Test
    fun handingBackReleasesEveryHoldAndForgetsWhatTheHostAnswered() = runTest {
        holds.save(hold(listOf("old", "new"), ScreenSource.BotDesktop), SERVER, "work")
        holds.save(hold(listOf("v-chat"), ScreenSource.HostDesktop), SERVER, "chat")
        val clients = mapOf("work" to FakeClient(), "chat" to FakeClient())

        ScreenHolds.handBackAll(SERVER, holds, { clients[it] })

        assertEquals(listOf(ScreenSource.BotDesktop to listOf("old", "new")), clients.getValue("work").releases)
        assertEquals(listOf(ScreenSource.HostDesktop to listOf("v-chat")), clients.getValue("chat").releases)
        assertNull(holds.hold(SERVER, "work"))
        assertNull(holds.hold(SERVER, "chat"))
        assertTrue("each client is closed", clients.values.all { it.closeCount == 1 })
    }

    @Test
    fun aHoldTheHostCannotReachStaysSaved() = runTest {
        holds.save(hold(), SERVER, "work")
        val client = FakeClient(fail = true)

        ScreenHolds.handBackAll(SERVER, holds, { client })

        assertEquals(1, client.releases.size)
        assertEquals(listOf("v-1"), holds.hold(SERVER, "work")?.viewerIds)
        assertEquals(1, client.closeCount)
    }

    @Test
    fun noHoldsMeansNoClientIsBuilt() = runTest {
        var calls = 0

        ScreenHolds.handBackAll(SERVER, holds, { calls += 1; FakeClient() })

        assertEquals(0, calls)
    }

    @Test
    fun aHoldOnAnotherServerIsUntouched() = runTest {
        holds.save(hold(), OTHER_SERVER, "work")
        var calls = 0

        ScreenHolds.handBackAll(SERVER, holds, { calls += 1; FakeClient() })

        assertEquals(0, calls)
        assertEquals(listOf("v-1"), holds.hold(OTHER_SERVER, "work")?.viewerIds)
    }

    @Test
    fun aHandBackPastTheDeadlineStopsAndKeepsTheHold() = runTest {
        holds.save(hold(), SERVER, "work")
        val client = FakeClient(hang = true)

        ScreenHolds.handBackAll(SERVER, holds, { client }, deadlineMillis = 4_000L)

        assertEquals(listOf("v-1"), holds.hold(SERVER, "work")?.viewerIds)
        assertEquals(1, client.closeCount)
    }

    private companion object {
        const val SERVER = "https://a.test/"
        const val OTHER_SERVER = "https://b.test/"
    }
}
