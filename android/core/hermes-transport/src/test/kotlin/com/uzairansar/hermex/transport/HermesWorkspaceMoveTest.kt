package com.uzairansar.hermex.transport

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `session.workspace.move` (#144), shaped after iOS `HermesCall.sessionWorkspaceMove` at v2.2.0:
 * `HermesCall.swift:170` (case), `:538` (method), `:693` (params), `:917` (validity). The answer
 * `{cwd, branch, git_repo_root}` and its 4017 are `MoveToHermesReconcile`'s.
 */
class HermesWorkspaceMoveTest {
    private fun answer(json: String): kotlinx.serialization.json.JsonElement = Json.parseToJsonElement(json)

    @Test
    fun theMethodIsTheHostsWorkspaceMove() {
        assertEquals("session.workspace.move", HermesMethod.SessionWorkspaceMove)
        assertEquals(
            HermesMethod.SessionWorkspaceMove,
            HermesCalls.workspaceMoveRequest("work", "sk-1", "/src/app").method,
        )
    }

    @Test
    fun theParamsAreTheStoredKeyTheFolderAndTheProfile() {
        assertEquals(
            """{"session_key":"sk-1","cwd":"/src/app","profile":"work"}""",
            HermesCalls.workspaceMoveRequest("work", "sk-1", "/src/app").params.toString(),
        )
    }

    @Test
    fun theParamsCarryNoRuntimeIdAndNothingElse() {
        val params = HermesCalls.sessionWorkspaceMove("work", "sk-1", "/src/app")

        assertEquals(setOf("session_key", "cwd", "profile"), params.keys)
        assertFalse(params.toString().contains("session_id"))
    }

    @Test
    fun aBlankFolderIsRefusedBeforeAFrameIsWritten() {
        assertFalse(HermesCalls.isWorkspaceMoveAdmissible("work", "sk-1", "   "))
        assertFalse(HermesCalls.isWorkspaceMoveAdmissible("work", "sk-1", "\n\t"))
        assertThrows(IllegalArgumentException::class.java) {
            HermesCalls.workspaceMoveRequest("work", "sk-1", " ")
        }
    }

    @Test
    fun anEmptyProfileOrKeyIsRefused() {
        assertFalse(HermesCalls.isWorkspaceMoveAdmissible("", "sk-1", "/src/app"))
        assertFalse(HermesCalls.isWorkspaceMoveAdmissible("work", "", "/src/app"))
        assertThrows(IllegalArgumentException::class.java) {
            HermesCalls.workspaceMoveRequest("", "sk-1", "/src/app")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HermesCalls.workspaceMoveRequest("work", "", "/src/app")
        }
        assertTrue(HermesCalls.isWorkspaceMoveAdmissible("work", "sk-1", "/src/app"))
    }

    @Test
    fun theAnswerDecodesWhole() {
        val decoded = HermesCalls.decodeWorkspaceMoveAnswer(
            answer("""{"cwd":"/src/app","branch":"main","git_repo_root":"/src"}"""),
        )

        assertEquals(HermesWorkspaceMoveAnswer("/src/app", "main", "/src"), decoded)
    }

    @Test
    fun theAnswerDecodesWithEachFieldAbsentInTurn() {
        assertEquals(
            HermesWorkspaceMoveAnswer(cwd = null, branch = "main", gitRepoRoot = "/src"),
            HermesCalls.decodeWorkspaceMoveAnswer(answer("""{"branch":"main","git_repo_root":"/src"}""")),
        )
        assertEquals(
            HermesWorkspaceMoveAnswer(cwd = "/src/app", branch = null, gitRepoRoot = "/src"),
            HermesCalls.decodeWorkspaceMoveAnswer(answer("""{"cwd":"/src/app","git_repo_root":"/src"}""")),
        )
        assertEquals(
            HermesWorkspaceMoveAnswer(cwd = "/src/app", branch = "main", gitRepoRoot = null),
            HermesCalls.decodeWorkspaceMoveAnswer(answer("""{"cwd":"/src/app","branch":"main"}""")),
        )
    }

    @Test
    fun anEmptyAnswerIsStillAMoveAndAnUnknownFieldIsIgnored() {
        assertEquals(HermesWorkspaceMoveAnswer(), HermesCalls.decodeWorkspaceMoveAnswer(answer("{}")))
        assertEquals(
            HermesWorkspaceMoveAnswer(cwd = "/src/app"),
            HermesCalls.decodeWorkspaceMoveAnswer(answer("""{"cwd":"/src/app","head_sha":"abc123"}""")),
        )
    }

    @Test
    fun aResultThatIsNotAnObjectIsNotAnAnswer() {
        assertNull(HermesCalls.decodeWorkspaceMoveAnswer(null))
        assertNull(HermesCalls.decodeWorkspaceMoveAnswer(JsonNull))
        assertNull(HermesCalls.decodeWorkspaceMoveAnswer(answer("\"/src/app\"")))
    }

    @Test
    fun aFolderTheHostLacksIsTheFolderMissingError() {
        assertEquals(
            HermesWorkspaceMoveRefusal.FolderMissing,
            HermesCalls.workspaceMoveRefusal(HermesCalls.ERROR_FOLDER_MISSING),
        )
        assertEquals(4017, HermesCalls.ERROR_FOLDER_MISSING)
        assertEquals(
            HermesWorkspaceMoveRefusal.FolderMissing,
            HermesCalls.workspaceMoveRefusal(code = 4017, detail = "no such folder"),
        )
    }

    @Test
    fun anotherRefusalKeepsTheHostsWords() {
        assertEquals(
            HermesWorkspaceMoveRefusal.Rejected("permission denied"),
            HermesCalls.workspaceMoveRefusal(code = 4023, reason = "permission_denied", detail = "permission denied"),
        )
        assertEquals(
            HermesWorkspaceMoveRefusal.Rejected("permission_denied"),
            HermesCalls.workspaceMoveRefusal(code = 4023, reason = "permission_denied"),
        )
        assertEquals(
            HermesWorkspaceMoveRefusal.Rejected("The host refused the move."),
            HermesCalls.workspaceMoveRefusal(code = 5000),
        )
    }

    @Test
    fun aFailureWithoutACodeAndTheExistingMappingAreUnchanged() {
        assertNull(HermesCalls.workspaceMoveRefusal(code = null, detail = "socket closed"))
        assertNull(HermesSessionWrites.refusal(code = HermesCalls.ERROR_FOLDER_MISSING))
    }
}
