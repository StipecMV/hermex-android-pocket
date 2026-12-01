package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The plugin routes F7 reads (iOS `Features/Bots/HermexPushPairing.swift`): `GET pairing`,
 * its 404/409 vocabulary, and `GET capabilities` from plugin 0.5.0.
 */
class PushPairingHostApiTest {
    private val installKey = "0123456789abcdef".repeat(4)
    private val previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s="

    private fun body(
        relay: String = "https://relay.example.test/",
        install: String = installKey,
        preview: String = previewKey,
        extra: String = "",
    ) = """{"relay_url":"$relay","install_key":"$install","preview_key":"$preview"$extra}"""

    @Test
    fun aTwoHundredWithUsableKeysIsThePairing() {
        val read = PushPairingHostApi.readPairing(200, body())
        assertTrue(read is PushPairingRead.Paired)
        val pairing = (read as PushPairingRead.Paired).pairing
        assertEquals("https://relay.example.test", pairing.relayUrl)
        assertEquals(installKey, pairing.installKey)
        assertNull("nothing has been registered yet", pairing.registeredToken)
    }

    @Test
    fun aPluginVersionRidesAlongWithoutAffectingThePairing() {
        val read = PushPairingHostApi.readPairing(200, body(extra = ""","plugin_version":"0.7.0""""))
        assertTrue(read is PushPairingRead.Paired)
    }

    @Test
    fun aTwoHundredWhoseKeysTheRelayCouldNotUseIsRefused() {
        assertEquals(PushPairingRead.Unusable, PushPairingHostApi.readPairing(200, body(install = "A".repeat(64))))
        assertEquals(PushPairingRead.Unusable, PushPairingHostApi.readPairing(200, body(preview = "short")))
        assertEquals(PushPairingRead.Unusable, PushPairingHostApi.readPairing(200, "<html>proxy</html>"))
        assertEquals(PushPairingRead.Unusable, PushPairingHostApi.readPairing(200, "{}"))
    }

    @Test
    fun aConflictMeansThePluginIsLoadedButNamesNoRelay() {
        assertEquals(PushPairingRead.RelayUrlUnset, PushPairingHostApi.readPairing(409, "{}"))
    }

    @Test
    fun theDashboardSaysWhyAPluginRouteIsMissing() {
        assertEquals(
            PushPairingRead.RouteMissing(PushRouteMissing.PluginOff),
            PushPairingHostApi.readPairing(404, """{"detail":"Plugin not found"}"""),
        )
        assertEquals(
            PushPairingRead.RouteMissing(PushRouteMissing.NotMounted),
            PushPairingHostApi.readPairing(404, """{"detail":"No such API endpoint: /pairing"}"""),
        )
        assertEquals(
            PushPairingRead.RouteMissing(PushRouteMissing.NotMounted),
            PushPairingHostApi.readPairing(404, """{"error":"Headless backend has no plugin routes"}"""),
        )
        assertEquals(
            "an unexplained 404 is just a refusal",
            PushPairingRead.Refused(404),
            PushPairingHostApi.readPairing(404, """{"detail":"Not authenticated"}"""),
        )
    }

    @Test
    fun otherRefusalsKeepTheirStatus() {
        assertEquals(PushPairingRead.Refused(401), PushPairingHostApi.readPairing(401, "{}"))
        assertEquals(PushPairingRead.Refused(503), PushPairingHostApi.readPairing(503, "{}"))
    }

    @Test
    fun capabilitiesListTheMountedRoutesAndTheLoadedVersion() {
        val routes = PushPairingHostApi.decodeCapabilities(
            """{"plugin_version":"0.7.0","routes":["GET /pairing","POST /restart",7]}""",
        )
        assertEquals(PushPluginVersion.parse("0.7.0"), routes.pluginVersion)
        assertTrue(routes.supports("GET /pairing"))
        assertTrue(routes.supports("POST /restart"))
        assertFalse("a non-string entry is skipped", routes.supports("7"))
    }

    @Test
    fun aCapabilitiesReplyThatIsNotJsonSupportsNothing() {
        assertEquals(PushHostRoutes.closed, PushPairingHostApi.decodeCapabilities("nope"))
        assertEquals(PushHostRoutes.closed, PushPairingHostApi.decodeCapabilities("{}"))
        assertFalse(PushHostRoutes.closed.supports("GET /pairing"))
    }

    @Test
    fun versionsCompareNumberByNumber() {
        assertTrue(PushPluginVersion.parse("0.10.0")!! > PushPluginVersion.parse("0.9.0")!!)
        assertEquals(PushPluginVersion.parse("0.3"), PushPluginVersion.parse("0.3.0"))
        assertTrue(PushPluginVersion.parse("0.4.0")!! >= PushPluginVersion.parse("0.4")!!)
        assertNull(PushPluginVersion.parse("1.2.x"))
        assertNull(PushPluginVersion.parse(""))
    }

    @Test
    fun pluginRoutesJoinTheServerBaseUrl() {
        assertEquals(
            "https://hermes.example.test/api/plugins/hermex-push/pairing",
            PushPairingHostApi.pairingUrl("https://hermes.example.test/"),
        )
        assertEquals(
            "https://hermes.example.test/base/api/plugins/hermex-push/capabilities",
            PushPairingHostApi.capabilitiesUrl("https://hermes.example.test/base"),
        )
    }
}
