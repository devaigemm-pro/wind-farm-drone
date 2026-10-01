package com.coreinsight.drone.dji

import android.content.Context
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Manages the phone's real camera via CameraX for simulator-mode inspections.
 *
 * When SimulatorMode is enabled, this replaces the DJI drone camera: the phone
 * physically captures photos of a target object at each simulated waypoint,
 * writing real JPEGs into the existing save/thumbnail/upload pipeline.
 */
@Singleton
class CameraXCaptureManager @Inject constructor() {

    private var imageCapture: ImageCapture? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null

    val isReady: Boolean get() = imageCapture != null

    /**
     * Bind the camera preview + capture use cases to a lifecycle.
     * Call from the Fragment's onViewCreated once camera permission is granted.
     */
    fun bindToLifecycle(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        onReady: () -> Unit = {},
        onError: (Throwable) -> Unit = {}
    ) {
        val providerFuture = ProcessCameraProvider.getInstance(context)

        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                imageCapture = capture

                val selector = CameraSelector.DEFAULT_BACK_CAMERA

                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)

                onReady()
            } catch (e: Exception) {
                onError(e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /**
     * Capture a photo to the given file.
     * Suspends until the JPEG is written to disk.
     */
    suspend fun captureToFile(context: Context, outputFile: File): Result<File> =
        suspendCancellableCoroutine { continuation ->
            val capture = imageCapture
            if (capture == null) {
                continuation.resume(Result.failure(Exception("Camera not ready")))
                return@suspendCancellableCoroutine
            }

            val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()

            capture.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        continuation.resume(Result.success(outputFile))
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resume(Result.failure(exception))
                    }
                }
            )
        }

    // ─── Zoom ─────────────────────────────────────────────────────

    /** Current zoom ratio (1.0 = no zoom). Null if the camera isn't bound. */
    val currentZoomRatio: Float?
        get() = camera?.cameraInfo?.zoomState?.value?.zoomRatio

    /** Minimum zoom ratio supported by the device (usually 1.0). */
    val minZoomRatio: Float
        get() = camera?.cameraInfo?.zoomState?.value?.minZoomRatio ?: 1f

    /** Maximum zoom ratio supported by the device. */
    val maxZoomRatio: Float
        get() = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f

    /**
     * Set the absolute zoom ratio, clamped to the device's supported range.
     * No-op if the camera isn't bound.
     */
    fun setZoomRatio(ratio: Float) {
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value
        val min = state?.minZoomRatio ?: 1f
        val max = state?.maxZoomRatio ?: 1f
        cam.cameraControl.setZoomRatio(ratio.coerceIn(min, max))
    }

    /**
     * Apply a relative zoom factor (e.g. from a pinch gesture) on top of the
     * current zoom ratio.
     */
    fun scaleZoom(scaleFactor: Float) {
        val current = currentZoomRatio ?: 1f
        setZoomRatio(current * scaleFactor)
    }

    /**
     * Release camera resources.
     */
    fun unbind() {
        cameraProvider?.unbindAll()
        imageCapture = null
        camera = null
    }
}
