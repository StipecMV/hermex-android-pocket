package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.BuildConfig
import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.data.connection.HermesAgentVersion
import com.uzairansar.hermex.data.secure.ServerAccount
import java.net.URLEncoder

/**
 * What a bug report needs to know about this install and the active server, from values the app
 * already has: it makes no request and holds no server address, name, username, header or
 * credential, so neither [text] nor [issueUrl] can carry one (iOS `SupportReport.swift`, #1396).
 *
 * The report is English on purpose, like iOS: support and agents read it, it is not UI copy.
 */
data class AndroidSupportReport(
    val appVersion: String?,
    val build: String?,
    val channel: Channel,
    val androidVersion: String,
    /** The phone model, e.g. "Pixel 8"; iOS reports "iPhone"/"iPad" here. */
    val device: String,
    val serverKind: ServerKind?,
    val serverRelease: String?,
) {
    /** Debug builds, the side-by-side branch build, or any other release build. */
    enum class Channel(val wireValue: String) {
        Debug("Debug"),
        Branch("Branch"),
        Release("Release"),
    }

    /** The report as plain text: a header line, then one "Key: value" line per field. */
    val text: String
        get() {
            val lines = mutableListOf(
                "Hermex support details",
                "App version: ${appVersion ?: "unknown"} (${build ?: "unknown"})",
                "Channel: ${channel.wireValue}",
                "Android: $androidVersion",
                "Device: $device",
                "Server kind: ${serverKindName ?: "unknown"}",
                "Server release: ${serverRelease ?: "unknown"}",
            )
            if (serverKind == ServerKind.Dashboard) {
                lines += "Tested Hermes release: ${HermesAgentVersion.TESTED_RELEASE}"
            }
            return lines.joinToString("\n")
        }

    /**
     * The repo's bug report form with its version inputs filled in, matching iOS
     * `SupportReport.issueURL`. Without the install's version and build it is the template
     * chooser instead. The template's field ids are its own contract; Android's runtime facts
     * go into the iOS-labelled version slot so a report from this build still names the phone.
     */
    val issueUrl: String
        get() {
            if (appVersion == null || build == null) return REPORT_PROBLEM_URL
            return buildString {
                append(BUG_REPORT_URL)
                append("&app-version=").append(encode("$appVersion ($build)"))
                append("&ios-version=").append(encode("Android $androidVersion on $device"))
                val kind = serverKindName
                val release = serverRelease
                if (kind != null && release != null) {
                    append("&server-version=").append(encode("$kind $release"))
                }
            }
        }

    /**
     * The chat text Troubleshoot with Hermes queues (iOS `SupportReport.troubleshootingPrompt`,
     * #1476): the triage playbook's starter prompt, then this report. English like the report;
     * the agent fetches the playbook only once the user sends it. Android names the Android app
     * because the same agent playbook serves both platforms.
     */
    val troubleshootingPrompt: String
        get() = listOf(
            "I'm having a problem with Hermex, the Android app I use to reach you. Fetch",
            TRIAGE_PLAYBOOK_URL,
            "and follow it to help me triage it.",
            "",
            text,
        ).joinToString("\n")

    private val serverKindName: String?
        get() = when (serverKind) {
            ServerKind.Dashboard -> "Hermes"
            ServerKind.Webui -> "webui"
            null -> null
        }

    companion object {
        private const val REPOSITORY = "StipecMV/hermex-android-pocket"
        const val BUG_REPORT_URL =
            "https://github.com/$REPOSITORY/issues/new?template=bug_report.yml"
        const val REPORT_PROBLEM_URL =
            "https://github.com/$REPOSITORY/issues/new/choose"
        const val TRIAGE_PLAYBOOK_URL =
            "https://raw.githubusercontent.com/uzairansaruzi/hermex/master/.github/triage/PLAYBOOK.md"

        /**
         * This install's report for [server], the active server. The branch build is told apart
         * by its application id suffix, like iOS's bundle id check; a debug build reads Debug.
         */
        fun of(
            server: ServerAccount?,
            appInfo: AndroidAppInfo,
            channel: Channel = currentChannel(BuildConfig.DEBUG, BuildConfig.APPLICATION_ID),
            androidVersion: String = android.os.Build.VERSION.RELEASE.orEmpty(),
            device: String = android.os.Build.MODEL.orEmpty(),
        ): AndroidSupportReport = AndroidSupportReport(
            appVersion = appInfo.version.takeUnless { it == "Unknown" },
            build = appInfo.build.takeUnless { it == "Unknown" },
            channel = channel,
            androidVersion = androidVersion.ifBlank { "unknown" },
            device = device.ifBlank { "Android" },
            serverKind = server?.kind,
            serverRelease = server?.serverVersion,
        )

        fun currentChannel(debug: Boolean, applicationId: String): Channel = when {
            debug -> Channel.Debug
            applicationId.endsWith(".branch") -> Channel.Branch
            else -> Channel.Release
        }

        /** Percent-encoding for a query value; [URLEncoder] writes `+` for a space. */
        private fun encode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
