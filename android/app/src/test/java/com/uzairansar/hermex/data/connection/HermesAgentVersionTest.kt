package com.uzairansar.hermex.data.connection

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.secure.ServerAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The pin file is the maintainer-facing record; [HermesAgentVersion.TESTED_RELEASE] is the
 * runtime mirror (iOS `BotConnectionVersionTests`, commit `f965bd96`). Reading the file from
 * the checkout keeps it out of the APK.
 */
class HermesAgentVersionTest {
    @Test
    fun pinFileMatchesRuntimeConstant() {
        val pinFile = pinFile()
        assumeTrue("HERMES_AGENT_TESTED_SHA is not in this checkout", pinFile != null)
        val lines = requireNotNull(pinFile).readText(Charsets.UTF_8)
            .split("\n", ignoreCase = false, limit = Int.MAX_VALUE)
        // commit, release, trailing newline.
        assertEquals(3, lines.size)
        assertTrue("line 1 is the hermes-agent commit", Regex("[0-9a-f]{40}").matches(lines[0]))
        assertEquals("line 2 is the release the host reports", HermesAgentVersion.TESTED_RELEASE, lines[1])
    }

    @Test
    fun noteAppearsOnlyForADifferentReportedRelease() {
        // Unknown release: nothing to warn about.
        assertFalse(HermesAgentVersion.isUntested(null))
        assertFalse(HermesAgentVersion.isUntested(""))
        assertFalse(HermesAgentVersion.isUntested("   "))
        // The tested release: no note.
        assertFalse(HermesAgentVersion.isUntested(HermesAgentVersion.TESTED_RELEASE))
        // Anything else, including a build suffix, is untested.
        assertTrue(HermesAgentVersion.isUntested("0.99.0"))
        assertTrue(HermesAgentVersion.isUntested("0.21.1+1.gabc1234"))
        assertTrue(HermesAgentVersion.UNTESTED_NOTE_TEMPLATE.contains("%@"))
    }

    @Test
    fun recordsSavedBeforeThePinDecodeWithoutAVersion() {
        val stored = """{"id":"https://hermes.local/","urlString":"https://hermes.local/",""" +
            """"displayName":"Host","initials":"HO"}"""
        val account = HermesJson.decodeFromString<ServerAccount>(stored)
        assertNull(account.serverVersion)
        assertFalse(HermesAgentVersion.isUntested(account.serverVersion))
    }

    private fun pinFile(): File? {
        // Unit tests run with the module directory as the working directory; walk up to the
        // repository root so the same test works locally and in CI.
        var directory: File? = File("").absoluteFile
        repeat(6) {
            val candidate = directory?.resolve("HERMES_AGENT_TESTED_SHA")
            if (candidate?.isFile == true) return candidate
            directory = directory?.parentFile
        }
        return null
    }
}
