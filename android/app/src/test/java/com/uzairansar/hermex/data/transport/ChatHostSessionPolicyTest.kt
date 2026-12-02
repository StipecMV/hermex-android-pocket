package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which chat transport a server's kind earns (#158): a dashboard opens the `/api/ws` gateway
 * with a ticket, a webui and an unclassified host keep `/api/chat/stream`.
 *
 * The policy is the only place that turns the Add Server probe's answer into a transport, so
 * every branch is asserted here rather than in a screen.
 */
class ChatHostSessionPolicyTest {

    @Test
    fun aDashboardOpensTheHostSocket() {
        assertEquals(ChatHostDecision.HostSocket, ChatHostSessionPolicy.forKind(ServerKind.Dashboard))
    }

    @Test
    fun aWebuiKeepsTheSseStream() {
        assertEquals(
            ChatHostDecision.Sse(ChatHostSessionPolicy.WEBUI_REASON),
            ChatHostSessionPolicy.forKind(ServerKind.Webui),
        )
    }

    /** A record saved before the kind existed, or a host nobody classified: SSE, never a guess. */
    @Test
    fun anUnclassifiedHostKeepsTheSseStream() {
        assertEquals(
            ChatHostDecision.Sse(ChatHostSessionPolicy.WEBUI_REASON),
            ChatHostSessionPolicy.forKind(kind = null),
        )
    }

    @Test
    fun aBuildWithoutTheSocketPathKeepsTheSseStreamEvenOnADashboard() {
        assertEquals(
            ChatHostDecision.Sse(ChatHostSessionPolicy.DISABLED_REASON),
            ChatHostSessionPolicy.forKind(ServerKind.Dashboard, enabled = false),
        )
    }

    @Test
    fun theSocketPathIsOnInThisBuild() {
        assertTrue(ChatHostSessionPolicy.ENABLED_BY_DEFAULT)
    }

    @Test
    fun aDecisionWithoutATransportFailsClosed() {
        assertFalse(ChatHostSessionPolicy.mayOpen(ChatHostDecision.HostSocket, transport = null))
        assertFalse(
            ChatHostSessionPolicy.mayOpen(
                ChatHostDecision.Sse(ChatHostSessionPolicy.WEBUI_REASON),
                transport = FakeChatHostTransport(),
            ),
        )
        assertTrue(
            ChatHostSessionPolicy.mayOpen(ChatHostDecision.HostSocket, transport = FakeChatHostTransport()),
        )
    }

    /** The legacy two-argument form keeps its meaning: a build flag and a transport. */
    @Test
    fun theLegacyFormStillAnswersForAFlagAndATransport() {
        assertTrue(ChatHostSessionPolicy.mayOpen(enabled = true, transport = FakeChatHostTransport()))
        assertFalse(ChatHostSessionPolicy.mayOpen(enabled = false, transport = FakeChatHostTransport()))
    }
}
