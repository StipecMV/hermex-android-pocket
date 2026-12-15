package com.uzairansar.hermex.data.diagnostics

/**
 * Receives Android's uncaught exceptions for the app's lifetime and keeps them in
 * [DiagnosticsStore] for About -> Diagnostics (#1397). Android has no MetricKit, so the
 * Android-applicable source is the process's default uncaught-exception handler; the report
 * is built and stored before the previous handler handles the crash. Nothing is uploaded.
 * Native crashes and ANRs are not observed here (recorded as a platform delta).
 */
object AndroidDiagnosticsLog {
    fun install(
        store: DiagnosticsStore,
        appVersion: () -> String?,
        appBuildVersion: () -> String?,
        now: () -> Long = { System.currentTimeMillis() },
    ) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val handler = Thread.UncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val receivedAt = now()
                val report = DiagnosticReport.crash(
                    throwable = throwable,
                    threadName = thread.name,
                    timestampMillis = receivedAt,
                    appVersion = appVersion(),
                    appBuildVersion = appBuildVersion(),
                )
                store.save(listOf(report), receivedAtMillis = receivedAt)
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                runCatching { android.os.Process.killProcess(android.os.Process.myPid()) }
                kotlin.system.exitProcess(10)
            }
        }
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }
}
