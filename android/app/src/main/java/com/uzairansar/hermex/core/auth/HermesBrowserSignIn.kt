package com.uzairansar.hermex.core.auth

import com.uzairansar.hermex.core.model.SignInCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

/** Shows the host's authorize page; the loopback listener receives the redirect, not the presenter. */
fun interface BrowserSignInPresenter {
    suspend fun present(url: String)
}

/** A form that cannot open a browser refuses a browser sign-in the way iOS's `.unavailable` does. */
object UnavailableBrowserSignInPresenter : BrowserSignInPresenter {
    override suspend fun present(url: String) {
        throw BrowserSignInFailedException()
    }
}

/** The user closed the browser sheet before its matching loopback callback arrived. */
class BrowserSignInCancelled : Exception("The browser sign-in was cancelled.")

/** The browser sign-in did not finish; carries iOS `BotFailure.browserSignInFailed`'s copy. */
class BrowserSignInFailedException : Exception(SignInCopy.BrowserSignInFailed)

/** The loopback code and its PKCE verifier from one authorization page. */
data class BrowserAuthorization(
    val code: String,
    val verifier: String,
)

/**
 * One browser sign-in, ported from iOS `HermesBrowserSignIn.signIn`
 * (`HermesMobile/Networking/Hermes/HermesBrowserSignIn.swift`, #708): a PKCE S256 verifier
 * and state, a `127.0.0.1` loopback listener, the host's `/auth/native/authorize` opened by
 * the presenter, and the code the listener receives on `/callback`.
 */
object HermesBrowserSignIn {
    /** The scheme iOS's session watches so the sheet closes; kept as the listener's bounce. */
    const val CallbackScheme = "hermexsignin"
    const val CallbackBounce = "$CallbackScheme://done"

    suspend fun authorize(base: HttpUrl, presenter: BrowserSignInPresenter): BrowserAuthorization {
        val verifier = Pkce.randomUrlSafe(32)
        val state = Pkce.randomUrlSafe(16)
        val listener = HermesLoopbackListener(bounce = CallbackBounce, state = state)
        // The caller is a ViewModel on Dispatchers.Main; binding a ServerSocket on Android's main
        // thread throws NetworkOnMainThreadException, which used to surface as a browser sign-in
        // that never opened its tab. Bind off-main like the HTTP calls do.
        val port = try {
            withContext(Dispatchers.IO) { listener.start() }
        } catch (_: Throwable) {
            throw BrowserSignInFailedException()
        }
        try {
            val url = Pkce.authorizeUrl(
                base = base,
                challenge = Pkce.challenge(verifier),
                redirectUri = "http://127.0.0.1:$port/callback",
                state = state,
            )
            try {
                presenter.present(url.toString())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // An error after the code arrived is only the sheet closing; without one, the
                // user closed it or the sheet never showed.
                if (listener.code == null) {
                    if (error is BrowserSignInFailedException) throw error
                    throw BrowserSignInFailedException()
                }
            }
            val code = listener.code ?: throw BrowserSignInCancelled()
            return BrowserAuthorization(code = code, verifier = verifier)
        } finally {
            listener.stop()
        }
    }
}
