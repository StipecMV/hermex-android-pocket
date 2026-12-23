package com.uzairansar.hermex.core.model

import com.uzairansar.hermex.core.network.HermesJson
import com.uzairansar.hermex.transport.HermesSessionRevision
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Hermes host's session-list page shape and paging rules (iOS `HermesSessionPage.swift`,
 * `APIClientSessionListTests.swift:163-190`, `HermesSessionListTests.swift:158-215`).
 */
class HermesSessionPageTest {
    @Test
    fun decodesTolerantlySkipsUnreadableRowsAndKeepsTheirCount() {
        val page = HermesJson.decodeFromString<HermesSessionPage>(
            """
            {"sessions": [
              {"id": "20261005_101500_a1b2c3", "title": "Plan the launch", "preview": "Help me plan...",
               "last_active": 1791200000.5, "started_at": 1791190000.0, "pinned": true, "archived": false,
               "unread": true, "model": "stub", "cwd": "/Users/someone/work", "message_count": 4,
               "profile": "research", "parent_session_id": null, "_lineage_root_id": "20261001_090000_root01",
               "_lineage_ids": ["20261001_090000_root01"], "billing_mode": null, "hidden": 0,
               "future_field": {"x": 1}},
              {"id": "20261005_111500_d4e5f6"},
              {"title": "A row without an id"},
              "not a row"
            ], "total": 500, "limit": 100, "offset": 0, "storage": {}}
            """.trimIndent(),
        )

        assertEquals(4, page.count)
        assertEquals(listOf("20261005_101500_a1b2c3", "20261005_111500_d4e5f6"), page.rows.map { it.id })
        val first = page.rows.first()
        assertEquals("Plan the launch", first.title)
        assertEquals("Help me plan...", first.preview)
        assertEquals(1791200000.5, first.lastActive!!, 0.001)
        assertEquals(1791190000.0, first.startedAt!!, 0.001)
        assertEquals(true, first.pinned)
        assertEquals(false, first.archived)
        assertEquals(true, first.unread)
        assertEquals(false, first.hidden)
        assertEquals("stub", first.model)
        assertEquals("/Users/someone/work", first.cwd)
        assertEquals(4, first.messageCount)
        assertEquals("research", first.profile)
        assertNull(first.parentSessionId)
        assertEquals("20261001_090000_root01", first.lineageRootId)
        assertEquals("20261001_090000_root01", first.identity)
        assertEquals(500, page.total)
        assertEquals(HermesSessionRow(id = "20261005_111500_d4e5f6"), page.rows[1])

        val short = HermesSessionPages().append(page)
        assertFalse(short.hasMore)
        assertEquals(500, short.totalCount)
    }

    @Test
    fun aReplyWithoutItsSessionsListIsAFailedRead() {
        var threw = false
        try {
            HermesJson.decodeFromString<HermesSessionPage>("""{"detail": "busy"}""")
        } catch (_: SerializationException) {
            threw = true
        }
        assertTrue("a reply without its list must fail decoding", threw)
    }

    @Test
    fun pagesLoadInTurnAndAShortPageEndsTheList() {
        val first = page((0 until 100).map { row("s$it", lastActive = 200.0 - it) })
        val second = page((100 until 130).map { row("s$it", lastActive = 200.0 - it) })

        var pages = HermesSessionPages()
        pages = pages.append(first)
        assertTrue(pages.hasMore)
        assertEquals(100, pages.nextOffset)
        assertEquals(100, pages.allRows.size)

        pages = pages.append(second)
        assertFalse(pages.hasMore)
        assertEquals(200, pages.nextOffset)
        assertEquals(130, pages.allRows.size)
    }

    @Test
    fun pinnedBackFillShowsOnceAndArchivedPinnedRowsNever() {
        val pinned = HermesSessionRow(id = "pinned", lastActive = 1.0, pinned = true)
        val archived = HermesSessionRow(id = "archived", lastActive = 2.0, pinned = true, archived = true)
        val first = page((0 until 100).map { row("s$it", lastActive = 200.0 - it) } + pinned + archived)
        val second = page(listOf(pinned, archived) + (100 until 110).map { row("s$it", lastActive = 100.0 - it) })

        var pages = HermesSessionPages()
        pages = pages.append(first)
        pages = pages.append(second)

        assertEquals(111, pages.allRows.size)
        assertEquals(1, pages.allRows.count { it.id == "pinned" })
        assertFalse(pages.allRows.any { it.id == "archived" })
    }

    @Test
    fun aPageWithNoNewRowsEndsPagingEvenWhenFull() {
        val rows = (0 until 100).map { row("s$it", lastActive = 200.0 - it) }
        var pages = HermesSessionPages()
        pages = pages.append(page(rows))
        assertTrue(pages.hasMore)

        pages = pages.append(page(rows))
        assertFalse("no new row ends the list even on a full page", pages.hasMore)
        assertEquals(100, pages.allRows.size)
    }

    @Test
    fun scheduledPagesKeepTheHostTotalForTheBadge() {
        val first = page((0 until 100).map { row("job-$it", lastActive = 200.0 - it, source = "cron") }, total = 107)
        val second = page(listOf(row("last-job", source = "cron")), total = 107)

        var pages = HermesProfilePages()
        pages = pages.withProfile("default", pages["default"].append(first))
        assertEquals(107, pages.totalCount)
        assertTrue(pages.hasMore)

        pages = pages.withProfile("default", pages["default"].append(second))
        assertFalse(pages.hasMore)
        assertEquals(107, pages.totalCount)
        assertEquals(101, pages["default"].allRows.size)
    }

    @Test
    fun rowSummaryMapsHostFieldsAndCronSource() {
        val row = HermesSessionRow(
            id = "job-1",
            source = "cron",
            title = " Nightly ",
            lastActive = 50.0,
            startedAt = 40.0,
            cwd = "/work",
            messageCount = 3,
            pinned = true,
            profile = "research",
            lineageRootId = "root-1",
        )

        val summary = row.summary("default")

        assertEquals("job-1", summary.sessionId)
        assertEquals("Nightly", summary.title)
        assertEquals("/work", summary.workspace)
        assertEquals("research", summary.profile)
        assertEquals("cron", summary.sessionSource)
        assertEquals(3, summary.messageCount)
        assertEquals(40.0, summary.createdAt!!, 0.001)
        assertEquals(50.0, summary.lastMessageAt!!, 0.001)
        assertEquals(true, summary.pinned)
        assertEquals("root-1", summary.stableId)
    }

    @Test
    fun withPinnedFlipsOnlyTheNamedRowOfTheProfileHoldingIt() {
        var pages = HermesProfilePages()
        pages = pages.withProfile("default", pages["default"].append(page(listOf(row("a", pinned = false), row("b")))))
        pages = pages.withProfile("work", pages["work"].append(page(listOf(row("c", pinned = false)))))

        val pinned = pages.withPinned("a", true)

        assertEquals(true, pinned["default"].row("a")?.pinned)
        assertEquals(null, pinned["default"].row("b")?.pinned)
        assertEquals(false, pinned["work"].row("c")?.pinned)
        assertEquals(false, pinned.withPinned("a", false)["default"].row("a")?.pinned)
        assertTrue("pages holding no such row are returned untouched", pinned.withPinned("nobody", true) === pinned)
    }

    @Test
    fun aRowCarriesTheFenceCountersItsSidebarWriteNeeds() {
        val page = HermesJson.decodeFromString<HermesSessionPage>(
            """
            {"sessions": [
              {"id": "s-1", "title": "Plan", "runtime_revision": 7, "runtime_generation": 3},
              {"id": "s-2", "title": "Legacy", "runtime_revision": "not a number"},
              {"id": "s-3", "title": "Older"}
            ]}
            """.trimIndent(),
        )

        val fenced = page.rows[0]
        assertEquals(7, fenced.runtimeRevision)
        assertEquals(3, fenced.runtimeGeneration)
        val summary = fenced.summary("work")
        assertEquals(7, summary.hermes?.runtimeRevision)
        assertEquals(3, summary.hermes?.runtimeGeneration)
        assertEquals(HermesSessionRevision(7, 3), summary.fenceRevision)

        val legacy = page.rows[2].summary("work")
        assertNull(legacy.hermes?.runtimeRevision)
        assertNull(legacy.fenceRevision)
        assertEquals(null, page.rows[1].runtimeRevision)
    }

    private fun page(rows: List<HermesSessionRow>, total: Int? = null) =
        HermesSessionPage(rows = rows, count = rows.size, total = total)

    private fun row(
        id: String,
        lastActive: Double = 0.0,
        pinned: Boolean? = null,
        source: String? = null,
    ) = HermesSessionRow(
        id = id,
        lastActive = lastActive,
        pinned = pinned,
        source = source,
    )
}
