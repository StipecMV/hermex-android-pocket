package com.uzairansar.hermex.data.screen

import com.uzairansar.hermex.core.network.Endpoint
import com.uzairansar.hermex.transport.HermesCalls
import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesUpgrade
import com.uzairansar.hermex.transport.HermesUpgradePass
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One call a screen needs, either a gateway JSON-RPC request or a dashboard REST request — the two
 * ways iOS `ScreenSource` reaches a host (`Features/Screen/ScreenSession.swift:114-222`). Nothing
 * here sends: slice 3 owns the transport, so the shapes stay pure data a JVM test can read.
 */
sealed interface ScreenRequest {
    /** A gateway call: `client.call(.display…)` in iOS. */
    data class Gateway(val method: String, val params: JsonObject) : ScreenRequest

    /** A dashboard REST call: `client.http.data(rest)` / `.reply(rest)` in iOS. */
    data class Rest(
        val httpMethod: String,
        val endpoint: Endpoint,
        /** The JSON body; null for a `GET`, which carries none. */
        val body: JsonObject? = null,
    ) : ScreenRequest
}

/**
 * Where the picture comes from: a bot's own virtual desktop through stock `display.*` and
 * `/api/display/ws`, or the real logged-in desktop through the hermex-screen plugin. Each case
 * supplies its status, stream and lease; nothing above this branches on the host except what it
 * calls itself.
 *
 * Port of iOS `ScreenSource` (`Features/Screen/ScreenSession.swift:105-223`). Which source a
 * screen is comes from the stock status: `supported == false` means the host has no stock screen,
 * so it reads the plugin instead (`ScreenSession.swift:590-606`).
 */
enum class ScreenSource(
    /** The string a saved hold stores; iOS's `RawRepresentable` value (`:109`). */
    val wireName: String,
) {
    BotDesktop("botDesktop"),
    HostDesktop("hostDesktop");

    /**
     * The current state of `profile`'s screen. The plugin's isn't per Profile: its one desktop is
     * every bot's.
     *
     * A host status that answers 404 means the plugin has gone, so the caller reads the bot
     * desktop's status instead — stock still reports the lease it left (`:119-124`).
     */
    fun statusRequest(profile: String): ScreenRequest = when (this) {
        BotDesktop -> ScreenRequest.Gateway(HermesMethod.DisplayStatus, HermesCalls.displayStatus(profile))
        HostDesktop -> ScreenRequest.Rest(HTTP_GET, Endpoint.ScreenStatus)
    }

    /**
     * A ticket and a viewer id, each new per attach; a hold under an older id moves to it
     * (`:128-144`). `viewerId` is only ever sent by this source when the caller has one from the
     * same connection — iOS sends nil on the first attach.
     */
    fun observeRequest(profile: String, viewerId: String? = null): ScreenRequest = when (this) {
        BotDesktop -> ScreenRequest.Gateway(HermesMethod.DisplayObserve, HermesCalls.displayObserve(profile, viewerId))
        // The plugin's routes aren't per Profile: no profile, and an empty JSON object for the POST.
        HostDesktop -> ScreenRequest.Rest(HTTP_POST, Endpoint.ScreenObserve, EMPTY_OBJECT)
    }

    /**
     * Take Over. A bot desktop names the id this connection minted; the plugin's route refuses an
     * id `/observe` didn't mint with 409 `viewer_mismatch` (`:154-161`).
     */
    fun acquireRequest(profile: String, viewerId: String): ScreenRequest = when (this) {
        BotDesktop -> ScreenRequest.Gateway(HermesMethod.DisplayLeaseAcquire, HermesCalls.displayLeaseAcquire(profile, viewerId))
        HostDesktop -> ScreenRequest.Rest(HTTP_POST, Endpoint.ScreenLeaseAcquire, buildJsonObject { put("viewer_id", viewerId) })
    }

    /**
     * Clears any holder: the force Hand Back. A hold left by a plugin that has since been removed
     * holds every Profile's stock lease, so without the plugin this clears them there — a 404 from
     * the plugin route means the caller must send the bot desktop's releases for every Profile
     * ([releaseFallbackRequests]), then `profile`'s (`:165-176`).
     */
    fun releaseAnyRequest(profile: String): ScreenRequest = when (this) {
        BotDesktop -> ScreenRequest.Gateway(HermesMethod.DisplayLeaseRelease, HermesCalls.displayLeaseRelease(profile, null))
        HostDesktop -> ScreenRequest.Rest(HTTP_POST, Endpoint.ScreenLeaseRelease, releaseBody(viewerId = null))
    }

    /**
     * Releases [hold], naming each id it may be under, in the order the hold names them. The host
     * answers success whether or not an id held and leaves another person's takeover in place, so
     * a caller must read the lease that comes back and refuse to forget the hold unless none of
     * them holds it (`:191-207`). A plugin-route 404 falls back per request the same way as
     * [releaseAnyRequest].
     */
    fun releaseRequests(hold: ScreenHold, profile: String): List<ScreenRequest> = hold.viewerIds.map { viewerId ->
        when (this) {
            BotDesktop -> ScreenRequest.Gateway(HermesMethod.DisplayLeaseRelease, HermesCalls.displayLeaseRelease(profile, viewerId))
            HostDesktop -> ScreenRequest.Rest(HTTP_POST, Endpoint.ScreenLeaseRelease, releaseBody(viewerId))
        }
    }

    /**
     * The stock releases a plugin route's 404 falls back to: one per Profile in the roster, then
     * `profile`'s own last, which is the lease the caller reads (`:178-186`). `otherProfiles` is
     * that roster's names beside `profile`; repeating `profile` is harmless (the host answers the
     * same lease) but the last call must name it.
     */
    fun releaseFallbackRequests(profile: String, viewerId: String?, otherProfiles: List<String>): List<ScreenRequest> {
        val others = otherProfiles.filter { it != profile }
        return (others + profile).map { each ->
            ScreenRequest.Gateway(HermesMethod.DisplayLeaseRelease, HermesCalls.displayLeaseRelease(each, viewerId))
        }
    }

    /**
     * Starts the screen, answering once it's up. Only a bot's desktop starts and stops, and iOS
     * calls `display.start` from either source (`:209-212`), so there is no branch here.
     */
    fun startRequest(profile: String): ScreenRequest =
        ScreenRequest.Gateway(HermesMethod.DisplayStart, HermesCalls.displayStart(profile))

    /** Stops the screen. `force` is for one a person holds, which the host otherwise refuses (`:214-217`). */
    fun stopRequest(profile: String, force: Boolean): ScreenRequest =
        ScreenRequest.Gateway(HermesMethod.DisplayStop, HermesCalls.displayStop(profile, force))

    /**
     * The upgrade for the stream `ticket` opens. A bot's rides as `/api/display/ws?display_ticket=`;
     * the plugin's is the dashboard's own pass plus `?stream_ticket=`, so [pass] is required there.
     * Null when a plugin stream is asked for with no dashboard pass, which iOS never does — the
     * connection always has one (`:146-152`, `HermesREST.swift:861-882`).
     */
    fun streamUrl(baseUrl: String, ticket: String, pass: HermesUpgradePass? = null): String? = when (this) {
        BotDesktop -> HermesUpgrade.screenUrl(baseUrl, ticket)
        HostDesktop -> pass?.let { HermesUpgrade.screenPluginUrl(baseUrl, it, ticket) }
    }

    companion object {
        const val HTTP_GET = "GET"
        const val HTTP_POST = "POST"

        private val EMPTY_OBJECT = JsonObject(emptyMap())

        /** The lease-release body both routes share: `force` always, `viewer_id` when one is named. */
        private fun releaseBody(viewerId: String?): JsonObject = buildJsonObject {
            put("force", true)
            if (viewerId != null) put("viewer_id", viewerId)
        }

        /**
         * The roster a plugin-route 404 needs: `profiles.list` without sessions, exactly the call
         * iOS makes before releasing on every Profile (`ScreenSession.swift:181`).
         */
        fun rosterRequest(): ScreenRequest = ScreenRequest.Gateway(
            HermesMethod.ProfilesList,
            buildJsonObject { put("include_sessions", false) },
        )
    }
}

/**
 * The hermex-screen plugin as this build knows it (#1567). The app pins one commit, so a fix
 * reaches normal users through an app update; testers can install a newer one from the command
 * line.
 *
 * Port of iOS `HermexScreenPlugin` (`Features/Screen/ScreenSession.swift:225-258`).
 */
/** hermex-screen's `release.json`: a version and the full 40-hex commit (#1853). */
data class HermexScreenRelease(
    val version: com.uzairansar.hermex.push.PushPluginVersion,
    val commit: String,
) {
    companion object {
        fun fromPointer(text: String?): HermexScreenRelease? {
            val body = parseJsonObject(text) ?: return null
            val version = body.stringAt("version")?.let({ text -> com.uzairansar.hermex.push.PushPluginVersion.parse(text) }) ?: return null
            val commit = body.stringAt("commit") ?: return null
            if (commit.length != 40 || !commit.all { it in "0123456789abcdefABCDEF" }) return null
            return HermexScreenRelease(version, commit)
        }
    }
}

object ScreenPlugin {
    const val NAME = "hermex-screen"
    const val INSTALL_IDENTIFIER = "uzairansaruzi/hermex-screen"
    const val PINNED_COMMIT = "463935999b5bfa11e7a25585869a387f804625e7"
    const val RELEASE_URL = "https://raw.githubusercontent.com/uzairansaruzi/hermex-screen/main/release.json"
    val latestRelease: com.uzairansar.hermex.push.HermexLatestRelease<HermexScreenRelease> by lazy {
        com.uzairansar.hermex.push.HermexLatestRelease(
            url = RELEASE_URL,
            parse = { text -> HermexScreenRelease.fromPointer(text) },
            download = { url -> com.uzairansar.hermex.push.downloadPublicText(url) },
        )
    }

    /** `GET /capabilities`: whether its routes are live, from the status and the body it answers. */
    fun capabilitiesRequest(): ScreenRequest = ScreenRequest.Rest(ScreenSource.HTTP_GET, Endpoint.ScreenCapabilities)

    /** Whether its routes are live, from `GET /capabilities`' status and body (`:232-257`). */
    enum class State {
        /** A 200: the routes are mounted, including a hot-mount on newer hosts. */
        Live,

        /** The dashboard's own "Plugin not found": off or not installed. */
        NotInstalled,

        /** A catch-all 404: it's enabled, but this dashboard never mounted it. A restart may help. */
        NotMounted,

        /** FastAPI's bare "Not Found": a newer host tried to mount it and failed, so a restart won't help. */
        FailedToLoad;

        companion object {
            /**
             * Null for a status that says neither — a 500, or a 404 whose body explains nothing.
             * iOS throws `BotFailure.rejected(status)` there rather than guessing (`:668-670`).
             */
            fun from(status: Int, body: JsonObject?): State? = when {
                status in 200..299 -> Live
                status == 404 -> when (missingRoute(body)) {
                    MissingRoute.PluginOff -> NotInstalled
                    MissingRoute.NotMounted -> NotMounted
                    null -> if (body.stringAt("detail") == "Not Found") FailedToLoad else null
                }
                else -> null
            }

            /** The same read from a raw HTTP body, as `ApiError.Http.body` carries it. */
            fun from(status: Int, body: String?): State? = from(status, parseJsonObject(body))

            /**
             * Why a 404 says the routes are missing, from the body the dashboard sent (hermes-agent
             * ca678285, #1178). Its auth middleware answers "Plugin not found" for a plugin that is off
             * or not installed; the SPA catch-all answers "No such API endpoint" for a plugin that is on
             * but whose routes the dashboard never mounted, since it mounts them only at startup;
             * `hermes serve`'s headless catch-all means the same (`HermexPushPairing.swift:51-61`).
             */
            private enum class MissingRoute { PluginOff, NotMounted }

            private fun missingRoute(body: JsonObject?): MissingRoute? {
                val detail = body.stringAt("detail")
                if (detail == "Plugin not found") return MissingRoute.PluginOff
                if (detail?.startsWith("No such API endpoint") == true ||
                    body.stringAt("error")?.startsWith("Headless backend") == true
                ) {
                    return MissingRoute.NotMounted
                }
                return null
            }
        }
    }
}
