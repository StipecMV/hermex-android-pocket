package com.uzairansar.hermex.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.uzairansar.hermex.core.model.TranscriptMediaKind
import com.uzairansar.hermex.core.model.TranscriptMediaReference
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat
import com.uzairansar.hermex.ui.theme.HermexIconButton
import com.uzairansar.hermex.ui.theme.HermexPillButton
import java.io.File
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * iOS `ImageLightboxPager.swift` (v2.2.0, `df6bca1f` #1518): a horizontal pager around the
 * transcript's image lightbox pages. Each page keeps its own loader, retry, and zoom;
 * paging stops while the selected image is zoomed, and the chrome (title, "2 of 4" counter,
 * Done, actions, path) hides together on a single tap. A gallery of one renders without the
 * pager, exactly as before galleries.
 */
@Composable
internal fun TranscriptImageLightboxPager(
    gallery: ImageLightboxGallery,
    loadMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val items = gallery.items
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize().background(Color.Black))
            return@Dialog
        }

        val pagerState = rememberPagerState(
            initialPage = gallery.startIndex,
            pageCount = { items.size },
        )
        var zoomedIds by remember(gallery.startId) { mutableStateOf<Set<String>>(emptySet()) }
        var showsChrome by remember(gallery.startId) { mutableStateOf(true) }
        val selectedIndex = pagerState.currentPage.coerceIn(0, items.lastIndex)

        LaunchedEffect(pagerState, items) {
            snapshotFlow { pagerState.currentPage }.collect { page ->
                val index = page.coerceIn(0, items.lastIndex)
                zoomedIds = ImageLightboxPagerPolicy.prunedZoomedIds(zoomedIds, items, index)
            }
        }
        LaunchedEffect(selectedIndex) {
            zoomedIds = ImageLightboxPagerPolicy.prunedZoomedIds(zoomedIds, items, selectedIndex)
        }

        val pageContent: @Composable (Int) -> Unit = { index ->
            val item = items[index]
            if (ImageLightboxAdmission.admits(index = index, selectedIndex = selectedIndex)) {
                TranscriptImageLightboxPage(
                    item = item,
                    position = if (items.size > 1) (index + 1) to items.size else null,
                    showsChrome = showsChrome,
                    onToggleChrome = { showsChrome = !showsChrome },
                    onZoomChange = { zoomed ->
                        zoomedIds = if (zoomed) zoomedIds + item.id else zoomedIds - item.id
                    },
                    loadMediaImage = loadMediaImage,
                    onDismiss = onDismiss,
                )
            } else {
                // Outside the ±1 window the page becomes plain black, dropping its host and
                // its loaded image; coming back builds a fresh host that loads again.
                Box(Modifier.fillMaxSize().background(Color.Black))
            }
        }

        if (items.size == 1) {
            pageContent(0)
        } else {
            val selectedZoomed = items[selectedIndex].id in zoomedIds
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().background(Color.Black),
                userScrollEnabled = !selectedZoomed,
                beyondViewportPageCount = 1,
            ) { page ->
                pageContent(page)
            }
        }
    }
}

private sealed interface TranscriptImageLightboxLoad {
    data object Loading : TranscriptImageLightboxLoad
    data class Loaded(
        val bitmap: Bitmap,
        val bytes: ByteArray,
        val detail: String?,
    ) : TranscriptImageLightboxLoad
    data object LoadFailed : TranscriptImageLightboxLoad
    data object DecodeFailed : TranscriptImageLightboxLoad
}

@Composable
private fun TranscriptImageLightboxPage(
    item: TranscriptMediaReference,
    position: Pair<Int, Int>?,
    showsChrome: Boolean,
    onToggleChrome: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    loadMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reloadToken by remember(item.id) { mutableIntStateOf(0) }
    var state by remember(item.id) { mutableStateOf<TranscriptImageLightboxLoad>(TranscriptImageLightboxLoad.Loading) }
    var isSaving by remember(item.id) { mutableStateOf(false) }
    var isPreparingShare by remember(item.id) { mutableStateOf(false) }
    var shareFiles by remember(item.id) { mutableStateOf<List<File>>(emptyList()) }
    var saveMessage by remember(item.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.id, reloadToken) {
        state = TranscriptImageLightboxLoad.Loading
        val bytes = loadMediaImage(item)
        state = if (bytes == null) {
            TranscriptImageLightboxLoad.LoadFailed
        } else {
            val bitmap = withContext(Dispatchers.IO) {
                decodeSampledBitmap(bytes, maxDimension = 4_096, maxPixels = 8_000_000L)
            }
            if (bitmap == null) {
                TranscriptImageLightboxLoad.DecodeFailed
            } else {
                TranscriptImageLightboxLoad.Loaded(
                    bitmap = bitmap,
                    bytes = bytes,
                    detail = Formatter.formatShortFileSize(context, bytes.size.toLong()),
                )
            }
        }
    }

    val latestShareFiles by rememberUpdatedState(shareFiles)
    DisposableEffect(item.id) {
        onDispose { latestShareFiles.forEach { file -> file.delete() } }
    }

    val loaded = state as? TranscriptImageLightboxLoad.Loaded
    val loadedBytes = loaded?.bytes
    val shareFailedMessage = localizedString("Media Action Failed")
    val saveFailedMessage = localizedString("Could not load media.")
    val permissionDeniedMessage = localizedString("Could not save the attachment on this device.")

    val shareMedia: () -> Unit = {
        val bytes = loadedBytes
        if (bytes == null) {
            saveMessage = shareFailedMessage
        } else {
            scope.launch {
                isPreparingShare = true
                try {
                    shareTranscriptMedia(context, item, bytes, TranscriptMediaKind.Image)
                        .onSuccess { file -> shareFiles = shareFiles + file }
                        .onFailure { saveMessage = shareFailedMessage }
                } finally {
                    isPreparingShare = false
                }
            }
        }
    }
    val saveMedia: () -> Unit = {
        val bytes = loadedBytes
        if (bytes == null) {
            saveMessage = saveFailedMessage
        } else {
            scope.launch {
                isSaving = true
                try {
                    saveMessage = withContext(Dispatchers.IO) {
                        saveTranscriptMediaImageToGallery(context, item, bytes)
                    }
                } finally {
                    isSaving = false
                }
            }
        }
    }
    val legacyStoragePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) saveMedia() else saveMessage = permissionDeniedMessage
    }

    val positionText = position?.let { (index, count) ->
        localizedStringFormat("%lld of %lld", index, count)
    }
    // The page reports its own zoom to the pager; the local copy hides the chrome as soon
    // as the image is zoomed.
    var localZoomed by remember(item.id) { mutableStateOf(false) }
    val chromeIsVisible = loaded != null && showsChrome && !localZoomed

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        when (val current = state) {
            TranscriptImageLightboxLoad.Loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                    Text(
                        text = localizedString("Loading media..."),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.6f),
                    )
                }
            }
            TranscriptImageLightboxLoad.LoadFailed -> {
                LightboxFailure(
                    message = localizedString("Could not load media."),
                    onRetry = { reloadToken += 1 },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            TranscriptImageLightboxLoad.DecodeFailed -> {
                LightboxFailure(
                    message = localizedString("Could not decode this image."),
                    onRetry = { reloadToken += 1 },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is TranscriptImageLightboxLoad.Loaded -> {
                val imageLabel = positionText?.let { "${item.displayName}, $it" } ?: item.displayName
                ZoomableLightboxImage(
                    bitmap = current.bitmap,
                    contentDescription = imageLabel,
                    stateDescription = positionText,
                    onSingleTap = onToggleChrome,
                    onZoomChange = { zoomed ->
                        localZoomed = zoomed
                        onZoomChange(zoomed)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (chromeIsVisible) {
            LightboxChrome(
                item = item,
                detail = loaded.detail,
                positionText = positionText,
                loadedBytes = loadedBytes,
                loadMediaImage = loadMediaImage,
                isPreparingShare = isPreparingShare,
                isSaving = isSaving,
                onDismiss = onDismiss,
                onShare = shareMedia,
                onSave = {
                    if (
                        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        saveMedia()
                    }
                },
            )
        }

        saveMessage?.let { message ->
            Text(
                text = message,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 96.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LightboxChrome(
    item: TranscriptMediaReference,
    detail: String?,
    positionText: String?,
    loadedBytes: ByteArray?,
    loadMediaImage: suspend (TranscriptMediaReference) -> ByteArray?,
    isPreparingShare: Boolean,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 132.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                    if (positionText != null) {
                        Text(
                            text = positionText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.6f),
                            maxLines = 1,
                        )
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HermexIconButton(
                        label = localizedString("Done"),
                        symbol = "×",
                        onClick = onDismiss,
                        tonalContainerColor = Color.White.copy(alpha = 0.16f),
                        tonalContentColor = Color.White,
                    )
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (loadedBytes != null) {
                        TranscriptMediaDownloadButton(
                            reference = item,
                            initialData = loadedBytes,
                            loadMediaData = loadMediaImage,
                            modifier = Modifier,
                        )
                        HermexIconButton(
                            label = localizedStringFormat("Share %@", item.displayName),
                            symbol = "↑",
                            onClick = onShare,
                            enabled = !isPreparingShare,
                            tonalContainerColor = Color.White.copy(alpha = 0.16f),
                            tonalContentColor = Color.White,
                        )
                        HermexIconButton(
                            label = localizedString("Save media to Photos"),
                            symbol = "✓",
                            onClick = onSave,
                            enabled = !isSaving,
                            tonalContainerColor = Color.White.copy(alpha = 0.16f),
                            tonalContentColor = Color.White,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0f), Color.Black.copy(alpha = 0.7f)),
                    ),
                )
                .navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.rawReference,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = Color.White.copy(alpha = 0.75f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.5f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LightboxFailure(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "!",
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White.copy(alpha = 0.6f),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.85f),
            textAlign = TextAlign.Center,
        )
        HermexPillButton(
            label = localizedString("Try Again"),
            onClick = onRetry,
            outlinedContainerColor = Color.White.copy(alpha = 0.12f),
            outlinedContentColor = Color.White,
        )
    }
}

@Composable
private fun ZoomableLightboxImage(
    bitmap: Bitmap,
    contentDescription: String,
    stateDescription: String?,
    onSingleTap: () -> Unit,
    onZoomChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var scale by remember(bitmap) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var viewport by remember(bitmap) { mutableStateOf(IntSize.Zero) }
    val zoomed = scale > ZOOMED_SCALE

    LaunchedEffect(zoomed) { onZoomChange(zoomed) }

    Box(
        modifier = modifier
            .onSizeChanged { viewport = it }
            .semantics {
                this.contentDescription = contentDescription
                if (stateDescription != null) this.stateDescription = stateDescription
            }
            .pointerInput(bitmap) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = {
                        if (scale > ZOOMED_SCALE) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = min(maximumZoomScale(bitmap, viewport), DOUBLE_TAP_SCALE)
                            offset = Offset.Zero
                        }
                    },
                )
            }
            .pointerInput(bitmap, viewport) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            val maxScale = maximumZoomScale(bitmap, viewport)
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, maxScale)
                            scale = newScale
                            offset = clampZoomOffset(
                                offset = offset + panChange,
                                scale = newScale,
                                viewport = viewport,
                            )
                            event.changes.forEach { it.consume() }
                        } else if (pressed.size == 1 && scale > ZOOMED_SCALE) {
                            val change = pressed.first()
                            val delta = change.position - change.previousPosition
                            offset = clampZoomOffset(
                                offset = offset + delta,
                                scale = scale,
                                viewport = viewport,
                            )
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}

private const val ZOOMED_SCALE = 1.01f
private const val DOUBLE_TAP_SCALE = 2.5f

private fun maximumZoomScale(bitmap: Bitmap, viewport: IntSize): Float {
    if (viewport.width <= 0 || viewport.height <= 0 || bitmap.width <= 0 || bitmap.height <= 0) return 3f
    val fit = min(
        viewport.width / bitmap.width.toFloat(),
        viewport.height / bitmap.height.toFloat(),
    )
    val fittedWidth = bitmap.width * fit
    if (fittedWidth <= 0f) return 3f
    return (bitmap.width / fittedWidth).coerceIn(3f, 8f)
}

private fun clampZoomOffset(offset: Offset, scale: Float, viewport: IntSize): Offset {
    if (scale <= 1f || viewport.width <= 0 || viewport.height <= 0) return Offset.Zero
    val maxX = viewport.width * (scale - 1f) / 2f
    val maxY = viewport.height * (scale - 1f) / 2f
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY),
    )
}
