package com.uzairansar.hermex.ui.settings

import com.uzairansar.hermex.core.model.ServerKind
import com.uzairansar.hermex.core.model.SignInCopy
import com.uzairansar.hermex.core.model.SignInMethod
import com.uzairansar.hermex.data.repository.DetectedHost

/**
 * What the Add Server sheet has learned about the address in its URL field: the kind, the
 * sign-ins the host offers and the release it reports (iOS `OnboardingViewModel.detectedKind`,
 * `offeredSignInMethods`, `hermesVersion`). [addressedBy] is the address text the probe answered
 * for, so editing that text drops everything the old address found (`forgetProbe`) — including
 * the password typed for it, which must never reach another host.
 *
 * The transitions are pure so the reset rules are JVM-testable: `SettingsViewModel` itself needs
 * a `Context` through `LocalSettingsRepository`, and this tree has no Robolectric.
 */
data class AddServerDetection(
    val kind: ServerKind? = null,
    val signInMethods: List<SignInMethod> = emptyList(),
    val signInMethod: SignInMethod = SignInMethod.Password,
    val version: String? = null,
    val addressedBy: String? = null,
) {
    val isDashboard: Boolean get() = kind == ServerKind.Dashboard

    /** A dashboard's username row, only for its password sign-in (iOS `showsHermesCredentials`). */
    val showsUsername: Boolean get() = isDashboard && signInMethod == SignInMethod.Password

    /** The dashboard's password row, the same condition as the username's (iOS `showsPasswordField`). */
    val showsDashboardPassword: Boolean get() = showsUsername

    /**
     * True when the host has no sign-in at all (iOS `HermesSignInMethod.open`, #1314): anyone who
     * reaches the address can use the agent, so iOS writes the warning in place of the release
     * line (`AddServerView.statusLine`).
     */
    val hasNoCredentials: Boolean get() = isDashboard && signInMethod == SignInMethod.Open

    /** iOS `HermesSignInMethod.openWarning`, the sentence that takes the status line for [hasNoCredentials]. */
    val openDashboardWarning: String? get() = if (hasNoCredentials) SignInCopy.OpenDashboard else null

    /**
     * The status line under the address, "Hermes <version>", for a dashboard that can sign in
     * (iOS shows the product name and its release verbatim, so nothing here is translated). Null
     * for an open dashboard, whose warning takes the line instead.
     */
    val versionLine: String?
        get() {
            if (!isDashboard || signInMethod == SignInMethod.Open) return null
            val release = version?.trim()?.takeIf { it.isNotEmpty() } ?: return "Hermes"
            return "Hermes $release"
        }

    /**
     * Why this build cannot sign in to the host: its only sign-in is the browser's (iOS #708).
     * That needs PKCE, a loopback listener and bearer storage Android does not have yet, so it
     * is #152's and the sheet says so instead of offering a button that fails. Null whenever a
     * password sign-in is on offer, and for the open dashboard, whose warning is
     * [openDashboardWarning] (iOS `AddServerView.statusLine` shows the two differently).
     */
    val unsupportedCopy: String?
        get() = when {
            !isDashboard -> null
            SignInMethod.Password in signInMethods -> null
            SignInMethod.Browser in signInMethods -> SignInCopy.BrowserOnly
            else -> null
        }

    /** True when the sheet cannot connect to the host: no password sign-in, or no sign-in at all. */
    val isUnsupported: Boolean get() = unsupportedCopy != null || hasNoCredentials
}

/**
 * The Add Server sheet's state transitions (iOS `OnboardingViewModel`'s probe pair and
 * `canSubmit`). A webui found at the address is [kind] null with [addressedBy] set: the address
 * has answered, so the next tap goes on to the webui sign-in instead of probing again.
 */
object AddServerProbe {
    /** The address text a probe answers for; an edit to any other text drops the probe. */
    fun addressKey(raw: String): String = raw.trim()

    /** The dashboard a probe found at [address], its first offered method selected as iOS does. */
    fun detected(host: DetectedHost, address: String): AddServerDetection = AddServerDetection(
        kind = host.kind,
        signInMethods = host.signInMethods,
        signInMethod = host.signInMethods.firstOrNull() ?: SignInMethod.Password,
        version = host.version,
        addressedBy = addressKey(address),
    )

    /** A webui answered at [address] and asked for its password (iOS `webuiNeedsPassword`). */
    fun webuiAnswered(address: String): AddServerDetection =
        AddServerDetection(addressedBy = addressKey(address))

    /** Drops what the old address found once the text no longer names it (iOS `forgetProbe`). */
    fun afterEdit(current: AddServerDetection, address: String): AddServerDetection {
        val probed = current.addressedBy ?: return current
        return if (probed == addressKey(address)) current else AddServerDetection()
    }

    /**
     * Drops what the probe found when the headers sent with it change: the answer belongs to
     * that request, and a Cloudflare Access token or a missing one can turn a dashboard into a
     * refusal (iOS `customHeaders didSet { invalidateProbedAuthStatusIfNeeded() }`).
     */
    fun afterHeadersEdit(current: AddServerDetection): AddServerDetection =
        if (current.addressedBy == null) current else AddServerDetection()

    /**
     * Whether the Add row can run (iOS `canSubmit`): an address, a dashboard password sign-in
     * with both credentials filled in, and never for a host whose only sign-in is #152's.
     */
    fun canSubmit(
        detection: AddServerDetection,
        address: String,
        username: String,
        password: String,
    ): Boolean {
        if (address.isBlank()) return false
        if (!detection.isDashboard) return true
        return when (detection.signInMethod) {
            SignInMethod.Password -> username.isNotBlank() && password.isNotEmpty()
            SignInMethod.Browser, SignInMethod.Open -> false
        }
    }
}
