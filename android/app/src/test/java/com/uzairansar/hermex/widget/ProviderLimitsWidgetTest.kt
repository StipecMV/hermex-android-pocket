package com.uzairansar.hermex.widget

import com.uzairansar.hermex.providerlimits.ProviderLimitCard
import com.uzairansar.hermex.providerlimits.ProviderLimitRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/**
 * The Limits widget's snapshot and drawing half (#1409/#433), ported from iOS
 * `ProviderLimitsSnapshotTests.swift`: when a window stops showing its percentage, that a load
 * can't write after its server went, where its Usage link opens, and what the widget draws.
 */
class ProviderLimitsWidgetTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val hermes = "https://hermes.example"
    private val studio = "https://studio.example"
    private val measuredAt = Instant.ofEpochSecond(1_800_000_000)
    private val enUS = Locale.US

    private fun file() = ProviderLimitsSnapshotFile(temp.root)

    private fun <T> notNull(value: T?, message: String = "expected non-null"): T = value ?: throw AssertionError(message)

    private fun card(
        id: String,
        updatedAt: Instant?,
        rows: List<Triple<String, Double, Instant?>>,
    ) = ProviderLimitCard(
        id = id,
        title = id.replaceFirstChar { it.uppercase() },
        plan = null,
        rows = rows.map { (label, percent, reset) ->
            ProviderLimitRow(
                id = "$id-$label",
                label = label,
                amount = null,
                fraction = percent / 100,
                remainingPercent = percent,
                resetAt = reset,
                note = null,
            )
        },
        updatedAt = updatedAt,
    )

    private fun scope(server: String = hermes, profile: String = "work") =
        ProviderLimitsPublisher.Scope(server, profile)

    @Test
    fun `a window stops showing its percentage at reset or an hour after its measurement`() {
        var reloads = 0
        val publisher = ProviderLimitsPublisher(file()) { reloads += 1 }
        val ticket = publisher.ticket(scope())
        val codex = card(
            "codex",
            measuredAt,
            listOf(
                Triple("5h", 12.0, measuredAt.plusSeconds(30 * 60)),
                Triple("Weekly", 54.0, measuredAt.plusSeconds(3 * 86_400L)),
            ),
        )
        val claude = card("claude", null, listOf(Triple("5h", 38.0, null)))
        assertTrue(publisher.publish(listOf(codex, claude), emptySet(), ticket, measuredAt))
        assertEquals(1, reloads)

        val undated = notNull(file().read()?.providers?.firstOrNull { it.id == "claude" })
        assertNull(
            "A provider with no measurement time never shows a percentage",
            undated.remainingPercent(undated.windows[0], measuredAt),
        )

        // The failed refresh 50 minutes later keeps the card: its measurement stays the old one.
        assertTrue(publisher.publish(listOf(codex), setOf("codex"), ticket, measuredAt.plusSeconds(50 * 60)))

        val snapshot = notNull(file().read())
        val provider = notNull(snapshot.providers.firstOrNull())
        val fiveHour = provider.windows[0]
        val weekly = provider.windows[1]
        assertEquals(12.0, provider.remainingPercent(fiveHour, measuredAt.plusSeconds(29 * 60)) ?: -1.0, 0.0001)
        assertNull("Past its reset", provider.remainingPercent(fiveHour, measuredAt.plusSeconds(30 * 60)))
        assertEquals(54.0, provider.remainingPercent(weekly, measuredAt.plusSeconds(59 * 60)) ?: -1.0, 0.0001)
        assertNull("An hour after measurement", provider.remainingPercent(weekly, measuredAt.plusSeconds(60 * 60)))
        assertTrue(provider.isStale)
        assertEquals(
            listOf(measuredAt.plusSeconds(30 * 60), measuredAt.plusSeconds(60 * 60)),
            snapshot.deadlines(measuredAt),
        )

        file().directory.mkdirs()
        file().file.writeText("{not json")
        assertNull("A corrupt file reads as no snapshot", file().read())
    }

    @Test
    fun `a load cannot write over a newer profile or after invalidation`() {
        val publisher = ProviderLimitsPublisher(file())
        val closed = publisher.ticket(scope(profile = "work"))
        val newer = publisher.ticket(scope(profile = "home"))
        publisher.publish(
            listOf(card("codex", measuredAt, listOf(Triple("5h", 40.0, null)))),
            emptySet(),
            newer,
            measuredAt,
        )
        publisher.publish(
            listOf(card("codex", measuredAt, listOf(Triple("5h", 12.0, null)))),
            emptySet(),
            closed,
            measuredAt,
        )
        assertEquals("A closed Profile's late refresh", "home", file().read()?.profile)

        val load = publisher.ticket(scope(profile = "home"))
        publisher.invalidate()
        assertFalse(
            publisher.publish(
                listOf(card("codex", measuredAt, listOf(Triple("5h", 40.0, null)))),
                emptySet(),
                load,
                measuredAt,
            ),
        )
        assertNull("A load that started before a server switch", file().read())
    }

    @Test
    fun `an unchanged snapshot is not written or reloaded again`() {
        var reloads = 0
        val publisher = ProviderLimitsPublisher(file()) { reloads += 1 }
        val ticket = publisher.ticket(scope())
        val cards = listOf(card("codex", measuredAt, listOf(Triple("5h", 12.0, null))))

        assertTrue(publisher.publish(cards, emptySet(), ticket, measuredAt))
        assertFalse("the same cards write nothing", publisher.publish(cards, emptySet(), ticket, measuredAt))
        assertEquals(1, reloads)
    }

    @Test
    fun `publisher caps providers and keeps only percentage windows`() {
        val publisher = ProviderLimitsPublisher(file())
        val ticket = publisher.ticket(scope())
        val cards = (0 until 8).map { index ->
            card(
                "p$index",
                measuredAt,
                (0 until 6).map { row -> Triple("w$row", 50.0, null) },
            )
        } + card("no-percent", measuredAt, listOf(Triple("w", 0.0, null))).copy(
            rows = listOf(ProviderLimitRow("n", "No percent", null, null, null, null, null)),
        )

        assertTrue(publisher.publish(cards, emptySet(), ticket, measuredAt))

        val snapshot = notNull(file().read())
        assertEquals(ProviderLimitsSnapshot.MaxProviders, snapshot.providers.size)
        assertTrue(snapshot.providers.all { it.windows.size == ProviderLimitsSnapshot.MaxWindows })
        assertFalse(snapshot.providers.any { it.id == "no-percent" })
    }

    @Test
    fun `invalidating a server clears only that server's snapshot`() {
        val publisher = ProviderLimitsPublisher(file())
        val ticket = publisher.ticket(scope(server = hermes, profile = "work"))
        publisher.publish(
            listOf(card("codex", measuredAt, listOf(Triple("5h", 12.0, null)))),
            emptySet(),
            ticket,
            measuredAt,
        )

        assertFalse(publisher.invalidate(studio))
        assertFalse("same Profile keeps the snapshot", publisher.invalidate(hermes, unlessProfile = "work"))
        org.junit.Assert.assertNotNull(file().read())
        assertTrue("another Profile invalidates", publisher.invalidate(hermes, unlessProfile = "home"))
        assertNull(file().read())
        assertFalse("nothing left to remove", publisher.invalidate(hermes))
    }

    @Test
    fun `a snapshot file that is missing garbage another version or too large reads no snapshot`() {
        val file = file()
        assertNull(file.read())

        file.directory.mkdirs()
        file.file.writeText("not json")
        assertNull(file.read())

        file.file.writeText("""{"version":2,"serverKey":"k","publishedAt":1}""")
        assertNull(file.read())

        file.file.writeBytes(ByteArray(ProviderLimitsSnapshotFile.MaxBytes + 1) { 'x'.code.toByte() })
        assertNull(file.read())
    }

    @Test
    fun `a snapshot write includes its version and round trips its windows`() {
        val file = file()
        assertTrue(
            file.write(
                ProviderLimitsSnapshot(
                    serverKey = "abc",
                    profile = "work",
                    publishedAt = measuredAt.toEpochSecondsDouble(),
                    providers = listOf(
                        ProviderLimitsSnapshot.Provider(
                            id = "codex",
                            title = "OpenAI Codex",
                            updatedAt = measuredAt.toEpochSecondsDouble(),
                            isStale = true,
                            windows = listOf(ProviderLimitsSnapshot.Window("5h", 12.0, null)),
                        ),
                    ),
                ),
            ),
        )

        assertTrue(file.file.readText().contains("\"version\":1"))
        val read = notNull(file.read())
        assertEquals("abc", read.serverKey)
        assertEquals("work", read.profile)
        assertEquals(12.0, read.providers.single().windows.single().remainingPercent, 0.0001)
        assertTrue(read.providers.single().isStale)
    }

    @Test
    fun `the usage link round trips and carries no server url`() {
        val destination = HermesUsageDestination(
            serverKey = BotWidgetDestination.serverKey(hermes),
            profile = "work",
        )
        val link = destination.url()
        assertEquals(
            "hermes-agent://usage?server=${BotWidgetDestination.serverKey(hermes)}&profile=work",
            link,
        )
        assertFalse(link.contains("hermes.example"))
        assertEquals(destination, HermesUsageDestination.parse(link))
        assertEquals(destination, HermesUsageDestination.parse(HermesUsageDestination(destination.serverKey, "").url())?.copy(profile = "work"))

        assertNull(HermesUsageDestination.parse("hermes-agent://usage?server=&profile=work"))
        assertNull(HermesUsageDestination.parse("hermes-agent://usage?server=abc"))
        assertNull(HermesUsageDestination.parse("https://usage?server=abc&profile=work"))
        assertNull(HermesUsageDestination.parse("hermes-agent://other?server=abc&profile=work"))
    }

    @Test
    fun `widget layout maps width to small and medium`() {
        assertEquals(ProviderLimitsWidgetSize.Small, ProviderLimitsWidgetLayout.size(140, 140))
        assertEquals(ProviderLimitsWidgetSize.Medium, ProviderLimitsWidgetLayout.size(250, 120))
    }

    @Test
    fun `tightest reading prefers a live percentage then the lowest measured value`() {
        val snapshot = ProviderLimitsSnapshot(
            serverKey = "k",
            profile = "work",
            publishedAt = measuredAt.toEpochSecondsDouble(),
            providers = listOf(
                ProviderLimitsSnapshot.Provider(
                    id = "a",
                    title = "A",
                    updatedAt = measuredAt.toEpochSecondsDouble(),
                    windows = listOf(
                        ProviderLimitsSnapshot.Window("live", 40.0, null),
                        ProviderLimitsSnapshot.Window("low", 5.0, measuredAt.minusSeconds(60).toEpochSecondsDouble()),
                    ),
                ),
                ProviderLimitsSnapshot.Provider(
                    id = "b",
                    title = "B",
                    updatedAt = null,
                    windows = listOf(ProviderLimitsSnapshot.Window("undated", 1.0, null)),
                ),
            ),
        )

        val first = notNull(snapshot.tightestReading(measuredAt))
        assertEquals("live", first.window.label)
        assertEquals("A", first.provider.title)

        // Once every measured window expires, the lowest remaining value (the undated provider's
        // 1%) shows as expired.
        val expired = notNull(snapshot.tightestReading(measuredAt.plusSeconds(3600)))
        assertEquals("undated", expired.window.label)
        assertEquals("B", expired.provider.title)
        assertNull(expired.percent)
    }

    @Test
    fun `widget percent text and short moments follow the reference`() {
        assertEquals("12%", providerLimitWidgetPercentText(12.0, enUS))
        assertEquals("0%", providerLimitWidgetPercentText(-4.0, enUS))
        assertEquals("100%", providerLimitWidgetPercentText(140.0, enUS))

        val zone = ZoneOffset.UTC
        val today = Instant.parse("2026-11-12T15:40:00Z")
        val now = Instant.parse("2026-11-12T16:00:00Z")
        assertEquals("3:40 PM", providerLimitWidgetShortMoment(today, now, zone, enUS))
        assertEquals("Sat", providerLimitWidgetShortMoment(Instant.parse("2026-11-14T10:00:00Z"), now, zone, enUS))
        assertEquals("Oct 1", providerLimitWidgetShortMoment(Instant.parse("2026-10-01T10:00:00Z"), now, zone, enUS))
    }

    @Test
    fun `widget footnote prefers a stale measurement then the reset`() {
        val provider = ProviderLimitsSnapshot.Provider(
            id = "codex",
            title = "Codex",
            updatedAt = measuredAt.toEpochSecondsDouble(),
            isStale = true,
            windows = listOf(ProviderLimitsSnapshot.Window("5h", 12.0, measuredAt.plusSeconds(600).toEpochSecondsDouble())),
        )
        val window = provider.windows.single()
        val now = measuredAt.plusSeconds(60)
        val zone = ZoneOffset.UTC

        val stale = ProviderLimitReading(provider, window, 12.0)
        assertEquals(
            "As of ${providerLimitWidgetShortMoment(measuredAt, now, zone, enUS)}",
            providerLimitWidgetFootnote(stale, now, zone, enUS),
        )

        val fresh = ProviderLimitReading(provider.copy(isStale = false), window, 12.0)
        assertTrue(providerLimitWidgetFootnote(fresh, now, zone, enUS)?.startsWith("Resets ") == true)
        val pastReset = window.copy(resetAt = measuredAt.toEpochSecondsDouble())
        assertTrue(
            providerLimitWidgetFootnote(fresh.copy(window = pastReset), now, zone, enUS)?.startsWith("Reset at ") == true,
        )
    }

    @Test
    fun `medium header shows the oldest measurement`() {
        val older = measuredAt.minusSeconds(3600)
        val providers = listOf(
            ProviderLimitsSnapshot.Provider("a", "A", measuredAt.toEpochSecondsDouble()),
            ProviderLimitsSnapshot.Provider("b", "B", older.toEpochSecondsDouble()),
        )

        assertEquals(
            "Updated ${providerLimitWidgetShortMoment(older, measuredAt, ZoneOffset.UTC, enUS)}",
            providerLimitWidgetUpdatedHeader(providers, measuredAt, ZoneOffset.UTC, enUS),
        )
        assertNull(providerLimitWidgetUpdatedHeader(listOf(ProviderLimitsSnapshot.Provider("a", "A")), measuredAt))
    }
}
