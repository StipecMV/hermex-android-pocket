package com.uzairansar.hermex.ui.bots

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * The cache rules of iOS `BotAvatarStore` (`492afe81`): fetch only rows the host flagged, reuse an
 * image whose look revision has not moved, refetch when there is no revision, keep equal Profile
 * names on two hosts apart, and never let a bad or missing asset damage the roster.
 */
class BotAvatarStoreTest {
    @Test
    fun onlyRowsFlaggedAsHavingAnAvatarAreFetched() = runTest {
        val store = BotAvatarStore()
        val fetched = mutableListOf<String>()

        store.refresh("server-1", listOf(bot("review", hasAvatar = true), bot("research"))) { profile ->
            fetched += profile
            dataUrl("review-image".toByteArray())
        }

        assertEquals(listOf("review"), fetched)
        assertEquals(setOf("review"), store.avatars("server-1").keys)
    }

    @Test
    fun anUnchangedLookRevisionIsNotFetchedAgain() = runTest {
        val store = BotAvatarStore()
        var fetches = 0
        val roster = listOf(bot("review", hasAvatar = true, lookRevision = 4))

        repeat(2) {
            store.refresh("server-1", roster) {
                fetches += 1
                dataUrl("image".toByteArray())
            }
        }

        assertEquals(1, fetches)
    }

    @Test
    fun aMissingLookRevisionRefetchesOnEveryRosterLoad() = runTest {
        val store = BotAvatarStore()
        var fetches = 0
        val roster = listOf(bot("review", hasAvatar = true, lookRevision = null))

        repeat(2) {
            store.refresh("server-1", roster) {
                fetches += 1
                dataUrl("image".toByteArray())
            }
        }

        assertEquals(2, fetches)
    }

    @Test
    fun aCorruptAssetDropsOnlyThatRowAndKeepsTheRest() = runTest {
        val store = BotAvatarStore()

        store.refresh(
            "server-1",
            listOf(bot("review", hasAvatar = true), bot("research", hasAvatar = true)),
        ) { profile ->
            if (profile == "review") dataUrl("good".toByteArray()) else "data:image/png;base64,not base64!"
        }

        assertEquals(setOf("review"), store.avatars("server-1").keys)
    }

    @Test
    fun aRowWithoutAnAssetIsSkippedAndTheNextPhotoStillLoads() = runTest {
        // #716: the host lists `default` (shape-only, `found: false`) before `udrzbar` (photo).
        // A missing asset must drop only that row; the photo behind it still loads.
        val store = BotAvatarStore()
        val fetched = mutableListOf<String>()

        store.refresh(
            "server-1",
            listOf(bot("default", hasAvatar = true), bot("udrzbar", hasAvatar = true)),
        ) { profile ->
            fetched += profile
            if (profile == "udrzbar") dataUrl("photo".toByteArray()) else null
        }

        assertEquals(listOf("default", "udrzbar"), fetched)
        assertEquals(setOf("udrzbar"), store.avatars("server-1").keys)
        assertEquals("photo", String(store.avatars("server-1").getValue("udrzbar").bytes))
    }

    @Test
    fun aHostMissingAnswerSkipsTheRowAndATransportFailureEndsThePass() = runTest {
        val store = BotAvatarStore()
        val fetched = mutableListOf<String>()
        val source = BotAvatarStore.Source { profile ->
            fetched += profile
            when (profile) {
                "shape" -> BotAvatarFetch.Missing
                "photo" -> BotAvatarFetch.Asset(dataUrl("photo".toByteArray()))
                else -> BotAvatarFetch.Failed
            }
        }

        store.refresh(
            "server-1",
            listOf(
                bot("shape", hasAvatar = true),
                bot("photo", hasAvatar = true),
                bot("offline", hasAvatar = true),
                bot("after", hasAvatar = true),
            ),
            source,
        )

        assertEquals(listOf("shape", "photo", "offline"), fetched)
        assertEquals(setOf("photo"), store.avatars("server-1").keys)
    }

    @Test
    fun aFailedCallSilentlyEndsThePass() = runTest {
        val store = BotAvatarStore()
        val fetched = mutableListOf<String>()

        store.refresh(
            "server-1",
            listOf(
                bot("first", hasAvatar = true),
                bot("second", hasAvatar = true),
                bot("third", hasAvatar = true),
            ),
        ) { profile ->
            fetched += profile
            if (profile == "first") dataUrl("image".toByteArray()) else error("offline")
        }

        assertEquals(listOf("first", "second"), fetched)
        assertEquals(setOf("first"), store.avatars("server-1").keys)
    }

    @Test
    fun equalProfileNamesOnTwoServersKeepSeparateImages() = runTest {
        val store = BotAvatarStore()

        store.refresh("server-1", listOf(bot("review", hasAvatar = true))) {
            dataUrl("host-one".toByteArray())
        }
        store.refresh("server-2", listOf(bot("review", hasAvatar = true))) {
            dataUrl("host-two".toByteArray())
        }

        assertEquals("host-one", String(store.avatars("server-1").getValue("review").bytes))
        assertEquals("host-two", String(store.avatars("server-2").getValue("review").bytes))
    }

    @Test
    fun removingAServerDropsOnlyItsImages() = runTest {
        val store = BotAvatarStore()
        store.refresh("server-1", listOf(bot("review", hasAvatar = true))) { dataUrl("one".toByteArray()) }
        store.refresh("server-2", listOf(bot("review", hasAvatar = true))) { dataUrl("two".toByteArray()) }

        store.removeServer("server-1")

        assertTrue(store.avatars("server-1").isEmpty())
        assertEquals(setOf("review"), store.avatars("server-2").keys)
    }

    @Test
    fun aRowThatLosesItsAvatarFlagDropsItsImage() = runTest {
        val store = BotAvatarStore()
        store.refresh("server-1", listOf(bot("review", hasAvatar = true))) { dataUrl("one".toByteArray()) }

        store.refresh("server-1", listOf(bot("review", hasAvatar = false))) {
            throw AssertionError("nothing may be fetched for a row that lost its avatar")
        }

        assertTrue(store.avatars("server-1").isEmpty())
    }

    @Test
    fun theDataUrlDecoderRejectsEveryShapeTheHostMustNotSend() {
        val valid = dataUrl(byteArrayOf(1, 2, 3))

        assertEquals("image/png", BotAvatarPolicy.parseDataUrl(valid)?.mime)
        assertEquals(listOf<Byte>(1, 2, 3), BotAvatarPolicy.parseDataUrl(valid)?.bytes?.toList())
        assertNull(BotAvatarPolicy.parseDataUrl(null))
        assertNull(BotAvatarPolicy.parseDataUrl(""))
        assertNull(BotAvatarPolicy.parseDataUrl("https://example.test/avatar.png"))
        assertNull(BotAvatarPolicy.parseDataUrl("data:image/png,abcdef"))
        assertNull(BotAvatarPolicy.parseDataUrl("data:image/png;base64,"))
        assertNull(BotAvatarPolicy.parseDataUrl("data:image/png;base64,%%%%"))
    }

    @Test
    fun anOversizedPayloadIsRejectedBeforeItIsStored() {
        val oversized = "data:image/png;base64," + "A".repeat(BotAvatarStore.MaxPayloadBytes)

        assertNull(BotAvatarPolicy.parseDataUrl(oversized))
    }

    @Test
    fun onlyAnUnchangedKnownRevisionMayReuseTheCachedImage() {
        assertTrue(BotAvatarPolicy.mayReuse(3, 3))
        assertTrue(!BotAvatarPolicy.mayReuse(3, 4))
        assertTrue(!BotAvatarPolicy.mayReuse(null, 3))
        assertTrue(!BotAvatarPolicy.mayReuse(3, null))
        assertTrue(!BotAvatarPolicy.mayReuse(null, null))
    }

    @Test
    fun theCacheStopsAtItsConfiguredBound() = runTest {
        val store = BotAvatarStore(maxEntries = 2)
        val roster = listOf(
            bot("one", hasAvatar = true),
            bot("two", hasAvatar = true),
            bot("three", hasAvatar = true),
        )

        store.refresh("server-1", roster) { profile -> dataUrl(profile.toByteArray()) }

        assertEquals(2, store.avatars("server-1").size)
    }

    private fun bot(
        id: String,
        hasAvatar: Boolean = false,
        lookRevision: Int? = null,
    ): BotSummary = BotSummary(
        id = id,
        name = id,
        description = null,
        model = null,
        isActive = false,
        isDefault = false,
        hasAvatar = hasAvatar,
        lookRevision = lookRevision,
    )

    private fun dataUrl(bytes: ByteArray): String =
        "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes)
}
