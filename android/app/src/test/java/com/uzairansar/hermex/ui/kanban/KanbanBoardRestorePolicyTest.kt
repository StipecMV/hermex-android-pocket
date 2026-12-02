package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.core.model.KanbanBoardSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KanbanBoardRestorePolicyTest {
    private val boards = listOf(
        KanbanBoardSummary(slug = "main", name = "Main"),
        KanbanBoardSummary(slug = "release", name = "Release"),
    )

    @Test
    fun savedBoardThatStillExistsIsRestoredForItsServer() {
        val restore = KanbanBoardRestorePolicy.resolve(
            boards = boards,
            savedBoard = SavedKanbanBoard(serverId = "https://a.example.test/", slug = "release"),
            serverId = "https://a.example.test/",
        )

        assertEquals("release", restore.slug)
        assertFalse(restore.clearsSavedBoard)
    }

    @Test
    fun savedBoardThatIsNoLongerListedIsDropped() {
        val restore = KanbanBoardRestorePolicy.resolve(
            boards = boards,
            savedBoard = SavedKanbanBoard(serverId = "https://a.example.test/", slug = "retired"),
            serverId = "https://a.example.test/",
        )

        assertNull(restore.slug)
        assertTrue(restore.clearsSavedBoard)
    }

    @Test
    fun savedBoardFromAnotherServerIsNeverRestored() {
        val restore = KanbanBoardRestorePolicy.resolve(
            boards = boards,
            savedBoard = SavedKanbanBoard(serverId = "https://b.example.test/", slug = "release"),
            serverId = "https://a.example.test/",
        )

        assertNull(restore.slug)
        assertFalse(restore.clearsSavedBoard)
    }

    @Test
    fun noSavedBoardFallsBackToTheCurrentBoard() {
        val restore = KanbanBoardRestorePolicy.resolve(
            boards = boards,
            savedBoard = null,
            serverId = "https://a.example.test/",
        )

        assertNull(restore.slug)
        assertFalse(restore.clearsSavedBoard)
    }

    @Test
    fun savedSlugIsNormalizedBeforeMatching() {
        val restore = KanbanBoardRestorePolicy.resolve(
            boards = boards,
            savedBoard = SavedKanbanBoard(serverId = "https://a.example.test/", slug = "  release  "),
            serverId = "https://a.example.test/",
        )

        assertEquals("release", restore.slug)
    }
}
