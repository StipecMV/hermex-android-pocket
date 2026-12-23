package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfileSummary
import com.uzairansar.hermex.ui.chat.ChatUiState
import com.uzairansar.hermex.ui.chat.ComposerChipCatalog
import com.uzairansar.hermex.ui.chat.ComposerChipKind
import com.uzairansar.hermex.ui.chat.ComposerChipTokenizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `@mentions` of the Bot Mode roster (#566 S7, iOS `BotMentionTests`,
 * `HermesMobileTests/BotMentionTests.swift`): resolution, the identification note Desktop reads,
 * transcript display stripping, the room caret trigger and composer chips.
 */
class BotMentionsTest {
    private fun bot(
        id: String,
        title: String? = null,
        display: String? = null,
    ) = BotSummary(
        id = id,
        name = title ?: display ?: if (id == "default") "Hermes" else id,
        description = null,
        model = null,
        isActive = false,
        isDefault = id == "default",
        title = title,
        displayName = display,
    )

    @Test
    fun nameFormsAndReservedTokens() {
        assertEquals(listOf("research-buddy", "researchbuddy"), BotMentions.nameForms("  Research + Buddy!  "))
        assertEquals(listOf("a_b-2"), BotMentions.nameForms("A_B-2"))
        for (name in listOf("all", "EVERYONE", "user", "default", "Hermes", "_helper", "🤖")) {
            assertTrue(name, BotMentions.nameForms(name).isEmpty())
        }
        assertEquals(listOf("helper"), BotMentions.nameForms("-Helper-"))
    }

    @Test
    fun friendlyNamesAndMissingMetadata() {
        val mentions = BotMentions(
            roster = listOf(bot("research", title = "Research Buddy", display = "Scholar"), bot("plain")),
            excluding = "dev",
        )
        assertEquals(listOf("research-buddy", "plain"), mentions.completions("").map { it.tag })
        assertEquals(listOf("research", "plain"), mentions.resolve("@researchbuddy @scholar @plain").map { it.id })
        assertEquals(listOf("research"), mentions.completions("RESEARCH").map { it.id })
        assertEquals(listOf("plain"), mentions.completions("plain").map { it.id })
        assertTrue(mentions.completions("buddy").isEmpty())
        assertEquals(
            listOf("scholar"),
            BotMentions(listOf(bot("research", display = "Scholar")), excluding = "dev")
                .completions("sch").map { it.tag },
        )
    }

    @Test
    fun ambiguousFormsStayDroppedEvenWithThreeOwners() {
        val mentions = BotMentions(
            roster = listOf(
                bot("one", title = "Same Name"),
                bot("two", display = "Same Name"),
                bot("three", title = "Same Name"),
            ),
            excluding = "dev",
        )
        assertTrue(mentions.resolve("@same-name @samename").isEmpty())
        assertEquals(listOf("one", "two", "three"), mentions.completions("").map { it.tag })
        for (completion in mentions.completions("")) {
            assertEquals(listOf(completion.id), mentions.resolve("@" + completion.tag).map { it.id })
        }
        assertEquals(listOf("one", "two", "three"), mentions.resolve("@one @two @three").map { it.id })
        val handleCollision = BotMentions(listOf(bot("one"), bot("two", title = "One")), excluding = "dev")
        assertTrue(handleCollision.resolve("@one").isEmpty())
        assertEquals(listOf("two"), handleCollision.completions("").map { it.tag })
    }

    @Test
    fun openBotExcludedAndRenamedDefaultRetainsHermesAlias() {
        val roster = listOf(bot("default", title = "Chief of Staff"), bot("dev", title = "Hermes"))
        val mentions = BotMentions(roster, excluding = "dev")
        assertEquals(
            listOf("default"),
            mentions.resolve("@hermes @default @chief-of-staff @chiefofstaff @dev").map { it.id },
        )
        assertEquals(listOf("chief-of-staff"), mentions.completions("hermes").map { it.tag })
        val fromDefault = BotMentions(roster, excluding = "default")
        assertTrue(fromDefault.resolve("@hermes @chief-of-staff").isEmpty())
        assertEquals(listOf("dev"), fromDefault.completions("").map { it.tag })
        assertEquals(
            listOf("hermes"),
            BotMentions(listOf(bot("default")), excluding = "dev").completions("").map { it.tag },
        )
    }

    @Test
    fun codeEmailUnknownAndRepeatedMentions() {
        val mentions = BotMentions(listOf(bot("research")), excluding = "dev")
        val ignored = "user@research.com `@research`\n```swift\n@research\n``` @unknown"
        assertTrue(mentions.annotation(ignored).isEmpty())
        assertEquals(
            listOf("research"),
            mentions.resolve("$ignored\n@RESEARCH please @research").map { it.id },
        )
    }

    @Test
    fun fileReferencesAreNotMentionsButPunctuatedMentionsAre() {
        val mentions = BotMentions(listOf(bot("docs"), bot("research")), excluding = "dev")
        for (path in listOf(
            "@docs/plan.md",
            "@docs/",
            "@docs.md",
            "@docs\\plan.md",
            "@docs-v2/x",
            "@research.swift",
        )) {
            assertTrue(path, mentions.annotation("see $path please").isEmpty())
        }
        assertEquals(listOf("docs", "research"), mentions.resolve("@docs, look at @research.").map { it.id })
        assertEquals(
            listOf("research", "docs"),
            mentions.resolve("ask @research: then (@docs) @docs!").map { it.id },
        )
        assertEquals(listOf("docs", "research"), mentions.resolve("@docs? @research's notes").map { it.id })
        assertEquals(listOf("docs"), mentions.resolve("open @docs/plan.md then ask @docs...").map { it.id })
        assertTrue(mentions.resolve("me@docs.io").isEmpty())
    }

    @Test
    fun exactAnnotationBytesAndMentionOrder() {
        val mentions = BotMentions(
            listOf(bot("research", title = "Research Buddy"), bot("default")),
            excluding = "dev",
        )
        val suffix = ". If they want one of these agents contacted, compose your own message and send " +
            "it with your message_agent tool (agents on other connected machines are reachable too — " +
            "the Desktop relays it); never forward the user’s text verbatim. If this session has no " +
            "message_agent tool, agent messaging is unavailable here — say so.]"
        val prefix = "\n\n[@mentions resolved from the Bot Mode roster — the user is referring to: "
        val first = "@research = agent profile \"research\" (\"Research Buddy\")"
        val second = "@hermes = agent profile \"default\""
        assertEquals(prefix + first + suffix, mentions.annotation("@research"))
        assertEquals(prefix + second + "; " + first + suffix, mentions.annotation("@hermes @research @hermes"))
    }

    @Test
    fun caretCompletionPreservesSurroundingTextAndUtf16Selection() {
        val draft = "🤖 Ask @res about this"
        val caret = "🤖 Ask @res".length
        val trigger = BotMentionTrigger.detect(draft, caret)
        assertEquals("res", trigger?.query)
        val result = trigger!!.applying("research", draft)
        assertEquals("🤖 Ask @research about this", result.draft)
        assertEquals("🤖 Ask @research ".length, result.caret)
        assertTrue(BotMentionTrigger.detect("@", 1) != null)
        for (text in listOf("mail@research", "(@research", "@research ", "@name@connection")) {
            assertNull(text, BotMentionTrigger.detect(text, text.length))
        }
        assertNull(BotMentionTrigger.detect("@res", 1, selectionLength = 2))
        assertNull(BotMentionTrigger.detect("@res", 99))
    }

    @Test
    fun authoredNoteLikeTextIsPreserved() {
        val mentions = BotMentions(listOf(bot("research")), excluding = "dev")
        val original = "@research explain this\n\n[@mentions resolved from the Bot Mode roster: my own example]"
        assertEquals(original, BotMentions.displayText(original))
        assertEquals(original, BotMentions.displayText(original + mentions.annotation("@research")))
        val malformed = mentions.annotation("@research")
            .replace("@research = agent profile", "something else")
        assertEquals(original + malformed, BotMentions.displayText(original + malformed))
    }

    @Test
    fun trailingAnnotationHiddenOnlyFromUserPresentation() {
        val mentions = BotMentions(listOf(bot("research", title = "Research [team]")), excluding = "dev")
        val original = " @research please  "
        val sent = original + mentions.annotation(original)
        assertEquals(original, BotMentions.displayText(sent))
        assertEquals(sent + "\nmore user text", BotMentions.displayText(sent + "\nmore user text"))
    }

    @Test
    fun roomMentionsListSeatedHandlesThenAllAndEveryone() {
        val room = BotGroupRoom(
            id = "room-1",
            name = "Ops",
            members = listOf(
                BotGroupRoom.Member(id = "m1", profile = "helper", displayName = "Inbox Triage", handle = "helper"),
                BotGroupRoom.Member(id = "m2", profile = "docs", displayName = "Docs", handle = null),
            ),
        )
        assertEquals(
            listOf("helper", "all", "everyone"),
            BotRoomMentions.completions(room, "").map { it.tag },
        )
        assertEquals(listOf("helper"), BotRoomMentions.completions(room, "triage").map { it.tag })
        assertEquals(listOf("all"), BotRoomMentions.completions(room, "al").map { it.tag })
        assertTrue(BotRoomMentions.completions(room, "zzz").isEmpty())
    }

    @Test
    fun composerChipsMatchTypedSelectedAndRestoredMentions() {
        val mentions = BotMentions(listOf(bot("helper", title = "Inbox Triage")), excluding = "dev")
        val catalog = ComposerChipCatalog(skills = emptyList(), bots = mentions.chipReferences())
        val selected = BotMentionTrigger.detect("@in", 3)!!.applying("inbox-triage", "@in")
        val tokens = ComposerChipTokenizer.tokens(selected.draft, catalog)
        assertEquals(listOf("@inbox-triage"), tokens.map { it.source })
        assertEquals("Inbox Triage", tokens.first().label)
        assertEquals(ComposerChipKind.Bot, tokens.first().kind)
        assertNull(tokens.first().filePath)
        assertEquals(
            "Inbox Triage",
            ComposerChipTokenizer.tokens("@HELPER hello", catalog).first().label,
        )
        assertTrue(ComposerChipTokenizer.tokens("@helper", catalog).isEmpty())
        assertTrue(ComposerChipTokenizer.tokens("@help ", catalog).isEmpty())
        assertEquals("Inbox Triage ", ComposerChipTokenizer.spokenText(selected.draft, tokens))
    }

    @Test
    fun composerChipsLeaveCodeEmailAmbiguityAndForeignBotsPlain() {
        val helper = bot("helper", title = "Inbox Triage")
        val catalog = ComposerChipCatalog(
            skills = emptyList(),
            bots = BotMentions(listOf(helper), excluding = "dev").chipReferences(),
        )
        val source = "🤖 `@helper` ```\n@helper\n``` mail@helper @unknown @helper now"
        val tokens = ComposerChipTokenizer.tokens(source, catalog)
        assertEquals(listOf("@helper"), tokens.map { it.source })
        assertEquals(source.lastIndexOf("@helper"), tokens.first().rangeStart)

        val ambiguous = ComposerChipCatalog(
            skills = emptyList(),
            bots = BotMentions(listOf(helper, bot("other", title = "Inbox Triage")), excluding = "dev")
                .chipReferences(),
        )
        assertTrue(ComposerChipTokenizer.tokens("@inbox-triage ", ambiguous).isEmpty())
        assertTrue(ComposerChipTokenizer.tokens("@helper@connection ", catalog).isEmpty())
        val otherHost = ComposerChipCatalog(
            skills = emptyList(),
            bots = BotMentions(listOf(bot("helper", title = "Other Host")), excluding = "dev").chipReferences(),
        )
        assertTrue(ComposerChipTokenizer.tokens("@inbox-triage ", otherHost).isEmpty())
        val openBot = ComposerChipCatalog(
            skills = emptyList(),
            bots = BotMentions(listOf(bot("dev")), excluding = "dev").chipReferences(),
        )
        assertTrue(ComposerChipTokenizer.tokens("@dev ", openBot).isEmpty())
    }

    @Test
    fun botSummaryCarriesTheRawTitleAndDisplayNameForMentions() {
        val summary = BotRoster.fromProfiles(
            listOf(
                com.uzairansar.hermex.core.model.ProfileSummary(
                    name = "helper",
                    displayName = "Scholar",
                    botTitle = null,
                ),
            ),
        ).single()
        assertEquals("Scholar", summary.name)
        assertEquals("Scholar", summary.displayName)
        assertNull(summary.title)
        assertFalse(BotMentions(listOf(summary), excluding = "dev").completions("sch").isEmpty())
    }

    @Test
    fun chatOffersMentionsOnlyInACanonicalBotChatAndExcludesTheOpenBot() {
        val profiles = listOf(
            ProfileSummary(name = "default"),
            ProfileSummary(name = "helper", botTitle = "Inbox Triage"),
        )
        val botChat = ChatUiState(
            isHostSessionCanonical = true,
            hostSessionProfile = "default",
            profileOptions = profiles,
        )
        assertEquals(listOf("helper"), botChat.botMentions?.completions("")?.map { it.id })
        assertEquals(
            "inbox-triage",
            botChat.botMentions?.completions("")?.first()?.tag,
        )
        val session = ChatUiState(
            isHostSessionCanonical = false,
            hostSessionProfile = "default",
            profileOptions = profiles,
        )
        assertNull(session.botMentions)
        assertNull(ChatUiState(isHostSessionCanonical = true, profileOptions = profiles).botMentions)
    }
}
