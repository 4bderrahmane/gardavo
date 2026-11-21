package com.gardavo.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** Scans with a camera through CameraX and decodes each frame's brightness plane with ZXing. */
class AndroidCodeScanner(
    context: Context,
) : CodeScanner {
    override val available: Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Composable
    override fun Viewfinder(
        onCode: (String) -> Unit,
        onUnavailable: (String) -> Unit,
        modifier: Modifier,
    ) {
        val context = LocalContext.current
        var granted by remember {
            mutableStateOf(
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
            )
        }
        val requestCamera =
            rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                granted = allowed
                if (!allowed) {
                    onUnavailable("Camera access was refused. Enter the code as text, or allow the camera in the system settings.")
                }
            }
        LaunchedEffect(Unit) {
            if (!granted) requestCamera.launch(Manifest.permission.CAMERA)
        }
        if (granted) {
            CameraViewfinder(onCode = onCode, onUnavailable = onUnavailable, modifier = modifier)
        } else {
            Box(modifier = modifier)
        }
    }
}

@Composable
private fun CameraViewfinder(
    onCode: (String) -> Unit,
    onUnavailable: (String) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnCode by rememberUpdatedState(onCode)
    val latestOnUnavailable by rememberUpdatedState(onUnavailable)
    val controller = remember { LifecycleCameraController(context) }

    DisposableEffect(lifecycleOwner) {
        val mainExecutor = ContextCompat.getMainExecutor(context)
        val analysisExecutor = Executors.newSingleThreadExecutor()
        // Read and written on the main thread only. A frame decoded just before disposal must not report.
        var disposed = false
        var lastCode: String? = null

        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.setImageAnalysisAnalyzer(
            analysisExecutor,
            QrFrameAnalyzer { text ->
                mainExecutor.execute {
                    if (!disposed && text != lastCode) {
                        lastCode = text
                        latestOnCode(text)
                    }
                }
            },
        )
        controller.initializationFuture.addListener(
            {
                if (disposed) return@addListener
                val selector =
                    listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA)
                        .firstOrNull { runCatching { controller.hasCamera(it) }.getOrDefault(false) }
                if (selector == null) {
                    latestOnUnavailable("No camera is available. Enter the code as text instead.")
                } else {
                    controller.cameraSelector = selector
                }
            },
            mainExecutor,
        )
        runCatching { controller.bindToLifecycle(lifecycleOwner) }
            .onFailure { latestOnUnavailable("The camera could not be opened. Enter the code as text instead.") }

        onDispose {
            disposed = true
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { viewContext ->
            PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                this.controller = controller
            }
        },
        modifier = modifier,
    )
}

/** Decodes a QR code from the Y plane of a YUV frame, which holds the brightness ZXing needs. */
private class QrFrameAnalyzer(
    private val onCode: (String) -> Unit,
) : ImageAnalysis.Analyzer {
    private val reader = QRCodeReader()

    override fun analyze(image: ImageProxy) {
        image.use { frame ->
            val brightness = frame.planes[0]
            val rowStride = brightness.rowStride
            val buffer = brightness.buffer.duplicate().apply { rewind() }
            // The last row may be shorter than the stride, so the copy is padded to whole rows.
            val pixels = ByteArray(rowStride * frame.height)
            buffer.get(pixels, 0, minOf(buffer.remaining(), pixels.size))
            val source = PlanarYUVLuminanceSource(pixels, rowStride, frame.height, 0, 0, frame.width, frame.height, false)
            val text =
                try {
                    reader.decode(BinaryBitmap(HybridBinarizer(source))).text
                } catch (_: ReaderException) {
                    null
                } finally {
                    reader.reset()
                }
            if (text != null) onCode(text)
        }
    }
}
