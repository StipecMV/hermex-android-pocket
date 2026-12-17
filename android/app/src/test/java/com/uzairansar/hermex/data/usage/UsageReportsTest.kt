package com.uzairansar.hermex.data.usage

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.secure.ServerAccount
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UsageReportsTest {
    /** Wednesday of 2026-W46, 12:00 UTC. */
    private val now = 1_794_398_400_000L
    private val week: Long = 7L * 24 * 60 * 60 * 1000
    private val device = UsageDevice(
        channel = UsageReport.Channel.Testflight,
        appVersion = "1.9.0",
        osVersion = "26.1",
        deviceModel = "iPhone17,2",
        language = "en",
        region = "US",
    )
    private var servers: List<ServerAccount> = listOf(
        server("https://mac.tail1234.ts.net:9119", ServerKind.Dashboard, "0.14.2"),
        server("https://webui.example.com", ServerKind.Webui, null),
    )

    private class MemoryDefaults : UsageReportDefaults {
        private val ints = mutableMapOf<String, Int>()
        private val longs = mutableMapOf<String, Long>()
        private val strings = mutableMapOf<String, String>()

        override fun int(key: String): Int? = ints[key]
        override fun long(key: String): Long? = longs[key]
        override fun string(key: String): String? = strings[key]
        override fun putInt(key: String, value: Int) {
            ints[key] = value
        }

        override fun putLong(key: String, value: Long) {
            longs[key] = value
        }

        override fun putString(key: String, value: String) {
            strings[key] = value
        }

        override fun remove(key: String) {
            ints.remove(key)
            longs.remove(key)
            strings.remove(key)
        }
    }

    private fun makeReports(
        defaults: UsageReportDefaults,
        deviceProvider: (suspend () -> UsageDevice)? = null,
        send: (suspend (ByteArray) -> Unit)? = null,
        buildSends: Boolean = true,
    ): UsageReports = UsageReports(
        defaults = defaults,
        servers = { servers },
        readSettings = { UsageReport.Settings(pushEnabled = true, appLock = false) },
        device = deviceProvider ?: { device },
        send = send ?: {},
        buildSends = buildSends,
    )

    @Test
    fun weekIdMatchesIsoUtcWeek() {
        val weekId = UsageWeekID.containing(now)
        assertEquals("2026-W46", weekId.id)
        assertEquals("2026-W45", weekId.previous.id)
        assertEquals("2026-11-11", UsageWeekID.day(now))
        assertTrue(weekId.isInSameMonthAs(weekId.previous))
        val december = UsageWeekID.containing(now + 4 * week)
        assertFalse(weekId.isInSameMonthAs(december))
    }

    @Test
    fun sampleTalliesAreLabelledSamples() {
        val sample = UsageTallies.sample(UsageWeekID.containing(now))
        assertEquals(5, sample.activeDays.size)
        assertEquals(42, sample.completedResponses)
        assertEquals(
            setOf(UsageFeature.Workspace, UsageFeature.Insights, UsageFeature.Bots, UsageFeature.LiveActivity),
            sample.features,
        )
        assertEquals(UsageCardTally(shown = true), sample.tip)
        assertEquals(UsageCardTally(), sample.star)
        assertEquals("Widgets and controls", UsageFeature.HomeWidget.titleKey)
    }

    @Test
    fun reportNamesNoServerAndReportsOnlyPlainReleases() {
        servers = servers + server("https://canary.example.org", ServerKind.Dashboard, "0.21.4+canary.my-host")
        val report = UsageReport(
            version = 1,
            tallies = UsageTallies(
                week = UsageWeekID.containing(now),
                features = setOf(UsageFeature.Workspace),
            ),
            firstReportOfMonth = true,
            installDateMillis = now,
            device = device,
            servers = servers,
            settings = UsageReport.Settings(pushEnabled = false, appLock = false),
        )
        val body = String(report.encoded(), Charsets.UTF_8)
        for (leak in listOf("https", "tail1234", "webui.example.com", "canary.example.org", "my-host")) {
            assertFalse("report leaked $leak", body.contains(leak))
        }
        assertEquals(listOf("0.14.2", "unknown", "other"), report.servers.versions.map { it.version })
        assertEquals(2, report.servers.hermes)
        assertEquals(1, report.servers.webui)
        assertTrue(body.startsWith("{\"app_version\":"))
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals(16, json.size)
        val features = json.getValue("features").jsonObject
        assertEquals(UsageFeature.entries.size, features.size)
        UsageFeature.entries.forEach { feature ->
            assertEquals(
                "features.${feature.wireValue}",
                feature in setOf(UsageFeature.Workspace),
                features.getValue(feature.wireValue).jsonPrimitive.content.toBoolean(),
            )
        }
        assertEquals("1", json.getValue("v").jsonPrimitive.content)
        assertEquals("testflight", json.getValue("channel").jsonPrimitive.content)
    }

    @Test
    fun reportAppliesCollectorLimits() {
        val manyServers = (1..120).map {
            server("https://host$it.example.test", ServerKind.Dashboard, "1.2.$it")
        }
        val report = UsageReport(
            version = 1,
            tallies = UsageTallies(
                week = UsageWeekID.containing(now),
                activeDays = (0 until 10).map { UsageWeekID.day(now + it * 86_400_000L) }.toSet(),
                completedResponses = 200_000,
            ),
            firstReportOfMonth = false,
            installDateMillis = now,
            device = device.copy(deviceModel = "a-very-long-device-model-name"),
            servers = manyServers,
            settings = UsageReport.Settings(pushEnabled = true, appLock = false),
        )
        assertEquals(20, report.deviceModel.length)
        assertEquals(7, report.daysActive)
        assertEquals(100_000, report.completedResponses)
        assertEquals(99, report.servers.hermes)
        assertEquals(20, report.servers.versions.size)
    }

    @Test
    fun consentAndWeekAreStoredUnderTheIosKeys() = runBlocking {
        val defaults = MemoryDefaults()
        val reports = makeReports(defaults)
        reports.ensureInstallDate(now)
        reports.allow(now)
        assertEquals(UsageReport.currentVersion, defaults.int("usageReports.acceptedVersion"))
        assertNotNull(defaults.string("usageReports.week"))
        assertEquals(now, defaults.long("ratingPrompt.firstLaunchDate"))

        reports.turnOff()
        assertNull(defaults.int("usageReports.acceptedVersion"))
        assertEquals(UsageReport.currentVersion, defaults.int("usageReports.declinedVersion"))
        assertNull(defaults.string("usageReports.week"))
        assertNull(defaults.string("usageReports.endedWeek"))
    }

    @Test
    fun deviceRegionAcceptsTwoLettersOrThreeDigitsElseZz() {
        assertEquals("US", UsageDevice.region("US"))
        assertEquals("123", UsageDevice.region("123"))
        assertEquals("ZZ", UsageDevice.region("usa"))
        assertEquals("ZZ", UsageDevice.region("U1"))
        assertEquals("ZZ", UsageDevice.region(null))
        assertEquals("ZZ", UsageDevice.region(""))
    }

    @Test
    fun consentQuestionAsksOnceAndOnlyForANewerVersion() {
        assertEquals(UsageReportQuestion.Allow, UsageReportConsent().question(1))
        assertNull(UsageReportConsent(declinedVersion = 1).question(1))
        assertNull(UsageReportConsent(acceptedVersion = 1).question(1))
        assertEquals(
            UsageReportQuestion.MoreFields(listOf("whether each Hermes server is a Webapp or a dashboard")),
            UsageReportConsent(acceptedVersion = 1).question(2),
        )
        assertEquals(
            UsageReportQuestion.MoreFields(listOf("whether each Hermes server is a Webapp or a dashboard")),
            UsageReportConsent(acceptedVersion = 1, declinedVersion = 1).question(2),
        )
        assertEquals(
            UsageReportQuestion.MoreFields(emptyList()),
            UsageReportConsent(acceptedVersion = 2).question(3),
        )
        assertNull(UsageReportConsent(acceptedVersion = 1, declinedVersion = 2).question(2))
    }

    @Test
    fun onlyFormatTwoReportsEachServersGateway() {
        servers = listOf(
            server("https://webapp.example.org", ServerKind.Dashboard, "0.21.5").copy(
                hermesGateway = com.uzairansar.hermex.data.secure.HermesGatewayKind.Webapp,
            ),
            server("https://webui.example.org", ServerKind.Webui, null).copy(
                hermesGateway = com.uzairansar.hermex.data.secure.HermesGatewayKind.Webapp,
            ),
            server("https://dash.example.org", ServerKind.Dashboard, "0.21.5").copy(
                hermesGateway = com.uzairansar.hermex.data.secure.HermesGatewayKind.Dashboard,
            ),
            server("https://new.example.org", ServerKind.Dashboard, "0.21.5"),
        )
        fun report(version: Int): UsageReport = UsageReport(
            version = version,
            tallies = UsageTallies(week = UsageWeekID.containing(now)),
            firstReportOfMonth = true,
            installDateMillis = now,
            device = device,
            servers = servers,
            settings = UsageReport.Settings(pushEnabled = false, appLock = false),
        )
        assertEquals(
            listOf(
                UsageReport.Gateway.Webapp,
                UsageReport.Gateway.Unknown,
                UsageReport.Gateway.Dashboard,
                UsageReport.Gateway.Unknown,
            ),
            report(2).servers.versions.map { it.gateway },
        )
        val formatTwo = report(2).toJsonObject()
        val versions = formatTwo.getValue("servers").jsonObject.getValue("versions").jsonArray
        assertEquals(
            listOf("webapp", "unknown", "dashboard", "unknown"),
            versions.map { it.jsonObject.getValue("gateway").jsonPrimitive.content },
        )
        val formatOne = report(1).toJsonObject()
        val oneVersions = formatOne.getValue("servers").jsonObject.getValue("versions").jsonArray
        assertTrue(oneVersions.all { !it.jsonObject.containsKey("gateway") })
    }

    @Test
    fun onlyTheReaskPreviewShowsTheNewerFormat() = runBlocking {
        val defaults = MemoryDefaults()
        defaults.putInt("usageReports.acceptedVersion", 1)
        val reports = makeReports(defaults)
        val accepted = reports.preview(now)
        val asking = reports.preview(now, asking = true)
        assertEquals(1, accepted.v)
        assertEquals(2, asking.v)
        assertEquals(1, reports.consent.value.acceptedVersion)
    }

    @Test
    fun previewBeforeConsentIsAnExampleWithRealDeviceAndServers() = runBlocking {
        val defaults = MemoryDefaults()
        val reports = makeReports(defaults)
        reports.ensureInstallDate(now)
        val preview = reports.preview(now)
        assertEquals("2026-W46", preview.week)
        assertEquals(UsageReport.currentVersion, preview.v)
        assertEquals(42, preview.completedResponses)
        assertEquals(5, preview.daysActive)
        assertTrue(preview.firstReportOfMonth)
        assertTrue(preview.features.used.containsAll(
            listOf(UsageFeature.Workspace, UsageFeature.Insights, UsageFeature.Bots, UsageFeature.LiveActivity),
        ))
        assertTrue(preview.cards.tip.shown)
        assertFalse(preview.cards.star.shown)
        assertEquals(1, preview.servers.hermes)
        assertEquals(1, preview.servers.webui)
        assertEquals("iPhone17,2", preview.deviceModel)
        assertEquals("0.14.2", preview.servers.versions[0].version)
        assertEquals("unknown", preview.servers.versions[1].version)
        assertNull(reports.thisWeek)
    }

    @Test
    fun nothingIsTalliedOrSentWhileReportsAreOff() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = { sent += it })
        reports.recordCompletedResponse(now)
        reports.record(UsageFeature.Tasks, now)
        reports.record(UsageCard.Tip, UsageCardEvent.LinkOpened, now)
        reports.appBecameActive(now)
        assertNull(reports.thisWeek)

        reports.appBecameActive(now + week)
        assertNull(reports.thisWeek)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun nothingIsTalliedOrSentWithoutAServer() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = { sent += it })
        reports.allow(now)
        reports.record(UsageFeature.Tasks, now)
        servers = emptyList()
        val withoutServers = makeReports(defaults, send = { sent += it })
        withoutServers.record(UsageFeature.Memory, now)
        assertEquals(setOf(UsageFeature.Tasks), withoutServers.thisWeek?.features)

        withoutServers.appBecameActive(now + week)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun previewIsTheBodyThatIsSentOnceAfterTheWeekEnds() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = { sent += it })
        reports.ensureInstallDate(now)
        reports.allow(now)
        reports.recordCompletedResponse(now)
        reports.record(UsageFeature.Kanban, now)
        reports.record(UsageCard.Tip, UsageCardEvent.LinkOpened, now)
        val preview = reports.preview(now)

        reports.appBecameActive(now + week)
        reports.appBecameActive(now + week + 60_000L)
        assertEquals(1, sent.size)
        assertTrue(sent.first().contentEquals(preview.encoded()))
        assertEquals("2026-W46", preview.week)
    }

    @Test
    fun aFailedSendIsNeverRetriedByALaterLaunch() = runBlocking {
        val defaults = MemoryDefaults()
        val attempts = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = {
            attempts += it
            throw IOException("not connected")
        })
        reports.allow(now)
        reports.appBecameActive(now + week)
        assertEquals(1, attempts.size)

        val second = makeReports(defaults, send = { attempts += it })
        second.appBecameActive(now + week + 60_000L)
        assertEquals(1, attempts.size)
    }

    @Test
    fun talliesTwoWeeksOldAreSentUnderTheirOwnWeekAfterAGap() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = { sent += it })
        reports.allow(now)
        reports.record(UsageFeature.Tasks, now)
        reports.appBecameActive(now + 2 * week)
        assertEquals(1, sent.size)
        val body = Json.parseToJsonElement(String(sent.first(), Charsets.UTF_8)).jsonObject
        assertEquals("2026-W46", body.getValue("week").jsonPrimitive.content)
        assertEquals(UsageWeekID.containing(now + 2 * week), reports.thisWeek?.week)
    }

    @Test
    fun movingTheClockBackDoesNotResendAnOldWeek() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = { sent += it })
        reports.allow(now)
        reports.record(UsageFeature.Tasks, now)
        reports.appBecameActive(now + week)
        assertEquals(1, sent.size)
        reports.appBecameActive(now)
        reports.appBecameActive(now + week)
        assertEquals(1, sent.size)
    }

    @Test
    fun turningOffWhileTheReportIsBuiltSendsNothingEvenIfTurnedBackOn() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        var reportsRef: UsageReports? = null
        val reports = UsageReports(
            defaults = defaults,
            servers = { servers },
            readSettings = { UsageReport.Settings(pushEnabled = true, appLock = false) },
            device = {
                reportsRef?.turnOff()
                reportsRef?.allow(now + week)
                device
            },
            send = { sent += it },
            buildSends = true,
        )
        reportsRef = reports
        reports.allow(now)
        reports.record(UsageFeature.Skills, now)
        reports.appBecameActive(now + week)
        assertTrue(sent.isEmpty())
        assertEquals(emptySet<UsageFeature>(), reports.thisWeek?.features)
        assertNull(defaults.string(UsageReports.Keys.endedWeek))
    }

    @Test
    fun aDebugBuildNeverSends() = runBlocking {
        val defaults = MemoryDefaults()
        val sent = mutableListOf<ByteArray>()
        val reports = makeReports(defaults, send = { sent += it }, buildSends = false)
        reports.allow(now)
        reports.appBecameActive(now + week)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun onlyACardEventTallyIsRecordedForThatCard() = runBlocking {
        val defaults = MemoryDefaults()
        val reports = makeReports(defaults)
        reports.allow(now)
        assertEquals(UsageCardTally(), reports.thisWeek?.star)

        reports.record(UsageCard.Tip, UsageCardEvent.LinkOpened, now)
        reports.record(UsageCard.Star, UsageCardEvent.Dismissed, now)
        assertEquals(UsageCardTally(linkOpened = true), reports.thisWeek?.tip)
        assertEquals(UsageCardTally(dismissed = true), reports.thisWeek?.star)
    }

    @Test
    fun theRequestCarriesNoCookieOrCredentialHeader() = runBlocking {
        val server = MockWebServer()
        try {
            server.start()
            server.enqueue(MockResponse.Builder().code(204).build())
            val body = """{"v":1}""".toByteArray(Charsets.UTF_8)
            UsageReportSender(collectorUrl = server.url("/v1/report")).send(body)

            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/report", request.url.encodedPath)
            assertTrue(request.headers["Content-Type"].orEmpty().startsWith("application/json"))
            assertNull(request.headers["Cookie"])
            assertNull(request.headers["Authorization"])
            assertTrue(request.body?.utf8() == String(body, Charsets.UTF_8))
        } finally {
            server.close()
        }
    }

    private fun server(url: String, kind: ServerKind, version: String?): ServerAccount = ServerAccount(
        id = url,
        urlString = url,
        displayName = "My Mac",
        initials = "MM",
        kind = kind,
        serverVersion = version,
    )
}
