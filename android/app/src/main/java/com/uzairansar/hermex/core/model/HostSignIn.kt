package com.uzairansar.hermex.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The public `GET /api/status` fields the Add Server probe reads (iOS `BotHostStatus`). Every
 * field is optional because hosts add, omit and rename them between releases; a status without
 * `auth_required` is not a dashboard at all ([SignInMethods.offeredBy] answers null for it).
 */
@Serializable
data class HostStatusResponse(
    @SerialName("auth_required") val authRequired: Boolean? = null,
    @SerialName("auth_providers") val authProviders: List<String>? = null,
    @SerialName("auth_flows") val authFlows: List<String>? = null,
    val version: String? = null,
    @SerialName("install_id") val installId: String? = null,
    /**
     * Present on a hermes-agent 1.0.0 `hermes serve` / `hermes dashboard` that relays `/api/ws`
     * to its gateway (`{mode, state, reason, since, local_sockets}`) and absent on an older or
     * `legacy` host (iOS `HermesConnection.relaysSessions`, #1907). Kept as raw JSON: only its
     * presence is read, and a host that adds fields to it keeps decoding.
     */
    @SerialName("session_relay") val sessionRelay: JsonObject? = null,
)

/**
 * What answered at the typed address: a Hermes dashboard (iOS `ServerKind.hermes`) or the
 * hermes-webui the app has always talked to.
 */
@Serializable
enum class ServerKind { Dashboard, Webui }

/**
 * A way a phone signs in to a dashboard, as its `/api/status` offers them (iOS
 * `HermesSignInMethod`): [Password] with `basic`, [Browser] with the host's PKCE flow
 * (`native_pkce`, #708), or [Open] alone when `auth_required` is false (#1314).
 */
enum class SignInMethod { Password, Browser, Open }

/**
 * The sign-ins a host's public `/api/status` offers, the default first (iOS
 * `HermesSignInMethod.offered(by:)`): `.open` alone when `auth_required` is false, else a
 * password when `auth_providers` includes `basic` and the browser when `auth_flows` includes
 * `native_pkce`. A host that lists neither is offered a password, whose sign-in then says why it
 * cannot be used. Null for a status without an `auth_required` flag: that is no dashboard.
 */
object SignInMethods {
    fun offeredBy(status: HostStatusResponse?): List<SignInMethod>? =
        when (status?.authRequired) {
            false -> listOf(SignInMethod.Open)
            true -> {
                val methods = buildList {
                    if (status.authProviders?.contains("basic") == true) add(SignInMethod.Password)
                    if (status.authFlows?.contains("native_pkce") == true) add(SignInMethod.Browser)
                }
                methods.ifEmpty { listOf(SignInMethod.Password) }
            }
            null -> null
        }
}

/**
 * The dashboard sign-in copy, reused word for word from iOS's `BotProtocol.swift` /
 * `HermesSignInMethod.openWarning` (`HermesMobile` v2.2.0) so a translator reads one text.
 */
object SignInCopy {
    /** iOS `APIError.unauthorized`: the host rejected the dashboard username or password (401). */
    const val PasswordRejected = "The password was rejected. Check the server password and try again."

    /** iOS `BotFailure.browserSignIn`: a password sign-in met a host that only offers a browser. */
    const val BrowserOnly =
        "This Hermes host only offers sign-in with a browser, which Hermex doesn't support yet. " +
            "To connect now, add a dashboard username and password on the host."

    /** iOS `HermesSignInMethod.openWarning`: shown wherever an open dashboard is added or saved. */
    const val OpenDashboard =
        "This dashboard has no password. Anyone who can reach this address can use your agent. " +
            "To require one, set dashboard.public_url on the host and turn on its password."

    /** iOS `BotFailure.browserSignInFailed`. */
    const val BrowserSignInFailed = "The browser sign-in didn't finish. Try again."

    /** iOS `BotFailure.signInExpired`. */
    const val SignInExpired = "Your Hermes sign-in expired. Sign in again."

    /** iOS `BotFailure.signInChanged`. */
    const val SignInChanged = "This server’s sign-in changed. Sign in again to continue."

    /** iOS `BotFailure.gatewayListener`: an open page withholds its token (`#1606`). */
    const val GatewayListener =
        "This Hermes Webapp has no sign-in, and Hermex connects only to one that has. " +
            "Turn its sign-in on, or connect to hermes dashboard (port 9119 by default) instead."

    /** iOS `BotConnectionView`'s line under the browser sign-in picker. */
    const val BrowserHint = "This server signs in through your browser."
}

/**
 * The browser sign-in account saved with a server (iOS `BotConnection.oauth`, #708): the host's
 * provider and user id, and the refresh token it rotates on every `/auth/native/refresh`. The
 * access token is held in memory only.
 */
@Serializable
data class DashboardOAuth(
    val provider: String,
    @SerialName("user_id") val userId: String,
    @SerialName("refresh_token") val refreshToken: String,
)

/** `POST /auth/native/token` / `/auth/native/refresh` reply (iOS `HermesREST.nativeToken/Refresh`). */
@Serializable
data class NativeTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("token_type") val tokenType: String? = null,
    val provider: String? = null,
    @SerialName("user_id") val userId: String? = null,
    val error: String? = null,
)

@Serializable
data class NativeTokenRequest(
    val code: String,
    @SerialName("code_verifier") val codeVerifier: String,
)

@Serializable
data class NativeRefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
    val provider: String,
)

/** The session token an open dashboard's page carries, read from its HTML (`HERMES_SESSION_TOKEN`). */
object DashboardPageToken {
    private val tokenPattern = Regex("__HERMES_SESSION_TOKEN__\\s*=\\s*\"([^\"\\\\]+)\"")
    private val authNotRequiredPattern = Regex("__HERMES_AUTH_REQUIRED__\\s*=\\s*false")

    /**
     * The token in `page`'s body, as upstream writes
     * `window.__HERMES_SESSION_TOKEN__="<token>";`, quoted by hand or by `json.dumps`. Null for
     * a page without one, such as a dashboard behind its sign-in, which never injects it.
     */
    fun tokenIn(page: String): String? = tokenPattern.find(page)?.groupValues?.getOrNull(1)

    /**
     * Whether `page` is an open dashboard's page that withholds its session token, which only a
     * gateway's own listener does (`withhold_session_token`, 0.22.1+). Its bootstrap still says
     * `__HERMES_AUTH_REQUIRED__=false`; a page that isn't a dashboard's says nothing.
     */
    fun withholdsToken(page: String): Boolean =
        tokenIn(page) == null && authNotRequiredPattern.containsMatchIn(page)
}

/**
 * `GET /api/auth/me`: who the session cookie belongs to. Only `provider` and `user_id` are read
 * (iOS confirms a password sign-in with `provider == "basic"`); the rest is left undecoded so a
 * host that adds fields keeps working.
 */
@Serializable
data class AuthIdentityResponse(
    val provider: String? = null,
    @SerialName("user_id") val userId: String? = null,
)
