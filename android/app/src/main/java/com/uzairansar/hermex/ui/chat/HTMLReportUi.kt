package com.uzairansar.hermex.ui.chat

import android.annotation.SuppressLint
import android.content.Context
import android.text.format.Formatter
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexIconButton
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One agent-generated HTML page (#1623), shared by the inline transcript row and the sheet.
 *
 * The page runs JavaScript and loads remote resources, as a browser would, but reaches nothing
 * of Hermex's: it loads from a string with an opaque origin, has no file or content access, no
 * cookies, no JavaScript bridge, no new windows, and its top frame can't navigate
 * ([HTMLReportNavigation]); tapped links go to [onOpenUrl]. The view stays transparent until
 * the page has painted, so a dark page never flashes white. When the web process dies it
 * reloads once, then reports [onFailure].
 */
@Composable
internal fun HTMLReportWebView(
    html: String,
    theme: HTMLReportTheme,
    scrolls: Boolean,
    modifier: Modifier = Modifier,
    onMeasure: ((Float) -> Unit)? = null,
    onFailure: () -> Unit = {},
    onAnchorTap: (() -> Unit)? = null,
    onOpenUrl: (String) -> Unit = {},
) {
    val coordinator = remember { HTMLReportWebViewCoordinator() }
    var webGeneration by remember { mutableIntStateOf(0) }
    coordinator.onMeasure = onMeasure
    coordinator.onFailure = onFailure
    coordinator.onAnchorTap = onAnchorTap
    coordinator.onOpenUrl = onOpenUrl
    coordinator.onReload = { webGeneration += 1 }

    key(webGeneration) {
        AndroidView(
            factory = { context ->
                val webView = SandboxedHTMLReportWebView(context, scrolls)
                configureSandbox(webView, scrolls)
                webView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        coordinator.shouldOverrideUrlLoading(view, request)

                    override fun onPageFinished(view: WebView, url: String?) {
                        coordinator.handlePageFinished(view)
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        coordinator.handleReceivedError(request, error)
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean =
                        coordinator.handleRenderProcessGone(view)
                }
                webView.webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: android.os.Message?,
                    ): Boolean = false

                    override fun onPermissionRequest(request: PermissionRequest?) {
                        request?.deny()
                    }

                    override fun onGeolocationPermissionsShowPrompt(
                        origin: String?,
                        callback: GeolocationPermissions.Callback?,
                    ) {
                        callback?.invoke(origin, false, false)
                    }
                }
                webView.setDownloadListener { _, _, _, _, _ -> }
                coordinator.load(webView, html, theme, resetReload = webGeneration == 0)
                webView
            },
            update = { webView ->
                coordinator.applyTheme(webView, theme)
            },
            onRelease = { webView ->
                coordinator.release(webView)
            },
            modifier = modifier,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureSandbox(webView: WebView, scrolls: Boolean) {
    webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    webView.isVerticalScrollBarEnabled = scrolls
    webView.isHorizontalScrollBarEnabled = false
    webView.overScrollMode = View.OVER_SCROLL_NEVER
    webView.settings.apply {
        // iOS allows a report's own content scripts, but never the app's scripts.
        javaScriptEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        domStorageEnabled = false
        databaseEnabled = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        mediaPlaybackRequiresUserGesture = true
        loadsImagesAutomatically = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        builtInZoomControls = false
        displayZoomControls = false
        setGeolocationEnabled(false)
    }
    CookieManager.getInstance().apply {
        setAcceptCookie(false)
        setAcceptThirdPartyCookies(webView, false)
    }
}

private class SandboxedHTMLReportWebView(context: Context, private val scrolls: Boolean) : WebView(context) {
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Inline rows don't scroll: they measure the page once and show it at that height.
        if (!scrolls && event.actionMasked == MotionEvent.ACTION_MOVE) return true
        return super.onTouchEvent(event)
    }
}

private class HTMLReportWebViewCoordinator {
    var onMeasure: ((Float) -> Unit)? = null
    var onFailure: (() -> Unit)? = null
    var onAnchorTap: (() -> Unit)? = null
    var onOpenUrl: ((String) -> Unit)? = null
    var onReload: (() -> Unit)? = null

    private var appliedCss: String? = null
    private var hasLoaded = false
    private var didReload = false
    private var currentHtml: String? = null
    private var currentTheme: HTMLReportTheme? = null

    fun load(view: WebView, html: String, theme: HTMLReportTheme, resetReload: Boolean) {
        if (resetReload) didReload = false
        currentHtml = html
        currentTheme = theme
        hasLoaded = false
        appliedCss = theme.css
        view.alpha = 0f
        val document = HTMLReportDocument.bootstrap(html, theme.css)
        view.loadDataWithBaseURL(null, document, "text/html", "utf-8", null)
    }

    /** Restyles a live page in place. A later reload starts from the new theme too. */
    fun applyTheme(view: WebView, theme: HTMLReportTheme) {
        if (theme.css == appliedCss) return
        appliedCss = theme.css
        currentTheme = theme
        if (hasLoaded) {
            view.evaluateJavascript(HTMLReportDocument.themeUpdateScript(theme.css), null)
        }
    }

    fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        return when (
            val decision = HTMLReportNavigation.decision(
                url = request.url?.toString(),
                isMainFrame = request.isForMainFrame,
                isLinkTap = request.hasGesture(),
                hasLoaded = hasLoaded,
            )
        ) {
            HTMLReportNavigationDecision.Allow -> false
            HTMLReportNavigationDecision.Cancel -> true
            is HTMLReportNavigationDecision.Anchor -> {
                val onAnchorTap = onAnchorTap
                if (onAnchorTap != null) {
                    onAnchorTap()
                } else {
                    view.evaluateJavascript(HTMLReportDocument.anchorScrollScript(decision.anchor), null)
                }
                true
            }
            is HTMLReportNavigationDecision.Open -> {
                onOpenUrl?.invoke(decision.url)
                true
            }
        }
    }

    fun handlePageFinished(view: WebView) {
        hasLoaded = true
        val onMeasure = onMeasure ?: run {
            view.alpha = 1f
            return
        }
        view.postOnAnimation {
            view.postOnAnimation {
                view.evaluateJavascript(HTMLReportDocument.MEASURE_SCRIPT) { raw ->
                    val height = raw?.trim()?.trim('"')?.toFloatOrNull() ?: 0f
                    view.alpha = 1f
                    onMeasure(height)
                }
            }
        }
    }

    fun handleReceivedError(request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame || hasLoaded) return
        if (error.errorCode == WebViewClient.ERROR_UNKNOWN) return
        onFailure?.invoke()
    }

    fun handleRenderProcessGone(view: WebView): Boolean {
        if (didReload) {
            onFailure?.invoke()
            return true
        }
        didReload = true
        val reload = onReload
        if (reload != null) {
            // Android can't reuse a WebView after its render process exits; the composable
            // builds a fresh one at the same page, as iOS reloads its WKWebView once.
            reload()
        } else {
            val html = currentHtml
            val theme = currentTheme
            if (html != null && theme != null) {
                view.alpha = 0f
                load(view, html, theme, resetReload = false)
            } else {
                onFailure?.invoke()
            }
        }
        return true
    }

    fun release(view: WebView) {
        view.stopLoading()
        view.webViewClient = WebViewClient()
        view.webChromeClient = WebChromeClient()
        view.destroy()
    }
}

/**
 * A settled Hermes reply's HTML report, rendered in place (#1623): a filename strip with
 * download and expand, then the page itself, flush with the transcript's text.
 *
 * The page's height is measured once and locked, up to about three screens, and a taller page
 * fades out at the cap; expand opens it whole. A report over [HTMLReport.inlineByteLimit]
 * shows [fileCard] instead.
 */
@Composable
internal fun TranscriptHTMLReportView(
    reference: TranscriptMediaReference,
    cacheNamespace: String,
    loader: TranscriptHTMLReportLoader,
    isStreaming: Boolean,
    loadMediaData: suspend (TranscriptMediaReference) -> ByteArray?,
    onExpand: () -> Unit,
    fileCard: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val theme = rememberHTMLReportTheme()
    val uriHandler = LocalUriHandler.current

    val model = remember(reference.id) { TranscriptHTMLReportModel() }
    var phase by remember(reference.id) { mutableStateOf(model.phase) }
    var loadedData by remember(reference.id) { mutableStateOf<ByteArray?>(null) }
    var htmlText by remember(reference.id) { mutableStateOf<String?>(null) }
    var contentTag by remember(reference.id) { mutableStateOf<String?>(null) }
    var attempt by remember(reference.id) { mutableIntStateOf(0) }
    var width by remember(reference.id) { mutableIntStateOf(0) }
    var measurement by remember(reference.id) { mutableStateOf<HTMLReportMeasurement?>(null) }
    var isPainted by remember(reference.id) { mutableStateOf(false) }

    fun syncModel() {
        phase = model.phase
        loadedData = model.data
        htmlText = model.html
        contentTag = model.contentTag
        attempt = model.attempt
    }

    val cacheKey = HTMLReportCache.key(
        namespace = cacheNamespace,
        reference = reference,
        width = width,
        fontFamily = HTMLReportTheme.SYSTEM_FONT_STACK,
        textScale = density.fontScale,
    )
    val heightCap = (configuration.screenHeightDp * 3).toFloat()
    val pageHeight = measurement?.height ?: PLACEHOLDER_HEIGHT

    LaunchedEffect(reference.id, attempt, loader.loadKey) {
        if (model.phase != TranscriptHTMLReportModel.Phase.Ready) {
            phase = TranscriptHTMLReportModel.Phase.Loading
        }
        model.load(reference, loader)
        syncModel()
    }
    LaunchedEffect(cacheKey) {
        isPainted = false
        // Until the page measures under the new key, it keeps the height it had, so the
        // transcript doesn't shift.
        measurement = HTMLReportCache.measurement(cacheKey) ?: measurement
    }

    fun lockHeight(contentHeight: Float) {
        val contentKey = "$cacheKey|${contentTag.orEmpty()}"
        val locked = HTMLReportCache.measurement(contentKey)
        if (locked != null) {
            HTMLReportCache.store(locked, cacheKey)
            measurement = locked
        } else {
            val next = HTMLReportMeasurement(
                height = minOf(max(contentHeight, MIN_PAGE_HEIGHT), heightCap),
                isClipped = contentHeight > heightCap,
            )
            HTMLReportCache.store(next, contentKey)
            HTMLReportCache.store(next, cacheKey)
            measurement = next
        }
        isPainted = true
    }

    if (phase == TranscriptHTMLReportModel.Phase.Oversized) {
        fileCard()
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size -> width = (size.width / density.density).roundToInt() },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "▤",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    reference.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                loadedData?.let { bytes ->
                    Text(
                        Formatter.formatShortFileSize(context, bytes.size.toLong()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TranscriptMediaDownloadButton(
                reference = reference,
                loadMediaData = loadMediaData,
                initialData = loadedData,
                enabled = loadedData != null,
                label = localizedStringFormat("Download %@", reference.displayName),
                modifier = Modifier.size(38.dp),
            )
            HermexIconButton(
                label = localizedStringFormat("Expand %@", reference.displayName),
                symbol = "⤢",
                onClick = onExpand,
                modifier = Modifier.size(38.dp),
            )
        }

        when (phase) {
            TranscriptHTMLReportModel.Phase.Failed -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "!",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        localizedString("Couldn't display this report."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        isPainted = false
                        model.retry()
                        syncModel()
                    }) {
                        Text(localizedString("Retry"))
                    }
                }
            }
            else -> {
                val fadeStart = max(0f, 1f - FADE_HEIGHT / pageHeight)
                val pageModifier = if (measurement?.isClipped == true) {
                    Modifier.drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Black,
                                fadeStart to Color.Black,
                                1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(pageHeight.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .then(pageModifier),
                ) {
                    if (!isPainted) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), RoundedCornerShape(8.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (phase == TranscriptHTMLReportModel.Phase.Loading || phase == TranscriptHTMLReportModel.Phase.Ready) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(22.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    val html = htmlText
                    if (phase == TranscriptHTMLReportModel.Phase.Ready && html != null && width > 0) {
                        key(cacheKey, html.hashCode()) {
                            HTMLReportWebView(
                                html = html,
                                theme = theme,
                                scrolls = false,
                                onMeasure = { contentHeight -> lockHeight(contentHeight) },
                                onFailure = {
                                    model.renderFailed()
                                    syncModel()
                                },
                                onAnchorTap = onExpand,
                                onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A report in its full-height sheet: it scrolls, follows the app's theme, and routes its links. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranscriptHTMLReportSheet(
    reference: TranscriptMediaReference,
    loader: TranscriptHTMLReportLoader,
    onDismiss: () -> Unit,
) {
    val theme = rememberHTMLReportTheme()
    val uriHandler = LocalUriHandler.current
    val model = remember(reference.id) { TranscriptHTMLReportModel() }
    var phase by remember(reference.id) { mutableStateOf(model.phase) }
    var htmlText by remember(reference.id) { mutableStateOf<String?>(null) }
    var attempt by remember(reference.id) { mutableIntStateOf(0) }
    var didFail by remember(reference.id) { mutableStateOf(false) }

    fun syncModel() {
        phase = model.phase
        htmlText = model.html
        attempt = model.attempt
    }

    LaunchedEffect(reference.id, attempt, loader.loadKey) {
        if (model.phase != TranscriptHTMLReportModel.Phase.Ready) {
            phase = TranscriptHTMLReportModel.Phase.Loading
        }
        model.load(reference, loader)
        syncModel()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = shape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 8.dp),
            ) {
                Text(
                    reference.displayName,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 56.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Text(localizedString("Done"))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                val html = htmlText
                when {
                    phase == TranscriptHTMLReportModel.Phase.Ready && html != null && !didFail -> {
                        HTMLReportWebView(
                            html = html,
                            theme = theme,
                            scrolls = true,
                            onFailure = { didFail = true },
                            onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    phase == TranscriptHTMLReportModel.Phase.Loading ||
                        phase == TranscriptHTMLReportModel.Phase.Waiting -> {
                        Text(
                            localizedString("Loading file..."),
                            modifier = Modifier.align(Alignment.Center),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "!",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                localizedString("Couldn't Display This Report"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = {
                                didFail = false
                                model.retry()
                                syncModel()
                            }) {
                                Text(localizedString("Retry"))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A report page in the report sheet's sandbox: it scrolls, follows the app's theme, and routes its links. */
@Composable
internal fun HTMLReportSheetPage(
    html: String?,
    modifier: Modifier = Modifier,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val theme = rememberHTMLReportTheme()
    val uriHandler = LocalUriHandler.current
    var didFail by remember(html) { mutableStateOf(false) }
    val openUrl: (String) -> Unit = { url ->
        if (onOpenUrl != null) onOpenUrl(url) else runCatching { uriHandler.openUri(url) }
    }
    if (html == null || didFail) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                localizedString("Couldn't Display This Report"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        HTMLReportWebView(
            html = html,
            theme = theme,
            scrolls = true,
            onFailure = { didFail = true },
            onOpenUrl = openUrl,
            modifier = modifier.fillMaxSize(),
        )
    }
}

/** The report sheet's frame for a drawable code fence (iOS `DrawableFenceViewButton` sheet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DrawableFenceSheet(
    fence: DrawableFence,
    source: String,
    onDismiss: () -> Unit,
) {
    val page = remember(fence, source) { fence.page(source) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = when (fence) {
        DrawableFence.Html -> localizedString("HTML")
    }
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        shape = shape,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 8.dp),
            ) {
                Text(
                    title,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 56.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Text(localizedString("Done"))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                HTMLReportSheetPage(html = page, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
internal fun rememberHTMLReportTheme(): HTMLReportTheme {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val fontScale = LocalDensity.current.fontScale
    val bodySize = 16f * fontScale
    return remember(colors, isDark, bodySize) {
        HTMLReportTheme(
            palette = HTMLReportPalette(
                background = colors.background.toArgb().toLong() and 0xFFFFFFFFL,
                foreground = colors.onBackground.toArgb().toLong() and 0xFFFFFFFFL,
                card = colors.surface.toArgb().toLong() and 0xFFFFFFFFL,
                muted = colors.surfaceVariant.toArgb().toLong() and 0xFFFFFFFFL,
                mutedForeground = colors.onSurfaceVariant.toArgb().toLong() and 0xFFFFFFFFL,
                border = colors.outlineVariant.toArgb().toLong() and 0xFFFFFFFFL,
                primary = colors.primary.toArgb().toLong() and 0xFFFFFFFFL,
                onPrimary = colors.onPrimary.toArgb().toLong() and 0xFFFFFFFFL,
            ),
            isDark = isDark,
            fontFamily = HTMLReportTheme.SYSTEM_FONT_STACK,
            bodySizePx = bodySize,
        )
    }
}

private const val PLACEHOLDER_HEIGHT = 180f
private const val FADE_HEIGHT = 56f
private const val MIN_PAGE_HEIGHT = 24f
