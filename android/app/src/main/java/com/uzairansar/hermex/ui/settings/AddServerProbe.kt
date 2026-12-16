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

    /** True when the host has no sign-in at all (iOS `HermesSignInMethod.open`, #1314). */
    val hasNoCredentials: Boolean get() = isDashboard && signInMethod == SignInMethod.Open

    /** iOS `HermesSignInMethod.openWarning`, the sentence that takes the status line for [hasNoCredentials]. */
    val openDashboardWarning: String? get() = if (hasNoCredentials) SignInCopy.OpenDashboard else null

    /** The Password | Browser picker, for a detected dashboard that offers both (#1539). */
    val offersSignInChoice: Boolean
        get() = isDashboard && SignInMethod.Password in signInMethods && SignInMethod.Browser in signInMethods

    /** True when Connect opens the host's browser sign-in page (iOS `signInMethod == .browser`). */
    val isBrowserSignIn: Boolean get() = isDashboard && signInMethod == SignInMethod.Browser

    /** iOS's "This server signs in through your browser." line, shown under the sign-in picker. */
    val browserHint: String? get() = if (isBrowserSignIn) SignInCopy.BrowserHint else null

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
     * Both the browser (#708) and open (#1314) sign-ins are implemented on Android, so a
     * dashboard offer is never refused here; kept for callers that still ask.
     */
    val unsupportedCopy: String? get() = null

    val isUnsupported: Boolean get() = false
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

    /** The Password | Browser picker's choice, kept only while the host offers that method (#1539). */
    fun selectSignInMethod(current: AddServerDetection, method: SignInMethod): AddServerDetection {
        if (!current.isDashboard || method !in current.signInMethods) return current
        return if (current.signInMethod == method) current else current.copy(signInMethod = method)
    }

    /**
     * The submit title iOS uses (`AddServerView.submitTitle`): "Sign In with Browser" for the
     * browser sign-in, "Continue" before the address was read (or a webui asked for its
     * password), and "Connect" for every other tap.
     */
    fun submitTitle(detection: AddServerDetection, webuiNeedsPassword: Boolean = false): String = when {
        detection.isBrowserSignIn -> "Sign In with Browser"
        detection.kind == null && !webuiNeedsPassword -> "Continue"
        else -> "Connect"
    }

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
     * Whether the Add row can run (iOS `canSubmit`): an address; for a dashboard password
     * sign-in both credentials filled in; for the browser sign-in or an open dashboard, the
     * address alone.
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
            SignInMethod.Browser, SignInMethod.Open -> true
        }
    }
}
