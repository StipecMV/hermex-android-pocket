package com.uzairansar.hermex.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
)

/**
 * What answered at the typed address: a Hermes dashboard (iOS `ServerKind.hermes`) or the
 * hermes-webui the app has always talked to.
 */
@Serializable
enum class ServerKind { Dashboard, Webui }

/**
 * A way a phone signs in to a dashboard, as its `/api/status` offers them (iOS
 * `HermesSignInMethod`). [Open] is a dashboard with `auth_required: false` and [Browser] the
 * host's own PKCE page; both sign-ins are #152's, so today only [Password] can complete here.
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
 * The catalog copy for a dashboard whose sign-in this build cannot complete. Both strings are
 * iOS's own (`HermesSignInMethod.openWarning` and `BotFailure.browserSignIn`), reused word for
 * word so a translator reads one text: the browser sign-in and the open dashboard's page token
 * are #152's, and until they land the app says so instead of offering a button that fails.
 */
object SignInCopy {
    const val BrowserOnly =
        "This Hermes host only offers sign-in with a browser, which Hermex doesn't support yet. " +
            "To connect now, add a dashboard username and password on the host."

    const val OpenDashboard =
        "This dashboard has no password. Anyone who can reach this address can use your agent. " +
            "To require one, set dashboard.public_url on the host and turn on its password."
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
