package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.network.CustomHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Connection Options (#162): Cloudflare Access's two fields as header rows (iOS
 * `OnboardingViewModel.accessClientID` / `accessClientSecret`), the options row's count, and the
 * "Will connect to" preview (iOS `OnboardingViewModel.addressPreview`).
 */
class AddServerConnectionOptionsTest {
    private fun header(name: String, value: String) = CustomHeader(name, value)

    @Test
    fun theTwoFieldsBecomeTheCloudflareAccessServiceTokenHeaders() {
        val headers = AddServerConnectionOptions.withAccessToken(
            other = emptyList(),
            clientId = "id.example.access",
            clientSecret = "secret-value",
        )

        assertEquals(
            listOf(
                header("CF-Access-Client-Id", "id.example.access"),
                header("CF-Access-Client-Secret", "secret-value"),
            ),
            headers,
        )
    }

    @Test
    fun aFieldLeftEmptyAddsNoHeaderAtAll() {
        assertTrue(
            AddServerConnectionOptions.withAccessToken(emptyList(), clientId = "", clientSecret = "").isEmpty(),
        )

        assertEquals(
            listOf(header("CF-Access-Client-Secret", "secret-value")),
            AddServerConnectionOptions.withAccessToken(emptyList(), clientId = "", clientSecret = "secret-value"),
        )
    }

    @Test
    fun aRowTypedByHandStandsInForAnEmptyFieldAndIsNotSentTwice() {
        val typed = listOf(
            header("cf-access-client-id", "typed-id"),
            header("CF-Access-Client-Secret", "typed-secret"),
        )

        val headers = AddServerConnectionOptions.withAccessToken(typed, clientId = "", clientSecret = "")

        assertEquals(
            listOf(
                header("CF-Access-Client-Id", "typed-id"),
                header("CF-Access-Client-Secret", "typed-secret"),
            ),
            headers,
        )
    }

    @Test
    fun aFilledFieldWinsOverARowTypedByHand() {
        val typed = listOf(header("CF-Access-Client-Id", "old-id"))

        val headers = AddServerConnectionOptions.withAccessToken(typed, clientId = "new-id", clientSecret = "")

        assertEquals(listOf(header("CF-Access-Client-Id", "new-id")), headers)
    }

    @Test
    fun otherHeadersHoldsEveryRowButCloudflaresTwo() {
        val headers = listOf(
            header("X-Forwarded-Host", "hermes.example.com"),
            header("cf-access-client-id", "id"),
            header("CF-Access-Client-Secret", "secret"),
        )

        assertEquals(listOf(header("X-Forwarded-Host", "hermes.example.com")), AddServerConnectionOptions.otherHeaders(headers))
        assertTrue(AddServerConnectionOptions.isAccessHeader(headers[1]))
        assertTrue(AddServerConnectionOptions.isAccessHeader(headers[2]))
        assertFalse(AddServerConnectionOptions.isAccessHeader(headers[0]))
    }

    @Test
    fun everyChangedOptionIsCountedAndNoneAtTheDefaults() {
        assertEquals(
            0,
            AddServerConnectionOptions.changedOptionCount(
                other = emptyList(),
                clientId = "",
                clientSecret = "",
                displayName = "",
                initials = "",
                colorHex = DefaultServerHeaderColorHex,
            ),
        )

        assertEquals(
            // two Cloudflare fields + one other header + a name and a colour
            5,
            AddServerConnectionOptions.changedOptionCount(
                other = listOf(header("Authorization", "Bearer token")),
                clientId = "id",
                clientSecret = "secret",
                displayName = "Hermes",
                initials = "",
                colorHex = "#FF7857",
            ),
        )
    }

    @Test
    fun thePreviewIsTheAddressAsItWillBeSaved() {
        assertEquals("https://hermes.example.com", AddServerConnectionOptions.addressPreview("hermes.example.com"))
        assertEquals(
            "http://192.168.1.5:8787",
            AddServerConnectionOptions.addressPreview("  192.168.1.5:8787/chats?limit=2  "),
        )
    }

    @Test
    fun thePreviewIsAbsentWhileTheTextDoesNotParse() {
        assertNull(AddServerConnectionOptions.addressPreview(""))
        assertNull(AddServerConnectionOptions.addressPreview("   "))
        // A public host over plain HTTP is refused, so nothing will connect to it.
        assertNull(AddServerConnectionOptions.addressPreview("http://example.com"))
    }
}
