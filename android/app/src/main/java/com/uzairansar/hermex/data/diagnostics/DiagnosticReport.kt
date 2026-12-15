package com.uzairansar.hermex.data.diagnostics

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One Android diagnostic as Hermex keeps and copies it, matching with what Android's
 * uncaught-exception handler can observe what iOS `DiagnosticReport` keeps from MetricKit
 * (#1397): its kind, the diagnostic's time window, the app version and build, the exception
 * class, and bounded stack frames. The exception message and any other text the throwable
 * carries are deliberately left out so a report can hold no user text or credentials.
 */
@Serializable
data class DiagnosticReport(
    val kind: Kind,
    /**
     * Epoch milliseconds. The window starts and ends at the crash moment on Android: the
     * handler sees the failure as it happens, not a MetricKit delivery window.
     */
    val windowStart: Long,
    val windowEnd: Long,
    val appVersion: String? = null,
    val appBuildVersion: String? = null,
    val exceptionType: String? = null,
    val thread: String? = null,
    val frames: List<Frame> = emptyList(),
) {
    @Serializable
    enum class Kind(val titleKey: String) {
        @SerialName("crash")
        Crash("Crash"),

        @SerialName("hang")
        Hang("Hang"),

        @SerialName("cpu")
        Cpu("CPU"),

        @SerialName("diskWrites")
        DiskWrites("Disk writes"),
    }

    /** One bounded stack frame, named like iOS `DiagnosticReport.Frame` (binary = file name). */
    @Serializable
    data class Frame(
        val binaryName: String? = null,
        val symbol: String,
        val line: Int? = null,
    )

    companion object {
        /** Most frames one report keeps, across the cause chain (iOS `frameBudget`). */
        const val FRAME_BUDGET = 128

        /**
         * Builds a crash report from [throwable] without reading its message: only the
         * exception class name, the thread name and the stack frames (up to [FRAME_BUDGET]
         * across the throwable and its causes) are kept. Every string is bounded like iOS
         * `DiagnosticReport.short` so a malformed value cannot fill the store.
         */
        fun crash(
            throwable: Throwable,
            threadName: String,
            timestampMillis: Long,
            appVersion: String?,
            appBuildVersion: String?,
        ): DiagnosticReport {
            val frames = mutableListOf<Frame>()
            val visited = mutableSetOf<Throwable>()
            var current: Throwable? = throwable
            while (current != null && frames.size < FRAME_BUDGET && visited.add(current)) {
                for (element in current.stackTrace) {
                    if (frames.size >= FRAME_BUDGET) break
                    val fileName = element.fileName
                        ?.substringAfterLast('/')
                        ?.substringAfterLast('\\')
                        ?.takeIf { it.isNotBlank() }
                        ?.take(64)
                    val symbol = "${element.className}.${element.methodName}".take(256)
                    frames += Frame(
                        binaryName = fileName,
                        symbol = symbol,
                        line = element.lineNumber.takeIf { it >= 0 },
                    )
                }
                current = current.cause
            }
            return DiagnosticReport(
                kind = Kind.Crash,
                windowStart = timestampMillis,
                windowEnd = timestampMillis,
                appVersion = appVersion?.take(64),
                appBuildVersion = appBuildVersion?.take(64),
                exceptionType = throwable.javaClass.name.take(64),
                thread = threadName.take(64),
                frames = frames,
            )
        }
    }
}
