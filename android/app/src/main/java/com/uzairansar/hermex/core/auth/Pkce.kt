package com.uzairansar.hermex.core.auth

import okhttp3.HttpUrl
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * PKCE (RFC 7636) and the host's `/auth/native/authorize` URL, ported from iOS
 * `HermesBrowserSignIn.swift` (#708, HermesMobile v2.2.0).
 *
 * The verifier and state are URL-safe random bytes without padding (32 and 16 bytes), and
 * the S256 challenge is the verifier's SHA-256 in the same base64url form. Every query value
 * is percent-encoded against RFC 3986's unreserved set, because some proxies refuse an
 * unencoded `redirect_uri=http://…` exactly as iOS notes.
 */
object Pkce {
    private val random = SecureRandom()

    /** `randomURLSafe(count)` in iOS: `count` random bytes, base64url without padding. */
    fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        return base64Url(bytes)
    }

    /** S256 challenge for [verifier]: base64url(SHA-256(verifier)), no padding. */
    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8))
        return base64Url(digest)
    }

    /**
     * `/auth/native/authorize` on [base] with the four query items iOS builds:
     * `code_challenge`, `code_challenge_method=S256`, `redirect_uri`, `state`. No `provider`:
     * the host picks its only interactive provider itself and shows its own chooser when it has
     * several. Values are already percent-encoded, so the URL travels unchanged through proxies.
     */
    fun authorizeUrl(
        base: HttpUrl,
        challenge: String,
        redirectUri: String,
        state: String,
    ): HttpUrl {
        val basePath = base.encodedPath.trimEnd('/')
        val path = if (basePath.isEmpty()) "/auth/native/authorize" else "$basePath/auth/native/authorize"
        val query = listOf(
            "code_challenge" to percentEncode(challenge),
            "code_challenge_method" to "S256",
            "redirect_uri" to percentEncode(redirectUri),
            "state" to percentEncode(state),
        ).joinToString("&") { (name, value) -> "$name=$value" }
        return base.newBuilder()
            .encodedPath(path)
            .encodedQuery(query)
            .fragment(null)
            .build()
    }

    /** Everything outside RFC 3986's unreserved characters, percent-encoded. */
    fun percentEncode(value: String): String = buildString {
        val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val unsigned = byte.toInt() and 0xFF
            if (unsigned < 0x80 && unreserved.contains(unsigned.toChar())) {
                append(unsigned.toChar())
            } else {
                append('%')
                append(HEX[unsigned shr 4])
                append(HEX[unsigned and 0x0F])
            }
        }
    }

    private fun base64Url(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    private const val HEX = "0123456789ABCDEF"
}
