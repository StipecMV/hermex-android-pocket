package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.transport.HermesServerFrame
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
    fun sandboxApprovalsNameTheirFolderOrSiteAndOfferNoSessionChoice() {
        val all = """["once","session","always","deny"]"""
        val folder = approval(
            """{"request_id":"f","kind":"access","path":"~/Projects/my  app","access":"read_write",
               "risk":"Can delete files.","choices":$all}""",
        )
        assertEquals(
            BotApprovalRequest.Target.Folder("~/Projects/my  app", BotApprovalRequest.Target.FolderAccess.ReadWrite),
            folder?.target,
        )
        assertEquals("Can delete files.", folder?.risk)
        assertEquals(
            listOf(BotApprovalRequest.Choice.Once, BotApprovalRequest.Choice.Always, BotApprovalRequest.Choice.Deny),
            folder?.choices,
        )
        assertNull(folder?.scopeLine)

        val site = approval(
            """{"request_id":"s","kind":"network","host":"api.keenable.ai","label":" "}""",
        )
        assertEquals(BotApprovalRequest.Target.Site("api.keenable.ai"), site?.target)

        val future = approval(
            """{"request_id":"p","kind":"printer","command":"lp doc","risk":"x","choices":$all}""",
        )
        assertNull(future?.target)
        assertNull(future?.risk)
        assertEquals(
            listOf(
                BotApprovalRequest.Choice.Once,
                BotApprovalRequest.Choice.Session,
                BotApprovalRequest.Choice.Always,
                BotApprovalRequest.Choice.Deny,
            ),
            future?.choices,
        )
        // A missing path/host or a blank one degrades to the command card.
        assertNull(approval("""{"request_id":"a","kind":"access","path":"  "}""")?.target)
        assertNull(approval("""{"request_id":"n","kind":"network","host":"  "}""")?.target)
    }

    @Test
    fun vaultPromptsAreAnswerableCredentialsWithTheirParams() {
        fun credential(method: String, params: String) = BotServerRequest.from(
            HermesServerFrame.ServerRequest(
                id = "srq-1",
                method = method,
                params = json("""{"session_id":"s-1",$params}"""),
            ),
        )?.pending as? BotPendingRequest.Credential

        val unlock = credential(
            "vault.unlock_prompt",
            "\"backend\":\"onepassword\",\"display_name\":\"1Password\"",
        )!!.credential
        assertEquals(BotCredentialRequest.Kind.VaultUnlock, unlock.kind)
        assertEquals("1Password", unlock.displayName)
        assertEquals("Unlock 1Password", unlock.title)
        assertNull(unlock.detail)
        assertNull(unlock.handling)

        val save = credential(
            "vault.save_login",
            "\"origin\":\"https://github.com\",\"site\":\"github.com\"",
        )!!.credential
        assertEquals(BotCredentialRequest.Kind.VaultSaveLogin, save.kind)
        assertEquals("https://github.com", save.origin)
        assertEquals("github.com", save.site)
        assertEquals("Save a login for github.com?", save.title)

        val code = credential("vault.code", "\"site\":\"github.com\",\"hint\":\"\"").let { it!!.credential }
        assertEquals(BotCredentialRequest.Kind.VaultCode, code.kind)
        assertEquals("Verification code for github.com", code.title)
        assertNull(code.detail)

        val hinted = (BotServerRequest.from(
            HermesServerFrame.ServerRequest(
                id = "srq-1",
                method = "vault.code",
                params = json("""{"session_id":"s-1","hint":"Check your authenticator app"}"""),
            ),
        )?.pending as BotPendingRequest.Credential).credential
        assertEquals("Check your authenticator app", hinted.detail)
        assertEquals("Verification code", hinted.title)

        listOf(unlock, save, code).forEach { credential ->
            assertEquals(true, BotPendingRequest.Credential(credential).isAnswerable)
        }
    }

    @Test
    fun aSaveLoginValueIsOneJsonStringThatNeedsBothFields() {
        assertNull(BotCredentialRequest.saveLoginValue("", "hunter2"))
        assertNull(BotCredentialRequest.saveLoginValue("  ", "hunter2"))
        assertNull(BotCredentialRequest.saveLoginValue("tomsmith", ""))

        val password = "Super \"Secret\" \\Password!"
        val value = BotCredentialRequest.saveLoginValue(" tomsmith ", password)
        assertNotNull(value)
        val login = Json.parseToJsonElement(value!!).jsonObject
        assertEquals("tomsmith", login["identifier"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
        assertEquals(password, login["password"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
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

    /**
     * iOS `BotPendingRequest.Kind.title(_:)` (#1141, #260): a bot's chat names the bot. The
     * Swift test only asserts the two subjects differ; the port pins both, because the copy
     * is what the user reads.
     */
    @Test
    fun aDesktopTaskInABotsChatNamesTheBot() {
        val expected = mapOf(
            BotDesktopTaskRequest.Kind.Tour to "This bot is running a tour in Hermes Desktop.",
            BotDesktopTaskRequest.Kind.TerminalRead to "This bot is reading a terminal on the Mac.",
            BotDesktopTaskRequest.Kind.WindowRead to "This bot is reading a window on the Mac.",
            BotDesktopTaskRequest.Kind.PreviewRead to "This bot is reading the preview pane on the Mac.",
            BotDesktopTaskRequest.Kind.PreviewAct to "This bot is using the preview pane on the Mac.",
        )

        expected.forEach { (kind, title) ->
            assertEquals(kind.wire, title, kind.title(BotDesktopTaskRequest.Subject.Bot))
        }
    }

    /** The same kinds in a regular Hermes chat name Hermes, where the host itself is acting. */
    @Test
    fun aDesktopTaskInAHermesChatNamesHermes() {
        val expected = mapOf(
            BotDesktopTaskRequest.Kind.Tour to "Hermes is running a tour in Hermes Desktop.",
            BotDesktopTaskRequest.Kind.TerminalRead to "Hermes is reading a terminal on the Mac.",
            BotDesktopTaskRequest.Kind.WindowRead to "Hermes is reading a window on the Mac.",
            BotDesktopTaskRequest.Kind.PreviewRead to "Hermes is reading the preview pane on the Mac.",
            BotDesktopTaskRequest.Kind.PreviewAct to "Hermes is using the preview pane on the Mac.",
        )

        expected.forEach { (kind, title) ->
            assertEquals(kind.wire, title, kind.title(BotDesktopTaskRequest.Subject.Hermes))
        }
    }

    /** A surface that names no subject reads as `.bot`, the Swift card's own default. */
    @Test
    fun aDesktopTaskWithoutASubjectNamesTheBot() {
        assertEquals(
            BotDesktopTaskRequest.Subject.Bot,
            BotDesktopTaskRequest(kind = BotDesktopTaskRequest.Kind.Tour, requestId = "srq-1").subject,
        )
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

    /**
     * #678: a lone single-select question answers on a tap of a choice, so the card used to
     * show no Send at all while still offering the free-text field — a typed answer (an
     * "Other" reply) could not be sent. The Send row appears as soon as text is typed.
     */
    @Test
    fun aSingleSelectQuestionGetsASendRowOnceTextIsTyped() {
        assertFalse("no Send while nothing is typed: a tap on a choice answers", questionCardShowsSendRow(submitsOnTap = true, typedAnswerReady = false))
        assertTrue("typed text needs its own Send", questionCardShowsSendRow(submitsOnTap = true, typedAnswerReady = true))
        assertTrue("a batch/multi-select card always has the Send row", questionCardShowsSendRow(submitsOnTap = false, typedAnswerReady = false))
        assertTrue(questionCardShowsSendRow(submitsOnTap = false, typedAnswerReady = true))
    }

    /**
     * #696: iOS keeps Skip on the question card always — a tap-to-answer question (no Send row
     * while nothing is typed) had no way out without answering.
     */
    @Test
    fun theSkipButtonIsAlwaysOnTheQuestionCard() {
        assertEquals(QuestionCardButtons(showSend = false, showSkip = true), questionCardButtons(submitsOnTap = true, typedAnswerReady = false))
        assertEquals(QuestionCardButtons(showSend = true, showSkip = true), questionCardButtons(submitsOnTap = true, typedAnswerReady = true))
        assertEquals(QuestionCardButtons(showSend = true, showSkip = true), questionCardButtons(submitsOnTap = false, typedAnswerReady = false))
    }
}
