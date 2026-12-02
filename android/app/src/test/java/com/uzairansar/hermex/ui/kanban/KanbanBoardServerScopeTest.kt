package com.uzairansar.hermex.ui.kanban

import com.uzairansar.hermex.MainDispatcherRule
import com.uzairansar.hermex.core.model.KanbanAssigneeHistory
import com.uzairansar.hermex.core.model.KanbanBoardSnapshot
import com.uzairansar.hermex.core.model.KanbanBoardSummary
import com.uzairansar.hermex.core.model.KanbanCardSummary
import com.uzairansar.hermex.core.model.KanbanColumn
import com.uzairansar.hermex.core.model.KanbanCompatibilityReport
import com.uzairansar.hermex.core.model.KanbanConfiguration
import com.uzairansar.hermex.core.model.KanbanStats
import com.uzairansar.hermex.data.preferences.KanbanBoardSelectionStore
import com.uzairansar.hermex.data.repository.KanbanBrowseDataSource
import com.uzairansar.hermex.data.repository.KanbanBrowseFilters
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The browsed Kanban Board is remembered per server (#44, iOS `c9b70dc2`).
 *
 * `KanbanLabViewModel` writes the Board the user is looking at under the server that is looking
 * at it, and a cold launch reopens that Board only while the same server still lists it. The
 * failure this pins is the one the old shared-active-Board behaviour had: one server's Board
 * opening (or overwriting) another server's choice, because the preference had no server scope.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KanbanBoardServerScopeTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val serverA = "https://a.example.test/"
    private val serverB = "https://b.example.test/"

    @Test
    fun eachServerReopensItsOwnBrowsedBoardAcrossLaunches() = runTest {
        val store = RecordingBoardSelectionStore(mapOf(serverA to "beta", serverB to "gamma"))

        val first = launch(store, serverA)
        assertEquals("beta", first.state.value.selectedBoardSlug)
        // The shared active Board the server reports is not what the user last browsed.
        assertEquals("main", first.state.value.sharedActiveBoardSlug)
        assertEquals("gamma", store.saved[serverB])

        store.reads.clear()
        val second = launch(store, serverB)
        assertEquals("gamma", second.state.value.selectedBoardSlug)
        assertEquals(listOf(serverB), store.reads)
        assertEquals("beta", store.saved[serverA])

        store.reads.clear()
        val relaunched = launch(store, serverA)
        assertEquals("beta", relaunched.state.value.selectedBoardSlug)
        assertEquals(listOf(serverA), store.reads)
        assertEquals(mapOf(serverA to "beta", serverB to "gamma"), store.saved)
    }

    @Test
    fun browsingABoardWritesOnlyTheCurrentServersScope() = runTest {
        val store = RecordingBoardSelectionStore()
        val viewModel = track(KanbanLabViewModel(FakeKanbanDataSource(), serverId = serverA, boardSelectionStore = store))
        assertEquals("main", viewModel.state.value.selectedBoardSlug)
        assertEquals(mapOf(serverA to "main"), store.saved)

        store.writes.clear()
        viewModel.selectBoard("fast")

        assertEquals("fast", viewModel.state.value.selectedBoardSlug)
        assertEquals(listOf(serverA to "fast"), store.writes)
        assertEquals(setOf(serverA), store.saved.keys)
        // Browsing a Board locally never makes it the server's shared active Board.
        assertEquals("main", viewModel.state.value.sharedActiveBoardSlug)

        val otherServer = launch(store, serverB)
        assertEquals("main", otherServer.state.value.selectedBoardSlug)
    }

    @Test
    fun aBoardThatVanishedForOneServerFallsBackAndLeavesTheOtherChoiceAlone() = runTest {
        val store = RecordingBoardSelectionStore(mapOf(serverA to "retired", serverB to "gamma"))
        val repository = FakeKanbanDataSource()

        val viewModel = track(
            KanbanLabViewModel(repository, serverId = serverA, boardSelectionStore = store),
        )

        // The stale slug never reaches the wire: the launch paints the server's current Board.
        assertEquals("main", viewModel.state.value.selectedBoardSlug)
        assertTrue(repository.boardRequests.isEmpty())
        assertEquals("main", store.saved[serverA])
        assertEquals("gamma", store.saved[serverB])
    }

    @Test
    fun archivingTheBrowsedBoardClearsOnlyThatServersChoice() = runTest {
        val store = RecordingBoardSelectionStore(mapOf(serverA to "main", serverB to "gamma"))
        val repository = FakeKanbanDataSource()
        val viewModel = track(KanbanLabViewModel(repository, serverId = serverA, boardSelectionStore = store))

        viewModel.selectBoard("beta")
        assertEquals("beta", store.saved[serverA])

        repository.boardSlugs.remove("beta")
        viewModel.load()

        assertNull(viewModel.state.value.selectedBoardSlug)
        assertEquals("beta", viewModel.state.value.boardSelectionNotice)
        assertFalse(store.saved.containsKey(serverA))
        assertEquals("gamma", store.saved[serverB])
    }

    @Test
    fun aWhitespacePaddedServerIdReadsAndWritesTheTrimmedScope() = runTest {
        val store = RecordingBoardSelectionStore(mapOf(serverA to "beta"))

        val viewModel = track(
            KanbanLabViewModel(FakeKanbanDataSource(), serverId = "  $serverA\t", boardSelectionStore = store),
        )

        assertEquals("beta", viewModel.state.value.selectedBoardSlug)
        assertEquals(listOf(serverA), store.reads)
        assertTrue(store.writes.isNotEmpty())
        assertTrue(store.writes.all { it.first == serverA })
        assertEquals(setOf(serverA), store.saved.keys)
    }

    @Test
    fun aLaunchWithoutAServerScopeNeitherReadsNorWritesAnyScope() = runTest {
        listOf(null, "", "   ").forEach { serverId ->
            val store = RecordingBoardSelectionStore(mapOf(serverA to "beta"))

            val viewModel = track(
                KanbanLabViewModel(FakeKanbanDataSource(), serverId = serverId, boardSelectionStore = store),
            )

            assertEquals("main", viewModel.state.value.selectedBoardSlug)
            assertTrue(store.reads.isEmpty())
            assertTrue(store.writes.isEmpty())
            assertEquals(mapOf(serverA to "beta"), store.saved)
        }
    }

    private fun launch(store: KanbanBoardSelectionStore, serverId: String): KanbanLabViewModel =
        track(KanbanLabViewModel(FakeKanbanDataSource(), serverId = serverId, boardSelectionStore = store))

    private fun track(viewModel: KanbanLabViewModel): KanbanLabViewModel =
        mainDispatcherRule.trackViewModel(viewModel)

    /** Records every scope the ViewModel touches so cross-server reads and writes are visible. */
    private class RecordingBoardSelectionStore(
        initial: Map<String, String> = emptyMap(),
    ) : KanbanBoardSelectionStore {
        val saved: MutableMap<String, String> = initial.toMutableMap()
        val reads = mutableListOf<String>()
        val writes = mutableListOf<Pair<String, String?>>()

        override suspend fun savedKanbanBoard(serverId: String): String? {
            reads += serverId
            return saved[serverId]
        }

        override suspend fun saveKanbanBoard(serverId: String, slug: String?) {
            writes += serverId to slug
            if (slug == null) saved.remove(serverId) else saved[serverId] = slug
        }
    }

    private class FakeKanbanDataSource(
        private val current: String = "main",
    ) : KanbanBrowseDataSource {
        val boardSlugs = mutableListOf(current, "main", "beta", "gamma", "fast").distinct().toMutableList()
        val boardRequests = mutableListOf<String>()

        override suspend fun compatibilityHandshake(): KanbanCompatibilityReport {
            val boards = boardSlugs.map { KanbanBoardSummary(slug = it, name = it, readOnly = false) }
            return KanbanCompatibilityReport(
                configuration = KanbanConfiguration(
                    columns = listOf("triage", "todo", "blocked", "ready", "running", "done"),
                    readOnly = false,
                ),
                boards = boards,
                currentBoard = requireNotNull(boards.firstOrNull { it.slug == current }),
                snapshot = snapshot(current),
                warnings = emptyList(),
                boardsReadOnly = false,
            )
        }

        override suspend fun boardSnapshot(board: String, filters: KanbanBrowseFilters): KanbanBoardSnapshot {
            boardRequests += board
            return snapshot(board)
        }

        override suspend fun stats(board: String): KanbanStats =
            KanbanStats(total = 1, byStatus = mapOf("triage" to 1))

        override suspend fun assignees(board: String): KanbanAssigneeHistory = KanbanAssigneeHistory()
    }

    private companion object {
        fun snapshot(board: String) = KanbanBoardSnapshot(
            columns = listOf(
                KanbanColumn(
                    name = "triage",
                    cards = listOf(KanbanCardSummary(cardId = "CARD-$board", title = board, status = "triage")),
                ),
            ),
            changed = true,
            readOnly = false,
        )
    }
}
