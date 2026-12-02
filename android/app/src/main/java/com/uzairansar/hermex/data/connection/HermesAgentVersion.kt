package com.uzairansar.hermex.data.connection

/**
 * The hermes-agent release this build was validated against (iOS `BotConnection.testedHermesVersion`,
 * commit `f965bd96`).
 *
 * Line 1 of the repo-root `HERMES_AGENT_TESTED_SHA` is the tested hermes-agent commit and line 2
 * the release the host reports as `version`; [TESTED_RELEASE] mirrors line 2 and
 * `HermesAgentVersionTest` fails when they drift. A host reporting anything else gets a
 * non-blocking note: every RPC still validates the contract just in time, so a mismatch informs
 * the user and never blocks the connection.
 */
object HermesAgentVersion {
    /** Release string the tested host reports; equals line 2 of `HERMES_AGENT_TESTED_SHA`. */
    const val TESTED_RELEASE = "0.21.1"

    /**
     * One-line note for a host running an untested release. The `%@` placeholders are the
     * host's reported release and [TESTED_RELEASE], in that order.
     */
    const val UNTESTED_NOTE_TEMPLATE =
        "Untested Hermes version %@. Hermex was tested with %@; some features may not work."

    /**
     * True when the host reported a release other than [TESTED_RELEASE]. A missing or blank
     * release is not a warning: there is nothing to compare, matching iOS.
     */
    fun isUntested(reportedRelease: String?): Boolean {
        val release = reportedRelease?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return release != TESTED_RELEASE
    }
}
