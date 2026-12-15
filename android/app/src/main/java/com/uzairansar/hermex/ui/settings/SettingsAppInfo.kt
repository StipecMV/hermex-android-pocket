package com.uzairansar.hermex.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object HermexAppLinks {
    const val PRIVACY_POLICY_URL = "https://www.uzairansar.com/hermes-mobile/privacy"
    const val SUPPORT_URL = "https://www.uzairansar.com/hermes-mobile"
}

data class AndroidAppInfo(
    val version: String,
    val build: String,
)

fun displayAppVersion(versionName: String?): String =
    versionName?.trim()?.takeIf { it.isNotBlank() } ?: "Unknown"

fun displayAppBuild(versionCode: Long?): String =
    versionCode?.takeIf { it >= 0 }?.toString() ?: "Unknown"

internal fun Context.currentAndroidAppInfo(): AndroidAppInfo {
    val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0)
    }
    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        packageInfo.longVersionCode
    } else {
        @Suppress("DEPRECATION")
        packageInfo.versionCode.toLong()
    }
    return AndroidAppInfo(
        version = displayAppVersion(packageInfo.versionName),
        build = displayAppBuild(versionCode),
    )
}
