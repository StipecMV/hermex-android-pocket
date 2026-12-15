package com.uzairansar.hermex.ui.sessions

import com.uzairansar.hermex.data.secure.ServerAccount
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Pure, testable backing model for the home avatar's server switcher (iOS
 * `AvatarServerSwitcherModel`): maps the saved servers and the active server id into the rows
 * the long-press menu renders, deriving each row's display name the same way the Settings
 * server list does (the server's name, or its host when it has none). The menu's contents and
 * which server is marked active are unit-testable without standing up Compose.
 */
data class HomeServerSwitcherModel(
    val entries: List<Entry>,
) {
    data class Entry(
        val id: String,
        val displayName: String,
        val isActive: Boolean,
    )

    /** The id of the entry marked active, or null when the active id matches no saved server. */
    val activeId: String?
        get() = entries.firstOrNull { it.isActive }?.id

    companion object {
        fun from(servers: List<ServerAccount>, activeServerId: String?): HomeServerSwitcherModel =
            HomeServerSwitcherModel(
                servers.map { account ->
                    val hostFallback = account.urlString.toHttpUrlOrNull()?.host ?: account.urlString
                    val displayName = if (account.displayName.isEmpty()) hostFallback else account.displayName
                    Entry(
                        id = account.id,
                        displayName = displayName,
                        isActive = account.id == activeServerId,
                    )
                },
            )
    }
}
