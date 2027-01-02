package com.uzairansar.hermex.ui.bots

import com.uzairansar.hermex.core.model.ProfilesResponse
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Fallback behaviour of the Bots inbox when the host payload carries no avatar asset
 * (`BotAvatarStore`, iOS `492afe81`): the row keeps its letter tile, the roster still draws,
 * and the next roster load retries the fetch. Also pins the cache's per-server publishing and
 * the identity fallbacks a gateway row without `ui_meta` relies on.
 */
class BotAvatarFallbackTest {
    @Test
    fun aHostWithoutAvatarAssetsLeavesEveryRowOnItsLetterTile() = runTest {
        val store = BotAvatarStore()
        var fetches = 0

        store.refresh("server-1", listOf(bot("review"), bot("research"))) {
            fetches += 1
            null
        }

        assertEquals(0, fetches)
        assertTrue(store.avatars("server-1").isEmpty())
        assertTrue(store.images.value.isEmpty())
    }

    @Test
    fun aFailedFetchLeavesNoEntryAndTheNextPassRetriesIt() = runTest {
        val store = BotAvatarStore()
        val roster = listOf(bot("review", hasAvatar = true, lookRevision = 2))
        var attempt = 0

        store.refresh("server-1", roster) {
            attempt += 1
            null
        }
        assertTrue(store.avatars("server-1").isEmpty())

        store.refresh("server-1", roster) {
            attempt += 1
            dataUrl("recovered".toByteArray())
        }

        assertEquals(2, attempt)
        assertEquals("recovered", String(store.avatars("server-1").getValue("review").bytes))
    }

    @Test
    fun aRowDroppedFromTheRosterLosesItsImageAndTheRestStay() = runTest {
        val store = BotAvatarStore()
        store.refresh(
            "server-1",
            listOf(bot("review", hasAvatar = true, lookRevision = 1), bot("research", hasAvatar = true, lookRevision = 1)),
        ) { profile -> dataUrl(profile.toByteArray()) }
        assertEquals(setOf("review", "research"), store.avatars("server-1").keys)

        store.refresh("server-1", listOf(bot("research", hasAvatar = true, lookRevision = 1))) {
            throw AssertionError("a cached row must not be fetched again")
        }

        assertEquals(setOf("research"), store.avatars("server-1").keys)
    }

    @Test
    fun thePublishedMapIsKeyedByServerAndProfileForTheInboxRows() = runTest {
        val store = BotAvatarStore()
        store.refresh("server-1", listOf(bot("review", hasAvatar = true))) { dataUrl("one".toByteArray()) }

        val keys = store.images.value.keys
        assertEquals(setOf(BotAvatarStore.Key("server-1", "review")), keys)
        assertTrue(store.avatars("server-2").isEmpty())
    }

    @Test
    fun aBlankProfileIdIsNeverFetched() = runTest {
        val store = BotAvatarStore()
        var fetches = 0

        store.refresh("server-1", listOf(bot("   ", hasAvatar = true))) {
            fetches += 1
            dataUrl("image".toByteArray())
        }

        assertEquals(0, fetches)
        assertTrue(store.avatars("server-1").isEmpty())
    }

    @Test
    fun theSourceOverloadIsTheSameFetchPath() = runTest {
        val store = BotAvatarStore()
        val asked = mutableListOf<String>()

        store.refresh(
            "server-1",
            listOf(bot("review", hasAvatar = true)),
            BotAvatarStore.Source { profile ->
                asked += profile
                BotAvatarFetch.Asset(dataUrl("via-source".toByteArray()))
            },
        )

        assertEquals(listOf("review"), asked)
        assertEquals("via-source", String(store.avatars("server-1").getValue("review").bytes))
    }

    @Test
    fun theDecoderAcceptsOnlyHeaderShapesTheHostMaySend() {
        // Mixed-case scheme and MIME with explicit padding still decode.
        val upper = "DATA:IMAGE/PNG;BASE64," + Base64.getEncoder().encodeToString(byteArrayOf(120, 121))
        assertEquals(listOf<Byte>(120, 121), BotAvatarPolicy.parseDataUrl(upper)?.bytes?.toList())

        // A comma with no header at all, a payload that is not base64, and a non-image MIME
        // all keep the row on its letter tile.
        assertNull(BotAvatarPolicy.parseDataUrl("data:,abc"))
        assertNull(BotAvatarPolicy.parseDataUrl("data:image/png;base64,@@@"))
        assertNull(BotAvatarPolicy.parseDataUrl("data:application/octet-stream;base64,AAAA"))
    }

    @Test
    fun aGatewayRowWithoutLookBlockStillNamesItsBot() {
        val roster = HermesJson.decodeFromString<ProfilesResponse>(
            """{"profiles":[{"name":"review","display_name":"Reviewer","has_avatar":true,
               "ui_meta_revisions":{"other-plugin":3}}]}""",
        )

        val bot = BotRoster.fromProfiles(roster.profiles).single()

        assertEquals("Reviewer", bot.name)
        assertEquals(true, bot.hasAvatar)
        // The revision belongs to another plugin's block, so the cache must refetch.
        assertNull(bot.lookRevision)
        assertFalse(BotAvatarPolicy.mayReuse(bot.lookRevision, 3))
    }

    @Test
    fun aRevisionThatIsNotAnIntegerIsIgnored() {
        assertNull(BotIdentity.lookRevision(HermesJson.parseToJsonElement("""{"hermes-bots":"seven"}""")))
        assertNull(BotIdentity.lookRevision(HermesJson.parseToJsonElement("""{"hermes-bots":null}""")))
        assertNull(BotIdentity.lookRevision(HermesJson.parseToJsonElement("""[]""")))
        assertNull(BotIdentity.lookRevision(null))
        assertEquals(9, BotIdentity.lookRevision(HermesJson.parseToJsonElement("""{"hermes-bots":9}""")))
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
