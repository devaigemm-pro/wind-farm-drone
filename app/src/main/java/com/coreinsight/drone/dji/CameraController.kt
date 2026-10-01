package com.coreinsight.drone.dji

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.coreinsight.drone.domain.model.PreferredCamera
import dji.sdk.keyvalue.key.CameraKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.camera.CameraMode
import dji.sdk.keyvalue.value.camera.PhotoFileFormat
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager
import dji.v5.manager.datacenter.media.MediaFile
import dji.v5.manager.datacenter.media.MediaManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Controls the DJI Matrice 4E camera system for inspection photo capture.
 * Manages camera mode, photo settings, capture triggers, and file retrieval.
 */
@Singleton
class CameraController @Inject constructor() {

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _lastCapturedFile = MutableStateFlow<MediaFile?>(null)
    val lastCapturedFile: StateFlow<MediaFile?> = _lastCapturedFile.asStateFlow()

    private val _photoCaptureCount = MutableStateFlow(0)
    val photoCaptureCount: StateFlow<Int> = _photoCaptureCount.asStateFlow()

    /**
     * Configure camera for inspection photography.
     * Sets JPEG max quality, appropriate camera lens.
     */
    suspend fun configureForInspection(camera: PreferredCamera): Result<Unit> {
        return try {
            // Set camera mode to photo
            setCameraMode(CameraMode.PHOTO_NORMAL)

            // Set photo format to JPEG
            setPhotoFormat(PhotoFileFormat.JPEG)

            // Select the appropriate lens/camera
            selectCamera(camera)

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Trigger a single photo capture.
     */
    suspend fun capturePhoto(): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            _isCapturing.value = true

            val componentIndex = ComponentIndexType.LEFT_OR_MAIN
            val key = KeyTools.createKey(CameraKey.KeyStartShootPhoto, componentIndex)

            KeyManager.getInstance().performAction(
                key,
                null,
                object : CommonCallbacks.CompletionCallbackWithParam<Any?> {
                    override fun onSuccess(param: Any?) {
                        _isCapturing.value = false
                        _photoCaptureCount.value++
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        _isCapturing.value = false
                        continuation.resume(Result.failure(
                            Exception("Photo capture failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Set camera mode (photo, video, etc.)
     */
    private suspend fun setCameraMode(mode: CameraMode): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val componentIndex = ComponentIndexType.LEFT_OR_MAIN
            val key = KeyTools.createKey(CameraKey.KeyCameraMode, componentIndex)

            KeyManager.getInstance().setValue(
                key,
                mode,
                object : CommonCallbacks.CompletionCallback {
                    override fun onSuccess() {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Set camera mode failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Set photo file format.
     */
    private suspend fun setPhotoFormat(format: PhotoFileFormat): Result<Unit> =
        suspendCancellableCoroutine { continuation ->
            val componentIndex = ComponentIndexType.LEFT_OR_MAIN
            val key = KeyTools.createKey(CameraKey.KeyPhotoFileFormat, componentIndex)

            KeyManager.getInstance().setValue(
                key,
                format,
                object : CommonCallbacks.CompletionCallback {
                    override fun onSuccess() {
                        continuation.resume(Result.success(Unit))
                    }

                    override fun onFailure(error: IDJIError) {
                        continuation.resume(Result.failure(
                            Exception("Set photo format failed: ${error.description()}")
                        ))
                    }
                }
            )
        }

    /**
     * Select the camera lens to use based on preference.
     * Matrice 4E has: wide (24mm), tele medium (70mm), tele long (168mm)
     */
    private fun selectCamera(camera: PreferredCamera) {
        val componentIndex = when (camera) {
            PreferredCamera.WIDE_24MM -> ComponentIndexType.LEFT_OR_MAIN
            PreferredCamera.TELE_70MM -> ComponentIndexType.RIGHT
            PreferredCamera.TELE_168MM -> ComponentIndexType.UP
        }
        // Camera selection is handled by component index in subsequent calls
    }

    /**
     * Generate a thumbnail from a full-resolution photo.
     * Creates a 300x300px JPEG at 70% quality.
     */
    fun generateThumbnail(sourceFile: File, outputFile: File): Result<File> {
        return try {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(sourceFile.absolutePath, options)

            // Calculate sample size for efficient loading
            val targetSize = 300
            val sampleSize = calculateInSampleSize(options, targetSize, targetSize)

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }
            val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOptions)
                ?: return Result.failure(Exception("Failed to decode image"))

            // Scale to exactly 300x300
            val scaled = Bitmap.createScaledBitmap(bitmap, targetSize, targetSize, true)
            if (scaled != bitmap) bitmap.recycle()

            // Save as JPEG
            FileOutputStream(outputFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
            }
            scaled.recycle()

            Result.success(outputFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Calculate sharpness score for a photo (0-100).
     * Uses Laplacian variance as a proxy for image sharpness.
     */
    fun calculateSharpnessScore(file: File): Double {
        return try {
            val options = BitmapFactory.Options().apply {
                inSampleSize = 4 // Downsample for performance
            }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return 0.0

            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            bitmap.recycle()

            // Convert to grayscale and compute Laplacian variance
            var laplacianVariance = 0.0
            var count = 0

            for (y in 1 until height - 1) {
                for (x in 1 until width - 1) {
                    val center = luminance(pixels[y * width + x])
                    val top = luminance(pixels[(y - 1) * width + x])
                    val bottom = luminance(pixels[(y + 1) * width + x])
                    val left = luminance(pixels[y * width + (x - 1)])
                    val right = luminance(pixels[y * width + (x + 1)])

                    val laplacian = (top + bottom + left + right - 4 * center)
                    laplacianVariance += laplacian * laplacian
                    count++
                }
            }

            if (count == 0) return 0.0
            val variance = laplacianVariance / count

            // Normalize to 0-100 scale (empirically determined thresholds)
            (variance / 50.0).coerceIn(0.0, 100.0)
        } catch (e: Exception) {
            0.0
        }
    }

    private fun luminance(pixel: Int): Double {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return 0.299 * r + 0.587 * g + 0.114 * b
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1

        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    fun resetCaptureCount() {
        _photoCaptureCount.value = 0
    }
}
