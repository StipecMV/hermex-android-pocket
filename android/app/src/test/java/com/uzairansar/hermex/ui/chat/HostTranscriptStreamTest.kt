package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.transport.HermesEvent
import com.uzairansar.hermex.transport.HermesEventParser
import com.uzairansar.hermex.transport.HermesFrameCodec
import com.uzairansar.hermex.transport.HermesServerFrame
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #3: the host's `message.delta` reaches the transcript once, in `seq` order, and a
 * reconnect's replay never appends the same text again.
 *
 * Frames go in as the socket really delivers them (JSON → `HermesFrameCodec` → `HermesEventParser`),
 * so the ordering and dedupe are tested on the payloads the host sends, not on hand-built events.
 */
class HostTranscriptStreamTest {
    @Test
    fun deltasReachTheTranscriptInSeqOrder() {
        val stream = HostTranscriptStream()

        val started = stream.apply(start(admissionId = "a1"))
        val first = stream.apply(delta("Hel", seq = 1))
        val second = stream.apply(delta("lo", seq = 2))

        assertEquals(listOf(HostTranscriptChange.Started("a1")), started)
        assertEquals(listOf(HostTranscriptChange.Append("Hel")), first)
        assertEquals(listOf(HostTranscriptChange.Append("lo")), second)
        assertEquals("Hello", stream.liveText)
        assertEquals(2, stream.lastSeen)
    }

    @Test
    fun aReconnectsReplayDoesNotAppendTwice() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("Hel", seq = 1))
        stream.apply(delta("lo", seq = 2))

        // The reconnect asks for events since 2 and the host repeats the last event (iOS
        // `deltasInRebuild`): nothing at or below the watermark may append again.
        val replayed = listOf(
            stream.apply(delta("Hel", seq = 1)),
            stream.apply(delta("lo", seq = 2)),
        )
        val fresh = stream.apply(delta(" world", seq = 3))

        assertTrue(replayed.all { it.isEmpty() })
        assertEquals(listOf(HostTranscriptChange.Append(" world")), fresh)
        assertEquals("Hello world", stream.liveText)
        assertEquals(3, stream.lastSeen)
    }

    @Test
    fun aFrameThatArrivesOutOfOrderIsDroppedInsteadOfAppendingLate() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("first", seq = 5))

        val stale = stream.apply(delta("late", seq = 4))

        assertTrue(stale.isEmpty())
        assertEquals("first", stream.liveText)
        assertEquals(5, stream.lastSeen)
    }

    @Test
    fun aDeltaWithoutSeqIsNeverDropped() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))

        stream.apply(delta("a", seq = null))
        stream.apply(delta("b", seq = null))

        assertEquals("ab", stream.liveText)
        assertEquals(0, stream.lastSeen)
    }

    @Test
    fun aTurnTheClientNeverSawStartOpensOnItsFirstDelta() {
        val stream = HostTranscriptStream()

        val changes = stream.apply(delta("late attach", seq = 7))

        assertEquals(
            listOf(HostTranscriptChange.Started(null), HostTranscriptChange.Append("late attach")),
            changes,
        )
        assertEquals("late attach", stream.liveText)
    }

    @Test
    fun aReplayedMessageStartKeepsTheTextItAlreadyBegan() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("half", seq = 1))

        val replayed = stream.apply(start(admissionId = "a1"))

        assertTrue(replayed.isEmpty())
        assertEquals("half", stream.liveText)
    }

    @Test
    fun aNewTurnStartsAFreshRow() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("one", seq = 1))
        stream.apply(complete(admissionId = "a1", status = "completed", text = "one"))

        val next = stream.apply(start(admissionId = "a2"))

        assertEquals(listOf(HostTranscriptChange.Started("a2")), next)
        assertEquals("", stream.liveText)
    }

    @Test
    fun reasoningFeedsTheThinkingRowWithoutTouchingTheReply() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))

        val reasoning = stream.apply(reasoning("weighing it"))

        assertEquals(listOf(HostTranscriptChange.Reasoning("weighing it")), reasoning)
        assertEquals("", stream.liveText)
    }

    @Test
    fun anInterimThatWasAlreadyStreamedIsNotAddedAgain() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("draft", seq = 1))

        val alreadyStreamed = stream.apply(interim("draft", alreadyStreamed = true))
        val repeatedSuffix = stream.apply(interim("draft", alreadyStreamed = null))
        val fresh = stream.apply(interim("final wording", alreadyStreamed = null))

        assertTrue(alreadyStreamed.isEmpty())
        assertTrue(repeatedSuffix.isEmpty())
        assertEquals(listOf(HostTranscriptChange.ReplaceLiveText("draft\n\nfinal wording")), fresh)
        assertEquals("draft\n\nfinal wording", stream.liveText)
    }

    @Test
    fun messageCompleteSettlesTheTurnWithTheHostsReply() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("partial", seq = 1))

        val settled = stream.apply(complete(admissionId = "a1", status = "completed", text = "canonical reply"))
            .single() as HostTranscriptChange.Settled

        assertEquals(HostTurnOutcome.Completed, settled.outcome)
        assertEquals("canonical reply", settled.text)
        // The frame's own payload rides along: the chat reads how the turn ended from it.
        assertEquals("completed", settled.payload["status"]?.jsonPrimitive?.content)
        // Settled twice by a replay: nothing left to settle.
        assertTrue(stream.apply(complete(admissionId = "a1", status = "completed", text = "canonical reply")).isEmpty())
    }

    @Test
    fun anInterruptedOrFailedTurnSaysWhichOutcomeItWas() {
        val interrupted = HostTranscriptStream().also { stream ->
            stream.apply(start(admissionId = "a1"))
            val settled = stream.apply(complete(admissionId = "a1", status = "interrupted", text = null))
                .single() as HostTranscriptChange.Settled
            assertEquals(HostTurnOutcome.Cancelled, settled.outcome)
            assertEquals(null, settled.text)
        }
        val failed = HostTranscriptStream().also { stream ->
            stream.apply(start(admissionId = "a2"))
            val settled = stream.apply(complete(admissionId = "a2", status = "error", text = "the model refused"))
                .single() as HostTranscriptChange.Settled
            assertEquals(HostTurnOutcome.Failed, settled.outcome)
            assertEquals("the model refused", settled.text)
        }

        assertTrue(interrupted.liveText.isEmpty())
        assertTrue(failed.liveText.isEmpty())
    }

    @Test
    fun aWithdrawnQueuedAdmissionDoesNotEndTheRunningTurn() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))

        val withdrawn = stream.apply(
            complete(admissionId = "queued-2", status = "completed", text = null, executionGeneration = false),
        )
        val running = stream.apply(delta("still going", seq = 1))

        assertTrue(withdrawn.isEmpty())
        assertEquals(listOf(HostTranscriptChange.Append("still going")), running)
    }

    @Test
    fun anErrorIsSurfacedWhileTheTurnStaysOpen() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))

        val error = stream.apply(error("model switch failed"))
        val after = stream.apply(delta("resumed", seq = 1))

        assertEquals(listOf(HostTranscriptChange.Failed("model switch failed")), error)
        assertEquals(listOf(HostTranscriptChange.Append("resumed")), after)
        assertEquals("resumed", stream.liveText)
    }

    @Test
    fun eventsThatAreNotTranscriptTextAreLeftToTheirOwnRows() {
        val stream = HostTranscriptStream()

        assertTrue(stream.apply(event("""{"type":"tool.start","payload":{"name":"shell"}}""")).isEmpty())
        assertTrue(stream.apply(event("""{"type":"session.title","payload":{"title":"New"}}""")).isEmpty())
        assertTrue(stream.apply(event("""{"type":"gateway.ping","payload":{}}""")).isEmpty())
    }

    @Test
    fun resetForgetsTheWatermarkOfASessionThatEnded() {
        val stream = HostTranscriptStream()
        stream.apply(start(admissionId = "a1"))
        stream.apply(delta("seen", seq = 4))

        stream.reset()

        assertEquals(0, stream.lastSeen)
        assertEquals("", stream.liveText)
        assertEquals(listOf(HostTranscriptChange.Started("a1")), stream.apply(start(admissionId = "a1")))
    }

    private fun start(admissionId: String): HermesEvent = event(
        """{"type":"message.start","admission_id":"$admissionId","payload":{}}""",
    )

    private fun delta(text: String, seq: Int?): HermesEvent = event(
        """{"type":"message.delta","seq":${seq ?: "null"},"payload":{"text":${quoted(text)}}}""",
    )

    private fun interim(text: String, alreadyStreamed: Boolean?): HermesEvent = event(
        """{"type":"message.interim","payload":{"text":${quoted(text)},"already_streamed":${alreadyStreamed ?: "null"}}}""",
    )

    private fun reasoning(text: String): HermesEvent = event(
        """{"type":"reasoning.delta","payload":{"text":${quoted(text)}}}""",
    )

    private fun complete(
        admissionId: String,
        status: String,
        text: String?,
        executionGeneration: Boolean = true,
    ): HermesEvent = event(
        """{"type":"message.complete","admission_id":"$admissionId",""" +
            """"execution_generation":${if (executionGeneration) 1 else "null"},""" +
            """"payload":{"status":"$status","text":${text?.let(::quoted) ?: "null"}}}""",
    )

    private fun error(message: String): HermesEvent = event(
        """{"type":"error","payload":{"message":${quoted(message)}}}""",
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
