package com.uzairansar.hermex.push

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-app rewrite the iOS Notification Service Extension performs (commit `23e00ad5`):
 * a preview opens before the notification is posted, and nothing plaintext is persisted,
 * logged or routed through an intent extra.
 */
class RelayPushContentTest {
    private val installKey = "0011223344556677".repeat(4)
    private val installHash = PushInstallHash.of(installKey)
    private val previewKeyBytes = ByteArray(32) { index -> (index * 3 + 1).toByte() }
    private val previewKey = Base64.getEncoder().encodeToString(previewKeyBytes)
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = installKey,
        previewKey = previewKey,
    )

    private fun seal(plaintext: String): String {
        val nonce = ByteArray(12) { index -> (index + 5).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(previewKeyBytes, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD("hermex-preview-v1:$installHash".toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
    }

    private fun data(
        sealed: String? = null,
        sessionId: String? = "session-1",
        source: String? = "bot",
    ): Map<String, String> = buildMap {
        put("install_hash", installHash)
        sealed?.let { put("sealed", it) }
        sessionId?.let { put("session_id", it) }
        source?.let { put("source", it) }
        put("kind", "reply")
    }

    @Test
    fun aDecryptedPreviewBecomesTheBanner() {
        val content = RelayPushContent.of(
            data(sealed = seal("""{"title":"Ops bot","subtitle":"Deploy","body":"The build is green."}""")),
            mapOf("server-1" to pairing),
        )

        assertTrue(content.hasPreview)
        assertEquals("Ops bot", content.title)
        assertEquals("Deploy", content.subtitle)
        assertEquals("The build is green.", content.body)
        assertEquals("server-1", content.destination?.serverKey)
        assertEquals("session-1", content.destination?.sessionId)
    }

    @Test
    fun aBannerWithoutASealedPreviewStaysContentFree() {
        val content = RelayPushContent.of(data(), mapOf("server-1" to pairing))

        assertFalse(content.hasPreview)
        assertNull(content.title)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        // The tap still lands on the session the payload named.
        assertEquals("chat/session-1", content.destination?.chatRoute)
    }

    @Test
    fun plaintextFieldsTheRelayAddedNeverBecomeAPreview() {
        // The relay's data map may carry English placeholder copy; only the sealed blob is
        // trusted, so an unencrypted "body" cannot reach the Lock Screen.
        val content = RelayPushContent.of(
            data() + mapOf("title" to "Leaked title", "body" to "Leaked body"),
            mapOf("server-1" to pairing),
        )

        assertFalse(content.hasPreview)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        assertFalse(content.toString().contains("Leaked"))
    }

    @Test
    fun turningPreviewsOffKeepsTheBannerContentFreeButStillRoutesTheTap() {
        val content = RelayPushContent.of(
            data(sealed = seal("""{"body":"The build is green."}""")),
            mapOf("server-1" to pairing.copy(preferences = PushPreferences(previews = false))),
        )

        assertFalse(content.hasPreview)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        assertEquals("server-1", content.destination?.serverKey)
    }

    @Test
    fun aDecryptedPreviewIsNeverPersistedOrLogged() {
        // The only storage the push pipeline can reach is the encrypted pairing document.
        val secrets = MemorySecrets()
        val store = PushPairingStore(secrets)
        store.save("server-1", pairing)
        val storedBefore = secrets.values.toMap()

        val content = RelayPushContent.of(
            data(sealed = seal("""{"title":"Ops bot","body":"Quarterly numbers are up."}""")),
            store.all(),
        )

        assertTrue(content.hasPreview)
        assertEquals("Quarterly numbers are up.", content.body)
        // Nothing was written, and the plaintext appears in no stored document.
        assertEquals(storedBefore, secrets.values.toMap())
        assertFalse(secrets.values.values.any { it.contains("Quarterly") })
        // Accidentally printing the banner (a log line, a crash report) prints no text.
        assertFalse(content.toString().contains("Quarterly"))
        assertFalse(content.toString().contains("Ops bot"))
    }

    @Test
    fun aPayloadForAnUnknownInstallOpensNothingAndRoutesNowhere() {
        val content = RelayPushContent.of(
            data(sealed = seal("""{"body":"secret"}""")) + mapOf("install_hash" to PushInstallHash.of("unknown")),
            mapOf("server-1" to pairing),
        )

        assertFalse(content.hasPreview)
        assertEquals(RelayPushContent.CONTENT_FREE_BODY, content.body)
        assertNull(content.destination)
    }

    @Test
    fun theBodyIsFoldedToASingleBoundedLine() {
        val long = (1..60).joinToString("\n") { "line $it" }
        val content = RelayPushContent.of(
            data(sealed = seal("""{"body":"$long"}""")),
            mapOf("server-1" to pairing),
        )

        assertFalse(content.body.contains("\n"))
        assertTrue(content.body.length <= 400)
    }

    @Test
    fun twoPushesInOneSessionReplaceEachOther() {
        val first = RelayPushContent.of(data(sealed = seal("""{"body":"one"}""")), mapOf("server-1" to pairing))
        val second = RelayPushContent.of(data(sealed = seal("""{"body":"two"}""")), mapOf("server-1" to pairing))

        assertEquals(first.notificationId, second.notificationId)
    }

    private class MemorySecrets : com.uzairansar.hermex.data.secure.SecretStore {
        val values = mutableMapOf<String, String>()

        override fun getString(key: String): String? = values[key]

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }

        override fun clearPrefix(prefix: String) {
            values.keys.toList().filter { it.startsWith(prefix) }.forEach(values::remove)
        }

        override fun update(transform: (Map<String, String>) -> Map<String, String>) {
            val updated = transform(values.toMap())
            values.clear()
            values.putAll(updated)
        }
    }
}
