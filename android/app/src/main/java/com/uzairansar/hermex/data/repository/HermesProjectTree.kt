package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.ProjectSummary
import com.uzairansar.hermex.ui.bots.flag
import com.uzairansar.hermex.ui.bots.int
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A Hermes Profile's projected lanes from one `projects.tree` reply (#1052): a session
 * belongs to the project with the deepest folder its working folder sits in, and the host
 * derives that, so the list only reads it. Lanes are the user's projects, then the automatic
 * per-repository ones the host groups the rest into, in the host's order. The \"No project\"
 * bucket is not a lane: it is the unfiltered list. A node without an id is skipped, and
 * unknown fields are ignored (iOS `HermesProjectTree`, `HermesProjects.swift`).
 */
data class HermesProjectTree(
    val projects: List<ProjectSummary> = emptyList(),
    /** The lane that claims each session, by the session's `id` (a compression chain's tip). */
    val owners: Map<String, String> = emptyMap(),
) {
    companion object {
        const val NO_PROJECT_ID = "__no_project__"

        fun fromReply(reply: JsonObject): HermesProjectTree {
            val user = mutableListOf<ProjectSummary>()
            val automatic = mutableListOf<ProjectSummary>()
            val owners = mutableMapOf<String, String>()
            val nodes = (reply["projects"] as? JsonArray).orEmpty()
            for (node in nodes) {
                val objectNode = node as? JsonObject ?: continue
                val id = objectNode.textOrNull("id")?.takeIf { it.isNotEmpty() } ?: continue
                if (objectNode.flag("isNoProject") == true || id == NO_PROJECT_ID) continue
                val sessionIds = (objectNode["sessionIds"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.content }
                    .filter { it.isNotEmpty() }
                for (sessionId in sessionIds) {
                    if (sessionId !in owners) owners[sessionId] = id
                }
                val isAutomatic = objectNode.flag("isAuto") == true
                val project = ProjectSummary(
                    projectId = id,
                    name = objectNode.textOrNull("label")?.takeIf { it.isNotEmpty() } ?: id,
                    color = objectNode.textOrNull("color")?.takeIf { it.isNotEmpty() },
                    createdAt = null,
                    hermes = ProjectSummary.Hermes(
                        folder = objectNode.textOrNull("path")?.takeIf { it.isNotEmpty() },
                        isAutomatic = isAutomatic,
                        sessionCount = objectNode.int("sessionCount") ?: sessionIds.size,
                        claimedCount = sessionIds.size,
                    ),
                )
                if (isAutomatic) automatic.add(project) else user.add(project)
            }
            return HermesProjectTree(projects = user + automatic, owners = owners)
        }

        private fun JsonObject.textOrNull(key: String): String? =
            (this[key] as? JsonPrimitive)?.content
    }
}

/**
 * The host folder New Session starts in for the selected lane, as webui's New Chat does
 * (#1671, iOS `SessionListViewModel.hermesNewSessionFolder(lane:)`): the lane's own folder,
 * or null — the Profile's default folder — with no lane, with an unknown lane, or while All
 * Profiles shows, whose list keeps the last Profile's lanes without showing them.
 */
fun hermesNewSessionFolder(
    projects: List<ProjectSummary>,
    laneId: String?,
    showsAllProfiles: Boolean,
): String? {
    if (laneId == null || showsAllProfiles) return null
    return projects.firstOrNull { it.projectId == laneId }?.hermes?.folder
}

/**
 * The session list's `projects.tree` read (#1052): one socket per read is enough, the lanes
 * are a snapshot. Null means the read never landed — no socket, a refusal, a timeout — so the
 * list keeps the projects it already shows rather than claiming there are none.
 */
fun interface HermesProjectLanes {
    suspend fun read(profile: String): HermesProjectTree?
}
