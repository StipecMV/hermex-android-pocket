package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.transport.ChatHostSessionPolicy
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HostSessionState
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The repository's host-session seam: the flag decides whether a socket may open at all, and
 * the SSE/REST path is not touched either way (issue #2, "existing SSE path untouched").
 */
class ChatRepositoryHostSessionTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun repository(
        transport: FakeChatHostTransport?,
        enabled: Boolean,
        scope: CoroutineScope,
    ): ChatRepository = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        hostTransport = transport,
        hostSocketsEnabled = enabled,
        hostSessionScope = scope,
    )

    @Test
    fun withTheFlagOffNothingIsDialled() = runTest {
        val transport = FakeChatHostTransport()
        val repository = repository(transport, enabled = false, scope = backgroundScope)

        val result = repository.openHostSession("session-1", "personal")

        assertEquals(ResultState.Error(ChatHostSessionPolicy.DISABLED_REASON), result)
        assertEquals(0, transport.opened)
        assertFalse(repository.canOpenHostSession)
        assertEquals(HostSessionState.Idle, repository.hostSessionState.value)
    }

    @Test
    fun theFlagWithoutATransportFailsClosed() = runTest {
        val repository = repository(transport = null, enabled = true, scope = backgroundScope)

        val result = repository.openHostSession("session-1", "personal")

        assertEquals(ResultState.Error(ChatHostSessionPolicy.DISABLED_REASON), result)
        assertFalse(repository.canOpenHostSession)
    }

    @Test
    fun withTheFlagOnTheSessionAttachesStreamsAndDetaches() = runTest {
        val transport = FakeChatHostTransport()
        val repository = repository(transport, enabled = true, scope = backgroundScope)
        val seen = mutableListOf<HermesEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.hostSessionEvents().collect { seen += it }
        }

        // `openHostSession` suspends until the host answers, so it is started here and settled
        // by `transport.ready` below. It must run on the test scope: a `backgroundScope` task is
        // only drained when the test ends, and `advanceUntilIdle` would never start it.
        val opening = async { repository.openHostSession("session-1", "personal") }
        advanceUntilIdle()
        assertEquals(1, transport.opened)

        transport.ready(canonical = true)
        advanceUntilIdle()
        assertEquals(ResultState.Data(Unit), opening.await())
        assertEquals(
            HostSessionState.Attached("personal", "session-1", canonical = true),
            repository.hostSessionState.value,
        )
        assertEquals(
            "personal",
            transport.sentOf(HermesMethod.SessionResume)!!.params["profile"].toString().trim('"'),
        )

        transport.emphasisDelta("Hello", seq = 1)
        advanceUntilIdle()
        assertEquals(1, seen.size)
        assertEquals("Hello", (seen.single() as HermesEvent.MessageDelta).text)

        repository.closeHostSession()
        assertEquals(1, transport.closed)
        assertTrue(transport.sentOf(HermesMethod.SessionDetach) != null)
        assertEquals(HostSessionState.Idle, repository.hostSessionState.value)
    }

    @Test
    fun theSocketPathMakesNoRestCall() = runTest {
        val transport = FakeChatHostTransport()
        val repository = repository(transport, enabled = true, scope = backgroundScope)

        val opening = async { repository.openHostSession("session-1", "personal") }
        advanceUntilIdle()
        transport.ready()
        advanceUntilIdle()
        opening.await()

        assertEquals("the socket must have carried the attach", 1, transport.opened)
        assertEquals(
            "the attach must not fall back to REST or SSE",
            0,
            server.requestCount,
        )
    }
}
