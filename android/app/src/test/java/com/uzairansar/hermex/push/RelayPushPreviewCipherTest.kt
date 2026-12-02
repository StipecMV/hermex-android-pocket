package com.uzairansar.hermex.push

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The sealed format the host plugin writes for iOS (commit `23e00ad5`): base64 of
 * `nonce(12) || ciphertext || tag(16)`, AES-256-GCM, additional data
 * `hermex-preview-v1:<sha256(install_key) hex>`. Android has no Notification Service
 * Extension, so opening it correctly here is what makes a decrypted banner possible at all.
 */
class RelayPushPreviewCipherTest {
    private val installKey = "0123456789abcdef".repeat(4)
    private val installHash = PushInstallHash.of(installKey)
    private val previewKeyBytes = ByteArray(32) { index -> (index * 7 + 3).toByte() }
    private val previewKey = Base64.getEncoder().encodeToString(previewKeyBytes)
    private val otherInstallKey = "fedcba9876543210".repeat(4)
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
    )

    private fun seal(
        plaintext: String,
        key: ByteArray = previewKeyBytes,
        aadHash: String = installHash,
    ): String {
        val nonce = ByteArray(12) { index -> (index + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD("hermex-preview-v1:$aadHash".toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
    }

    private fun payload(sealed: String?, installHash: String? = this.installHash) = RelayPushPayload(
        installHash = installHash,
        sessionId = "session-1",
        source = "bot",
        kind = "reply",
        sealed = sealed,
    )

    @Test
    fun theInstallHashIsLowercaseHexOfTheInstallKey() {
        // Known vector: sha256("abc").
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            PushInstallHash.of("abc"),
        )
        assertEquals(64, installHash.length)
        assertEquals(installHash.lowercase(), installHash)
    }

    @Test
    fun aSealedPreviewOpensWithItsOwnServersKey() {
        val sealed = seal("""{"title":"Hermes","subtitle":"Build","body":"The build is green.","profile":"ops","request_id":"r-1"}""")

        val preview = PushPreviewCipher.open(payload(sealed), pairing)

        assertNotNull(preview)
        assertEquals("Hermes", preview?.title)
        assertEquals("Build", preview?.subtitle)
        assertEquals("The build is green.", preview?.body)
        assertEquals("ops", preview?.profile)
        assertEquals("r-1", preview?.requestId)
    }

    @Test
    fun anotherServersKeyOpensNothing() {
        val sealed = seal("""{"body":"secret"}""")
        val foreignPairing = pairing.copy(
            installKey = otherInstallKey,
            previewKey = Base64.getEncoder().encodeToString(ByteArray(32) { 9 }),
        )

        assertNull(PushPreviewCipher.open(payload(sealed), foreignPairing))
    }

    @Test
    fun aPayloadWithNoSealedBlobNeverOpens() {
        assertNull(PushPreviewCipher.open(payload(null), pairing))
        assertNull(PushPreviewCipher.open(payload("   "), pairing))
    }

    @Test
    fun aTamperedBlobIsRefused() {
        val blob = Base64.getDecoder().decode(seal("""{"body":"secret"}"""))
        blob[blob.lastIndex] = (blob.last().toInt() xor 0x01).toByte()

        assertNull(
            PushPreviewCipher.open(payload(Base64.getEncoder().encodeToString(blob)), pairing),
        )
    }

    @Test
    fun aBlobSealedForAnotherInstallIsRefused() {
        // The AAD names the install hash, so a payload swapped between installs fails to
        // authenticate even when the key bytes happen to be the same.
        val sealed = seal("""{"body":"secret"}""", aadHash = PushInstallHash.of(otherInstallKey))

        assertNull(PushPreviewCipher.open(payload(sealed), pairing))
    }

    @Test
    fun aTruncatedOrGarbageBlobIsRefused() {
        val sealed = seal("""{"body":"secret"}""")
        val truncated = Base64.getEncoder().encodeToString(
            Base64.getDecoder().decode(sealed).copyOfRange(0, 20),
        )

        assertNull(PushPreviewCipher.open(payload(truncated), pairing))
        assertNull(PushPreviewCipher.open(payload("not base64 at all"), pairing))
        assertNull(PushPreviewCipher.open(payload(sealed), pairing.copy(previewKey = "AAAA")))
    }

    @Test
    fun plaintextThatIsNotTheExpectedJsonIsRefused() {
        assertNull(
            PushPreviewCipher.open(payload(seal("plain text, not json")), pairing),
        )
        assertNull(
            PushPreviewCipher.open(payload(seal("""["not","an","object"]""")), pairing),
        )
    }
}
