package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `/btw` side panel's pure model (iOS `HermesBtw` / `HermesChatSideTasks.btw`,
 * `HermesChatSideTasks.swift:7-283`): one question at a time, completion matched by task id,
 * early completion claimed by the reply, lost frames becoming unavailable, and close ignoring
 * a late answer.
 */
class HermesBtwPanelPolicyTest {

    @Test
    fun questionIsTrimmedAndBlankIsRefused() {
        assertEquals("What changed?", HermesBtwPolicy.question("  What changed?  "))
        assertNull(HermesBtwPolicy.question("   "))
    }

    @Test
    fun completePayloadReadsTaskIdAndText() {
        val completion = HermesBtwPolicy.complete(obj("""{"task_id":"btw_1","text":"The answer"}"""))
        assertEquals(HermesBtwCompletion("btw_1", "The answer"), completion)
        assertNull(HermesBtwPolicy.complete(obj("""{"text":"no task"}""")))
        assertNull(HermesBtwPolicy.complete(obj("""{"task_id":"   ","text":"blank task"}""")))
    }

    @Test
    fun aCompletionMatchesOnlyTheConfirmedTaskId() {
        val panel = HermesBtwPanel()
        panel.ask("ask-1", "What changed?")
        assertTrue(panel.isAsking)
        panel.acceptTaskId("ask-1", "btw_1")

        panel.receiveComplete("btw_2", "another ask's answer")
        assertEquals(HermesBtwState.Waiting, panel.btw?.state)

        panel.receiveComplete("btw_1", "The answer")
        assertEquals(HermesBtwState.Answered("The answer"), panel.btw?.state)
        assertFalse(panel.isAsking)
        panel.close()
    }

    @Test
    fun anEarlyCompletionIsClaimedWhenTheReplyNamesItsTask() {
        val panel = HermesBtwPanel()
        panel.ask("ask-1", "What changed?")
        panel.beginStart()

        panel.receiveComplete("btw_1", "Arrived early")
        assertEquals(HermesBtwState.Waiting, panel.btw?.state)

        panel.acceptTaskId("ask-1", "btw_1")
        assertEquals("btw_1", panel.btw?.taskId)
        assertEquals(HermesBtwState.Answered("Arrived early"), panel.btw?.state)
        panel.endStart()
        panel.close()
    }

    @Test
    fun aCompletionOutsideAnAskIsIgnored() {
        val panel = HermesBtwPanel()
        panel.receiveComplete("btw_1", "Not ours")
        assertNull(panel.btw)
    }

    @Test
    fun aReplyWithoutATaskIdMarksTheAnswerUnavailable() {
        val panel = HermesBtwPanel()
        panel.ask("ask-1", "What changed?")
        panel.acceptTaskId("ask-1", null)
        assertEquals(HermesBtwState.Unavailable, panel.btw?.state)
    }

    @Test
    fun lostReplayFramesMarkAWaitingQuestionUnavailable() {
        val panel = HermesBtwPanel()
        panel.ask("ask-1", "What changed?")
        panel.didReplayLostFrames()
        assertEquals(HermesBtwState.Unavailable, panel.btw?.state)
    }

    @Test
    fun closingIgnoresTheAnswerThatArrivesLater() {
        val panel = HermesBtwPanel()
        panel.ask("ask-1", "What changed?")
        panel.acceptTaskId("ask-1", "btw_1")
        panel.close()
        panel.receiveComplete("btw_1", "Late answer")
        assertNull(panel.btw)
    }

    @Test
    fun forgettingChatDropsTheQuestionAndUnclaimedCompletions() {
        val panel = HermesBtwPanel()
        panel.ask("ask-1", "What changed?")
        panel.beginStart()
        panel.receiveComplete("btw_1", "Arrived early")
        panel.forgetChat()
        assertNull(panel.btw)

        panel.ask("ask-2", "New chat")
        panel.acceptTaskId("ask-2", "btw_1")
        assertEquals(HermesBtwState.Waiting, panel.btw?.state)
    }

    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject
}
