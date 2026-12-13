package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfileDeleteResponse
import com.uzairansar.hermex.core.network.ApiError
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotRosterActionsTest {
    private fun bot(
        id: String,
        name: String = id.replaceFirstChar { it.uppercase() },
        pinned: Boolean = false,
        hidden: Boolean = false,
        sectionId: String? = null,
        sectionName: String? = null,
        look: JsonObject = JsonObject(emptyMap()),
        lookRevision: Int? = null,
        description: String? = null,
    ) = BotSummary(
        id = id,
        name = name,
        description = description,
        model = null,
        isActive = false,
        isDefault = id == "default",
        pinned = pinned,
        hidden = hidden,
        sectionId = sectionId,
        sectionName = sectionName,
        look = look,
        lookRevision = lookRevision,
    )

    private fun lookOf(vararg pairs: Pair<String, Any>): JsonObject = buildJsonObject {
        pairs.forEach { (key, value) ->
            when (value) {
                is Boolean -> put(key, value)
                is String -> put(key, value)
                is Int -> put(key, value)
                else -> error("unsupported $value")
            }
        }
    }

    // --- derivation: mayEdit / mayDelete / verbs / section membership ---

    @Test
    fun mayEditRequiresLiveAndNoWriteInFlight() {
        val review = bot("review")

        assertTrue(BotRosterActions.mayEdit(review, editing = emptySet(), live = true))
        assertFalse(BotRosterActions.mayEdit(review, editing = setOf("review"), live = true))
        assertFalse(BotRosterActions.mayEdit(review, editing = emptySet(), live = false))
        // Another bot's write in flight does not block this one.
        assertTrue(BotRosterActions.mayEdit(review, editing = setOf("plan"), live = true))
    }

    @Test
    fun deleteIsHiddenForDefaultAndWhileThatBotsWriteIsInFlight() {
        val builtIn = bot("default")
        val review = bot("review")

        // The built-in Profile is the host itself; Hermes refuses to delete it.
        assertFalse(BotRosterActions.mayDelete(builtIn, editing = emptySet(), live = true))
        // Nor while a write for that bot is already in flight.
        assertFalse(BotRosterActions.mayDelete(review, editing = setOf("review"), live = true))
        assertFalse(BotRosterActions.mayDelete(review, editing = emptySet(), live = false))
        assertTrue(BotRosterActions.mayDelete(review, editing = emptySet(), live = true))
    }

    @Test
    fun theVerbsFollowTheBotsCurrentState() {
        val pinned = bot("review", pinned = true)
        val plain = bot("plan")
        val hidden = bot("spike", hidden = true)

        assertEquals("Unpin", BotRosterActions.actions(pinned, emptySet(), true, emptyList()).pinVerb)
        assertEquals("Pin", BotRosterActions.actions(plain, emptySet(), true, emptyList()).pinVerb)
        // iOS names the menu item "Hide bot" and the swipe "Hide" (`organizeMenu`
        // vs the trailing swipe); the derivation keeps the menu's wording and
        // the Compose swipe passes its own label.
        assertEquals("Hide bot", BotRosterActions.actions(plain, emptySet(), true, emptyList()).hideVerb)
        assertEquals("Unhide", BotRosterActions.actions(hidden, emptySet(), true, emptyList()).hideVerb)
    }

    @Test
    fun aSectionIdWithoutANameIsNotFiledButStillShowsRemove() {
        val reviewers = listOf(BotSectionName("sec-a", "Reviews"), BotSectionName("sec-b", "Shipping"))
        val headed = bot("review", sectionId = "sec-a", sectionName = "Reviews")
        val bareId = bot("plan", sectionId = "sec-a", sectionName = null)
        val unfiled = bot("build")

        val headedActions = BotRosterActions.actions(headed, emptySet(), true, reviewers)
        assertTrue(headedActions.inOwnSection)
        assertTrue(headedActions.filed)

        val bareActions = BotRosterActions.actions(bareId, emptySet(), true, reviewers)
        // No name: it cannot be headed, so it is not *in* its section…
        assertFalse(bareActions.inOwnSection)
        // …but it carries an id, so "Remove from Section" still shows (iOS
        // gates it on `sectionID != nil` alone).
        assertTrue(bareActions.filed)

        val unfiledActions = BotRosterActions.actions(unfiled, emptySet(), true, reviewers)
        assertFalse(unfiledActions.inOwnSection)
        assertFalse(unfiledActions.filed)
        assertEquals(reviewers, unfiledActions.sections)
    }

    // --- writes: whole block, read revision, explicit nulls ---

    @Test
    fun pinMergesIntoTheWholeLookBlockAtTheReadRevisionAndKeepsDesktopKeys() {
        val look = lookOf("title" to "Review", "desktopOnly" to "keep-me")
        val review = bot("review", look = look, lookRevision = 7)

        val write = BotRosterActions.setPinned(review, pinned = true) as BotRosterWrite.Configure

        assertEquals("review", write.botId)
        assertEquals("review", write.changes.name)
        val sent = write.changes.look ?: error("look write expected")
        assertEquals(7, sent.revision)
        assertEquals(JsonPrimitive(true), sent.fields["pinned"])
        // Unrelated Desktop keys ride along untouched (iOS `look.merging`).
        assertEquals(JsonPrimitive("keep-me"), sent.fields["desktopOnly"])
        assertEquals(JsonPrimitive("Review"), sent.fields["title"])
        // And only the look is written — no description/soul blanked.
        assertNull(write.changes.description)
        assertNull(write.changes.soul)
        assertTrue(write.changes.isAdmissible)
    }

    @Test
    fun aMissingRevisionReadsAsZero() {
        val write = BotRosterActions.setHidden(bot("review"), hidden = true) as BotRosterWrite.Configure
        val sent = write.changes.look ?: error("look write expected")
        assertEquals(0, sent.revision)
        assertEquals(JsonPrimitive(true), sent.fields["hidden"])
    }

    @Test
    fun movingToTheBotsOwnSectionWritesNothing() {
        val headed = bot("review", sectionId = "sec-a", sectionName = "Reviews")

        assertNull(BotRosterActions.moveToSection(headed, BotSectionName("sec-a", "Reviews")))
        assertNotNull(BotRosterActions.moveToSection(headed, BotSectionName("sec-b", "Shipping")))
    }

    @Test
    fun movingToANewSectionJoinsAnExactNameMatchOrMintsTheDesktopIdFormat() {
        val reviewers = listOf(BotSectionName("sec-a", "Reviews"))
        val build = bot("build", lookRevision = 3)

        // A name that exactly matches an existing section joins it (no twin).
        val joined = BotRosterActions.moveToNewSection(build, "Reviews", reviewers, "sec-new")
            as BotRosterWrite.Configure
        val joinedLook = joined.changes.look ?: error("look write expected")
        assertEquals(JsonPrimitive("sec-a"), joinedLook.fields["sectionId"])
        assertEquals(JsonPrimitive("Reviews"), joinedLook.fields["sectionName"])

        // A blank name writes nothing (iOS guard).
        assertNull(BotRosterActions.moveToNewSection(build, "   ", reviewers, "sec-new"))

        // A new name mints `sec-<epoch ms base36>-<5 base36 chars>`.
        val filed = BotRosterActions.moveToNewSection(build, "  Shipping  ", reviewers, "sec-minted-1")
            as BotRosterWrite.Configure
        val filedLook = filed.changes.look ?: error("look write expected")
        assertEquals(JsonPrimitive("sec-minted-1"), filedLook.fields["sectionId"])
        assertEquals(JsonPrimitive("Shipping"), filedLook.fields["sectionName"])
    }

    @Test
    fun removingFromASectionWritesExplicitNullsNotMissingKeys() {
        val headed = bot("review", sectionId = "sec-a", sectionName = "Reviews")

        val write = BotRosterActions.removeFromSection(headed) as BotRosterWrite.Configure
        val sent = write.changes.look ?: error("look write expected")

        // Desktop merges over its local copy: a dropped key would keep the
        // stale section alive, so both keys must be present and null.
        assertEquals(kotlinx.serialization.json.JsonNull, sent.fields["sectionId"])
        assertEquals(kotlinx.serialization.json.JsonNull, sent.fields["sectionName"])
    }

    @Test
    fun hideInsteadIsTheSameWriteAsSetHiddenTrue() {
        val review = bot("review")

        val instead = BotRosterActions.hideInstead(review) as BotRosterWrite.Configure
        val plain = BotRosterActions.setHidden(review, hidden = true) as BotRosterWrite.Configure

        assertEquals(plain.changes.params(), instead.changes.params())
    }

    @Test
    fun deleteIntentCarriesOnlyTheBotId() {
        assertEquals(BotRosterWrite.Delete("review"), BotRosterActions.delete(bot("review")))
    }

    // --- outcomes: applied / conflict / not-applied / refused ---

    @Test
    fun anAppliedLookIsApplied() {
        val reply = BotProfileReply.Answered(
            buildJsonObject {
                put(
                    "applied",
                    buildJsonObject {
                        put("ui_meta", true)
                        put("ui_meta_revisions", buildJsonObject { put("hermes-bots", 8) })
                    },
                )
            },
        )

        assertEquals(BotRosterWriteOutcome.Applied, BotRosterActions.outcome(reply))
    }

    @Test
    fun aLookConflictIsReportedSeparatelySoTheCallerRefreshesAndSaysWhy() {
        val reply = BotProfileReply.Answered(
            buildJsonObject {
                put(
                    "applied",
                    buildJsonObject {
                        put("ui_meta", false)
                        put("ui_meta_conflicts", buildJsonObject { put("hermes-bots", 9) })
                    },
                )
            },
        )

        assertEquals(BotRosterWriteOutcome.Conflict, BotRosterActions.outcome(reply))
    }

    @Test
    fun anAnswerThatWroteNothingIsNotApplied() {
        val bare = BotProfileReply.Answered(buildJsonObject { put("ok", true) })
        val refusedFlag = BotProfileReply.Answered(
            buildJsonObject { put("applied", buildJsonObject { put("ui_meta", false) }) },
        )

        assertEquals(BotRosterWriteOutcome.NotApplied, BotRosterActions.outcome(bare))
        assertEquals(BotRosterWriteOutcome.NotApplied, BotRosterActions.outcome(refusedFlag))
    }

    @Test
    fun aRefusedFrameCarriesItsMessage() {
        val reply = BotProfileReply.Refused("Not connected to the host.")

        val outcome = BotRosterActions.outcome(reply) as BotRosterWriteOutcome.Refused
        assertEquals("Not connected to the host.", outcome.message)
    }

    // --- Duplicate prefill + slug (iOS BotCreator / BotProfileName) ---

    @Test
    fun duplicatePrefillsTitleRoleAndSourceFromTheBot() {
        val review = bot("review", description = "Reviews pull requests.")

        val prefill = BotDuplicate.prefill(review)

        assertEquals("Review copy", prefill.title)
        assertEquals("Reviews pull requests.", prefill.role)
        assertEquals("review", prefill.cloneFrom)
        assertEquals("Review", prefill.sourceName)
    }

    @Test
    fun theSlugFoldsDiacriticsLowercasesCollapsesAndCaps() {
        assertEquals("cafe-review-copy", BotDuplicate.slug("Café Review copy"))
        assertEquals("review-copy", BotDuplicate.slug("Review  copy"))
        assertEquals("a-b", BotDuplicate.slug(" a — b "))
        assertEquals(64, BotDuplicate.slug("a".repeat(80))?.length)
    }

    @Test
    fun reservedAndInvalidSlugsAreRefused() {
        assertNull(BotDuplicate.slug("default"))
        assertNull(BotDuplicate.slug("Hermes"))
        assertNull(BotDuplicate.slug("!!!"))
        assertNull(BotDuplicate.slug(""))
        assertFalse(ProfileNames.isValid("-leading-dash"))
        assertTrue(ProfileNames.isValid("review-2_copy"))
    }

    @Test
    fun aTakenSlugBlocksCreationWithTheHostCopy() {
        val roster = setOf("review", "review-copy")

        assertEquals(
            "A bot named “%@” already exists on this Hermes.",
            BotDuplicate.nameProblem("Review copy", roster),
        )
        assertFalse(BotDuplicate.canCreate("Review copy", roster))
        // An untaken, valid title may create; a blank one is not ready but
        // is not yet a "problem" either (iOS only names a problem once typed).
        assertNull(BotDuplicate.nameProblem("Plan copy", roster))
        assertTrue(BotDuplicate.canCreate("Plan copy", roster))
        assertNull(BotDuplicate.nameProblem("", roster))
        assertFalse(BotDuplicate.canCreate("", roster))
    }

    @Test
    fun anUnusableTitleNamesTheProblemWithTheSlug() {
        // iOS echoes the slug when it has one, else the typed title (BotCreator:124).
        assertEquals(
            "Use letters or numbers; “%@” is not allowed as a Profile name.",
            BotDuplicate.nameProblem("!!!", emptySet()),
        )
        assertFalse(BotDuplicate.canCreate("!!!", emptySet()))
    }

    @Test
    fun theLookRevisionSurvivesOnEveryWrite() {
        val revised = bot("review", lookRevision = 42)
        val writes = listOf(
            BotRosterActions.setPinned(revised, true),
            BotRosterActions.setHidden(revised, true),
            BotRosterActions.removeFromSection(revised),
            BotRosterActions.hideInstead(revised),
        )

        writes.forEach { write ->
            val look = (write as BotRosterWrite.Configure).changes.look
            assertNotNull(look)
            assertEquals(42, look?.revision)
            // The expected-revision wire key carries the same number.
            val params = (write as BotRosterWrite.Configure).changes.params()
            val expected = (params["ui_meta_expected_revisions"] as? JsonObject)
                ?.get("hermes-bots") as? JsonPrimitive
            assertEquals(42, expected?.intOrNull)
        }
    }
}

class BotRosterDeleteOutcomeTest {
    @Test
    fun anOkReplyIsDeleted() {
        assertEquals(
            BotDeleteOutcome.Deleted,
            BotRosterActions.deleteOutcome(Result.success(ProfileDeleteResponse(ok = true))),
        )
    }

    @Test
    fun anOkFalseReplyIsUncertain() {
        assertEquals(
            BotDeleteOutcome.Uncertain,
            BotRosterActions.deleteOutcome(Result.success(ProfileDeleteResponse(ok = false))),
        )
    }

    @Test
    fun anHttpRefusalKeepsTheBotOnTheHost() {
        assertEquals(
            BotDeleteOutcome.Refused,
            BotRosterActions.deleteOutcome(Result.failure(ApiError.Http(403, "nope"))),
        )
    }

    @Test
    fun aLostReplyIsUncertainAndNeverRetried() {
        assertEquals(
            BotDeleteOutcome.Uncertain,
            BotRosterActions.deleteOutcome(Result.failure(java.io.IOException("reset"))),
        )
    }

    @Test
    fun onlyTheRefusedAndUncertainOutcomesLeaveANotice() {
        assertNull(BotRosterActions.deleteNotice(BotDeleteOutcome.Deleted))
        assertEquals(
            "Hermes did not delete this bot. It is still on the host.",
            BotRosterActions.deleteNotice(BotDeleteOutcome.Refused),
        )
        assertEquals(
            "Could not confirm whether the bot was deleted. Pull down to refresh.",
            BotRosterActions.deleteNotice(BotDeleteOutcome.Uncertain),
        )
    }
}
