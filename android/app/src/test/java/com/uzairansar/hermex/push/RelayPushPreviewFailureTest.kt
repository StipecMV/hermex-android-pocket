package com.uzairansar.hermex.push

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The failure half of #49's preview pipeline: every way a sealed blob can be unusable must
 * end in the content-free banner, never in a crash, a leaked plaintext or a lost tap. The
 * notification still has to be posted and still has to open the session it is about.
 */
class RelayPushPreviewFailureTest {
    private val installKey = "0011223344556677".repeat(4)
    private val installHash = PushInstallHash.of(installKey)
    private val previewKeyBytes = ByteArray(32) { index -> (index * 7 + 3).toByte() }
    private val previewKey = Base64.getEncoder().encodeToString(previewKeyBytes)
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
    )

    private fun seal(
        plaintext: String,
        key: ByteArray = previewKeyBytes,
        nonce: ByteArray = ByteArray(12) { (it + 9).toByte() },
    ): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD("hermex-preview-v1:$installHash".toByteArray(Charsets.UTF_8))
        return Base64.getEncoder()
            .encodeToString(nonce + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
    }

    private fun data(sealed: String?): Map<String, String> = buildMap {
        put("install_hash", installHash)
        sealed?.let { put("sealed", it) }
        put("session_id", "session-1")
        put("source", "bot")
        put("kind", "reply")
    }

    private fun content(sealed: String?): RelayPushContent =
        RelayPushContent.of(data(sealed), mapOf("server-1" to pairing))

    private fun assertContentFreeButRouted(content: RelayPushContent) {
        assertFalse(content.hasPreview)
        assertNull(content.title)
        assertNull(content.subtitle)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        // A preview that cannot be opened must not cost the user the tap.
        assertEquals("chat/session-1", content.destination?.chatRoute)
    }

    @Test
    fun aTamperedBlobFallsBackToTheContentFreeBanner() {
        val sealed = Base64.getDecoder().decode(seal("""{"title":"Ops","body":"The build is green."}"""))
        sealed[sealed.size - 1] = (sealed.last().toInt() xor 0x01).toByte()

        assertContentFreeButRouted(content(Base64.getEncoder().encodeToString(sealed)))
    }

    @Test
    fun aBlobSealedWithAnotherKeyFallsBackToTheContentFreeBanner() {
        val otherKey = ByteArray(32) { index -> (index + 100).toByte() }

        assertContentFreeButRouted(content(seal("""{"body":"secret"}""", key = otherKey)))
    }

    @Test
    fun aTruncatedBlobFallsBackToTheContentFreeBanner() {
        val sealed = Base64.getDecoder().decode(seal("""{"body":"The build is green."}"""))
        val truncated = sealed.copyOfRange(0, sealed.size - 4)

        assertContentFreeButRouted(content(Base64.getEncoder().encodeToString(truncated)))
    }

    @Test
    fun aBlobWithNoCiphertextAtAllIsRefused() {
        // nonce(12) + tag(16) is the shortest thing that cannot carry a byte of plaintext.
        val headerOnly = ByteArray(12) { it.toByte() } + ByteArray(16)
        assertNull(PushPreviewCipher.open(Base64.getEncoder().encodeToString(headerOnly), previewKey, installHash))
        assertContentFreeButRouted(content(Base64.getEncoder().encodeToString(headerOnly)))
    }

    @Test
    fun plaintextThatIsNotTheExpectedJsonFallsBackToTheContentFreeBanner() {
        listOf(
            "the build is green",
            "[1,2,3]",
            "null",
            "\u0000\u0001garbage",
            """{"body":""",
        ).forEach { plaintext ->
            assertContentFreeButRouted(content(seal(plaintext)))
        }
    }

    @Test
    fun aSealedBlobWithNoRecognisedFieldsShowsNoTitleAndNoBody() {
        val content = content(seal("""{"some_future_field":"x"}"""))

        assertNull(content.title)
        assertNull(content.subtitle)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        // The tap does not depend on the plaintext at all.
        assertEquals("chat/session-1", content.destination?.chatRoute)
    }

    @Test
    fun aBlankOrUnreadableSealedValueIsTreatedAsPreviewsOff() {
        listOf(null, "", "   ").forEach { sealed ->
            assertContentFreeButRouted(content(sealed))
            assertEquals("sealed=$sealed", false, RelayPushPayload.fromData(data(sealed)).hasSealedPreview)
        }
        // Present but unreadable: the field is there and the banner still carries no text.
        listOf("not base64!!", "AAAA", "%%%=").forEach { sealed ->
            assertContentFreeButRouted(content(sealed))
            assertEquals("sealed=$sealed", true, RelayPushPayload.fromData(data(sealed)).hasSealedPreview)
        }
    }

    @Test
    fun aPreviewKeyThatIsNot32BytesIsRefused() {
        val shortPairing = pairing.copy(previewKey = Base64.getEncoder().encodeToString(ByteArray(16)))
        val sealed = seal("""{"body":"secret"}""")

        val content = RelayPushContent.of(data(sealed), mapOf("server-1" to shortPairing))

        assertFalse(content.hasPreview)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        assertNull(PushPreviewCipher.open(data(sealed)["sealed"]!!, shortPairing.previewKey, installHash))
    }

    /** The relay may spell the hash in another case; the pairing is still the same one. */
    @Test
    fun anUppercaseInstallHashFromTheRelayStillOpensThePreview() {
        val content = RelayPushContent.of(
            data(seal("""{"body":"The build is green."}""")) + mapOf("install_hash" to installHash.uppercase()),
            mapOf("server-1" to pairing),
        )

        assertTrue(content.hasPreview)
        assertEquals("The build is green.", content.body)
    }

    @Test
    fun aFailedPreviewStillReplacesItsPredecessorInsteadOfStacking() {
        val first = content(seal("""{"body":"not json"""))
        val second = content(seal("""{"body":"not json"""))

        assertEquals(first.notificationId, second.notificationId)
    }

    @Test
    fun theBannerIsScopedToTheSessionAndKindNotTheRequest() {
        val base = content(seal("""{"body":"one"}"""))
        val otherKind = RelayPushContent.of(
            data(seal("""{"body":"one"}""")) + mapOf("kind" to "error"),
            mapOf("server-1" to pairing),
        )
        val otherSession = RelayPushContent.of(
            data(seal("""{"body":"one"}""")) + mapOf("session_id" to "session-2"),
            mapOf("server-1" to pairing),
        )
        // A prompt's request id names one question, not the banner: it is never part of the
        // identity, so a second prompt in the same session replaces the first (iOS collapses on
        // `collapse_id`, `PushRelayClient.swift:187-193`), and a plugin that sends no
        // `collapse_id` still replaces by session and kind.
        val otherRequest = content(seal("""{"body":"one","request_id":"req-9"}"""))

        assertNotEquals(base.notificationId, otherKind.notificationId)
        assertNotEquals(base.notificationId, otherSession.notificationId)
        assertEquals(base.notificationId, otherRequest.notificationId)
    }

    @Test
    fun aPreviewTitleAndSubtitleAreFoldedAndBounded() {
        val longTitle = (1..40).joinToString("\\n") { "title word $it" }
        val longSubtitle = "sub ".repeat(100)
        val longBody = "body ".repeat(200)
        val content = content(
            seal("""{"title":"$longTitle","subtitle":"$longSubtitle","body":"$longBody"}"""),
        )

        val title = content.title!!
        assertFalse(title.contains("\n"))
        assertTrue(title.length <= 80)
        assertTrue(title.endsWith("..."))
        val subtitle = content.subtitle!!
        assertTrue(subtitle.length <= 120)
        assertTrue(content.body.length <= 400)
        // The visible text is still the host's words, just shortened.
        assertTrue(title.startsWith("title word 1 title word 2"))
    }

    @Test
    fun aWhitespaceOnlyBodyFallsBackToTheContentFreeBody() {
        val content = content(seal("""{"body":"   \n\t  "}"""))

        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        assertNull(content.title)
    }

    @Test
    fun theProfileTravelsTrimmedAndTheBannerNeverPrintsIt() {
        val content = content(seal("""{"body":"hi","profile":"  work  "}"""))

        assertEquals("work", content.profile)
        assertFalse(content.toString().contains("work"))
        assertFalse(content.toString().contains("hi"))
    }

    @Test
    fun aSealedBlobIsNeverPrintedByThePayload() {
        val sealed = seal("""{"body":"Quarterly numbers are up."}""")
        val payload = RelayPushPayload.fromData(data(sealed))

        assertEquals(true, payload.hasSealedPreview)
        assertFalse(payload.toString().contains(sealed))
        assertFalse(payload.toString().contains("Quarterly"))
        assertTrue(payload.toString().contains("sealed=present"))
        assertNull(RelayPushPayload.fromData(data(null)).sealed)
    }
}
