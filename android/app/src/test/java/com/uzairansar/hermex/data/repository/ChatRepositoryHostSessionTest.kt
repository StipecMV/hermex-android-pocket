package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.network.HermesApiClient
import com.uzairansar.hermex.core.network.SseStreamClient
import com.uzairansar.hermex.data.db.ServerCacheOwnership
import com.uzairansar.hermex.data.transport.ChatHostSessionPolicy
import com.uzairansar.hermex.data.transport.FakeChatHostTransport
import com.uzairansar.hermex.data.transport.HostSessionState
import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesNetworkPath
import com.uzairansar.hermex.transport.HermesProbePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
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
        networkPaths: Flow<HermesNetworkPath> = emptyFlow(),
    ): ChatRepository = ChatRepository(
        client = HermesApiClient(server.url("/"), OkHttpClient()),
        cacheDao = RecordingCacheDao(),
        cacheOwnership = ServerCacheOwnership(),
        sse = SseStreamClient(server.url("/"), OkHttpClient()) { emptyList() },
        hostTransport = transport,
        hostSocketsEnabled = enabled,
        hostSessionScope = scope,
        networkPaths = networkPaths,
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

    /**
     * The connectivity seam (#158): a network path the app reports must reach the open socket.
     * That is the production caller `PHASES.md` recorded as missing — the policy existed and
     * nothing collected `ConnectivityManager`'s callback.
     *
     * The probe blocks for up to 8 s, so [com.uzairansar.hermex.data.transport.ChatHostLiveness]
     * runs it on `Dispatchers.IO`; the assertion therefore waits on the fake's counter instead of
     * assuming the hop finished with the test scheduler.
     */
    @Test
    fun aNetworkPathChangeProbesTheOpenSocket() = runTest {
        // The starting path is queued before the session subscribes (replay), so the collector
        // always sees "wifi" first and it is never news by itself.
        val paths = MutableSharedFlow<HermesNetworkPath>(replay = 2)
        paths.tryEmit(HermesNetworkPath(satisfied = true, interfaces = listOf("wifi")))
        val transport = FakeChatHostTransport()
        // A real dispatcher: the driver's own 15 s heartbeat must not be virtualised into a loop
        // while `advanceUntilIdle` settles the attach.
        val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = repository(transport, enabled = true, scope = hostScope, networkPaths = paths)
        try {
            val opening = async { repository.openHostSession("session-1", "personal") }
            advanceUntilIdle()
            transport.ready(canonical = true)
            advanceUntilIdle()
            opening.await()

            // The handover must be news *after* the attach. `HermesProbePolicy.mayProbe` ignores
            // path changes while the socket is closed or handshaking, so replaying both paths up
            // front let a loaded CI runner consume the handover before `ready` and drop it — the
            // #186 flake survived the wider wait budget because the probe was never started, not
            // because it was slow. Emitting it here (the flow replays it to a late collector)
            // makes exactly one probe reach the fake in every ordering.
            paths.tryEmit(HermesNetworkPath(satisfied = true, interfaces = listOf("cellular")))

            // The probe hops to IO for its 8 s deadline; the counter moves on that thread.
            awaitProbes(transport, expected = 1)

            assertEquals("a Wi-Fi → cellular handover must probe the socket", 1, transport.probes)
        } finally {
            hostScope.cancel()
        }
    }

    /**
     * Wait for the probe counter, budgeting more than the probe's own deadline
     * ([HermesProbePolicy.DEADLINE_MILLIS]): [com.uzairansar.hermex.data.transport.ChatHostLiveness]
     * launches it on the session scope and hops to `Dispatchers.IO`, so a loaded CI runner can spend
     * seconds getting there. A 5 s budget asserted on an 8 s operation was a flake by construction
     * (#186); widening it exposed the second half of the same flake — the handover was replayed
     * before the handshake and `HermesProbePolicy.mayProbe` dropped it, so the wait ran out with the
     * probe never started. The change is now emitted only after `opening.await()`, so this budget
     * covers dispatch latency alone.
     */
    private fun awaitProbes(transport: FakeChatHostTransport, expected: Int) {
        val deadline = System.currentTimeMillis() + HermesProbePolicy.DEADLINE_MILLIS + 7_000
        while (transport.probes < expected && System.currentTimeMillis() < deadline) Thread.sleep(10)
    }
}
