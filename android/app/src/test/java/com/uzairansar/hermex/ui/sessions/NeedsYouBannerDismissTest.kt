package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.core.model.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #697: a swipe dismisses the cross-chat "needs you" banner for the covering chat, and the
 * banner comes back for a new need episode (a new prompt / another chat needing the user).
 */
class NeedsYouBannerDismissTest {

    private fun session(id: String = "s1", updatedAt: Double = 100.0, count: Int = 3) =
        SessionSummary(sessionId = id, title = "chat", updatedAt = updatedAt, messageCount = count)

    @Test
    fun aDismissedEpisodeHidesTheBannerAndANewOneShowsIt() {
        val key = needsYouBannerNeedKey(session())!!
        assertTrue(needsYouBannerVisible(key, dismissedKey = null))
        assertFalse(needsYouBannerVisible(key, dismissedKey = key))

        val next = needsYouBannerNeedKey(session(updatedAt = 200.0, count = 4))!!
        assertNotEquals(key, next)
        assertTrue("a new prompt is a new episode", needsYouBannerVisible(next, dismissedKey = key))

        val otherChat = needsYouBannerNeedKey(session(id = "s2"))!!
        assertTrue("another chat needing you shows again", needsYouBannerVisible(otherChat, dismissedKey = key))
    }

    @Test
    fun aSessionWithoutIdHasNoBannerKey() {
        assertEquals(null, needsYouBannerNeedKey(SessionSummary(title = "no id")))
        assertFalse(needsYouBannerVisible(null, dismissedKey = null))
    }
}
