package com.uzairansar.hermex.ui.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.uzairansar.hermex.R
import com.uzairansar.hermex.ui.localization.localizedString
import java.io.File
import kotlin.math.roundToInt

internal enum class CameraFacing { Back, Front }

internal enum class CameraFlashMode {
    Auto,
    On,
    Off,
}

internal data class CameraDescriptor(
    val id: String,
    val facing: CameraFacing,
    val logicalMultiCamera: Boolean,
    val hasFlash: Boolean,
    val minimumFocusDistance: Float,
)

internal data class CameraZoomBounds(val minimum: Float, val maximum: Float)

/**
 * Lens, zoom, flash and rotation rules for the attachment camera (iOS
 * `HermexAttachmentCameraController`, #1897). The back camera prefers the virtual multi-lens
 * device so close focus can hand off to the ultra-wide lens, zoom stays within the lens range,
 * and a flip never carries the other camera's zoom over.
 */
internal object CameraCapturePolicy {
    const val MAXIMUM_ZOOM_OVER_WIDE_ANGLE = 10f

    fun nextFlashMode(mode: CameraFlashMode): CameraFlashMode = when (mode) {
        CameraFlashMode.Auto -> CameraFlashMode.On
        CameraFlashMode.On -> CameraFlashMode.Off
        CameraFlashMode.Off -> CameraFlashMode.Auto
    }

    fun toggledFacing(facing: CameraFacing): CameraFacing = when (facing) {
        CameraFacing.Back -> CameraFacing.Front
        CameraFacing.Front -> CameraFacing.Back
    }

    fun zoomBounds(minimumZoom: Float, maximumZoom: Float): CameraZoomBounds {
        val minimum = minimumZoom.takeIf { it.isFinite() && it > 0f } ?: 1f
        val ceiling = maximumZoom.takeIf { it.isFinite() && it > 0f } ?: minimum
        val wideFraming = maxOf(1f, minimum)
        return CameraZoomBounds(
            minimum = minimum,
            maximum = maxOf(minimum, minOf(ceiling, wideFraming * MAXIMUM_ZOOM_OVER_WIDE_ANGLE)),
        )
    }

    fun initialZoom(bounds: CameraZoomBounds): Float = 1f.coerceIn(bounds.minimum, bounds.maximum)

    fun clampZoom(zoom: Float, bounds: CameraZoomBounds): Float =
        if (!zoom.isFinite()) bounds.minimum else zoom.coerceIn(bounds.minimum, bounds.maximum)

    fun zoomForPinch(startZoom: Float, magnification: Float, bounds: CameraZoomBounds): Float {
        if (!magnification.isFinite() || magnification <= 0f) return clampZoom(startZoom, bounds)
        return clampZoom(startZoom * magnification, bounds)
    }

    fun selectCamera(descriptors: List<CameraDescriptor>, facing: CameraFacing): CameraDescriptor? {
        val matching = descriptors.filter { it.facing == facing }
        val pool = if (matching.isNotEmpty()) {
            matching
        } else if (facing == CameraFacing.Back) {
            descriptors
        } else {
            return null
        }
        return pool.maxWithOrNull(
            compareBy<CameraDescriptor> { it.logicalMultiCamera }
                .thenBy { it.minimumFocusDistance }
                .thenBy { it.hasFlash },
        )
    }

    fun captureRotation(sensorOrientation: Int, displayRotationQuadrant: Int, facing: CameraFacing): Int {
        val displayDegrees = (displayRotationQuadrant.coerceIn(0, 3)) * 90
        val raw = if (facing == CameraFacing.Back) {
            sensorOrientation + displayDegrees
        } else {
            sensorOrientation - displayDegrees
        }
        return ((raw % 360) + 360) % 360
    }
}

internal enum class CameraStatus {
    Idle,
    Configuring,
    Ready,
    Capturing,
    Unavailable,
    Failed,
}

internal data class CameraUiState(
    val status: CameraStatus = CameraStatus.Idle,
    val facing: CameraFacing = CameraFacing.Back,
    val flashMode: CameraFlashMode = CameraFlashMode.Auto,
    val supportsFlash: Boolean = false,
    val zoomRatio: Float = 1f,
    val zoomBounds: CameraZoomBounds = CameraZoomBounds(1f, 10f),
    val errorMessage: String? = null,
)

internal class HermexCameraController(private val context: Context) {
    var state by mutableStateOf(CameraUiState())
        private set

    var onCaptured: ((File) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var manager: CameraManager? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var characteristics: CameraCharacteristics? = null
    private var activeArray: Rect = Rect(0, 0, 1, 1)
    private var sensorOrientation = 0
    private var displayRotationQuadrant = 0
    private var useZoomRatio = false
    private var supportsFlash = false
    private var running = false

    @Volatile
    private var surfaceTexture: SurfaceTexture? = null

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            device = camera
            startPreviewSession()
        }

        override fun onDisconnected(camera: CameraDevice) {
            closeCamera()
            publish { it.copy(status = CameraStatus.Unavailable, errorMessage = null) }
        }

        override fun onError(camera: CameraDevice, error: Int) {
            closeCamera()
            publish { it.copy(status = CameraStatus.Failed, errorMessage = "Camera unavailable") }
        }
    }

    private val sessionCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(configured: CameraCaptureSession) {
            session = configured
            val request = buildPreviewRequest()
            if (request == null) {
                publish { it.copy(status = CameraStatus.Failed) }
                return
            }
            runCatching {
                configured.setRepeatingRequest(request, null, handler)
            }.onFailure {
                publish { it.copy(status = CameraStatus.Failed) }
                return
            }
            publish { it.copy(status = CameraStatus.Ready, errorMessage = null) }
        }

        override fun onConfigureFailed(configured: CameraCaptureSession) {
            publish { it.copy(status = CameraStatus.Failed) }
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: android.hardware.camera2.CaptureFailure,
        ) {
            publish {
                it.copy(
                    status = CameraStatus.Ready,
                    errorMessage = "Photo capture failed. Try again.",
                )
            }
        }
    }

    fun start() {
        if (running) return
        running = true
        val thread = HandlerThread("hermex-attachment-camera").also { it.start() }
        this.thread = thread
        val background = Handler(thread.looper)
        handler = background
        manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        publish { it.copy(status = CameraStatus.Configuring, errorMessage = null) }
        background.post { openCamera(state.facing) }
    }

    fun stop() {
        if (!running && handler == null) return
        running = false
        val background = handler
        val stoppedThread = thread
        handler = null
        thread = null
        background?.post {
            closeCamera()
            stoppedThread?.quitSafely()
        }
        publish { it.copy(status = CameraStatus.Idle, errorMessage = null) }
    }

    fun setPreviewSurface(texture: SurfaceTexture?) {
        surfaceTexture = texture
        val background = handler
        if (texture == null) {
            background?.post {
                session?.close()
                session = null
                previewSurface?.release()
                previewSurface = null
            }
            return
        }
        background?.post {
            if (device != null && session == null) startPreviewSession()
        }
    }

    fun setDisplayRotation(rotationQuadrant: Int) {
        displayRotationQuadrant = rotationQuadrant
    }

    fun previewAspectRatio(): Float? {
        val reader = imageReader ?: return null
        val size = reader.width.takeIf { it > 0 } ?: return null
        return size.toFloat() / reader.height.toFloat()
    }

    fun cycleFlashMode() {
        publish { it.copy(flashMode = CameraCapturePolicy.nextFlashMode(it.flashMode)) }
    }

    fun flipCamera() {
        if (state.status == CameraStatus.Configuring || state.status == CameraStatus.Capturing) return
        val nextFacing = CameraCapturePolicy.toggledFacing(state.facing)
        publish {
            it.copy(
                facing = nextFacing,
                status = CameraStatus.Configuring,
                zoomRatio = CameraCapturePolicy.initialZoom(it.zoomBounds),
                errorMessage = null,
            )
        }
        val background = handler ?: return
        background.post {
            closeCamera()
            openCamera(nextFacing)
        }
    }

    fun zoomByPinch(magnification: Float) {
        val current = state
        if (current.status != CameraStatus.Ready && current.status != CameraStatus.Capturing) return
        val next = CameraCapturePolicy.zoomForPinch(
            startZoom = current.zoomRatio,
            magnification = magnification,
            bounds = current.zoomBounds,
        )
        if (next == current.zoomRatio) return
        publish { it.copy(zoomRatio = next) }
        val background = handler ?: return
        background.post {
            val request = buildPreviewRequest()
            val activeSession = session
            if (request != null && activeSession != null) {
                runCatching { activeSession.setRepeatingRequest(request, null, background) }
            }
        }
    }

    fun takePhoto() {
        if (state.status != CameraStatus.Ready) return
        val activeDevice = device ?: return
        val activeSession = session ?: return
        val reader = imageReader ?: return
        val flashMode = state.flashMode
        val facing = state.facing
        val zoom = state.zoomRatio
        publish { it.copy(status = CameraStatus.Capturing, errorMessage = null) }
        val background = handler ?: return
        background.post {
            try {
                val builder = activeDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                builder.addTarget(reader.surface)
                builder.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                )
                val aeMode = when {
                    !supportsFlash -> CaptureRequest.CONTROL_AE_MODE_ON
                    flashMode == CameraFlashMode.Auto -> CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                    flashMode == CameraFlashMode.On -> CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                    else -> CaptureRequest.CONTROL_AE_MODE_ON
                }
                builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
                builder.set(
                    CaptureRequest.JPEG_ORIENTATION,
                    CameraCapturePolicy.captureRotation(sensorOrientation, displayRotationQuadrant, facing),
                )
                applyZoom(builder, zoom)
                activeSession.capture(builder.build(), captureCallback, background)
            } catch (_: Throwable) {
                publish {
                    it.copy(
                        status = CameraStatus.Ready,
                        errorMessage = "Photo capture failed. Try again.",
                    )
                }
            }
        }
    }

    private fun openCamera(facing: CameraFacing) {
        val cameraManager = manager ?: run {
            publish { it.copy(status = CameraStatus.Unavailable) }
            return
        }
        val descriptors = runCatching {
            cameraManager.cameraIdList.mapNotNull { id ->
                runCatching {
                    val chars = cameraManager.getCameraCharacteristics(id)
                    CameraDescriptor(
                        id = id,
                        facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                            CameraCharacteristics.LENS_FACING_FRONT -> CameraFacing.Front
                            else -> CameraFacing.Back
                        },
                        logicalMultiCamera = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                            chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                                ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true,
                        hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                        minimumFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
        val selected = CameraCapturePolicy.selectCamera(descriptors, facing)
        if (selected == null) {
            publish { it.copy(status = CameraStatus.Unavailable) }
            return
        }
        val chars = runCatching { cameraManager.getCameraCharacteristics(selected.id) }.getOrNull()
        if (chars == null) {
            publish { it.copy(status = CameraStatus.Unavailable) }
            return
        }
        characteristics = chars
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: Rect(0, 0, 1, 1)
        val flashAvailable = selected.hasFlash &&
            chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
                ?.any {
                    it == CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH ||
                        it == CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                } == true
        supportsFlash = flashAvailable
        val zoomBounds = zoomBoundsFor(chars)
        useZoomRatio = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null
        publish {
            it.copy(
                facing = selected.facing,
                supportsFlash = flashAvailable,
                flashMode = if (flashAvailable) it.flashMode else CameraFlashMode.Off,
                zoomBounds = zoomBounds,
                zoomRatio = CameraCapturePolicy.initialZoom(zoomBounds),
                status = CameraStatus.Configuring,
            )
        }
        try {
            @Suppress("MissingPermission")
            cameraManager.openCamera(selected.id, deviceCallback, handler)
        } catch (_: Throwable) {
            publish { it.copy(status = CameraStatus.Unavailable) }
        }
    }

    private fun zoomBoundsFor(chars: CameraCharacteristics): CameraZoomBounds {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val range = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (range != null) {
                return CameraCapturePolicy.zoomBounds(range.lower, range.upper)
            }
        }
        val maxDigital = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        return CameraCapturePolicy.zoomBounds(1f, maxDigital)
    }

    private fun startPreviewSession() {
        val activeDevice = device ?: return
        val texture = surfaceTexture ?: return
        val chars = characteristics ?: return
        val background = handler ?: return
        val reader = imageReader ?: createImageReader(chars).also { imageReader = it } ?: return
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSize = choosePreviewSize(map)
        runCatching { texture.setDefaultBufferSize(previewSize.width, previewSize.height) }
        previewSurface?.release()
        val surface = Surface(texture)
        previewSurface = surface
        session?.close()
        session = null
        try {
            activeDevice.createCaptureSession(
                listOf(surface, reader.surface),
                sessionCallback,
                background,
            )
        } catch (_: Throwable) {
            publish { it.copy(status = CameraStatus.Failed) }
        }
    }

    private fun createImageReader(chars: CameraCharacteristics): ImageReader? {
        val background = handler ?: return null
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(android.graphics.ImageFormat.JPEG).orEmpty().toList()
        val size = sizes
            .filter { it.width > 0 && it.height > 0 }
            .sortedByDescending { it.width.toLong() * it.height.toLong() }
            .firstOrNull { it.width.toLong() * it.height.toLong() <= 12_000_000L }
            ?: sizes.firstOrNull()
            ?: Size(1280, 720)
        return runCatching {
            ImageReader.newInstance(size.width, size.height, android.graphics.ImageFormat.JPEG, 2).also { reader ->
                reader.setOnImageAvailableListener({ source ->
                    val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                    val bytes = try {
                        val buffer = image.planes[0].buffer
                        ByteArray(buffer.remaining()).also { buffer.get(it) }
                    } finally {
                        image.close()
                    }
                    if (bytes.isEmpty()) {
                        publish {
                            it.copy(
                                status = CameraStatus.Ready,
                                errorMessage = "Photo capture failed. Try again.",
                            )
                        }
                        return@setOnImageAvailableListener
                    }
                    val file = runCatching {
                        val directory = File(context.cacheDir, "camera").apply { mkdirs() }
                        File.createTempFile("hermex-camera-", ".jpg", directory).also { target ->
                            target.writeBytes(bytes)
                        }
                    }.getOrNull()
                    if (file == null) {
                        publish {
                            it.copy(
                                status = CameraStatus.Ready,
                                errorMessage = "Photo capture failed. Try again.",
                            )
                        }
                    } else {
                        publish { it.copy(status = CameraStatus.Ready) }
                        mainHandler.post { onCaptured?.invoke(file) }
                    }
                }, background)
            }
        }.getOrNull()
    }

    private fun choosePreviewSize(map: StreamConfigurationMap?): Size {
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty().toList()
        return sizes
            .filter { it.width > 0 && it.height > 0 }
            .sortedBy { kotlin.math.abs(it.width - 1280) + kotlin.math.abs(it.height - 720) }
            .firstOrNull()
            ?: Size(1280, 720)
    }

    private fun buildPreviewRequest(): CaptureRequest? {
        val activeDevice = device ?: return null
        val surface = previewSurface ?: return null
        return try {
            val builder = activeDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(surface)
            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
            )
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            applyZoom(builder, state.zoomRatio)
            builder.build()
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyZoom(builder: CaptureRequest.Builder, zoomRatio: Float) {
        if (useZoomRatio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomRatio)
            return
        }
        val array = activeArray
        val safeZoom = zoomRatio.coerceAtLeast(1f)
        val width = (array.width() / safeZoom).roundToInt().coerceIn(1, array.width())
        val height = (array.height() / safeZoom).roundToInt().coerceIn(1, array.height())
        val left = (array.centerX() - width / 2).coerceIn(array.left, (array.right - width).coerceAtLeast(array.left))
        val top = (array.centerY() - height / 2).coerceIn(array.top, (array.bottom - height).coerceAtLeast(array.top))
        builder.set(
            CaptureRequest.SCALER_CROP_REGION,
            Rect(left, top, left + width, top + height),
        )
    }

    private fun closeCamera() {
        session?.close()
        session = null
        device?.close()
        device = null
        imageReader?.close()
        imageReader = null
        previewSurface?.release()
        previewSurface = null
        characteristics = null
    }

    private fun publish(update: (CameraUiState) -> CameraUiState) {
        mainHandler.post { state = update(state) }
    }
}

@Composable
internal fun CameraCaptureScreen(
    onBack: () -> Unit,
    onCaptured: (File) -> Unit,
) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var requestFinished by rememberSaveable { mutableStateOf(granted) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { result ->
        granted = result
        requestFinished = true
    }
    LaunchedEffect(Unit) {
        if (!granted && !requestFinished) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black,
        ) {
            when {
                granted -> CameraCaptureContent(onBack = onBack, onCaptured = onCaptured)
                !requestFinished -> CameraStatusOverlay(
                    title = localizedString("Starting camera"),
                    detail = null,
                    showProgress = true,
                    onBack = onBack,
                )
                else -> CameraPermissionOff(onBack = onBack)
            }
        }
    }
}

@Composable
private fun CameraPermissionOff(onBack: () -> Unit) {
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_hermex_camera),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = localizedString("Camera access is off"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            Text(
                text = localizedString("Allow camera access in Settings to take a photo for this chat."),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
            )
            Button(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    )
                    runCatching { context.startActivity(intent) }
                },
            ) { Text(localizedString("Open Settings")) }
            TextButton(onClick = onBack) {
                Text(localizedString("Cancel"), color = Color.White)
            }
        }
    }
}

@Composable
private fun CameraStatusOverlay(
    title: String,
    detail: String?,
    showProgress: Boolean,
    onBack: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showProgress) {
                CircularProgressIndicator(color = Color.White)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.72f),
                )
            }
            TextButton(onClick = onBack) {
                Text(localizedString("Back to attachment choices"), color = Color.White)
            }
        }
    }
}

@Composable
private fun CameraCaptureContent(
    onBack: () -> Unit,
    onCaptured: (File) -> Unit,
) {
    val context = LocalContext.current
    val controller = remember { HermexCameraController(context.applicationContext) }
    SideEffect { controller.onCaptured = onCaptured }
    val state = controller.state
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.start()
                Lifecycle.Event.ON_STOP -> controller.stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            controller.start()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.stop()
        }
    }
    var showsOptions by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("camera_capture"),
    ) {
        AndroidView(
            factory = { viewContext ->
                val textureView = TextureView(viewContext)
                textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surface: SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) {
                        controller.setDisplayRotation(textureView.display?.rotation ?: 0)
                        controller.setPreviewSurface(surface)
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surface: SurfaceTexture,
                        width: Int,
                        height: Int,
                    ) {
                        controller.setDisplayRotation(textureView.display?.rotation ?: 0)
                        applyCenterCrop(textureView, controller.previewAspectRatio())
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        controller.setPreviewSurface(null)
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
                textureView
            },
            update = { view ->
                controller.setDisplayRotation(view.display?.rotation ?: 0)
                applyCenterCrop(view, controller.previewAspectRatio())
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(controller) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom != 1f) controller.zoomByPinch(zoom)
                    }
                },
        )

        when (state.status) {
            CameraStatus.Idle, CameraStatus.Configuring -> CameraStatusOverlay(
                title = localizedString("Starting camera"),
                detail = null,
                showProgress = true,
                onBack = onBack,
            )
            CameraStatus.Unavailable, CameraStatus.Failed -> CameraStatusOverlay(
                title = localizedString("Camera unavailable"),
                detail = state.errorMessage,
                showProgress = false,
                onBack = onBack,
            )
            CameraStatus.Ready, CameraStatus.Capturing -> Unit
        }

        if (state.errorMessage != null &&
            (state.status == CameraStatus.Ready || state.status == CameraStatus.Capturing)
        ) {
            Text(
                text = state.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 128.dp)
                    .background(Color.Black.copy(alpha = 0.58f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        if (showsOptions) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 118.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.End,
            ) {
                if (state.supportsFlash) {
                    val flashLabel = when (state.flashMode) {
                        CameraFlashMode.Auto -> localizedString("Auto")
                        CameraFlashMode.On -> localizedString("On")
                        CameraFlashMode.Off -> localizedString("Off")
                    }
                    TextButton(onClick = controller::cycleFlashMode) {
                        Icon(
                            painter = painterResource(R.drawable.ic_hermex_lightning_bolt),
                            contentDescription = null,
                            tint = Color.White,
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(localizedString("Flash"), color = Color.White)
                        Spacer(Modifier.size(8.dp))
                        Text(flashLabel, color = Color.White.copy(alpha = 0.72f))
                    }
                }
                TextButton(
                    onClick = controller::flipCamera,
                    enabled = state.status == CameraStatus.Ready,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_hermex_refresh),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = if (state.status == CameraStatus.Ready) 1f else 0.45f),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = localizedString("Switch camera"),
                        color = Color.White.copy(alpha = if (state.status == CameraStatus.Ready) 1f else 0.45f),
                    )
                }
            }
        }

        val backDescription = localizedString("Back to attachment choices")
        val takePhotoDescription = localizedString("Take photo")
        val optionsDescription = if (showsOptions) {
            localizedString("Hide camera options")
        } else {
            localizedString("Camera options")
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 25.dp, vertical = 25.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.semantics {
                    contentDescription = backDescription
                },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_hermex_chevron_left),
                    contentDescription = null,
                    tint = Color.White,
                )
            }

            val shutterEnabled = state.status == CameraStatus.Ready
            Box(
                modifier = Modifier
                    .size(66.dp)
                    .testTag("camera_shutter")
                    .semantics { contentDescription = takePhotoDescription }
                    .clickable(enabled = shutterEnabled) { controller.takePhoto() },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = if (shutterEnabled) 1f else 0.48f)),
                )
                if (state.status == CameraStatus.Capturing) {
                    CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp)
                }
            }

            IconButton(
                onClick = { showsOptions = !showsOptions },
                modifier = Modifier.semantics {
                    contentDescription = optionsDescription
                },
            ) {
                Icon(
                    painter = painterResource(
                        if (showsOptions) R.drawable.ic_hermex_xmark else R.drawable.ic_hermex_ellipsis,
                    ),
                    contentDescription = null,
                    tint = Color.White,
                )
            }
        }
    }
}

private fun applyCenterCrop(view: TextureView, previewAspectRatio: Float?) {
    if (previewAspectRatio == null || view.width == 0 || view.height == 0) return
    val viewWidth = view.width.toFloat()
    val viewHeight = view.height.toFloat()
    val viewAspect = viewWidth / viewHeight
    val scaleX = if (previewAspectRatio > viewAspect) previewAspectRatio / viewAspect else 1f
    val scaleY = if (previewAspectRatio > viewAspect) 1f else viewAspect / previewAspectRatio
    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    view.setTransform(matrix)
}
