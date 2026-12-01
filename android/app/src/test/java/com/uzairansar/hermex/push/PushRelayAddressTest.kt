package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * iOS `HermexPushPlugin.relayURL(_:)`: https anywhere, plain http only to loopback, no
 * credentials, query or fragment, and no trailing slash — the relay refuses redirects, so
 * `installs/<key>` must not become `//installs`.
 */
class PushRelayAddressTest {
    @Test
    fun httpsIsAcceptedAnywhereAndTheHostIsLowercased() {
        assertEquals("https://relay.example.test", PushRelayAddress.normalize("HTTPS://Relay.Example.Test"))
        assertEquals("https://relay.example.test:8443", PushRelayAddress.normalize("https://relay.example.test:8443/"))
    }

    @Test
    fun plainHttpIsOnlyForLoopbackCaptures() {
        assertEquals("http://localhost:8787", PushRelayAddress.normalize("http://localhost:8787"))
        assertEquals("http://127.0.0.1:8787", PushRelayAddress.normalize("http://127.0.0.1:8787"))
        assertNull("http to a real host is refused", PushRelayAddress.normalize("http://relay.example.test"))
    }

    @Test
    fun trailingSlashesAreTrimmed() {
        assertEquals("https://relay.example.test/base", PushRelayAddress.normalize("https://relay.example.test/base///"))
    }

    @Test
    fun credentialsAQueryAndAFragmentAreRefused() {
        assertNull(PushRelayAddress.normalize("https://user:pass@relay.example.test"))
        assertNull(PushRelayAddress.normalize("https://relay.example.test?x=1"))
        assertNull(PushRelayAddress.normalize("https://relay.example.test#frag"))
    }

    @Test
    fun aBlankOrSchemalessAddressIsNotARelay() {
        assertNull(PushRelayAddress.normalize("   "))
        assertNull(PushRelayAddress.normalize("relay.example.test"))
        assertNull(PushRelayAddress.normalize("ftp://relay.example.test"))
    }

    @Test
    fun resolveKeepsExactlyOneSlash() {
        assertEquals(
            "https://relay.example.test/installs/key",
            PushRelayAddress.resolve("https://relay.example.test/", "/installs/key"),
        )
        assertNull(PushRelayAddress.resolve("not a url", "installs"))
    }
}
