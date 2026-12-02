package com.uzairansar.hermex.push

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** `sha256(install_key)` as the relay writes it: lowercase hex, no separators. */
object PushInstallHash {
    fun of(installKey: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(installKey.toByteArray(StandardCharsets.UTF_8))
            .joinToString(separator = "") { byte -> (byte.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

/**
 * Opens a sealed preview on the device (iOS `PushPreview.open(sealed:keys:)`).
 *
 * AES-256-GCM with `nonce(12) || ciphertext || tag(16)` and the same additional data the
 * plugin authenticated with: `hermex-preview-v1:<sha256(install_key) hex>`. Every failure —
 * previews off (`sealed` null), no pairing for this install, a wrong key, a tampered or
 * truncated blob, plaintext that is not the expected JSON — returns null, so callers have
 * exactly one fallback: leave the banner content-free.
 *
 * A preview is only opened with its own server's key: a payload names a pairing by
 * [PushInstallHash], and one phone may be paired with several servers.
 */
object PushPreviewCipher {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val KEY_BYTES = 32
    private const val AAD_PREFIX = "hermex-preview-v1:"

    fun open(payload: RelayPushPayload, pairing: PushPairing): RelayPushPreview? {
        val sealed = payload.sealed?.takeIf { it.isNotBlank() } ?: return null
        val installHash = payload.installHash ?: return null
        // The pairing must be the one the payload names, or the key is the wrong one.
        if (PushInstallHash.of(pairing.installKey) != installHash) return null
        return open(sealed = sealed, previewKey = pairing.previewKey, installHash = installHash)
    }

    /**
     * Opens `sealed` with the base64 preview key. Public so the test can seal its own fixture
     * and so a future intake can reuse the exact same check; nothing here writes anything.
     */
    fun open(sealed: String, previewKey: String, installHash: String): RelayPushPreview? {
        val rawKey = decode(previewKey)?.takeIf { it.size == KEY_BYTES } ?: return null
        val blob = decode(sealed)?.takeIf { it.size > NONCE_BYTES + TAG_BYTES } ?: return null
        val nonce = blob.copyOfRange(0, NONCE_BYTES)
        val ciphertext = blob.copyOfRange(NONCE_BYTES, blob.size)
        val plaintext = runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(rawKey, "AES"),
                GCMParameterSpec(TAG_BITS, nonce),
            )
            cipher.updateAAD("$AAD_PREFIX$installHash".toByteArray(StandardCharsets.UTF_8))
            cipher.doFinal(ciphertext)
        }.getOrNull() ?: return null
        return RelayPushPreview.fromPlaintext(plaintext.toString(StandardCharsets.UTF_8))
    }

    private fun decode(value: String): ByteArray? =
        runCatching { Base64.getDecoder().decode(value.trim()) }.getOrNull()
}
