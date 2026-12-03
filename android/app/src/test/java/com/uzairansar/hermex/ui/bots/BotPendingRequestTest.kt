package com.uzairansar.hermex.ui.bots

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parsing the host's blocking-request payloads (iOS `BotPendingRequestParsingTests`, commit
 * `a3bfd683`). Everything here is pure, so it pins the wire contract without a socket.
 */
class BotPendingRequestTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private fun approval(text: String) = BotApprovalRequest.fromJson(json(text))

    private fun question(text: String) = BotQuestionRequest.fromJson(json(text))

    @Test
    fun approvalKeepsTheHostsOwnChoiceSet() {
        val request = approval(
            """{"request_id":"req-1","command":"  rm -rf build  ",
               "description":"recursive delete","choices":["once","session","always","deny"]}""",
        )

        assertNotNull(request)
        assertEquals("req-1", request!!.requestId)
        assertEquals("rm -rf build", request.command)
        assertEquals("recursive delete", request.consequence)
        assertEquals(
            listOf(
                BotApprovalRequest.Choice.Once,
                BotApprovalRequest.Choice.Session,
                BotApprovalRequest.Choice.Always,
                BotApprovalRequest.Choice.Deny,
            ),
            request.choices,
        )
    }

    @Test
    fun approvalDropsUnknownChoicesAndAlwaysOffersDeny() {
        val request = approval("""{"request_id":"req-2","choices":["once","teleport"]}""")

        assertEquals(listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny), request?.choices)
    }

    /** A host old enough to omit `choices` still gets the gateway's own rules. */
    @Test
    fun approvalRebuildsOmittedChoicesFromTheHostsFlags() {
        assertEquals(
            listOf(
                BotApprovalRequest.Choice.Once,
                BotApprovalRequest.Choice.Session,
                BotApprovalRequest.Choice.Always,
                BotApprovalRequest.Choice.Deny,
            ),
            approval("""{"request_id":"a"}""")?.choices,
        )
        assertEquals(
            listOf(
                BotApprovalRequest.Choice.Once,
                BotApprovalRequest.Choice.Session,
                BotApprovalRequest.Choice.Deny,
            ),
            approval("""{"request_id":"a","allow_permanent":false}""")?.choices,
        )
        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            approval("""{"request_id":"a","smart_denied":true}""")?.choices,
        )
        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Deny),
            approval("""{"request_id":"a","allow_session":false}""")?.choices,
        )
    }

    /**
     * A host that renames every choice must not have a permission invented for it. Deny is
     * the only thing safe to offer when none of the list parses.
     */
    @Test
    fun anApprovalWhoseChoicesAreAllUnknownOffersOnlyDeny() {
        val request = approval(
            """{"request_id":"req-9","command":"rm -rf /","allow_permanent":true,
               "choices":["allow_forever","nope"]}""",
        )

        assertEquals(listOf(BotApprovalRequest.Choice.Deny), request?.choices)
        // An explicitly empty list is the host offering nothing, not an old host.
        assertEquals(
            listOf(BotApprovalRequest.Choice.Deny),
            approval("""{"request_id":"req-10","choices":[]}""")?.choices,
        )
    }

    /**
     * A present `choices` that is not a list is not an older host: the phone offers nothing
     * the host did not sanction, so Deny is the only safe answer (issue #243).
     */
    @Test
    fun aPresentChoicesThatIsNotAListOffersOnlyDeny() {
        listOf("\"once\"", "null", "7", "{\"wire\":\"always\"}", "true").forEach { choices ->
            val request = approval(
                """{"request_id":"req-11","command":"rm -rf /","allow_permanent":true,
                   "allow_session":true,"smart_denied":false,"choices":$choices}""",
            )

            assertEquals(choices, listOf(BotApprovalRequest.Choice.Deny), request?.choices)
        }
    }

    /** `pattern_keys` wins; an older host's single `pattern_key` is the same one-element list. */
    @Test
    fun approvalKeepsTheKeysItsAllowsWouldWrite() {
        val plural = approval(
            """{"request_id":"a","pattern_keys":["rm -rf build ","git push"],"pattern_key":"ignored"}""",
        )
        assertEquals(listOf("rm -rf build", "git push"), plural?.patternKeys)

        val single = approval("""{"request_id":"a","pattern_key":"  rm -rf build  "}""")
        assertEquals(listOf("rm -rf build"), single?.patternKeys)
        // The host sent neither, so there is nothing to allowlist.
        assertEquals(emptyList<String>(), approval("""{"request_id":"a"}""")?.patternKeys)
        // Blank and non-string keys are dropped rather than allowlisted.
        assertEquals(
            listOf("rm -rf build"),
            approval("""{"request_id":"a","pattern_keys":[" ",7,null,"rm -rf build"]}""")?.patternKeys,
        )
    }

    @Test
    fun approvalCarriesTheToolNameAndFolderTheHostSent() {
        val request = approval(
            """{"request_id":"a","cwd":" /Users/dev/project ","tool_name":"  mcp__files__write ",
               "pattern_keys":["plugin_rule:custom"]}""",
        )

        assertEquals("/Users/dev/project", request?.workingDirectory)
        assertEquals("mcp__files__write", request?.toolName)
        // A blank field is absent, not an empty string the card would draw.
        assertNull(approval("""{"request_id":"a","cwd":"   ","tool_name":""}""")?.workingDirectory)
        assertNull(approval("""{"request_id":"a","cwd":"   ","tool_name":""}""")?.toolName)
    }

    @Test
    fun approvalWithoutARequestIdIsNotShown() {
        assertNull(approval("""{"command":"rm -rf /"}"""))
        assertNull(approval("""{"request_id":""}"""))
        assertNull(approval("""{"request_id":"   "}"""))
        assertNull(BotApprovalRequest.fromJson(null))
    }

    @Test
    fun singleQuestionCarriesNoQuestionIdAndStripsTheRecommendationLabel() {
        val request = question(
            """{"request_id":"clr-1","question":"Which mailbox first?",
               "choices":["Primary (Recommended)","Follow-ups"]}""",
        )

        assertNotNull(request)
        assertEquals("clr-1", request!!.requestId)
        assertFalse(request.isBatch)
        val only = request.questions.single()
        assertNull(only.wireId)
        assertEquals("Which mailbox first?", only.prompt)
        assertEquals(listOf("Primary", "Follow-ups"), only.choices.map { it.label })
        // The answer echoes the host's own label back; only presentation is stripped.
        assertEquals(
            listOf("Primary (Recommended)", "Follow-ups"),
            only.choices.map { it.wireLabel },
        )
        assertEquals(listOf(true, false), only.choices.map { it.isRecommended })
    }

    @Test
    fun openEndedQuestionHasNoChoices() {
        val request = question("""{"request_id":"clr-2","question":"What should I name it?","choices":null}""")

        assertEquals(emptyList<BotQuestionRequest.Choice>(), request?.questions?.single()?.choices)
        assertEquals(false, request?.questions?.single()?.allowsMultipleChoices)
    }

    @Test
    fun batchQuestionsKeepWireIdsOrderAndLockedAnswers() {
        val request = question(
            """{"request_id":"clr-3","questions":[
                 {"qid":"q0","question":"Which mailbox?","choices":["Primary"],"multi_select":false},
                 {"qid":"q1","question":"Newsletters?","choices":["Archive","Unsubscribe"],"multi_select":true}
               ],"answers":{"q0":"Primary"}}""",
        )

        assertNotNull(request)
        assertTrue(request!!.isBatch)
        assertEquals(listOf("q0", "q1"), request.questions.map { it.wireId })
        assertEquals(listOf(true, false), request.questions.map { it.isAnswered })
        assertEquals(1, request.unansweredCount)
        assertEquals(true, request.questions.last().allowsMultipleChoices)
        assertEquals("Primary", request.questions.first().lockedAnswer)
    }

    @Test
    fun questionWithNoReadableContentIsNotShown() {
        assertNull(question("""{"request_id":"clr-4"}"""))
        assertNull(question("""{"request_id":"clr-4","question":"   "}"""))
        assertNull(question("""{"question":"orphan"}"""))
        assertNull(question("""{"request_id":"clr-4","questions":[{"qid":"q0"}]}"""))
        assertNull(BotQuestionRequest.fromJson(null))
    }

    @Test
    fun multiSelectAnswerIsAJsonArrayString() {
        val answer = BotQuestionAnswer("q1", listOf("Archive", "Unsubscribe"))

        assertEquals("""["Archive","Unsubscribe"]""", answer.text)
    }

    @Test
    fun aResolutionScopesItsVerdictToTheRequestItDescribes() {
        val answered = BotRequestResolution("req-1", BotRequestResolution.Outcome.Answered)
        val uncertain = BotRequestResolution("req-1", BotRequestResolution.Outcome.Uncertain)

        assertTrue(answered.blocksFurtherAnswers)
        assertTrue(BotRequestResolution("req-1", BotRequestResolution.Outcome.AlreadyResolved).blocksFurtherAnswers)
        // An unknown outcome warns instead of locking the user out; the phone still never
        // resends by itself.
        assertFalse(uncertain.blocksFurtherAnswers)
        assertEquals("req-1", uncertain.requestId)
    }
}
