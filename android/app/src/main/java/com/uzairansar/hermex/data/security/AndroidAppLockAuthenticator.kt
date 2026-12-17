package com.uzairansar.hermex.data.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * `androidx.biometric` behind [AppLockAuthenticator]: [BiometricManager] answers the capability
 * check, and [BiometricPrompt] hosts the system biometric/device-credential sheet. A fresh
 * `BiometricPrompt` per call keeps one attempt's result out of the next, as iOS's fresh
 * `LAContext` does.
 *
 * The prompt needs a foreground `FragmentActivity`; [MainActivity] attaches itself as [host] on
 * create and detaches on destroy. A call without a host fails closed (returns false).
 */
class AndroidAppLockAuthenticator(context: Context) : AppLockAuthenticator {
    private val appContext = context.applicationContext

    @Volatile
    var host: FragmentActivity? = null

    override fun capability(): AppLockCapability {
        val keyguard = appContext.getSystemService(KeyguardManager::class.java)
        val hasPasscode = keyguard?.isDeviceSecure == true
        val biometricStatus = BiometricManager.from(appContext)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        val method = if (biometricStatus == BiometricManager.BIOMETRIC_SUCCESS) {
            AppLockMethod.Biometric
        } else {
            AppLockMethod.Passcode
        }
        return AppLockCapability(method = method, hasPasscode = hasPasscode)
    }

    override suspend fun authenticate(reason: String): Boolean = withContext(Dispatchers.Main.immediate) {
        val activity = host ?: return@withContext false
        suspendCancellableCoroutine { continuation ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (continuation.isActive) continuation.resume(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // Cancel, negative button, lockout, missing enrolment: all keep the lock up,
                    // with the system prompt showing its own availability/lockout wording.
                    if (continuation.isActive) continuation.resume(false)
                }

                override fun onAuthenticationFailed() {
                    // A non-matching attempt keeps the prompt open, as Face ID/Touch ID does.
                }
            }
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                callback,
            )
            prompt.authenticate(promptInfo(reason))
            continuation.invokeOnCancellation {
                runCatching { prompt.cancelAuthentication() }
            }
        }
    }

    private fun promptInfo(reason: String): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder().setTitle(reason)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        return builder.build()
    }
}
