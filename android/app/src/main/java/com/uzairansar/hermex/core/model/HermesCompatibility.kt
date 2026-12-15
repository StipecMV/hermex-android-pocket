package com.uzairansar.hermex.core.model

/**
 * The hermes-agent releases Hermex signs in to (iOS `HermesCompatibility`,
 * `HermesCompatibility.swift`, #626/#380): the Add Server probe refuses a host older than
 * [minimumVersion] before any password goes out; anything newer, tested or not, connects
 * without a warning.
 */
object HermesCompatibility {
    /** The oldest release that publishes the gateway contract Hermex is built on. */
    const val minimumVersion = "0.21.3"

    /**
     * Whether a host reporting [version] may sign in. A missing or unreadable version counts as
     * supported: the pin always reports one, so its absence means a proxy or a fork, not an old
     * host.
     */
    fun isSupported(version: String?): Boolean {
        val reported = release(version) ?: return true
        val minimum = release(minimumVersion) ?: return true
        return !lexicographicallyPrecedes(reported, minimum)
    }

    /**
     * The leading `MAJOR.MINOR.PATCH` of [version] as numbers, so a canary
     * (`0.21.4+canary…`) reads as its base release. Null when missing, partial or unreadable.
     */
    fun release(version: String?): List<Int>? {
        if (version == null) return null
        val prefix = version.takeWhile { it == '.' || (it in '0'..'9') }
        val numbers = prefix.split('.').mapNotNull { it.toIntOrNull() }
        return if (numbers.size >= 3) numbers.take(3) else null
    }

    private fun lexicographicallyPrecedes(a: List<Int>, b: List<Int>): Boolean {
        for (index in 0 until minOf(a.size, b.size)) {
            if (a[index] != b[index]) return a[index] < b[index]
        }
        return a.size < b.size
    }
}
