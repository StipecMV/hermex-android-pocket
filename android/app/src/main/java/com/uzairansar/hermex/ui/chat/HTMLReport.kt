package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.TranscriptMediaReference
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * An agent-generated `.html` report in a Hermes reply (iOS `HTMLReport.swift`, #1623):
 * rendered in place in the transcript, and in a full-height sheet from its expand button.
 *
 * Ported 1:1 from iOS v2.2.0.
 */
object HTMLReport {
    /** The largest file a reply renders in place. A larger one stays a file card. */
    const val inlineByteLimit = 5 * 1024 * 1024

    /**
     * Whether a reply's file renders in place: an HTML file in a settled reply, on a chat that
     * publishes a loader, which only a Hermes chat does. Everything else keeps its file card.
     */
    fun rendersInline(
        reference: TranscriptMediaReference,
        loader: TranscriptHTMLReportLoader?,
        isStreaming: Boolean,
    ): Boolean = reference.isHTMLReportCandidate && loader != null && !isStreaming
}

/** Typed load failures matching iOS `BotArtifactFailure.tooLarge` and `BotFailure.stale`. */
sealed class HTMLReportLoadFailure(message: String) : Exception(message) {
    data object TooLarge : HTMLReportLoadFailure("The report is too large to render inline.")
    data object Stale : HTMLReportLoadFailure("The chat is not attached yet.")
    data object Unavailable : HTMLReportLoadFailure("The report is unavailable.")
}

/**
 * A code fence that shows as a page (#1748, iOS `HTMLReport.swift` `DrawableFence`): `html`
 * (`htm` too). A settled one gains a View button in its header that opens the page in the
 * report sheet, in the report's sandbox. Nothing renders in the transcript, and the code block
 * stays, so the source is never lost. Streaming fences offer no View until they settle.
 */
enum class DrawableFence {
    Html;

    companion object {
        fun from(language: String?, isStreaming: Boolean): DrawableFence? {
            if (isStreaming) return null
            val normalized = language
                ?.trim()
                ?.split(Regex("\\s+"))
                ?.firstOrNull()
                ?.trim()
                ?.lowercase(Locale.ROOT)
            return when (normalized) {
                "html", "htm" -> Html
                else -> null
            }
        }
    }

    /**
     * The sheet's page for the fence's source, or null when it can't draw, so the sheet shows
     * its failure state rather than a blank page. An `html` fence's source is the page as it is,
     * with no card: the page brings its own layout.
     */
    fun page(source: String, width: Int = 0): String? {
        val trimmed = source.trim()
        return when (this) {
            Html -> trimmed.ifEmpty { null }
        }
    }
}

/**
 * Downloads a Hermes reply's report for its inline render, at most [HTMLReport.inlineByteLimit]
 * bytes; a larger file throws [HTMLReportLoadFailure.TooLarge]. Only a Hermes chat publishes
 * one, so a webui reply keeps its file card. [loadKey] changes when the host attaches, so a
 * report that waited for the attach loads again.
 */
class TranscriptHTMLReportLoader(
    val loadKey: Int? = null,
    var load: suspend (TranscriptMediaReference) -> ByteArray = { throw HTMLReportLoadFailure.Unavailable },
)

/** One inline report's download (iOS `TranscriptHTMLReportModel`). */
class TranscriptHTMLReportModel {
    enum class Phase {
        /** Not on screen yet, so nothing has downloaded. */
        Waiting,

        Loading,

        /** Downloaded: [data] and [html] hold the file. */
        Ready,

        /** Over [HTMLReport.inlineByteLimit]: the row shows a file card instead. */
        Oversized,

        Failed,
    }

    var phase = Phase.Waiting
        private set

    /** The whole file, for download, once ready. */
    var data: ByteArray? = null
        private set

    /** The page, decoded once, once ready. */
    var html: String? = null
        private set

    /**
     * A digest of [data], which keys the locked height: an agent that rewrites a report at the
     * same path gets the new page measured, not the old one's height.
     */
    var contentTag: String? = null
        private set

    /** Bumped by [retry], which keys the row's load task. */
    var attempt = 0
        private set

    suspend fun load(reference: TranscriptMediaReference, loader: TranscriptHTMLReportLoader) {
        if (phase == Phase.Ready) return
        phase = Phase.Loading
        try {
            val bytes = loader.load(reference)
            data = bytes
            html = bytes.decodeToString()
            contentTag = contentTag(bytes)
            phase = Phase.Ready
        } catch (failure: HTMLReportLoadFailure.TooLarge) {
            phase = Phase.Oversized
        } catch (failure: HTMLReportLoadFailure.Stale) {
            // The chat isn't attached yet, or reattached mid-download: the row loads again when
            // the loader's loadKey changes.
            phase = Phase.Waiting
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            phase = Phase.Failed
        }
    }

    /** The page's web process died twice, or the page never loaded. */
    fun renderFailed() {
        phase = Phase.Failed
    }

    fun retry() {
        phase = Phase.Waiting
        data = null
        html = null
        contentTag = null
        attempt += 1
    }

    private fun contentTag(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(data)
            .take(8)
            .joinToString("") { byte -> String.format(Locale.ROOT, "%02x", byte) }
}

/** A report page's ARGB colors, as `0xAARRGGBB` values. */
data class HTMLReportPalette(
    val background: Long,
    val foreground: Long,
    val card: Long,
    val muted: Long,
    val mutedForeground: Long,
    val border: Long,
    val primary: Long,
    val onPrimary: Long,
)

/**
 * The user's theme as low-priority CSS defaults, so a page with no styles of its own looks like
 * the rest of the app. Everything sits under `:where()`, which has no specificity, so any rule
 * of the page's own wins (iOS `HTMLReportTheme`).
 */
data class HTMLReportTheme(
    val css: String,
) {
    constructor(
        palette: HTMLReportPalette,
        isDark: Boolean,
        fontFamily: String = SYSTEM_FONT_STACK,
        bodySizePx: Float = 16f,
    ) : this(buildCss(palette, isDark, fontFamily, bodySizePx))

    companion object {
        const val SYSTEM_FONT_STACK = "system-ui,-apple-system,\"Roboto\",sans-serif"
        const val MONO_FONT_STACK = "ui-monospace,\"SF Mono\",\"Roboto Mono\",menlo,monospace"

        private fun buildCss(
            palette: HTMLReportPalette,
            isDark: Boolean,
            fontFamily: String,
            bodySizePx: Float,
        ): String {
            val variables = listOf(
                "--background:${cssColor(palette.background)}",
                "--foreground:${cssColor(palette.foreground)}",
                "--card:${cssColor(palette.card)}",
                "--muted:${cssColor(palette.muted)}",
                "--muted-foreground:${cssColor(palette.mutedForeground)}",
                "--border:${cssColor(palette.border)}",
                "--primary:${cssColor(palette.primary)}",
                "--primary-foreground:${cssColor(palette.onPrimary)}",
                "--font-sans:$fontFamily",
                "--font-mono:$MONO_FONT_STACK",
            ).joinToString(";")
            val bodySize = String.format(Locale.ROOT, "%.1f", bodySizePx)
            return """
                :where(:root){$variables;color-scheme:${if (isDark) "dark" else "light"};background:var(--background);color:var(--foreground);font-family:var(--font-sans);font-size:${bodySize}px;-webkit-text-size-adjust:100%}
                :where(body){margin:0}
                :where(a){color:var(--primary)}
                :where(code,kbd,pre,samp){font-family:var(--font-mono)}
            """.trimIndent().trimEnd()
        }

        /** `rgb(r g b / a)`, from an `0xAARRGGBB` color. */
        fun cssColor(argb: Long): String {
            val red = ((argb shr 16) and 0xFF).toInt()
            val green = ((argb shr 8) and 0xFF).toInt()
            val blue = (argb and 0xFF).toInt()
            val alpha = ((argb ushr 24) and 0xFF) / 255.0
            return "rgb($red $green $blue / ${String.format(Locale.ROOT, "%.2f", alpha)})"
        }
    }
}

/**
 * What a report page may do with its own top frame: nothing but load itself. A tapped web link
 * leaves through the transcript's link routing, and a tapped in-page anchor is the app's to
 * scroll to; any other top-frame navigation, scripted or not, is refused. Frames inside the page
 * load freely (iOS `HTMLReportNavigation`).
 */
sealed interface HTMLReportNavigationDecision {
    data object Allow : HTMLReportNavigationDecision
    data object Cancel : HTMLReportNavigationDecision
    data class Open(val url: String) : HTMLReportNavigationDecision

    /** A tapped link to the element with this id or name. */
    data class Anchor(val anchor: String) : HTMLReportNavigationDecision
}

object HTMLReportNavigation {
    fun decision(
        url: String?,
        isMainFrame: Boolean,
        isLinkTap: Boolean,
        hasLoaded: Boolean,
    ): HTMLReportNavigationDecision {
        if (!isMainFrame) return HTMLReportNavigationDecision.Allow
        if (url.isNullOrEmpty()) return HTMLReportNavigationDecision.Cancel
        val colonIndex = url.indexOf(':')
        val scheme = if (colonIndex > 0) url.substring(0, colonIndex).lowercase(Locale.ROOT) else null
        if (scheme == "about") {
            // The page loads from `about:blank`. WebKit resolves `#notes` against it as a new
            // page, `about:blank%23notes`, so an anchor can't navigate; the app scrolls to it.
            if (!hasLoaded) return HTMLReportNavigationDecision.Allow
            if (!isLinkTap) return HTMLReportNavigationDecision.Cancel
            val anchor = anchor(url) ?: return HTMLReportNavigationDecision.Cancel
            if (anchor.isEmpty()) return HTMLReportNavigationDecision.Cancel
            return HTMLReportNavigationDecision.Anchor(anchor)
        }
        if (isLinkTap && (scheme == "http" || scheme == "https")) {
            return HTMLReportNavigationDecision.Open(url)
        }
        return HTMLReportNavigationDecision.Cancel
    }

    fun anchor(url: String): String? {
        val fragmentIndex = url.indexOf('#')
        if (fragmentIndex >= 0) return percentDecode(url.substring(fragmentIndex + 1))
        val markerIndex = url.indexOf("%23")
        if (markerIndex >= 0) return percentDecode(url.substring(markerIndex + 3))
        return null
    }

    private fun percentDecode(value: String): String {
        val bytes = ByteArrayOutputStream()
        var index = 0
        while (index < value.length) {
            val character = value[index]
            if (character == '%' && index + 2 < value.length) {
                val decoded = value.substring(index + 1, index + 3).toIntOrNull(16)
                if (decoded != null) {
                    bytes.write(decoded)
                    index += 3
                    continue
                }
            }
            bytes.write(character.toString().toByteArray(Charsets.UTF_8))
            index += 1
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }
}

/** A report row's measured height, locked after its first load. */
data class HTMLReportMeasurement(
    /** The row's height: the page's, up to the cap. */
    val height: Float,
    /** The page is taller than the cap, so the row fades out at its bottom edge. */
    val isClipped: Boolean,
)

/**
 * Measured heights that outlive a chat, so reopening one keeps its reports' heights instead of
 * jumping. Keys hold the server namespace, the file, and what lays the page out (the row width,
 * the font and the text size), so nothing crosses servers and a new font or size measures again.
 */
object HTMLReportCache {
    private val measurements = mutableMapOf<String, HTMLReportMeasurement>()

    fun key(
        namespace: String,
        reference: TranscriptMediaReference,
        width: Int,
        fontFamily: String = HTMLReportTheme.SYSTEM_FONT_STACK,
        textScale: Float = 1f,
    ): String = "$namespace|${reference.id}|$width|$fontFamily|$textScale"

    @Synchronized
    fun measurement(key: String): HTMLReportMeasurement? = measurements[key]

    @Synchronized
    fun store(measurement: HTMLReportMeasurement, key: String) {
        measurements[key] = measurement
    }

    /** Test seam: drop memoized measurements. */
    @Synchronized
    fun removeAll() {
        measurements.clear()
    }
}

/** The scripts and document bootstrap the report WebView uses. */
object HTMLReportDocument {
    /**
     * Runs before the page's own content: the theme as the first style in the document, so every
     * later rule of the page's wins, and a phone-width viewport for a page that names none. A
     * page's own viewport comes later and wins too.
     */
    fun bootstrap(html: String, css: String): String {
        val tags = "<style id=\"hermex-theme\">$css</style>" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
        val headMatch = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html)
        if (headMatch != null) {
            val insertAt = headMatch.range.last + 1
            return html.substring(0, insertAt) + tags + html.substring(insertAt)
        }
        val htmlMatch = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html)
        if (htmlMatch != null) {
            val insertAt = htmlMatch.range.last + 1
            return html.substring(0, insertAt) + "<head>$tags</head>" + html.substring(insertAt)
        }
        return tags + html
    }

    /** Restyles a live page in place, as iOS' `callAsyncJavaScript` does. */
    fun themeUpdateScript(css: String): String {
        val literal = JsonPrimitive(css).toString()
        return "const s = document.getElementById('hermex-theme'); if (s) { s.textContent = $literal; }"
    }

    fun anchorScrollScript(anchor: String): String {
        val literal = JsonPrimitive(anchor).toString()
        return "(document.getElementById($literal) || document.getElementsByName($literal)[0])?.scrollIntoView()"
    }

    /**
     * The page's content height after two frames, so script-drawn content has laid out.
     * `scrollHeight` never reports less than the view, so a page shorter than the view measures
     * its elements instead.
     */
    const val MEASURE_SCRIPT = """(function () {
      const root = document.documentElement;
      const body = document.body;
      if (!root) return 0;
      if (root.scrollHeight > window.innerHeight) return root.scrollHeight;
      const bodyBottom = body ? body.getBoundingClientRect().bottom + window.scrollY : 0;
      return Math.ceil(Math.max(root.getBoundingClientRect().height, bodyBottom));
    })()"""
}
