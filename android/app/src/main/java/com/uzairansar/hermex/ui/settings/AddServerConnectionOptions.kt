package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.network.CustomHeader
import com.uzairansar.hermex.data.repository.AuthRepository

/**
 * Connection Options (#162): everything Add Server can leave at its default — Cloudflare
 * Access's service token, the other connection headers, and the new server's name, initials and
 * colour (iOS `AddServerView.ConnectionOptionsPage`).
 *
 * Cloudflare Access's two fields are views over the same header rows the request sends, exactly
 * as iOS's `OnboardingViewModel.accessClientID` / `accessClientSecret` are getters and setters
 * over `customHeaders`: an empty field is never sent or saved, and a row typed by hand under
 * Connection Headers is moved into its field rather than sent twice. The rules are pure so the
 * JVM tests can hold them: the sheet itself needs a `Context` through `LocalSettingsRepository`.
 */
object AddServerConnectionOptions {
    /** Cloudflare Access's service-token Client ID header (iOS `accessClientIDHeader`). */
    const val AccessClientIdHeader = "CF-Access-Client-Id"

    /** Cloudflare Access's service-token Client Secret header (iOS `accessClientSecretHeader`). */
    const val AccessClientSecretHeader = "CF-Access-Client-Secret"

    /** True for Cloudflare Access's two rows, which Connection Options' fields own. */
    fun isAccessHeader(header: CustomHeader): Boolean =
        header.name.trim().equals(AccessClientIdHeader, ignoreCase = true) ||
            header.name.trim().equals(AccessClientSecretHeader, ignoreCase = true)

    /** Every row but Cloudflare Access's two: the Connection Headers editor's (iOS `otherHeaders`). */
    fun otherHeaders(headers: List<CustomHeader>): List<CustomHeader> = headers.filterNot(::isAccessHeader)

    /** The value the last row named [name] holds, case-insensitively (iOS `headerValue(named:)`). */
    fun value(headers: List<CustomHeader>, name: String): String =
        headers.lastOrNull { it.name.trim().equals(name, ignoreCase = true) }?.value.orEmpty()

    /**
     * [other] plus Cloudflare Access's two rows, appended in the order the fields are listed.
     * A field wins over a row typed by hand; a row typed by hand stands in for an empty field,
     * which is what iOS shows there once it moves the row out of Connection Headers.
     */
    fun withAccessToken(
        other: List<CustomHeader>,
        clientId: String,
        clientSecret: String,
    ): List<CustomHeader> {
        val id = clientId.ifEmpty { value(other, AccessClientIdHeader) }
        val secret = clientSecret.ifEmpty { value(other, AccessClientSecretHeader) }
        return otherHeaders(other) + listOfNotNull(
            id.takeIf { it.isNotBlank() }?.let { CustomHeader(AccessClientIdHeader, it) },
            secret.takeIf { it.isNotBlank() }?.let { CustomHeader(AccessClientSecretHeader, it) },
        )
    }

    /**
     * How many options differ from their default: each header that will be sent, plus a chosen
     * name, initials or colour (iOS `AddServerView.changedOptionCount`). The connection options
     * row says "Default" at zero.
     */
    fun changedOptionCount(
        other: List<CustomHeader>,
        clientId: String,
        clientSecret: String,
        displayName: String,
        initials: String,
        colorHex: String,
        defaultColorHex: String = DefaultServerHeaderColorHex,
    ): Int = withAccessToken(other, clientId, clientSecret).count { it.name.isNotBlank() && it.value.isNotBlank() } +
        (if (displayName.isBlank()) 0 else 1) +
        (if (initials.isEmpty()) 0 else 1) +
        (if (colorHex == defaultColorHex) 0 else 1)

    /**
     * The address Connect will use, for the "Will connect to" line (iOS
     * `OnboardingViewModel.addressPreview`): a Hermes dashboard keeps a URL-path prefix
     * (`BotConnection.address`, #1890) while a webui address is reduced to its root. Null while
     * the text doesn't parse.
     */
    fun addressPreview(raw: String, isDashboard: Boolean = false): String? {
        if (raw.isBlank()) return null
        val url = if (isDashboard) {
            runCatching { com.uzairansar.hermex.data.connection.BotConnection.address(raw) }.getOrNull()
        } else {
            runCatching { AuthRepository.normalizeServerUrl(raw) }.getOrNull()
        } ?: return null
        val shown = url.toString()
        return if (url.encodedPath == "/") shown.removeSuffix("/") else shown
    }
}
