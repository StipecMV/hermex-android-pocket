package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wire edges of the blocking-request payloads (#36 / iOS a3bfd683). The host writes flags as
 * booleans *or* as strings depending on how old it is, and its choice vocabulary is not this
 * build's: everything here is about degrading without inventing a permission.
 */
class BotPendingRequestWireEdgeTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun approval(text: String) = BotApprovalRequest.fromJson(json(text))

    private fun question(text: String) = BotQuestionRequest.fromJson(json(text))

    @Test
    fun onlyAlwaysWritesAPermanentRule() {
        assertEquals(
            listOf(BotApprovalRequest.Choice.Always),
            BotApprovalRequest.Choice.entries.filter { it.isPermanent },
        )
        assertEquals(
            listOf("once", "session", "always", "deny"),
            BotApprovalRequest.Choice.entries.map { it.wire },
        )
        assertEquals(BotApprovalRequest.Choice.Deny, BotApprovalRequest.Choice.fromWire("deny"))
        // The wire vocabulary is exact: presentation never leaks into the answer.
        assertNull(BotApprovalRequest.Choice.fromWire("Deny"))
        assertNull(BotApprovalRequest.Choice.fromWire(" deny"))
        assertNull(BotApprovalRequest.Choice.fromWire(""))
    }

    /** An older host sends its flags as strings; the rebuild must read them the same way. */
    @Test
    fun anOldHostsFlagsAreReadWhetherTheyAreBooleansOrStrings() {
        assertEquals(
            listOf(
                BotApprovalRequest.Choice.Once,
                BotApprovalRequest.Choice.Session,
                BotApprovalRequest.Choice.Deny,
            ),
            approval("""{"request_id":"a","allow_permanent":"false"}""")?.choices,
        )
        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            approval("""{"request_id":"a","smart_denied":"true"}""")?.choices,
        )
        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            approval("""{"request_id":"a","allow_session":"false","allow_permanent":true}""")?.choices,
        )
        // A flag that is neither spelling is not a denial: the host's default stands.
        assertEquals(
            listOf(
                BotApprovalRequest.Choice.Once,
                BotApprovalRequest.Choice.Session,
                BotApprovalRequest.Choice.Always,
                BotApprovalRequest.Choice.Deny,
            ),
            approval("""{"request_id":"a","smart_denied":"maybe","allow_session":null}""")?.choices,
        )
    }

    @Test
    fun choicesThatAreNotStringsAreDroppedRatherThanFatal() {
        val request = approval("""{"request_id":"a","choices":["once",7,true,null,{"wire":"deny"},"session"]}""")

        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Session, BotApprovalRequest.Choice.Deny),
            request?.choices,
        )
    }

    @Test
    fun denyIsNeverOfferedTwice() {
        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            approval("""{"request_id":"a","choices":["once"]}""")?.choices,
        )
        assertEquals(
            listOf(BotApprovalRequest.Choice.Deny, BotApprovalRequest.Choice.Once),
            approval("""{"request_id":"a","choices":["deny","once"]}""")?.choices,
        )
    }

    @Test
    fun anEmptyQuestionArrayDegradesInsteadOfCrashing() {
        // An empty batch with a single-question shape alongside it is still one question.
        val single = question("""{"request_id":"c","questions":[],"question":"Which?","choices":["a"]}""")

        assertFalse(single!!.isBatch)
        assertEquals("Which?", single.questions.single().prompt)
        // An empty batch with nothing else is no card at all.
        assertNull(question("""{"request_id":"c","questions":[]}"""))
    }

    @Test
    fun aBlankLockedAnswerIsNotAnAnswer() {
        val request = question(
            """{"request_id":"c","questions":[
                 {"qid":"q0","question":"Which?","choices":["Primary"]}
               ],"answers":{"q0":"   "}}""",
        )

        assertTrue(request!!.isBatch)
        assertFalse(request.questions.single().isAnswered)
        assertEquals(1, request.unansweredCount)
    }

    @Test
    fun blankChoiceLabelsAreDroppedAndTheRestKeepTheirWireIndex() {
        val request = question(
            """{"request_id":"c","question":"Which?","choices":["Primary","   ","Follow-ups"]}""",
        )

        val choices = request!!.questions.single().choices
        assertEquals(listOf("Primary", "Follow-ups"), choices.map { it.wireLabel })
        // The index is the host's position, so an answer can still speak about the right one.
        assertEquals(listOf(0, 2), choices.map { it.id })
    }

    @Test
    fun theRecommendationSuffixIsMatchedCaseInsensitivelyAndRemovedFromTheLabelOnly() {
        val request = question(
            """{"request_id":"c","question":"Which?","choices":[
                 "Primary (recommended)","FOLLOW-UPS (RECOMMENDED)","Other"
               ]}""",
        )

        val choices = request!!.questions.single().choices
        assertEquals(listOf(true, true, false), choices.map { it.isRecommended })
        assertEquals(listOf("Primary", "FOLLOW-UPS", "Other"), choices.map { it.label })
        assertEquals(
            listOf("Primary (recommended)", "FOLLOW-UPS (RECOMMENDED)", "Other"),
            choices.map { it.wireLabel },
        )
    }

    @Test
    fun choicesThatAreNotAnArrayReadAsOpenEnded() {
        listOf("\"Primary\"", "7", "{}", "null").forEach { choices ->
            val request = question("""{"request_id":"c","question":"Which?","choices":$choices}""")

            assertEquals(choices, emptyList<BotQuestionRequest.Choice>(), request?.questions?.single()?.choices)
        }
    }

    @Test
    fun multiSelectIsReadFromEitherSpelling() {
        assertEquals(true, question("""{"request_id":"c","question":"Which?","multi_select":true}""")?.questions?.single()?.allowsMultipleChoices)
        assertEquals(true, question("""{"request_id":"c","question":"Which?","multi_select":"true"}""")?.questions?.single()?.allowsMultipleChoices)
        assertEquals(false, question("""{"request_id":"c","question":"Which?","multi_select":"no"}""")?.questions?.single()?.allowsMultipleChoices)
        assertEquals(false, question("""{"request_id":"c","question":"Which?"}""")?.questions?.single()?.allowsMultipleChoices)
    }

    @Test
    fun everyOutcomeHasItsOwnWordingAndOnlyAnUncertainOneStaysActionable() {
        val messages = BotRequestResolution.Outcome.entries.associateWith { outcome ->
            BotRequestResolution("req-1", outcome).message
        }

        assertEquals(BotRequestResolution.Outcome.entries.size, messages.values.toSet().size)
        assertTrue(messages.values.all { it.isNotBlank() })
        assertTrue(BotRequestResolution("req-1", BotRequestResolution.Outcome.Answered).blocksFurtherAnswers)
        assertTrue(BotRequestResolution("req-1", BotRequestResolution.Outcome.AlreadyResolved).blocksFurtherAnswers)
        assertFalse(BotRequestResolution("req-1", BotRequestResolution.Outcome.Uncertain).blocksFurtherAnswers)
    }
}
