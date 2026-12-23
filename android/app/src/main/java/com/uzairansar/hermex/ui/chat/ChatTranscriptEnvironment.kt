package com.uzairansar.hermex.ui.chat

import androidx.compose.runtime.compositionLocalOf
import com.uzairansar.hermex.core.model.FileReference
import com.uzairansar.hermex.core.model.TranscriptMediaReference

/** Opens a tapped transcript link; true when the chat handled it itself. */
val LocalTranscriptLinkHandler = compositionLocalOf<((String) -> Boolean)?> { null }

/** Reads a whole MEDIA file for Download/Save and Share (#1720); null falls back to the row loader. */
val LocalTranscriptMediaFileLoader = compositionLocalOf<suspend (TranscriptMediaReference) -> ByteArray?> { { null } }

/** The chat's workspace folder, for resolving a Desktop `::preview{file="…"}` relative target (#1836). */
val LocalTranscriptWorkspaceRoot = compositionLocalOf<String?> { null }

/**
 * How an expanded tool card shows the image its call examined or created (iOS
 * `ToolCallImageContext`, #1934): the cache namespace its media loads under, the loader, and
 * what tapping the image opens.
 */
class ToolCallImageContext(
    val cacheNamespace: String,
    val loadImage: suspend (TranscriptMediaReference) -> ByteArray?,
    val preview: (TranscriptMediaReference) -> Unit,
) {
    override fun equals(other: Any?): Boolean = other is ToolCallImageContext && other.cacheNamespace == cacheNamespace

    override fun hashCode(): Int = cacheNamespace.hashCode()
}

val LocalToolCallImageContext = compositionLocalOf<ToolCallImageContext?> { null }

/**
 * How a chat link is routed (iOS `ChatView.handleTranscriptLink`, #1714): a link naming a
 * workspace file inside the folder opens that file's viewer; in a Hermes chat, a link to an
 * HTML report outside the folder (an agent's scratch copy) opens the report sheet through the
 * attach, as a `MEDIA:` report's card does. Android's report sheet is the rendered page, so an
 * HTML link inside the folder opens it there too. Every other link stays an ordinary link.
 */
internal object ChatTranscriptLinkPolicy {
    sealed interface Outcome {
        data object NotHandled : Outcome
        data class OpenHTMLReport(val path: String) : Outcome
    }

    fun route(destination: String, workspaceRoot: String?, isHermesSession: Boolean): Outcome {
        if (!isHermesSession) return Outcome.NotHandled
        val parsed = FileReference.parse(destination, workspaceRoot)
        if (parsed != null) {
            val root = workspaceRoot?.trim()?.trimEnd('/').orEmpty()
            val absolute = when {
                parsed.path.startsWith("/") -> parsed.path
                root.isEmpty() -> parsed.path
                else -> "$root/${parsed.path}"
            }
            val report = TranscriptMediaReference(absolute)
            if (report.isHTMLReportCandidate) return Outcome.OpenHTMLReport(absolute)
            return Outcome.NotHandled
        }
        val path = FileReference.absoluteMediaPath(destination, workspaceRoot) ?: return Outcome.NotHandled
        val report = TranscriptMediaReference(path)
        return if (report.isHTMLReportCandidate) Outcome.OpenHTMLReport(path) else Outcome.NotHandled
    }
}
