package com.uzairansar.hermex.data.usage

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.uzairansar.hermex.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Device-wide usage-report defaults in SharedPreferences, the Android counterpart of iOS `UserDefaults`. */
class AndroidUsageReportDefaults(
    private val preferences: SharedPreferences,
) : UsageReportDefaults {
    override fun int(key: String): Int? =
        if (preferences.contains(key)) preferences.getInt(key, 0) else null

    override fun long(key: String): Long? =
        if (preferences.contains(key)) preferences.getLong(key, 0L) else null

    override fun string(key: String): String? = preferences.getString(key, null)

    override fun putInt(key: String, value: Int) {
        preferences.edit().putInt(key, value).apply()
    }

    override fun putLong(key: String, value: Long) {
        preferences.edit().putLong(key, value).apply()
    }

    override fun putString(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }

    companion object {
        const val PREFERENCES_NAME = "hermex_usage_reports"

        fun forContext(context: Context): AndroidUsageReportDefaults =
            AndroidUsageReportDefaults(
                context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
            )
    }
}

/** Reads the values this Android install can actually know for the report's device fields. */
object AndroidUsageDevice {
    /**
     * iOS distinguishes App Store from TestFlight through StoreKit's app transaction; Android
     * has no equivalent, so the report uses the App Store fallback (iOS treats an unreadable
     * transaction as the App Store too). Debug builds never send (`buildSends = BuildConfig.DEBUG`).
     */
    fun current(context: Context): UsageDevice {
        val locales = context.resources.configuration.locales
        val locale = if (locales.isEmpty()) Locale.getDefault() else locales.get(0)
        return UsageDevice(
            channel = UsageReport.Channel.Appstore,
            appVersion = BuildConfig.VERSION_NAME.takeIf { it.isNotBlank() } ?: "0.0",
            osVersion = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "unknown",
            deviceModel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android",
            language = locale.language.takeIf { it.isNotBlank() }?.take(16) ?: "en",
            region = UsageDevice.region(locale.country.takeIf { it.isNotBlank() }),
        )
    }
}

/**
 * Posts one encoded report to the collector, with no cookies, cache, credentials or custom
 * headers: the report body is the whole request (iOS `URLSessionConfiguration.usageReports`).
 */
class UsageReportSender(
    private val client: OkHttpClient = defaultClient(),
    private val collectorUrl: HttpUrl = UsageReports.COLLECTOR_URL.toHttpUrl(),
) {
    suspend fun send(body: ByteArray) {
        val request = Request.Builder()
            .url(collectorUrl)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
