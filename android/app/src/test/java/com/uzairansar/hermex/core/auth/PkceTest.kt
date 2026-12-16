package com.uzairansar.hermex.core.auth

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** PKCE S256 and the `/auth/native/authorize` URL iOS builds (HermesMobile v2.2.0). */
class PkceTest {
    @Test
    fun theS256ChallengeMatchesRfc7636() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun verifierAndStateAreUrlSafeWithoutPadding() {
        val verifier = Pkce.randomUrlSafe(32)
        val state = Pkce.randomUrlSafe(16)

        assertEquals(43, verifier.length)
        assertEquals(22, state.length)
        assertTrue(Regex("[A-Za-z0-9_-]+").matches(verifier))
        assertTrue(Regex("[A-Za-z0-9_-]+").matches(state))
        assertTrue(verifier != Pkce.randomUrlSafe(32))
    }

    @Test
    fun authorizeUrlHasEveryQueryValueFullyPercentEncoded() {
        val url = Pkce.authorizeUrl(
            base = "https://hermes.example.com:9119/".toHttpUrl(),
            challenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            redirectUri = "http://127.0.0.1:54321/callback",
            state = "state_abc-123",
        )

        assertEquals(
            "https://hermes.example.com:9119/auth/native/authorize" +
                "?code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM" +
                "&code_challenge_method=S256" +
                "&redirect_uri=http%3A%2F%2F127.0.0.1%3A54321%2Fcallback" +
                "&state=state_abc-123",
            url.toString(),
        )
    }
}
