package com.uzairansar.hermex.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dashboard routes an enrollment writes, and how a host's own pairing answer is read
 * before any of them is (iOS `Networking/Hermes/HermesREST.swift` at `installPlugin` /
 * `setPlugin` / `restartGateway` / `pluginsHub` / `setEnvironment`, and
 * `HermesPushProvisioner.HostState`).
 *
 * Paths and bodies are asserted as literals because they are the host's contract: a typo
 * here is a 404 on the user's server, not a failing test elsewhere.
 */
class PushHostApiTest {
    @Test
    fun everyPrepareRouteIsTheOneHermesRESTUses() {
        val base = "https://hermes.example.test"
        assertEquals("https://hermes.example.test/api/dashboard/plugins/hub", PushHostApi.hubUrl(base))
        assertEquals("https://hermes.example.test/api/env", PushHostApi.environmentUrl(base))
        assertEquals(
            "https://hermes.example.test/api/dashboard/agent-plugins/install",
            PushHostApi.installUrl(base),
        )
        assertEquals(
            "https://hermes.example.test/api/dashboard/agent-plugins/hermex-push/enable",
            PushHostApi.pluginUrl(base, enabled = true),
        )
        assertEquals(
            "https://hermes.example.test/api/dashboard/agent-plugins/hermex-push/disable",
            PushHostApi.pluginUrl(base, enabled = false),
        )
        assertEquals("https://hermes.example.test/api/gateway/restart", PushHostApi.gatewayRestartUrl(base))
    }

    @Test
    fun aServerWithAPathPrefixKeepsItInEveryPrepareRoute() {
        val base = "https://hermes.example.test/hermes/"

        assertEquals(
            "https://hermes.example.test/hermes/api/gateway/restart",
            PushHostApi.gatewayRestartUrl(base),
        )
        assertEquals(
            "https://hermes.example.test/hermes/api/dashboard/plugins/hub",
            PushHostApi.hubUrl(base),
        )
    }

    @Test
    fun theRelayAddressBodyIsThePluginsOwnKeyAndNothingElse() {
        assertEquals(
            """{"key":"HERMEX_PUSH_RELAY_URL","value":"https://relay.example.test"}""",
            PushHostApi.relayEnvironmentBody("https://relay.example.test"),
        )
        assertTrue(
            "the default relay address is what the body writes when no value is given",
            PushHostApi.relayEnvironmentBody().contains(PushHostApi.DEFAULT_RELAY_URL),
        )
    }

    @Test
    fun theRelayAddressPresenceIsReadFromTheEnvironmentRows() {
        assertEquals(
            true,
            PushHostApi.relayAddressPresent(
                """{"HERMEX_PUSH_RELAY_URL":{"is_set":true,"redacted_value":"https://hp…:18788"}}""",
            ),
        )
        assertEquals(
            false,
            PushHostApi.relayAddressPresent("""{"HERMEX_PUSH_RELAY_URL":{"is_set":false}}"""),
        )
        assertEquals(
            "a host that does not list the key has no relay address set",
            false,
            PushHostApi.relayAddressPresent("""{"OPENAI_API_KEY":{"is_set":true}}"""),
        )
        assertNull(
            "a body that is not the environment object says nothing",
            PushHostApi.relayAddressPresent("<html/>"),
        )
        assertNull(
            "a row without is_set says nothing either way",
            PushHostApi.relayAddressPresent("""{"HERMEX_PUSH_RELAY_URL":{}}"""),
        )
    }

    @Test
    fun theInstallBodyForcesTheRepositoryPluginFolder() {
        assertEquals(
            """{"identifier":"https://github.com/uzairansaruzi/hermex-push.git/plugin","enable":true,"force":true}""",
            PushHostApi.installBody(),
        )
    }

    @Test
    fun anInstallIdentifierIsQuotedSoTheBodyStaysJSON() {
        val body = PushHostApi.installBody("""https://example.test/a"b\c""")

        assertEquals(
            """{"identifier":"https://example.test/a\"b\\c","enable":true,"force":true}""",
            body,
        )
    }

    @Test
    fun theHubSaysWhetherThePluginIsOnDisk() {
        assertEquals(
            true,
            PushHostApi.pluginOnDisk("""{"plugins":[{"name":"hermex-push","version":"0.7.0"}]}"""),
        )
        assertEquals(
            false,
            PushHostApi.pluginOnDisk("""{"plugins":[{"name":"kanban","version":"1.0.0"}]}"""),
        )
        assertEquals("an empty hub is a host with nothing installed", false, PushHostApi.pluginOnDisk("""{"plugins":[]}"""))
        assertNull("a reply with no list says nothing either way", PushHostApi.pluginOnDisk("{}"))
        assertNull("neither does a body that is not a hub reply", PushHostApi.pluginOnDisk("<html/>"))
    }
}

/**
 * What a host still needs, read from its own pairing answer (iOS
 * `HermexPushProvisioner.HostState`). The classification is the whole decision the run makes
 * next, so each answer is pinned: paired, relay-only, full install, or a failure the phone
 * cannot fix.
 */
class PushHostStateTest {
    private val pairing = PushPairing(
        relayUrl = "https://relay.example.test",
        installKey = "0123456789abcdef".repeat(4),
        previewKey = "a2tra2tra2tra2tra2tra2tra2tra2tra2tra2tra2s=",
    )

    @Test
    fun keysMeanTheHostIsAlreadySending() {
        assertEquals(
            PushHostState.Paired(pairing),
            PushHostState.classify(PushPairingRead.Paired(pairing)),
        )
    }

    @Test
    fun aConflictMeansOnlyTheRelayAddressIsMissing() {
        assertEquals(PushHostState.RelayUnset, PushHostState.classify(PushPairingRead.RelayUrlUnset))
    }

    @Test
    fun anOffPluginGetsTheWholeSequence() {
        assertEquals(
            PushHostState.NotInstalled,
            PushHostState.classify(PushPairingRead.RouteMissing(PushRouteMissing.PluginOff)),
        )
    }

    @Test
    fun anUnmountedRouteIsADashboardRestartOnlyWhenThePluginIsOnDisk() {
        val notMounted = PushPairingRead.RouteMissing(PushRouteMissing.NotMounted)

        assertEquals(
            "installed after the dashboard started: only a dashboard restart loads it (#1178)",
            PushHostState.NeedsDashboardRestart,
            PushHostState.classify(notMounted, pluginOnDisk = true),
        )
        assertEquals(
            "not on disk after all: the whole sequence can still fix it",
            PushHostState.NotInstalled,
            PushHostState.classify(notMounted, pluginOnDisk = false),
        )
        assertEquals(
            "a hub that says nothing leaves the 404 unexplained, exactly as iOS does",
            PushHostState.Refused(404),
            PushHostState.classify(notMounted, pluginOnDisk = null),
        )
    }

    @Test
    fun aTwoHundredNothingCouldUseIsAnOlderPlugin() {
        assertEquals(PushHostState.Unusable, PushHostState.classify(PushPairingRead.Unusable))
    }

    @Test
    fun aHostThatNeverAnsweredIsUnreachedNotRefused() {
        val state = PushHostState.classify(PushPairingRead.Refused(PushHostState.UNREACHED))

        assertEquals(PushHostState.Refused(0), state)
        assertFalse("zero is the absence of a status, never a code the screen shows", state is PushHostState.Paired)
    }
}
