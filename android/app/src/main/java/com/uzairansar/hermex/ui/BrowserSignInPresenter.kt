package com.uzairansar.hermex.ui

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.uzairansar.hermex.core.auth.BrowserSignInFailedException
import com.uzairansar.hermex.core.auth.BrowserSignInPresenter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the host's authorize page in a Chrome Custom Tab (`androidx.browser`, ADR #395) and
 * suspends until the app comes back to the foreground after the tab was opened. The loopback
 * listener receives the callback, as on iOS's `ASWebAuthenticationSession`.
 */
class CustomTabsBrowserSignInPresenter(
    private val context: Context,
    private val lifecycle: Lifecycle,
) : BrowserSignInPresenter {
    override suspend fun present(url: String) {
        val gate = CompletableDeferred<Unit>()
        var sawBackground = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> sawBackground = true
                Lifecycle.Event.ON_RESUME -> if (sawBackground) gate.complete(Unit)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        try {
            val launched = runCatching {
                val intent = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(true)
                    .build()
                withContext(Dispatchers.Main.immediate) {
                    intent.launchUrl(context, Uri.parse(url))
                }
            }.isSuccess
            if (!launched) throw BrowserSignInFailedException()
            val returned = withTimeoutOrNull(BROWSER_RETURN_TIMEOUT_MILLIS) { gate.await() }
            if (returned == null) throw BrowserSignInFailedException()
        } finally {
            lifecycle.removeObserver(observer)
        }
    }

    private companion object {
        const val BROWSER_RETURN_TIMEOUT_MILLIS = 180_000L
    }
}

/** The app-wide Custom Tabs presenter for browser sign-in (#708). */
@Composable
fun rememberBrowserSignInPresenter(): BrowserSignInPresenter {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    return remember(context, lifecycleOwner) {
        CustomTabsBrowserSignInPresenter(context, lifecycleOwner.lifecycle)
    }
}
