package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ProjectSummary
import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.data.repository.HermesProjectTree
import com.uzairansar.hermex.data.repository.hermesNewSessionFolder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * iOS `8638ab9d` (#1709): a New Session's pending-state key carries the working folder it
 * starts in, so each project lane keeps its own unsent draft; a record saved before the
 * field existed keeps the default folder's identity. Android twin of the iOS
 * `ChatDraftStoreTests.testNewSessionDraftsStayWithTheirWorkingFolder`.
 */
class ChatPendingStateKeyTest {

    @Test
    fun `a new session keys by its working folder`() {
        assertEquals(
            "srv\u0000session-1\u0000cwd=/work/a",
            ChatPendingStateKeys.forSession("srv", "session-1", cwd = "/work/a"),
        )
    }

    @Test
    fun `the default folder keeps today's key, so a pre-existing draft never moves`() {
        val legacy = "srv\u0000session-1"
        assertEquals(legacy, ChatPendingStateKeys.forSession("srv", "session-1", cwd = null))
        assertEquals(legacy, ChatPendingStateKeys.forSession("srv", "session-1", cwd = ""))
        assertEquals(legacy, ChatPendingStateKeys.forSession("srv", "session-1", cwd = "   "))
    }

    @Test
    fun `the folder is kept verbatim, spaces included`() {
        assertEquals(
            "srv\u0000session-1\u0000cwd=/work/my project",
            ChatPendingStateKeys.forSession("srv", "session-1", cwd = "/work/my project"),
        )
    }

    @Test
    fun `a named session never keys by folder`() {
        assertEquals(
            "srv\u0000session-1",
            ChatPendingStateKeys.forSession(
                serverId = "srv",
                sessionId = "session-1",
                cwd = "/work/a",
                sessionIsNamed = true,
            ),
        )
    }

    @Test
    fun `a record saved before cwd existed decodes as the default folder`() {
        val legacy = """{"draft":"saved before"}"""
        val decoded = HermesJson.decodeFromString<PersistedChatPendingState>(legacy)
        assertEquals("saved before", decoded.draft)
        assertNull(decoded.cwd)
        // And the key such a record was saved under is the one the default folder still builds.
        assertEquals("srv\u0000session-1", ChatPendingStateKeys.forSession("srv", "session-1", decoded.cwd))
    }

    @Test
    fun `the folder round-trips through the persisted record`() {
        val state = PersistedChatPendingState(draft = "for a", cwd = "/work/a")
        val encoded = HermesJson.encodeToString(state)
        assertTrue(encoded.contains("\"cwd\":\"/work/a\""))
        val decoded = HermesJson.decodeFromString<PersistedChatPendingState>(encoded)
        assertEquals("/work/a", decoded.cwd)
        assertEquals("for a", decoded.draft)
    }

    @Test
    fun `an empty cwd in a saved record decodes to the default folder`() {
        val decoded = HermesJson.decodeFromString<PersistedChatPendingState>("""{"draft":"x","cwd":""}""")
        assertEquals("", decoded.cwd)
        assertEquals("srv\u0000session-1", ChatPendingStateKeys.forSession("srv", "session-1", decoded.cwd))
    }
}

/**
 * Project-lane folder resolution and the `projects.tree` reply parser, mirroring iOS
 * `SessionListViewModel.hermesNewSessionFolder(lane:)` and `HermesProjectTree` (#1052, #1671).
 */
class HermesNewSessionFolderTest {

    private val launch = ProjectSummary(
        projectId = "p_1",
        name = "Launch",
        color = null,
        createdAt = null,
        hermes = ProjectSummary.Hermes(folder = "/launch", isAutomatic = false, sessionCount = 0, claimedCount = 0),
    )
    private val repo = ProjectSummary(
        projectId = "p_2",
        name = "repo",
        color = null,
        createdAt = null,
        hermes = ProjectSummary.Hermes(folder = "/repo", isAutomatic = true, sessionCount = 3, claimedCount = 2),
    )
    private val projects = listOf(launch, repo)

    @Test
    fun `the selected lane's folder is the new session's folder`() {
        assertEquals("/launch", hermesNewSessionFolder(projects, laneId = "p_1", showsAllProfiles = false))
        assertEquals("/repo", hermesNewSessionFolder(projects, laneId = "p_2", showsAllProfiles = false))
    }

    @Test
    fun `no lane selected means the profile default folder`() {
        assertNull(hermesNewSessionFolder(projects, laneId = null, showsAllProfiles = false))
    }

    @Test
    fun `an unknown lane means the profile default folder`() {
        assertNull(hermesNewSessionFolder(projects, laneId = "p_missing", showsAllProfiles = false))
    }

    @Test
    fun `all profiles showing means the profile default folder`() {
        // iOS `hermesShowsAllProfiles`: the list keeps the last Profile's lanes without showing
        // them, so a selection must not leak its folder into another Profile's chat.
        assertNull(hermesNewSessionFolder(projects, laneId = "p_1", showsAllProfiles = true))
    }

    @Test
    fun `a webui project has no hermes folder`() {
        val webui = ProjectSummary(projectId = "w_1", name = "Web", color = null, createdAt = null)
        assertNull(hermesNewSessionFolder(listOf(webui), laneId = "w_1", showsAllProfiles = false))
    }

    private fun node(
        id: String?,
        label: String? = null,
        path: String? = null,
        isAuto: Boolean? = null,
        isNoProject: Boolean? = null,
        sessionIds: List<String> = emptyList(),
        sessionCount: Int? = null,
        color: String? = null,
    ): JsonObject {
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
        id?.let { fields["id"] = JsonPrimitive(it) }
        label?.let { fields["label"] = JsonPrimitive(it) }
        path?.let { fields["path"] = JsonPrimitive(it) }
        isAuto?.let { fields["isAuto"] = JsonPrimitive(it) }
        isNoProject?.let { fields["isNoProject"] = JsonPrimitive(it) }
        fields["sessionIds"] = JsonArray(sessionIds.map { JsonPrimitive(it) })
        sessionCount?.let { fields["sessionCount"] = JsonPrimitive(it) }
        color?.let { fields["color"] = JsonPrimitive(it) }
        fields["unknownField"] = JsonPrimitive("ignored")
        return JsonObject(fields)
    }

    @Test
    fun `the tree keeps user lanes first, then automatic ones, in host order`() {
        val reply = JsonObject(
            mapOf(
                "projects" to JsonArray(
                    listOf(
                        node(id = "auto_1", label = "repo", path = "/repo", isAuto = true, sessionCount = 3),
                        node(id = "user_1", label = "Launch", path = "/launch", color = "#f00"),
                        node(id = ""),
                        node(id = null),
                        node(id = "__no_project__", isNoProject = true),
                        node(id = "flagged", isNoProject = true),
                    ),
                ),
            ),
        )
        val tree = HermesProjectTree.fromReply(reply)
        assertEquals(listOf("user_1", "auto_1"), tree.projects.map { it.projectId })
        val user = tree.projects.first()
        assertEquals("Launch", user.name)
        assertEquals("#f00", user.color)
        assertEquals("/launch", user.hermes?.folder)
        assertEquals(false, user.hermes?.isAutomatic)
        assertEquals(0, user.hermes?.sessionCount)
        assertEquals(0, user.hermes?.claimedCount)
        val automatic = tree.projects.last()
        assertEquals("/repo", automatic.hermes?.folder)
        assertEquals(true, automatic.hermes?.isAutomatic)
        assertEquals(3, automatic.hermes?.sessionCount)
    }

    @Test
    fun `owners name the first lane that claims a session`() {
        val reply = JsonObject(
            mapOf(
                "projects" to JsonArray(
                    listOf(
                        node(id = "p_1", sessionIds = listOf("s1", "", "s2")),
                        node(id = "p_2", sessionIds = listOf("s2", "s3")),
                    ),
                ),
            ),
        )
        val tree = HermesProjectTree.fromReply(reply)
        assertEquals(mapOf("s1" to "p_1", "s2" to "p_1", "s3" to "p_2"), tree.owners)
        assertEquals(2, tree.projects.first { it.projectId == "p_1" }.hermes?.claimedCount)
        assertEquals(2, tree.projects.first { it.projectId == "p_1" }.hermes?.sessionCount)
    }

    @Test
    fun `a blank label and path fall back like the host names them`() {
        val reply = JsonObject(
            mapOf(
                "projects" to JsonArray(
                    listOf(node(id = "p_1", label = "", path = "")),
                ),
            ),
        )
        val tree = HermesProjectTree.fromReply(reply)
        val project = tree.projects.single()
        assertEquals("p_1", project.name)
        assertNull(project.hermes?.folder)
    }

    @Test
    fun `a reply without projects decodes to an empty tree`() {
        val tree = HermesProjectTree.fromReply(JsonObject(emptyMap()))
        assertTrue(tree.projects.isEmpty())
        assertTrue(tree.owners.isEmpty())
    }
}
