package com.openmausbot.companion.ui

import android.util.Log
import android.util.Size
import android.view.MotionEvent
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.openmausbot.companion.R
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * QR scanning for the one action where typing is needless friction — the port of
 * `ios/App/PairingScanner.swift`.
 *
 * The scanner only recognizes QR codes and never pairs by itself. A valid payload
 * goes back to [PairingScreen], which shows the computer name and address for
 * explicit confirmation: an attacker-controlled deep link or QR may prefill a
 * target, but it cannot silently authorize that target.
 *
 * @param validate returns null to accept and close, or a human-readable message
 *   to show while scanning continues. The one-time credential never lives here.
 */
@Composable
fun QrScannerScreen(onCancel: () -> Unit, validate: (String) -> String?) {
    val environment = LocalCompanion.current
    val access by environment.camera.access.collectAsState()
    var validationError by remember { mutableStateOf<String?>(null) }
    var cameraFailure by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) { environment.camera.ensure() }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterStart)) {
                Text("Cancel")
            }
            Text(
                text = "Scan QR Code",
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        when {
            cameraFailure != null -> EmptyState(
                title = "Scanner unavailable",
                description = cameraFailure!!,
            ) {
                Button(onClick = {
                    cameraFailure = null
                    retry += 1
                }) { Text("Try again") }
                TextButton(onClick = onCancel) {
                    Text("Enter the address by hand")
                }
            }

            access == CameraAccess.UNKNOWN -> EmptyState(
                title = "Requesting camera access…",
                description = "Allow camera access to scan the pairing QR code shown by Seeds.",
            )

            access == CameraAccess.DENIED -> EmptyState(
                title = "Camera access needed",
                description = "Allow camera access to scan the pairing QR code shown by " +
                    "Seeds, or go back and enter the address and code by hand.",
            ) {
                Button(onClick = environment.openAppSettings) { Text("Open Settings") }
            }

            else -> key(retry) {
                ScannerSurface(
                    validate = validate,
                    validationError = validationError,
                    onValidationError = { validationError = it },
                    onCameraFailure = { cameraFailure = it },
                )
            }
        }
    }
}

@Composable
private fun ScannerSurface(
    validate: (String) -> String?,
    validationError: String?,
    onValidationError: (String?) -> Unit,
    onCameraFailure: (String) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // A camera reports the same QR on many consecutive frames. One payload is
    // latched at a time; a rejected one re-arms after the message has had time
    // to be read.
    val latched = remember { MutableStateFlow<String?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val currentValidate by rememberUpdatedState(validate)
    val cameraLifecycle = remember { CameraLifecycle() }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    val hasTorch = boundCamera?.cameraInfo?.hasFlashUnit() == true

    LaunchedEffect(latched) {
        latched.filterNotNull().collect { payload ->
            val problem = currentValidate(payload)
            if (problem == null) return@collect
            onValidationError(problem)
            delay(800)
            latched.value = null
        }
    }

    // Cancel and a successful scan both remove this composable, so one disposal
    // path covers both. Without it the use cases stayed bound to the Activity's
    // lifecycle and ML Kit kept decoding frames behind the pairing form.
    DisposableEffect(Unit) {
        onDispose {
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            boundCamera = null
            cameraLifecycle.release()
            analysisExecutor.shutdown()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                val previewView = PreviewView(viewContext)
                previewView.scaleType = PreviewView.ScaleType.FILL_CENTER
                // TextureView, not SurfaceView: inside Compose's AndroidView a
                // SurfaceView can be composed behind the window (a black
                // rectangle) and `screencap` cannot see it either. The QR path
                // is one preview at a time, so the small extra copy is worth a
                // picture that is actually on screen.
                previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                val providerFuture = ProcessCameraProvider.getInstance(viewContext)
                providerFuture.addListener(
                    {
                        try {
                            val provider = providerFuture.get()
                            val started = cameraLifecycle.startAnalyzing(
                                createAnalyzer = {
                                    QrCodeAnalyzer { payload ->
                                        latched.compareAndSet(null, payload)
                                    }
                                },
                                releaseAnalyzer = { analyzer ->
                                    runCatching { provider.unbindAll() }
                                    analyzer.close()
                                },
                                bind = { analyzer ->
                                    bindCamera(
                                        provider = provider,
                                        lifecycleOwner = lifecycleOwner,
                                        previewView = previewView,
                                        executor = analysisExecutor,
                                        analyzer = analyzer,
                                        onBound = { camera -> boundCamera = camera },
                                        onCameraError = { message ->
                                            cameraLifecycle.release()
                                            onCameraFailure(message)
                                        },
                                    )
                                },
                                onFailure = { error ->
                                    Log.w("PairingScanner", "could not bind the camera", error)
                                },
                            )
                            if (!started) onCameraFailure(CAMERA_UNAVAILABLE)
                        } catch (error: Exception) {
                            Log.w("PairingScanner", "camera unavailable", error)
                            onCameraFailure(CAMERA_UNAVAILABLE)
                        }
                    },
                    ContextCompat.getMainExecutor(viewContext),
                )
                previewView
            },
        )

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(244.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val corner = 30.dp.toPx()
                val length = 42.dp.toPx()
                val stroke = 3.dp.toPx()
                val color = Color.White.copy(alpha = 0.92f)
                val w = size.width
                val h = size.height
                fun bracket(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(color, Offset(x, y), Offset(x + dx, y), stroke, StrokeCap.Round)
                    drawLine(color, Offset(x, y), Offset(x, y + dy), stroke, StrokeCap.Round)
                }
                bracket(corner, corner, length, 0f)
                bracket(corner, corner, 0f, length)
                bracket(w - corner - length, corner, length, 0f)
                bracket(w - corner, corner, 0f, length)
                bracket(corner, h - corner, length, 0f)
                bracket(corner, h - corner - length, 0f, length)
                bracket(w - corner - length, h - corner, length, 0f)
                bracket(w - corner, h - corner - length, 0f, length)
            }
        }

        if (hasTorch) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp)
                    .clip(CircleShape)
                    .background(
                        if (torchOn) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                    )
                    .clickable {
                        torchOn = !torchOn
                        runCatching { boundCamera?.cameraControl?.enableTorch(torchOn) }
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_sparkles),
                    contentDescription = null,
                    tint = if (torchOn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Light",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (torchOn) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        Text(
            text = validationError ?: "Point the camera at the QR code on your computer",
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            color = if (validationError == null) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.error
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp))
                .padding(horizontal = 18.dp, vertical = 14.dp),
        )
    }
}

/**
 * Everything the scanner holds open, released exactly once.
 *
 * The camera provider arrives on a future, and the user can leave before it
 * lands — a disposal that happens first must still tear down whatever binds
 * afterwards, or the camera stays live with nothing on screen. Main-thread only:
 * both [bound] and [release] run on the Activity's main executor.
 */
internal class CameraLifecycle {
    private var pendingRelease: (() -> Unit)? = null
    private var released = false

    fun bound(release: () -> Unit) {
        if (released) {
            release()
            return
        }
        pendingRelease?.invoke()
        pendingRelease = release
    }

    /** Idempotent: a second call releases nothing a second time. */
    fun release() {
        released = true
        val pending = pendingRelease
        pendingRelease = null
        pending?.invoke()
    }
}

/**
 * Build the analyzer, hand it to the lifecycle, *then* bind.
 *
 * The order is the point. Binding can throw — a camera another app holds, a
 * device with no back lens — and an analyzer created but never registered owns
 * an open ML Kit detector that nothing will ever close. Registering first means
 * every exit, including the throwing one, runs the same release.
 *
 * @return false when binding failed; the analyzer has already been released.
 */
internal fun <A> CameraLifecycle.startAnalyzing(
    createAnalyzer: () -> A,
    releaseAnalyzer: (A) -> Unit,
    bind: (A) -> Unit,
    onFailure: (Exception) -> Unit = {},
): Boolean {
    val analyzer = createAnalyzer()
    bound { releaseAnalyzer(analyzer) }
    return try {
        bind(analyzer)
        true
    } catch (error: Exception) {
        release()
        onFailure(error)
        false
    }
}

private const val CAMERA_UNAVAILABLE =
    "This phone's camera could not be started. Use its Camera app to read the QR code, " +
        "or enter the address and code by hand."


private fun bindCamera(
    provider: ProcessCameraProvider,
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView,
    executor: java.util.concurrent.Executor,
    analyzer: ImageAnalysis.Analyzer,
    onBound: (Camera) -> Unit,
    onCameraError: (String) -> Unit,
) {
    // 720p is the sweet spot for a pairing QR: small enough that ML Kit keeps
    // up with every frame, large enough that a code on a laptop screen still
    // resolves when the phone is held at arm's length. The preview gets the
    // same selector so the camera is not pushed to a resolution it cannot
    // analyse.
    val resolution = ResolutionSelector.Builder()
        .setResolutionStrategy(
            ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
        )
        .build()
    val preview = Preview.Builder()
        .setResolutionSelector(resolution)
        .build()
        .apply {
            surfaceProvider = previewView.surfaceProvider
        }
    val analysis = ImageAnalysis.Builder()
        .setResolutionSelector(resolution)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
    analysis.setAnalyzer(executor, analyzer)

    var camera: androidx.camera.core.Camera? = null
    var lastError: Exception? = null
    for (selector in listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA)) {
        try {
            provider.unbindAll()
            camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            break
        } catch (error: Exception) {
            lastError = error
        }
    }
    val bound = camera ?: throw (lastError ?: IllegalStateException("No camera is available."))
    onBound(bound)

    // Some phones start in a fixed-focus mode. Ask for one centre pass now and
    // again whenever the person taps the preview, which also handles a hand
    // covering the lens or a QR held very close.
    fun focusAt(x: Float, y: Float) {
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        ).setAutoCancelDuration(4, java.util.concurrent.TimeUnit.SECONDS).build()
        runCatching { bound.cameraControl.startFocusAndMetering(action) }
    }
    previewView.post {
        if (previewView.width > 0 && previewView.height > 0) {
            focusAt(previewView.width / 2f, previewView.height / 2f)
        }
    }
    previewView.setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_UP) focusAt(event.x, event.y)
        true
    }

    // CameraX reports a camera that another app holds, or one the phone disabled, *after* the bind succeeds:
    // without this the preview simply freezes and the scanner looks broken.
    var reported = false
    bound.cameraInfo.cameraState.observe(lifecycleOwner) { state ->
        val error = state.error ?: return@observe
        if (reported) return@observe
        reported = true
        onCameraError(cameraErrorText(error.code))
    }
}

private fun cameraErrorText(code: Int): String = when (code) {
    CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE ->
        "Another app is using the camera. Close the video call or camera app, then try scanning again."
    CameraState.ERROR_CAMERA_DISABLED, CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED ->
        "The camera is turned off on this phone. Turn it on and try scanning again."
    else ->
        "The camera could not start. Close any app using it and try scanning again."
}

/** QR only — the pairing payload is the sole thing this app reads from a camera. */
private class QrCodeAnalyzer(private val onPayload: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build(),
    )

    @Volatile private var busy = false

    /** Releases ML Kit's detector; safe to call more than once. */
    fun close() {
        runCatching { scanner.close() }
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) {
        val frame = image.image
        if (frame == null || busy) {
            image.close()
            return
        }
        busy = true
        scanner.process(InputImage.fromMediaImage(frame, image.imageInfo.rotationDegrees))
            .addOnSuccessListener { codes ->
                codes.firstNotNullOfOrNull { it.rawValue }?.let(onPayload)
            }
            .addOnCompleteListener {
                busy = false
                image.close()
            }
    }
}
