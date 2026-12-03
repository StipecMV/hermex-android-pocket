package com.uzairansar.hermex.ui.chat

/**
 * Where a forked chat came from, for the "Forked from" row at the top of its transcript
 * (iOS `ForkOrigin`, `ForkOrigin.swift:9-38`).
 *
 * Only chats made by Fork From Here or `/branch` count: upstream stamps those
 * `session_source: "fork"` with a `parent_session_id`. Agent child sessions (subagents,
 * cron, CLI `/new`) share `parent_session_id` but are not forks, so they get no row.
 */
data class ForkOrigin(
    val parentSessionId: String,
    /** The parent as the session list cached it; null means a tap fetches it. */
    val parent: Parent?,
) {
    /**
     * The cached parent the row shows. Only the list title reaches the row: a parent the
     * cache never held has no `Parent`, so its title is the "another chat" fallback.
     */
    data class Parent(val title: String?)

    companion object {
        /**
         * The parent to look up, or null when `session` is not a fork. Matches the webui's
         * own test: `session_source`, trimmed and lowercased, is "fork".
         */
        fun parentSessionIdOf(sessionSource: String?, parentSessionId: String?): String? {
            if (sessionSource?.trim()?.lowercase() != FORK_SOURCE) return null
            val parentId = parentSessionId?.trim()
            return parentId?.takeIf { it.isNotEmpty() }
        }

        /** - Parameter parent: the cached parent session, if the list held it. */
        fun resolve(sessionSource: String?, parentSessionId: String?, parent: Parent?): ForkOrigin? {
            val parentId = parentSessionIdOf(sessionSource, parentSessionId) ?: return null
            return ForkOrigin(parentSessionId = parentId, parent = parent)
        }

        /** SF Symbols `arrow.triangle.branch` and `chevron.forward`, as the glyphs Compose draws. */
        const val BRANCH_SYMBOL = "\u2382"
        const val CHEVRON_SYMBOL = "\u203a"

        private const val FORK_SOURCE = "fork"
    }
}
