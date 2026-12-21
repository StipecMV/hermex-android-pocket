package com.uzairansar.hermex.data.connection

import com.uzairansar.hermex.core.model.HealthResponse
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.secure.ServerAccount
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract of the pinned hermes-agent release (#39, iOS `f965bd96`).
 *
 * The repo-root `HERMES_AGENT_TESTED_SHA` is the maintainer-facing record: line 1 is the tested
 * hermes-agent commit, line 2 the release the tested host reports. [HermesAgentVersion] mirrors
 * line 2, so the warning can only be trusted while the two agree — a silently edited pin that
 * leaves the constant behind would either warn about the tested host or stay quiet about a host
 * nobody validated. The rest of the file pins the consequences of the pin: an exact release
 * comparison (no prefix matching), and a host that omits its release connecting without a note.
 */
class HermesAgentPinContractTest {
    @Test
    fun theRepoRootPinFileRecordsOneCommitAndOneRelease() {
        val pinFile = requireNotNull(repoFile("HERMES_AGENT_TESTED_SHA")) {
            "HERMES_AGENT_TESTED_SHA is missing from the repository root"
        }
        val raw = pinFile.readText(Charsets.UTF_8)

        assertTrue("the pin file ends with a newline", raw.endsWith("\n"))
        val lines = raw.removeSuffix("\n").split("\n")
        assertEquals("line 1 is the commit, line 2 the release", 2, lines.size)
        assertTrue(
            "line 1 is a full lowercase hermes-agent commit, was '${lines[0]}'",
            Regex("[0-9a-f]{40}").matches(lines[0]),
        )
        assertTrue(
            "line 2 looks like the release a host reports, was '${lines[1]}'",
            Regex("\\d+\\.\\d+\\.\\d+").matches(lines[1]),
        )
        assertEquals("the pinned hermes-agent release", "1.0.6", lines[1])
        // The runtime mirror has to follow the file, or the note fires for the tested host.
        assertEquals(lines[1], HermesAgentVersion.TESTED_RELEASE)
    }

    @Test
    fun theTestedReleaseNeverRaisesTheNote() {
        val tested = HermesAgentVersion.TESTED_RELEASE

        assertFalse(HermesAgentVersion.isUntested(tested))
        // Hosts report the release verbatim; padding around it is not a different release.
        assertFalse(HermesAgentVersion.isUntested("  $tested\t"))
        assertFalse(HermesAgentVersion.isUntested("$tested\n"))
    }

    @Test
    fun anyOtherReleaseIncludingANearMissRaisesTheNote() {
        val tested = HermesAgentVersion.TESTED_RELEASE
        val parts = tested.split(".")
        val prefixLookalike = "${parts[0]}.${parts[1]}.${parts[2]}0"

        // Exact comparison: a release that merely starts with the tested one is untested.
        assertTrue(HermesAgentVersion.isUntested(prefixLookalike))
        assertTrue(HermesAgentVersion.isUntested("$tested.1"))
        assertTrue(HermesAgentVersion.isUntested("$tested-rc1"))
        assertTrue(HermesAgentVersion.isUntested("v$tested"))
        // The template carries both values the note interpolates.
        assertEquals(2, Regex("%@").findAll(HermesAgentVersion.UNTESTED_NOTE_TEMPLATE).count())
    }

    @Test
    fun aHostThatOmitsItsReleaseConnectsWithoutTheNote() {
        val olderHost = HermesJson.decodeFromString<HealthResponse>("""{"status":"ok"}""")
        assertNull(olderHost.version)
        assertFalse(HermesAgentVersion.isUntested(olderHost.version))

        val reportingHost = HermesJson.decodeFromString<HealthResponse>(
            """{"status":"ok","version":"9.9.9"}""",
        )
        assertEquals("9.9.9", reportingHost.version)
        assertTrue(HermesAgentVersion.isUntested(reportingHost.version))
    }

    @Test
    fun aStoredServerKeepsTheReleaseItReported() {
        val account = ServerAccount(
            id = "https://hermes.local/",
            urlString = "https://hermes.local/",
            displayName = "Host",
            initials = "HO",
            serverVersion = "9.9.9",
        )

        val restored = HermesJson.decodeFromString<ServerAccount>(HermesJson.encodeToString(account))
        assertEquals("9.9.9", restored.serverVersion)
        assertTrue(HermesAgentVersion.isUntested(restored.serverVersion))

        // A record from before the pin existed still decodes, and reports nothing to compare.
        val legacy = HermesJson.decodeFromString<ServerAccount>(
            """{"id":"https://hermes.local/","urlString":"https://hermes.local/",""" +
                """"displayName":"Host","initials":"HO"}""",
        )
        assertNull(legacy.serverVersion)
        assertFalse(HermesAgentVersion.isUntested(legacy.serverVersion))
    }

    /** The module runs as the unit-test working directory; walk up to the checkout root. */
    private fun repoFile(name: String): File? {
        var directory: File? = File("").absoluteFile
        repeat(6) {
            val candidate = directory?.resolve(name)
            if (candidate?.isFile == true) return candidate
            directory = directory?.parentFile
        }
        return null
    }
}
