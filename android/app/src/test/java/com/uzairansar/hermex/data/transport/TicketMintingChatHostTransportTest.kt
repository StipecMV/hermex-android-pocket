package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesCapabilities
import com.uzairansar.hermex.transport.HermesProbeOutcome
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.transport.HermesTransportState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dashboard's socket ticket (#158): one `POST /api/auth/ws-ticket` before every attempt,
 * because a ticket is single-use — a reconnect that re-presents the old one is refused by the
 * host (iOS `HermesConnection.gatewayUpgrade` mints per attempt).
 *
 * The wrapper exists because [ChatHostTransport.open] is synchronous while minting is a REST
 * call: it answers `Connecting` at once, mints off the caller's thread, and only then dials.
 */
class TicketMintingChatHostTransportTest {

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val built = mutableListOf<Pair<String, FakeChatHostTransport>>()
    private val listener = RecordingListener()

    /** How many tickets the host handed out; a nth call answers `ticket-<n>`. */
    private var mintedTickets = 0
    private var ticketAnswer: suspend () -> String? = { "ticket-${++mintedTickets}" }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun transport(): TicketMintingChatHostTransport = TicketMintingChatHostTransport(
        scope = scope,
        mintTicket = { ticketAnswer() },
        build = { ticket ->
            FakeChatHostTransport().also { built += ticket to it }
        },
    )

    @Test
    fun theUpgradeCarriesTheMintedTicket() {
        val transport = transport()

        transport.open(listener)

        assertEquals(1, transport.minted)
        assertEquals(listOf("ticket-1"), built.map { it.first })
        assertEquals(1, built.single().second.opened)
        assertEquals(HermesTransportState.Connecting, transport.state)
        assertTrue(listener.failures.isEmpty())
    }

    @Test
    fun everyAttemptMintsAFreshTicket() {
        val transport = transport()
        transport.open(listener)
        val first = built.single().second

        transport.open(listener)

        assertEquals(2, transport.minted)
        assertEquals(listOf("ticket-1", "ticket-2"), built.map { it.first })
        assertEquals("the replaced socket must be closed, not leaked", 1, first.closed)
        assertEquals("replacing the socket", first.closeReason)
    }

    @Test
    fun anOpenDashboardMintsAPageTokenForItsSocket() {
        val pageBuilt = mutableListOf<Pair<String, FakeChatHostTransport>>()
        val transport = TicketMintingChatHostTransport(
            scope = scope,
            mintTicket = { error("a ticket must not be minted for an open dashboard") },
            build = { error("the ticket transport must not be built") },
            mintPageToken = { "page-token-1" },
            buildPageToken = { token -> FakeChatHostTransport().also { pageBuilt += token to it } },
        )

        transport.open(listener)

        assertEquals(1, transport.minted)
        assertEquals(listOf("page-token-1"), pageBuilt.map { it.first })
        assertEquals(1, pageBuilt.single().second.opened)
        assertTrue(listener.failures.isEmpty())
    }

    @Test
    fun aHostWithoutTheRouteIsReportedAsNoTicket() {
        ticketAnswer = { null }
        val transport = transport()

        transport.open(listener)

        assertEquals(listOf(TicketMintingChatHostTransport.NO_TICKET_REASON), listener.failures)
        assertEquals(HermesTransportState.Disconnected, transport.state)
        assertEquals(emptyList<Pair<String, FakeChatHostTransport>>(), built)
    }

    @Test
    fun aFailedMintIsAlsoNoTicket() {
        ticketAnswer = { throw IllegalStateException("404") }
        val transport = transport()

        transport.open(listener)

        assertEquals(listOf(TicketMintingChatHostTransport.NO_TICKET_REASON), listener.failures)
    }

    /** Hermes 1.0.0's batch-ticket refusal (#1906) is the host's words, not "no socket here". */
    @Test
    fun aRefusedTicketCarriesTheHostsDetailAndIsNotRetried() {
        ticketAnswer = { throw com.uzairansar.hermex.core.network.HostSocketTicketRefused("Batch ticket needs {sockets: [...]} or {socket, count}") }
        val transport = transport()

        transport.open(listener)

        assertEquals(
            listOf("The server rejected the request: Batch ticket needs {sockets: [...]} or {socket, count}"),
            listener.unrecoverable,
        )
        assertEquals(emptyList<Pair<String, FakeChatHostTransport>>(), built)
        assertEquals(HermesTransportState.Disconnected, transport.state)
    }

    @Test
    fun nothingIsWrittenBeforeTheTicketLands() {
        ticketAnswer = { null }
        val transport = transport()
        transport.open(listener)

        assertNull(transport.send("session.resume", JsonObject(emptyMap()), null))
        assertNull(transport.ping())
        assertEquals(HermesProbeOutcome.NOT_OPEN, transport.probe(1_000))
        assertEquals(0L, transport.lastFrameAtMillis)
    }

    @Test
    fun callsAfterTheUpgradeGoToTheMintedSocket() {
        val transport = transport()
        transport.open(listener)
        val socket = built.single().second

        socket.ready()
        transport.send("session.resume", JsonObject(emptyMap()), null)
        transport.ping()
        transport.probe(1_000)

        assertEquals(listOf("session.resume", "gateway.ping"), socket.methods())
        assertEquals(1, socket.probes)
        assertEquals(socket.state, transport.state)
    }

    @Test
    fun closingTheWrapperClosesTheSocketUnderIt() {
        val transport = transport()
        transport.open(listener)
        val socket = built.single().second

        transport.close("chat left the screen")

        assertEquals(1, socket.closed)
        assertEquals("chat left the screen", socket.closeReason)
        assertEquals(HermesTransportState.Disconnected, transport.state)
        assertEquals(HermesCapabilities.Unknown, transport.capabilities)
    }

    private class RecordingListener : ChatHostTransport.Listener {
        val failures = mutableListOf<String>()
        val unrecoverable = mutableListOf<String>()
        val states = mutableListOf<HermesTransportState>()

        override fun onState(state: HermesTransportState) {
            states += state
        }

        override fun onFrame(frame: HermesServerFrame) = Unit

        override fun onFailure(message: String) {
            failures += message
        }

        override fun onUnrecoverableFailure(message: String) {
            unrecoverable += message
        }
    }
}
