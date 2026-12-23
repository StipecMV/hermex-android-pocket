package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.HermesSessionSearchResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Bots search scopes and message hits (#566 S2, iOS `BotSearchView` and
 * `BotInbox.searchBotChats`, `BotSearchView.swift:44-58,249-270`, `BotInbox.swift:215-236`).
 */
class BotSearchTest {
    private fun bot(
        id: String,
        title: String = id,
        root: String? = null,
        tip: String? = null,
    ) = BotSummary(
        id = id,
        name = title,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        canonicalChatRoot = root,
        canonicalChatTip = tip,
    )

    private fun result(
        id: String,
        title: String? = "Bot Chat",
        lineageRoot: String? = null,
        snippet: String? = "hello",
        role: String? = null,
    ) = HermesSessionSearchResult(
        sessionId = id,
        title = title,
        lineageRoot = lineageRoot,
        snippet = snippet,
        role = role,
    )

    @Test
    fun scopesShowBotsAndMessagesTheWayIosDoes() {
        assertTrue(BotSearchScope.All.showsBots)
        assertTrue(BotSearchScope.All.showsMessages)
        assertTrue(BotSearchScope.Bots.showsBots)
        assertFalse(BotSearchScope.Bots.showsMessages)
        assertFalse(BotSearchScope.Messages.showsBots)
        assertTrue(BotSearchScope.Messages.showsMessages)
        assertEquals("All", BotSearchScope.All.title)
        assertEquals("Bots", BotSearchScope.Bots.title)
        assertEquals("Messages", BotSearchScope.Messages.title)
    }

    @Test
    fun aBotChatHitMatchesTheCanonicalRootOrTipAndCarriesTheSnippet() {
        val chief = bot("chief", root = "root-chief", tip = "tip-chief")
        val byTip = BotSearch.chatHit(
            chief,
            listOf(
                result("other", title = "Ordinary chat"),
                result("tip-chief", lineageRoot = "root-chief", snippet = ">>>deploy<<< now", role = "assistant"),
            ),
        )
        assertEquals("chief", byTip?.profileId)
        assertEquals(">>>deploy<<< now", byTip?.snippet)
        assertEquals(false, byTip?.isFromUser)

        val byUser = BotSearch.chatHit(
            chief,
            listOf(result("root-chief", snippet = "you asked", role = "user")),
        )
        assertEquals(true, byUser?.isFromUser)

        // A message match in another chat of the same Profile is not the bot's own chat.
        assertNull(
            BotSearch.chatHit(
                chief,
                listOf(result("elsewhere", lineageRoot = "elsewhere", role = "user")),
            ),
        )
        // A non-bot chat title never counts even when the session id matches the root.
        assertNull(
            BotSearch.chatHit(
                chief,
                listOf(result("root-chief", title = "Ordinary chat", role = "user")),
            ),
        )
        // A bot without a canonical chat has nothing to match against.
        assertNull(
            BotSearch.chatHit(
                bot("plain"),
                listOf(result("anything", snippet = "deploy", role = "user")),
            ),
        )
    }

    @Test
    fun searchChatsQueriesEveryBotProfileAndKeepsOnlyItsOwnChatMatches() = runTest {
        val bots = listOf(
            bot("alpha", root = "root-a", tip = "tip-a"),
            bot("beta", root = "root-b", tip = "tip-b"),
        )
        val asked = mutableListOf<String>()
        val replies = mapOf(
            "alpha" to listOf(
                result("tip-a", snippet = "alpha deploy", role = "assistant"),
                result("not-alpha", title = "Chat"),
            ),
            "beta" to listOf(result("root-b", snippet = "beta deploy", role = "user")),
        )

        val hits = BotSearch.searchChats("deploy", bots) { profile ->
            asked += profile
            replies.getValue(profile)
        }

        assertEquals(listOf("alpha", "beta"), asked)
        assertEquals(listOf("alpha", "beta"), hits.map { it.profileId })
        assertEquals("alpha deploy", hits[0].snippet)
        assertEquals(false, hits[0].isFromUser)
        assertEquals("beta deploy", hits[1].snippet)
        assertEquals(true, hits[1].isFromUser)
    }

    @Test
    fun blankQuerySearchesNothing() = runTest {
        val asked = mutableListOf<String>()
        val hits = BotSearch.searchChats("   ", listOf(bot("alpha", root = "r"))) { profile ->
            asked += profile
            emptyList()
        }
        assertTrue(hits.isEmpty())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun roomAndBotNameMatchesRespectTheQuery() {
        val bots = listOf(
            bot("alpha", title = "Alpha"),
            bot("beta", title = "Beta"),
        )
        assertEquals(listOf("alpha"), BotSearch.rows(bots, "alp").all.map { it.id })
        assertTrue(BotSearch.rows(bots, "zzz").all.isEmpty())
        val room = BotGroupRoom(id = "room-1", name = "Deploy room", members = emptyList(), updatedAt = 1.0)
        assertEquals(listOf(room), BotSearch.rooms(listOf(room), "deploy"))
        assertTrue(BotSearch.rooms(listOf(room), "zzz").isEmpty())
    }
}
