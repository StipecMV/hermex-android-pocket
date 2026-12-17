package com.uzairansar.hermex.ui.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports the host-notice half of iOS `HermesChatTurnTests` (#1746, v2.5.0 #1769). */
class HermesHostNoticesTest {
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val notices = HermesHostNotices { delay, expire ->
        timers += delay to expire
        NoticeExpiryHandle {}
    }

    @Test
    fun aShowWithAKnownKeyReplacesInPlaceAndClearWithdrawsIt() {
        notices.receive("notification.show", payload("credits", "Credits are low"), live = true)
        notices.receive("notification.show", payload("login", "Sign in"), live = true)
        notices.receive("notification.show", payload("credits", "Credits are empty"), live = true)

        assertEquals(listOf("Credits are empty", "Sign in"), notices.notices.map { it.text })
        assertEquals("Sign in", notices.shown?.text)
        assertEquals(1, notices.waitingCount)

        notices.receive("notification.clear", buildJsonObject { put("key", "login") }, live = true)
        assertEquals(listOf("credits"), notices.notices.map { it.id })
    }

    @Test
    fun aDismissedKeyStaysHiddenUntilTheHostShowsNewText() {
        notices.receive("notification.show", payload("credits", "Credits are low"), live = true)
        val shown = notices.shown!!

        notices.dismiss(shown)
        assertNull(notices.shown)

        notices.receive("notification.show", payload("credits", "Credits are low"), live = true)
        assertNull(notices.shown)

        notices.receive("notification.show", payload("credits", "Credits are empty"), live = true)
        assertEquals("Credits are empty", notices.shown?.text)
    }

    @Test
    fun aLiveTtlNoticeShowsUntilItsTimeIsUpAndAReplayNeverBringsItBack() {
        notices.receive(
            "notification.show",
            payload(
                "slow",
                "The agent is starting slowly",
                extra = mapOf("kind" to "ttl", "ttl_ms" to 250),
            ),
            live = false,
        )
        assertNull("a replayed ttl notice is already expired", notices.shown)

        notices.receive(
            "notification.show",
            payload(
                "slow",
                "The agent is starting slowly",
                extra = mapOf("kind" to "ttl", "ttl_ms" to 250),
            ),
            live = true,
        )
        assertEquals("The agent is starting slowly", notices.shown?.text)
        assertEquals(250L, timers.single().first)
        timers.single().second()
        assertNull(notices.shown)
    }

    @Test
    fun aLevelAndDetailDecodeAndRemoveAllDropsEverything() {
        notices.receive(
            "notification.show",
            payload(
                "disk",
                "Disk is low",
                extra = mapOf("level" to "warn", "detail" to "Free up 2 GB before continuing."),
            ),
            live = true,
        )
        val notice = notices.shown!!
        assertEquals(HermesHostNotices.Notice.Level.Warning, notice.level)
        assertEquals("Free up 2 GB before continuing.", notice.detail)
        assertTrue(notices.receive("notification.clear", buildJsonObject { put("key", "disk") }, live = true))

        notices.receive("notification.show", payload("disk", "Disk is low"), live = true)
        notices.removeAll()
        assertTrue(notices.notices.isEmpty())
    }

    private fun payload(
        key: String,
        text: String,
        extra: Map<String, Any> = emptyMap(),
    ): JsonObject = buildJsonObject {
        put("key", key)
        put("text", text)
        extra.forEach { (field, value) ->
            when (value) {
                is Int -> put(field, value)
                is String -> put(field, value)
                else -> error("unsupported ${value::class}")
            }
        }
    }
}
