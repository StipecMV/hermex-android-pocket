package com.uzairansar.hermex.data.connection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `BotConnectionVersionTests.testAddressDefaultsHonorLocalNetworksAndExplicitSchemes`
 * (`BotConnection.address(_:)`, HermesMobile/Features/Bots/BotConnection.swift).
 */
class BotConnectionAddressTest {
    private fun parsed(input: String): String =
        BotConnectionAddress.absoluteString(BotConnection.address(input))

    @Test
    fun addressDefaultsHonorLocalNetworksAndExplicitSchemes() {
        val cases = listOf(
            "hermes.example.com" to "https://hermes.example.com",
            // OkHttp drops a default port from its canonical URL; iOS keeps the typed :443.
            "machine.tail123.ts.net:443" to "https://machine.tail123.ts.net",
            "8.8.8.8:9119" to "https://8.8.8.8:9119",
            "localhost:9119" to "http://localhost:9119",
            "hermes.local:9119" to "http://hermes.local:9119",
            "hermes:9119" to "http://hermes:9119",
            "10.1.2.3:9119" to "http://10.1.2.3:9119",
            "172.16.0.1" to "http://172.16.0.1",
            "172.32.0.1" to "https://172.32.0.1",
            "192.168.1.4" to "http://192.168.1.4",
            "169.254.1.4" to "http://169.254.1.4",
            "127.0.0.2" to "http://127.0.0.2",
            "100.64.0.1" to "http://100.64.0.1",
            "100.128.0.1" to "https://100.128.0.1",
            "[::1]:9119" to "http://[::1]:9119",
            "fd7a:115c:a1e0::1" to "http://[fd7a:115c:a1e0::1]",
            "[fe80::1]:9119" to "http://[fe80::1]:9119",
            "[2001:4860::1]:9119" to "https://[2001:4860::1]:9119",
            " HTTPS://HERMES.LOCAL:9119/ " to "https://hermes.local:9119",
            "http://public.example" to "http://public.example",
            "192.168.1.5:9119" to "http://192.168.1.5:9119",
            // Links copied from a browser, a config file or a curl command.
            "https://hermes.example.com/sessions" to "https://hermes.example.com",
            "https://hermes.example.com/login?next=%2F" to "https://hermes.example.com",
            "https://hermes.example.com/auth/login?provider=nous&next=%2F" to "https://hermes.example.com",
            "https://hermes.example.com/api/status" to "https://hermes.example.com",
            "wss://hermes.example.com/api/ws" to "https://hermes.example.com",
            "WS://192.168.1.5:9119/api/ws" to "http://192.168.1.5:9119",
            "http://192.168.1.5:9119/chat/" to "http://192.168.1.5:9119",
            "hermes.example.com/Sessions/abc#top" to "https://hermes.example.com",
            "host?key=x" to "http://host",
            "host#fragment" to "http://host",
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, parsed(input))
        }
    }

    @Test
    fun invalidAddressesAreRefused() {
        for (invalid in listOf(
            "",
            " ",
            "https://",
            "bad host",
            "192.168.1.999",
            "user:pass@host",
            "https://user:pass@hermes.example.com/sessions",
            "host:0",
            "host:65536",
            "ftp://host",
        )) {
            val error = runCatching { BotConnection.address(invalid) }.exceptionOrNull()
            assertTrue("$invalid -> $error", error is BotAddressError.Invalid)
        }
    }

    @Test
    fun aHostServedUnderAUrlPathKeepsItsPrefixAsTyped() {
        val cases = listOf(
            "https://example.com/hermes" to "https://example.com/hermes",
            "https://example.com/hermes/" to "https://example.com/hermes",
            "https://example.com/hermes/sessions/abc" to "https://example.com/hermes",
            "https://example.com/hermes/auth/login?provider=nous&next=%2F" to "https://example.com/hermes",
            "wss://example.com/hermes/api/ws" to "https://example.com/hermes",
            "example.com/Hermes" to "https://example.com/Hermes",
            "127.0.0.1:9119/hermes" to "http://127.0.0.1:9119/hermes",
        )
        for ((input, expected) in cases) {
            assertEquals(input, expected, parsed(input))
        }
    }

    @Test
    fun refusedPrefixesAreInvalidAddresses() {
        val invalid = listOf(
            "https://hermes.example.com/a//hermes",
            "https://hermes.example.com/../hermes",
            "https://hermes.example.com/hermes/..",
            "https://hermes.example.com/hermes\"x",
            "https://hermes.example.com/hermes'x",
            "https://hermes.example.com/hermes<x>",
            "https://hermes.example.com/" + "a".repeat(257),
        )
        for (input in invalid) {
            val error = runCatching { BotConnection.address(input) }.exceptionOrNull()
            assertTrue("$input -> $error", error is BotAddressError.Invalid)
        }
    }

    @Test
    fun parsedEqualityIgnoresCaseTrailingSlashAndPastedPagePaths() {
        assertTrue(
            BotConnectionAddress.sameAddress(
                "https://HERMES.example/",
                "hermes.example",
            ),
        )
        assertTrue(
            BotConnectionAddress.sameAddress(
                "https://hermes.example:9119/auth/login?next=%2F",
                "https://hermes.example:9119",
            ),
        )
        assertTrue(
            BotConnectionAddress.sameAddress(
                "https://example.com/hermes/sessions/abc",
                "https://example.com/hermes",
            ),
        )
        assertFalse(
            BotConnectionAddress.sameAddress(
                "http://hermes.local:9119",
                "https://hermes.local:9119",
            ),
        )
        assertFalse(
            "a prefix on the same host is a different server identity",
            BotConnectionAddress.sameAddress("https://example.com/hermes", "https://example.com"),
        )
    }
}
