package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesEventParser
import com.uzairansar.hermex.transport.HermesFrameCodec
import com.uzairansar.hermex.transport.HermesServerFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression cover for the transcript half of #20 at the turn boundary: once `message.complete`
 * settles a turn, the stream must stop appending to it, and a delta the host replays after the
 * turn ended must not resurrect the settled row.
 */
class HostTranscriptTurnBoundaryTest {
    @Test
    fun aDeltaAfterTheTurnSettledOpensANewTurnInsteadOfAppending() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("one", seq = 1))
        stream.apply(complete(admissionId = "a1", status = "completed", text = "one"))

        val next = stream.apply(delta("two", seq = 2))

        assertEquals(
            "a settled row must not grow: the next delta belongs to a new turn",
            listOf(HostTranscriptChange.Started(null), HostTranscriptChange.Append("two")),
            next,
        )
        assertEquals("two", stream.liveText)
    }

    @Test
    fun aReplayedDeltaOfASettledTurnIsStillDropped() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("Hello", seq = 1))
        stream.apply(complete(admissionId = "a1", status = "completed", text = "Hello"))
        assertEquals(1, stream.lastSeen)

        // A reconnect after the turn ended repeats the last event the transcript already applied.
        val replayed = stream.apply(delta("Hello", seq = 1))

        assertTrue("the watermark must survive the end of a turn", replayed.isEmpty())
        assertEquals(1, stream.lastSeen)

        val fresh = stream.apply(delta("next", seq = 2))
        assertEquals(listOf(HostTranscriptChange.Started(null), HostTranscriptChange.Append("next")), fresh)
        assertEquals("next", stream.liveText)
    }

    @Test
    fun aCompleteThatArrivesBeforeAnyTurnIsIgnored() {
        val stream = HostTranscriptStream()

        // A replayed completion of an older turn precedes this client's attach: there is no row
        // to settle, so it must not invent one or move the watermark.
        val changes = stream.apply(complete(admissionId = null, status = "completed", text = "old reply"))

        assertTrue(changes.isEmpty())
        assertEquals(0, stream.lastSeen)
        assertEquals("", stream.liveText)

        assertEquals(
            listOf(HostTranscriptChange.Started(null), HostTranscriptChange.Append("hi")),
            stream.apply(delta("hi", seq = 1)),
        )
    }

    private fun start(admissionId: String): HermesEvent = event(
        """{"type":"message.start","admission_id":"$admissionId","payload":{}}""",
    )

    private fun delta(text: String, seq: Int?): HermesEvent = event(
        """{"type":"message.delta","seq":${seq ?: "null"},"payload":{"text":${quoted(text)}}}""",
    )

    private fun complete(admissionId: String?, status: String, text: String?): HermesEvent = event(
        """{"type":"message.complete",""" +
            (admissionId?.let { """"admission_id":"$it",""" } ?: "") +
            """"execution_generation":1,""" +
            """"payload":{"status":"$status","text":${text?.let(::quoted) ?: "null"}}}""",
    )

    /** One `session.events` frame exactly as the host wraps it. */
    private fun event(params: String): HermesEvent {
        val frame = requireNotNull(
            HermesFrameCodec.decode("""{"jsonrpc":"2.0","method":"event","params":$params}"""),
        ) { "the codec did not read the frame: $params" }
        return HermesEventParser.parse(frame as HermesServerFrame.Event)
    }

    private fun quoted(value: String): String = "\"" + value.replace("\"", "\\\"") + "\""
}
