package com.uzairansar.hermex.data.usage

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.secure.HermesGatewayKind
import com.uzairansar.hermex.data.secure.ServerAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/**
 * Something the user did during the week (#1662), ported 1:1 from iOS `UsageFeature`
 * (`Config/UsageReports.swift:7-14`). The raw values are the report's `features` keys.
 *
 * The Android port keeps all twelve iOS wire keys so the report object has the same shape;
 * [LiveActivity] and [AppIntents] are never observed here (no Live Activities or App Intents
 * on Android), so they always report `false`.
 */
@Serializable
enum class UsageFeature(val wireValue: String, val titleKey: String) {
    @SerialName("workspace")
    Workspace("workspace", "Workspace"),

    @SerialName("tasks")
    Tasks("tasks", "Tasks"),

    @SerialName("skills")
    Skills("skills", "Skills"),

    @SerialName("memory")
    Memory("memory", "Memory"),

    @SerialName("insights")
    Insights("insights", "Insights"),

    @SerialName("kanban")
    Kanban("kanban", "Kanban"),

    @SerialName("bots")
    Bots("bots", "Bots"),

    @SerialName("share_extension")
    ShareExtension("share_extension", "Share extension"),

    @SerialName("home_widget")
    HomeWidget("home_widget", "Widgets and controls"),

    @SerialName("live_activity")
    LiveActivity("live_activity", "Live Activity"),

    @SerialName("voice_input")
    VoiceInput("voice_input", "Voice input"),

    @SerialName("app_intents")
    AppIntents("app_intents", "Launcher shortcuts"),
}

/** One prompt card's week: on screen, closed with its X, its own button opened. */
@Serializable
data class UsageCardTally(
    val shown: Boolean = false,
    val dismissed: Boolean = false,
    @SerialName("link_opened")
    val linkOpened: Boolean = false,
)

enum class UsageCard { Tip, Star }

enum class UsageCardEvent { Shown, Dismissed, LinkOpened }

/**
 * A UTC ISO week, named by its Monday at 00:00 UTC, ported from iOS `UsageWeekID`
 * (`Config/UsageReports.swift:29-58`). [monday] is the epoch milliseconds of that Monday.
 */
@Serializable
data class UsageWeekID(val monday: Long) {
    val previous: UsageWeekID
        get() = UsageWeekID(monday - 7L * 86_400_000L)

    /** `YYYY-Www`, as the report names it. */
    val id: String
        get() {
            val date = Instant.ofEpochMilli(monday).atZone(ZoneOffset.UTC).toLocalDate()
            val year = date.get(IsoFields.WEEK_BASED_YEAR)
            val week = date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
            return String.format(java.util.Locale.US, "%04d-W%02d", year, week)
        }

    fun isInSameMonthAs(other: UsageWeekID): Boolean =
        YearMonth.from(Instant.ofEpochMilli(monday).atZone(ZoneOffset.UTC)) ==
            YearMonth.from(Instant.ofEpochMilli(other.monday).atZone(ZoneOffset.UTC))

    companion object {
        /** The UTC ISO week containing [epochMillis]. */
        fun containing(epochMillis: Long): UsageWeekID = UsageWeekID(mondayOf(epochMillis))

        private fun mondayOf(epochMillis: Long): Long {
            val date = Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC).toLocalDate()
            val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return monday.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }

        /** `YYYY-MM-DD` in UTC. */
        fun day(epochMillis: Long): String =
            DateTimeFormatter.ISO_LOCAL_DATE.format(
                Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC),
            )
    }
}

/** The local tallies for one week. Callers only ever hand in booleans and counts. */
@Serializable
data class UsageTallies(
    val week: UsageWeekID,
    /** UTC days (`YYYY-MM-DD`) in which the app came to the foreground. */
    val activeDays: Set<String> = emptySet(),
    val completedResponses: Int = 0,
    val features: Set<UsageFeature> = emptySet(),
    val tip: UsageCardTally = UsageCardTally(),
    val star: UsageCardTally = UsageCardTally(),
) {
    companion object {
        /** The before-consent preview's weekly values: plausible, and labelled as samples. */
        fun sample(week: UsageWeekID): UsageTallies = UsageTallies(
            week = week,
            activeDays = (0 until 5).map { day ->
                UsageWeekID.day(week.monday + day * 86_400_000L)
            }.toSet(),
            completedResponses = 42,
            features = setOf(
                UsageFeature.Workspace,
                UsageFeature.Insights,
                UsageFeature.Bots,
                UsageFeature.LiveActivity,
            ),
            tip = UsageCardTally(shown = true),
        )
    }
}

/**
 * What this phone is, read when a report is built, ported from iOS `UsageDevice`
 * (`Config/UsageReports.swift:80-122`).
 */
data class UsageDevice(
    val channel: UsageReport.Channel,
    val appVersion: String,
    val osVersion: String,
    val deviceModel: String,
    val language: String,
    val region: String,
) {
    companion object {
        private val REGION_PATTERN = Regex("[A-Z]{2}|[0-9]{3}")

        /** Two capital letters or three digits, as the collector accepts; `ZZ` (unknown) otherwise. */
        fun region(identifier: String?): String =
            identifier?.takeIf { REGION_PATTERN.matches(it) } ?: "ZZ"
    }
}

/**
 * The weekly usage report, exactly as it goes on the wire (#1659), ported from iOS
 * `UsageReport` (`Config/UsageReports.swift:127-237`): every key required and every value
 * inside the collector's limits. `UsageReports` builds it, and the preview shows the same
 * value the sender encodes. It has no field that could hold a URL or a name.
 */
data class UsageReport(
    val v: Int,
    val week: String,
    val channel: Channel,
    val appVersion: String,
    val osVersion: String,
    val deviceModel: String,
    val language: String,
    val region: String,
    val installDay: String,
    val daysActive: Int,
    val firstReportOfMonth: Boolean,
    val servers: Servers,
    val completedResponses: Int,
    val features: Features,
    val settings: Settings,
    val cards: Cards,
) {
    enum class Channel(val wireValue: String) {
        Appstore("appstore"),
        Testflight("testflight"),
    }

    data class Servers(
        val hermes: Int,
        val webui: Int,
        val versions: List<Version>,
    )

    data class Version(
        val kind: ServerKind,
        val version: String,
        /** From format 2; null, and so absent from the JSON, in format 1. */
        val gateway: Gateway? = null,
    )

    /**
     * What a server's last sign-in reached (#1725); [Unknown] for a webui server or a Hermes
     * server not signed in since this was recorded.
     */
    enum class Gateway(val wireValue: String) {
        Webapp("webapp"),
        Dashboard("dashboard"),
        Unknown("unknown"),
    }

    data class Features(val used: Set<UsageFeature>)

    data class Settings(
        val pushEnabled: Boolean,
        val appLock: Boolean,
    )

    data class Cards(
        val tip: UsageCardTally,
        val star: UsageCardTally,
    )

    /** The one builder the preview and the sender share. It reads only each server's kind and known release. */
    constructor(
        version: Int,
        tallies: UsageTallies,
        firstReportOfMonth: Boolean,
        installDateMillis: Long,
        device: UsageDevice,
        servers: List<ServerAccount>,
        settings: Settings,
    ) : this(
        v = version,
        week = tallies.week.id,
        channel = device.channel,
        appVersion = device.appVersion,
        osVersion = device.osVersion,
        deviceModel = device.deviceModel.take(20),
        language = device.language,
        region = device.region,
        installDay = UsageWeekID.day(installDateMillis),
        daysActive = minOf(tallies.activeDays.size, 7),
        firstReportOfMonth = firstReportOfMonth,
        servers = Servers(
            hermes = minOf(servers.count { it.kind == ServerKind.Dashboard }, 99),
            webui = minOf(servers.count { it.kind != ServerKind.Dashboard }, 99),
            versions = servers.take(20).map { server ->
                Version(
                    kind = server.kind ?: ServerKind.Webui,
                    version = reportedVersion(server),
                    gateway = if (version >= 2) reportedGateway(server) else null,
                )
            },
        ),
        completedResponses = minOf(tallies.completedResponses, 100_000),
        features = Features(used = tallies.features),
        settings = settings,
        cards = Cards(tip = tallies.tip, star = tallies.star),
    )

    /** The JSON object, with keys sorted like iOS `JSONEncoder.outputFormatting = .sortedKeys`. */
    fun toJsonObject(): JsonObject = canonicalize(
        buildJsonObject {
            put("v", v)
            put("week", week)
            put("channel", channel.wireValue)
            put("app_version", appVersion)
            put("os_version", osVersion)
            put("device_model", deviceModel)
            put("language", language)
            put("region", region)
            put("install_day", installDay)
            put("days_active", daysActive)
            put("first_report_of_month", firstReportOfMonth)
            putJsonObject("servers") {
                put("hermes", servers.hermes)
                put("webui", servers.webui)
                putJsonArray("versions") {
                    servers.versions.forEach { server ->
                        add(
                            buildJsonObject {
                                put("kind", if (server.kind == ServerKind.Dashboard) "hermes" else "webui")
                                put("version", server.version)
                                server.gateway?.let { put("gateway", it.wireValue) }
                            },
                        )
                    }
                }
            }
            put("completed_responses", completedResponses)
            putJsonObject("features") {
                UsageFeature.entries.forEach { feature ->
                    put(feature.wireValue, feature in features.used)
                }
            }
            putJsonObject("settings") {
                put("push_enabled", settings.pushEnabled)
                put("app_lock", settings.appLock)
            }
            putJsonObject("cards") {
                putJsonObject("tip") {
                    put("shown", cards.tip.shown)
                    put("dismissed", cards.tip.dismissed)
                    put("link_opened", cards.tip.linkOpened)
                }
                putJsonObject("star") {
                    put("shown", cards.star.shown)
                    put("dismissed", cards.star.dismissed)
                    put("link_opened", cards.star.linkOpened)
                }
            }
        },
    )

    fun encoded(): ByteArray = toJsonObject().toString().toByteArray(Charsets.UTF_8)

    companion object {
        /** The newest format this build can encode. Each user's reports use the version they accepted. */
        const val currentVersion = 2

        /** The fields each later format added, which the re-prompt names. Version 2 added each server's `gateway`. */
        fun fieldsAdded(after: Int): List<String> =
            if (after < 2) listOf("whether each Hermes server is a Webapp or a dashboard") else emptyList()

        private val RELEASE_PATTERN = Regex("[0-9]+(\\.[0-9]+){1,3}")

        /**
         * A plain release number, `other` for any other string, or `unknown` when the app knows
         * none: a webui server stores no version.
         */
        fun reportedVersion(server: ServerAccount): String {
            if (server.kind != ServerKind.Dashboard) return "unknown"
            val version = server.serverVersion ?: return "unknown"
            return if (RELEASE_PATTERN.matches(version)) version else "other"
        }

        /** What a server's last sign-in reached; `unknown` for a webui server or one not signed in yet. */
        fun reportedGateway(server: ServerAccount): Gateway {
            if (server.kind != ServerKind.Dashboard) return Gateway.Unknown
            return when (server.hermesGateway) {
                HermesGatewayKind.Webapp -> Gateway.Webapp
                HermesGatewayKind.Dashboard -> Gateway.Dashboard
                null -> Gateway.Unknown
            }
        }

        private fun canonicalize(element: JsonElement): JsonObject = when (element) {
            is JsonObject -> JsonObject(
                element.entries
                    .sortedBy { it.key }
                    .associateTo(LinkedHashMap()) { (key, value) -> key to canonicalizeValue(value) },
            )
            else -> JsonObject(emptyMap())
        }

        private fun canonicalizeValue(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(
                element.entries
                    .sortedBy { it.key }
                    .associateTo(LinkedHashMap()) { (key, value) -> key to canonicalizeValue(value) },
            )
            is JsonArray -> JsonArray(element.map(::canonicalizeValue))
            else -> element
        }
    }
}

/** The device's answer about usage reports. One answer covers every server. */
data class UsageReportConsent(
    /** The format the user allowed; null while reports are off. */
    val acceptedVersion: Int? = null,
    /** The newest format the user said No thanks to, or turned reports off at. */
    val declinedVersion: Int? = null,
) {
    /** What the session list card asks now, if anything. */
    fun question(currentVersion: Int = UsageReport.currentVersion): UsageReportQuestion? {
        if ((declinedVersion ?: 0) >= currentVersion) return null
        val accepted = acceptedVersion ?: return if (declinedVersion == null) UsageReportQuestion.Allow else null
        return if (accepted < currentVersion) {
            UsageReportQuestion.MoreFields(UsageReport.fieldsAdded(after = accepted))
        } else {
            null
        }
    }
}

sealed interface UsageReportQuestion {
    /** The first ask. */
    data object Allow : UsageReportQuestion

    /** The report gained fields since the version the user allowed. */
    data class MoreFields(val fields: List<String>) : UsageReportQuestion
}

/** The small device-wide store behind [UsageReports], the Android counterpart of iOS `UserDefaults`. */
interface UsageReportDefaults {
    fun int(key: String): Int?
    fun long(key: String): Long?
    fun string(key: String): String?
    fun putInt(key: String, value: Int)
    fun putLong(key: String, value: Long)
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/**
 * Consent, the week's tallies and the weekly send (#1662), device-wide in [UsageReportDefaults].
 * Ported 1:1 from iOS `UsageReports` (`Config/UsageReports.swift:265-475`).
 *
 * Nothing is tallied unless reports are allowed and at least one server is configured.
 */
class UsageReports(
    private val defaults: UsageReportDefaults,
    private val servers: () -> List<ServerAccount>,
    private val readSettings: (List<ServerAccount>) -> UsageReport.Settings,
    private val device: suspend () -> UsageDevice,
    private val send: suspend (body: ByteArray) -> Unit,
    private val buildSends: Boolean,
    private val currentVersion: Int = UsageReport.currentVersion,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    object Keys {
        const val acceptedVersion = "usageReports.acceptedVersion"
        const val declinedVersion = "usageReports.declinedVersion"
        const val week = "usageReports.week"

        /** Last week's tallies, waiting for the next foreground to send them. */
        const val endedWeek = "usageReports.endedWeek"
        const val lastAttemptedWeek = "usageReports.lastAttemptedWeek"

        /** Debug builds: Settings › Developer shows the card past its guards until answered. */
        const val debugForcesCard = "usageReports.debugForcesCard"

        /** iOS `RatingPromptSettings.firstLaunchDateKey`; the report's `install_day`. */
        const val firstLaunchDate = "ratingPrompt.firstLaunchDate"
    }

    private val lock = Any()
    private val _consent = MutableStateFlow(readConsentLocked())
    val consent: StateFlow<UsageReportConsent> = _consent

    private fun readConsentLocked(): UsageReportConsent = UsageReportConsent(
        acceptedVersion = defaults.int(Keys.acceptedVersion),
        declinedVersion = defaults.int(Keys.declinedVersion),
    )

    private fun refreshConsentLocked() {
        _consent.value = readConsentLocked()
    }

    val isAllowed: Boolean
        get() = synchronized(lock) { readConsentLocked().acceptedVersion != null }

    /** Allow, on the card or in Settings: reports use the newest format, and today counts as active. */
    fun allow(now: Long = nowMillis()) {
        synchronized(lock) {
            defaults.putInt(Keys.acceptedVersion, currentVersion)
            refreshConsentLocked()
        }
        recordActiveDay(now)
    }

    /**
     * No thanks: the card never asks again for this format. On the re-prompt, reports keep
     * going in the format already allowed.
     */
    fun decline() {
        synchronized(lock) {
            defaults.putInt(Keys.declinedVersion, currentVersion)
            refreshConsentLocked()
        }
    }

    /** Settings off: stops sending and erases the tallies. Reports already sent stay sent. */
    fun turnOff() {
        synchronized(lock) {
            defaults.remove(Keys.acceptedVersion)
            defaults.putInt(Keys.declinedVersion, currentVersion)
            defaults.remove(Keys.week)
            defaults.remove(Keys.endedWeek)
            refreshConsentLocked()
        }
    }

    /** Settings › Developer's toggle: forgets the answer and the week so the card asks again. */
    fun forgetAnswerForTesting() {
        synchronized(lock) {
            defaults.remove(Keys.acceptedVersion)
            defaults.remove(Keys.declinedVersion)
            defaults.remove(Keys.week)
            defaults.remove(Keys.endedWeek)
            refreshConsentLocked()
        }
    }

    /** Records the install day once, as iOS `RatingPromptState` stores it at first launch. */
    fun ensureInstallDate(now: Long = nowMillis()) {
        synchronized(lock) {
            if (defaults.long(Keys.firstLaunchDate) == null) {
                defaults.putLong(Keys.firstLaunchDate, now)
            }
        }
    }

    // MARK: - Tallies

    private fun isRecordingLocked(): Boolean =
        readConsentLocked().acceptedVersion != null && servers().isNotEmpty()

    /** This week's tallies so far; null before anything is recorded. */
    val thisWeek: UsageTallies?
        get() = synchronized(lock) { load(Keys.week) }

    fun record(feature: UsageFeature, now: Long = nowMillis()) {
        update(now) { it.copy(features = it.features + feature) }
    }

    fun recordCompletedResponse(now: Long = nowMillis()) {
        update(now) { it.copy(completedResponses = it.completedResponses + 1) }
    }

    /** A tip or star card event seen at the card itself; Settings › About's matching rows never count. */
    fun record(card: UsageCard, event: UsageCardEvent, now: Long = nowMillis()) {
        update(now) {
            when (card) {
                UsageCard.Tip -> it.copy(tip = it.tip.withEvent(event))
                UsageCard.Star -> it.copy(star = it.star.withEvent(event))
            }
        }
    }

    private fun UsageCardTally.withEvent(event: UsageCardEvent): UsageCardTally = when (event) {
        UsageCardEvent.Shown -> copy(shown = true)
        UsageCardEvent.Dismissed -> copy(dismissed = true)
        UsageCardEvent.LinkOpened -> copy(linkOpened = true)
    }

    private fun recordActiveDay(now: Long) {
        update(now) { it.copy(activeDays = it.activeDays + UsageWeekID.day(now)) }
    }

    private fun update(now: Long, change: (UsageTallies) -> UsageTallies) {
        synchronized(lock) {
            if (!isRecordingLocked()) return
            val tallies = change(rollOverLocked(now))
            save(tallies, Keys.week)
        }
    }

    /**
     * Sets aside tallies from any earlier week for the next send and returns this week's.
     */
    private fun rollOverLocked(now: Long): UsageTallies {
        val week = UsageWeekID.containing(now)
        val stored: UsageTallies? = load(Keys.week)
        if (stored != null && stored.week != week) {
            defaults.remove(Keys.week)
            if (stored.week.monday < week.monday) save(stored, Keys.endedWeek)
        }
        return load(Keys.week) ?: UsageTallies(week = week)
    }

    // MARK: - Reports

    /**
     * Each foreground: counts today, which first sets aside the week that just ended, then
     * sends that week once. The attempt is recorded before posting, and a failure is never
     * retried, even after a relaunch.
     */
    suspend fun appBecameActive(now: Long = nowMillis()) {
        recordActiveDay(now)
        sendEndedWeek(now)
    }

    private suspend fun sendEndedWeek(now: Long) {
        synchronized(lock) {
            if (!isRecordingLocked()) return
            rollOverLocked(now)
            if (defaults.string(Keys.endedWeek) == null) return
        }
        val currentDevice = device()
        // Read the tallies only after the await, so turning reports off meanwhile, even
        // if they're turned on again, leaves nothing to send. From here to the request
        // nothing waits, so consent is checked just before it.
        val body = synchronized(lock) {
            val ended: UsageTallies = load(Keys.endedWeek) ?: return
            defaults.remove(Keys.endedWeek)
            val lastAttempted = lastAttemptedWeekLocked()
            if (lastAttempted != null && lastAttempted.monday >= ended.week.monday) return
            val firstOfMonth = isFirstReportLocked(ended.week)
            defaults.putLong(Keys.lastAttemptedWeek, ended.week.monday)
            if (!buildSends || !isRecordingLocked()) return
            val version = readConsentLocked().acceptedVersion ?: return
            runCatching {
                buildReport(version, ended, firstOfMonth, currentDevice).encoded()
            }.getOrNull() ?: return
        }
        try {
            send(body)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // A failed send is never retried: the attempt was recorded before posting.
        }
    }

    /**
     * The report for the week in progress, as it would be sent; the example before consent.
     * [asking] builds it in the newest format, as the consent card's re-prompt asks for it.
     */
    suspend fun preview(now: Long = nowMillis(), asking: Boolean = false): UsageReport {
        val week = UsageWeekID.containing(now)
        val acceptedVersion = synchronized(lock) { readConsentLocked().acceptedVersion }
        if (acceptedVersion == null) {
            return buildReport(
                version = currentVersion,
                tallies = UsageTallies.sample(week),
                firstOfMonth = true,
                device = device(),
            )
        }
        // Roll over before the await: resuming in a later week with this `now` would discard that week's tallies.
        val tallies = synchronized(lock) { rollOverLocked(now) }
        val firstOfMonth = synchronized(lock) { isFirstReportLocked(week) }
        return buildReport(if (asking) currentVersion else acceptedVersion, tallies, firstOfMonth, device())
    }

    private fun buildReport(
        version: Int,
        tallies: UsageTallies,
        firstOfMonth: Boolean,
        device: UsageDevice,
    ): UsageReport = synchronized(lock) {
        val servers = servers()
        UsageReport(
            version = version,
            tallies = tallies,
            firstReportOfMonth = firstOfMonth,
            installDateMillis = defaults.long(Keys.firstLaunchDate) ?: nowMillis(),
            device = device,
            servers = servers,
            settings = readSettings(servers),
        )
    }

    private fun lastAttemptedWeekLocked(): UsageWeekID? =
        defaults.long(Keys.lastAttemptedWeek)?.let(::UsageWeekID)

    /** True until a report for another week whose Monday is in the same UTC month was attempted. */
    private fun isFirstReportLocked(week: UsageWeekID): Boolean {
        val last = lastAttemptedWeekLocked() ?: return true
        if (last == week) return true
        return !last.isInSameMonthAs(week)
    }

    private fun load(key: String): UsageTallies? {
        val encoded = defaults.string(key) ?: return null
        return runCatching { storageJson.decodeFromString<UsageTallies>(encoded) }.getOrNull()
    }

    private fun save(tallies: UsageTallies, key: String) {
        defaults.putString(key, storageJson.encodeToString(UsageTallies.serializer(), tallies))
    }

    companion object {
        const val COLLECTOR_URL = "https://hermex-stats.uzairansar.com/v1/report"

        private val storageJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
