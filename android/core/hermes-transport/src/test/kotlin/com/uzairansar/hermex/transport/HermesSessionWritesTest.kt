package com.uzairansar.hermex.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The four session writes in both host dialects, shaped after iOS `HermesCall.params` /
 * `canonicalParams` and `BotTransport.mutateStoredSession` at v2.2.0.
 */
class HermesSessionWritesTest {
    @Test
    fun aCreateNamesTheProfileAndSourceAndSendsOnlyWhatIsSet() {
        assertEquals(
            """{"profile":"work","source":"gui"}""",
            HermesSessionWrites.request(HermesSessionWrite.Create(profile = "work")).params.toString(),
        )

        val titled = HermesSessionWrites.request(
            HermesSessionWrite.Create(
                profile = "work",
                title = "Bot Chat",
                hidden = true,
                followProfileConfig = true,
            ),
        ).params.toString()

        assertEquals(HermesMethod.SessionCreate, HermesSessionWrites.request(HermesSessionWrite.Create("work")).method)
        assertEquals(
            """{"profile":"work","source":"gui","title":"Bot Chat","hidden":true,"follow_profile_config":true}""",
            titled,
        )
    }

    @Test
    fun aClearCreateCarriesItsFolderAndModel() {
        val params = HermesSessionWrites.request(
            HermesSessionWrite.Create(
                profile = "work",
                cwd = "/src/app",
                modelId = "gpt-5",
                modelProvider = "openai",
            ),
        ).params.toString()

        assertEquals(
            """{"profile":"work","source":"gui","cwd":"/src/app","model":"gpt-5","provider":"openai"}""",
            params,
        )
    }

    @Test
    fun aRenameIsTheSessionAndItsTitle() {
        val request = HermesSessionWrites.request(HermesSessionWrite.Rename("s-1", "Deploy notes"))

        assertEquals(HermesMethod.SessionTitle, request.method)
        assertEquals("""{"session_id":"s-1","title":"Deploy notes"}""", request.params.toString())
    }

    @Test
    fun aDeleteNamesTheSessionAndProfileNeverASessionKey() {
        val request = HermesSessionWrites.request(HermesSessionWrite.Delete(profile = "work", sessionId = "s-1"))

        assertEquals(HermesMethod.SessionDelete, request.method)
        assertEquals("""{"session_id":"s-1","profile":"work"}""", request.params.toString())
        assertFalse(request.params.toString().contains("session_key"))
    }

    @Test
    fun aBranchSendsOnlyTheNameAndCountItWasGiven() {
        assertEquals(
            """{"session_id":"s-1"}""",
            HermesSessionWrites.request(HermesSessionWrite.Branch("s-1")).params.toString(),
        )
        assertEquals(
            """{"session_id":"s-1","name":"Copy plan","count":20}""",
            HermesSessionWrites.request(HermesSessionWrite.Branch("s-1", name = "Copy plan", count = 20))
                .params.toString(),
        )
    }

    @Test
    fun aCanonicalRenameIsAFencedMutationWithoutTheGeneration() {
        val request = HermesSessionWrites.request(
            HermesSessionWrite.Rename("s-1", "Deploy notes"),
            fence = HermesSessionFence(profile = "work", sessionId = "s-1", requestId = "r-1", revision = 7),
        )

        assertEquals(HermesMethod.SessionMutate, request.method)
        assertEquals(
            """{"profile":"work","session_id":"s-1","request_id":"r-1","expected_revision":7,""" +
                """"operation":"rename","payload":{"title":"Deploy notes"}}""",
            request.params.toString(),
        )
    }

    @Test
    fun aCanonicalDeleteCarriesTheGenerationItRead() {
        val request = HermesSessionWrites.request(
            HermesSessionWrite.Delete(profile = "work", sessionId = "s-1"),
            fence = HermesSessionFence(
                profile = "work",
                sessionId = "s-1",
                requestId = "r-2",
                revision = 7,
                generation = 3,
            ),
        )

        assertEquals(HermesMethod.SessionMutate, request.method)
        assertEquals(
            """{"profile":"work","session_id":"s-1","request_id":"r-2","expected_revision":7,""" +
                """"operation":"delete","payload":{},"expected_generation":3}""",
            request.params.toString(),
        )
    }

    @Test
    fun aCanonicalBranchCopiesThroughTheRowItNames() {
        val request = HermesSessionWrites.request(
            HermesSessionWrite.Branch("s-1", name = "Copy plan", throughMessageId = 42),
            fence = HermesSessionFence(profile = "work", sessionId = "s-1", requestId = "r-3", revision = 2),
        )

        assertEquals(
            """{"profile":"work","session_id":"s-1","request_id":"r-3","expected_revision":2,""" +
                """"operation":"branch","payload":{"title":"Copy plan","through_message_id":42}}""",
            request.params.toString(),
        )
    }

    @Test
    fun aCanonicalCreateIsTheDashboardCreate() {
        val write = HermesSessionWrite.Create(profile = "work")
        val fence = HermesSessionFence(profile = "work", sessionId = "s-1", requestId = "r-4", revision = 1)
        val canonical = HermesSessionWrites.request(write, fence = fence)

        assertEquals(HermesMethod.SessionCreate, canonical.method)
        assertEquals(HermesSessionWrites.params(write).toString(), canonical.params.toString())
        assertFalse(HermesSessionWrites.requiresFence(write))
        assertTrue(HermesSessionWrites.requiresFence(HermesSessionWrite.Delete("work", "s-1")))
    }

    @Test
    fun aFenceReadOmitsMessagesAndDropsCloseOnDisconnect() {
        val params = HermesSessionWrites.fenceReadParams(profile = "work", sessionId = "s-1").toString()

        assertEquals(
            """{"profile":"work","session_id":"s-1","source":"gui","omit_messages":true}""",
            params,
        )
    }

    @Test
    fun aWriteTheHostMustNeverSeeIsRefusedBeforeTheFrame() {
        assertFalse(HermesSessionWrites.isAdmissible(HermesSessionWrite.Rename("s-1", "   ")))
        assertThrows(IllegalArgumentException::class.java) {
            HermesSessionWrites.request(HermesSessionWrite.Rename("", "Title"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            HermesSessionWrites.request(HermesSessionWrite.Branch("s-1", name = ""))
        }
        assertFalse(HermesSessionWrites.isAdmissible(HermesSessionWrite.Create(profile = "")))
    }

    @Test
    fun aTitleInUseIsTheHostsOwnWords() {
        val refusal = HermesSessionWrites.refusal(code = 4022, detail = "A session titled \"Plan\" already exists.")

        assertEquals(
            HermesSessionRefusal.Rejected("A session titled \"Plan\" already exists."),
            refusal,
        )
        assertEquals(
            HermesSessionRefusal.Rejected("too long"),
            HermesSessionWrites.refusal(code = 400, detail = "too long"),
        )
    }

    @Test
    fun aMovedOrBusySessionSaysWhyNothingWasWritten() {
        assertEquals(
            HermesSessionRefusal.Changed,
            HermesSessionWrites.refusal(reason = "revision_conflict"),
        )
        assertEquals(HermesSessionRefusal.Changed, HermesSessionWrites.refusal(reason = "stale_generation"))
        assertEquals(HermesSessionRefusal.Busy, HermesSessionWrites.refusal(reason = "session_busy"))
        assertEquals(
            HermesSessionRefusal.UpdateRequired,
            HermesSessionWrites.refusal(reason = "mutation_identity_required"),
        )
        assertEquals(
            HermesSessionRefusal.UpdateRequired,
            HermesSessionWrites.refusal(reason = "client_upgrade_required:2.1"),
        )
        assertEquals(HermesSessionRefusal.Refused, HermesSessionWrites.refusal(reason = "permission_denied"))
    }

    @Test
    fun theLegacyModelConfigRefusalNeverSurfacesAsTheMessage() {
        // hermes-agent 1.0.6 refuses `config.set {key: "model"}` with this code: a model pick is
        // the fenced session.mutate operation (#563). The raw wire reason is never the copy.
        val refusal = HermesSessionWrites.refusal(code = 4001, reason = "use_session_mutation_model")

        assertEquals(HermesSessionRefusal.UpdateRequired, refusal)
        val message = HermesSessionWrites.refusalMessage(refusal!!)
        assertFalse(message, message.contains("use_session_mutation_model"))
        assertEquals("Update the host or the app to make this change.", message)
    }

    @Test
    fun aHeldSessionIsNotDeleted() {
        assertEquals(HermesSessionRefusal.HeldElsewhere, HermesSessionWrites.refusal(code = 4023))
    }

    @Test
    fun aMissingMethodIsNoSessionRefusal() {
        assertNull(HermesSessionWrites.refusal(code = -32601, reason = "method_not_found"))
        assertNull(HermesSessionWrites.refusal(code = 500, detail = "boom"))
    }

    @Test
    fun aPatchFenceCarriesTheRowsRevisionAndItsGenerationWhenItHasOne() {
        assertEquals(
            """{"request_id":"r-1","expected_revision":7,"expected_generation":3}""",
            HermesSessionWrites.patchFence(HermesSessionRevision(7, 3), requestId = "r-1").toString(),
        )
        assertEquals(
            """{"request_id":"r-2","expected_revision":0}""",
            HermesSessionWrites.patchFence(HermesSessionRevision(0), requestId = "r-2").toString(),
        )
    }

    @Test
    fun aFreshRequestIdIsAFreshUuid() {
        val ids = List(4) { HermesSessionWrites.newRequestId() }

        ids.forEach { assertTrue(it, Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(it)) }
        assertEquals(4, ids.toSet().size)
    }

    @Test
    fun aSidebar409IsTheRefusalItsDetailNames() {
        assertEquals(
            HermesSessionRefusal.UpdateRequired,
            HermesSessionWrites.httpRefusal(
                409,
                """{"detail":"client_upgrade_required: this app is out of sync (different versions) with the Hermes backend"}""",
            ),
        )
        assertEquals(
            HermesSessionRefusal.Busy,
            HermesSessionWrites.httpRefusal(409, """{"detail":"session_busy"}"""),
        )
        assertEquals(
            HermesSessionRefusal.Changed,
            HermesSessionWrites.httpRefusal(409, """{"detail":"revision_conflict"}"""),
        )
        assertEquals(
            HermesSessionRefusal.Changed,
            HermesSessionWrites.httpRefusal(409, """{"reason":"stale_generation"}"""),
        )
        assertEquals(
            HermesSessionRefusal.UpdateRequired,
            HermesSessionWrites.httpRefusal(409, """{"detail":"mutation_identity_required"}"""),
        )
    }

    @Test
    fun aStatusOtherThan409OrAnUnnamedBodyIsNoSidebarRefusal() {
        assertNull(HermesSessionWrites.httpRefusal(400, """{"detail":"client_upgrade_required"}"""))
        assertNull(HermesSessionWrites.httpRefusal(409, null))
        assertNull(HermesSessionWrites.httpRefusal(409, "not json"))
        assertNull(HermesSessionWrites.httpRefusal(409, """{"detail":{"errors":[]}}"""))
        assertNull(HermesSessionWrites.httpRefusal(409, """{"detail":"agent_runtime_stale"}"""))
    }

    @Test
    fun aRefusalShowsTheCopyTheScreenReads() {
        assertEquals(
            "This chat changed while you were editing it. Reload and try again.",
            HermesSessionWrites.refusalMessage(HermesSessionRefusal.Changed),
        )
        assertEquals(
            "This chat is still responding. Try again when it finishes.",
            HermesSessionWrites.refusalMessage(HermesSessionRefusal.Busy),
        )
        assertEquals(
            "Update the host or the app to make this change.",
            HermesSessionWrites.refusalMessage(HermesSessionRefusal.UpdateRequired),
        )
        assertEquals(
            "The host's words.",
            HermesSessionWrites.refusalMessage(HermesSessionRefusal.Rejected("The host's words.")),
        )
    }
}
