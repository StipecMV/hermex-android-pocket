package com.uzairansar.hermex.data.preferences

import android.content.Context

/** Which Hermes session keys have an unsent draft on this device, for the Draft filter (#1767). */
fun interface SessionDraftLookup {
    fun draftSessionIds(serverId: String): Set<String>
}

/**
 * The phone-local index behind the session list's Draft filter (iOS `DraftRow` read from
 * `ChatDraftStore.hermesSessionDraftKeys`). Chat pending state lives under one hashed
 * preference per session, so this small index records the server and session id of each
 * non-empty draft while [com.uzairansar.hermex.ui.chat.ChatPendingStateStore] writes it.
 */
class SessionDraftIndex(context: Context) : SessionDraftLookup {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun draftSessionIds(serverId: String): Set<String> =
        preferences.getStringSet(serverId, emptySet()).orEmpty().toSet()

    companion object {
        private const val PREFERENCES_NAME = "hermex_session_draft_index"
        private val lock = Any()

        /** Records whether [key] (a `ChatPendingStateKeys.forSession` key) has an unsent draft. */
        internal fun record(context: Context, key: String, hasDraft: Boolean) {
            val parts = key.split('\u0000')
            if (parts.size < 2 || parts[0].isEmpty() || parts[1].isEmpty()) return
            val serverId = parts[0]
            val sessionId = parts[1]
            val preferences = context.applicationContext
                .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            synchronized(lock) {
                val current = preferences.getStringSet(serverId, emptySet()).orEmpty().toMutableSet()
                val changed = if (hasDraft) current.add(sessionId) else current.remove(sessionId)
                if (changed) {
                    preferences.edit().putStringSet(serverId, current).apply()
                }
            }
        }
    }
}
