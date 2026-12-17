package com.uzairansar.hermex.core.network

/**
 * iOS `HermesWorkspaceContext.hostPath` (`HermesWorkspaceFileClient.swift`, #1780): the pinned
 * Hermes host calls Python's `str.strip()` on the path, so a trailing whitespace selection can
 * return a sibling's contents. Refuse it before any request is made.
 */
object HermesWorkspacePathPolicy {
    fun hostWouldTrim(path: String): Boolean {
        if (path.isEmpty()) return false
        val codePoint = path.codePointBefore(path.length)
        return Character.isWhitespace(codePoint) ||
            Character.isSpaceChar(codePoint) ||
            codePoint in 0x1C..0x1F
    }
}
