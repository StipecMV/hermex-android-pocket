package com.uzairansar.hermex.data.repository

import kotlinx.coroutines.flow.Flow

/**
 * The host's change events (#1885, iOS `HermesChangeFeed`): `cron.changed`, `skills.changed`,
 * `projects.changed` and `sessions.changed` arrive on the host's `/api/ws` socket. A feed keeps
 * one socket while collected and coalesces a burst into one emitted type per type, plus one
 * refresh of every requested type when the connection opens (or fails to open, as iOS does).
 */
interface HermesChangeFeed {
    fun changes(events: Set<String>): Flow<String>
}
