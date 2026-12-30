package com.coreinsight.drone.repair

import com.coreinsight.drone.domain.util.suspendRunCatching

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.coreinsight.drone.dji.CameraController
import com.coreinsight.drone.dji.CameraXCaptureManager
import com.coreinsight.drone.sync.RepairUploadManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Captures (or imports) a repair-stage photo, saves it locally, and enqueues
 * it for background upload + DB registration.
 *
 * Offline-first: the photo is written to local storage and pushed onto the
 * [RepairUploadManager] queue immediately. The actual upload happens whenever
 * connectivity is available, so a technician can work with no signal on a
 * turbine and the photos sync automatically once back online (NFR-003).
 */
@Singleton
class RepairPhotoCapture @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cameraXCaptureManager: CameraXCaptureManager,
    private val cameraController: CameraController,
    private val uploadManager: RepairUploadManager
) {
    private val baseDir: File by lazy {
        File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "repairs").apply { mkdirs() }
    }

    /**
     * Capture one photo for a repair stage using the phone camera.
     * @return Result with the local file path on success.
     */
    suspend fun capture(
        repairId: String,
        repairStageId: String,
        stageCode: String,
        captureOrder: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (photoFile, thumbFile, filename, capturedAt) = newPhotoTarget(repairId, stageCode, captureOrder)

            if (photoFile.exists()) photoFile.delete()

            val cam = cameraXCaptureManager.captureToFile(context, photoFile)
            if (cam.isFailure) error("Captura falló: ${cam.exceptionOrNull()?.message}")
            if (!photoFile.exists() || photoFile.length() == 0L) error("La foto no se guardó")

            finalizeAndEnqueue(repairId, repairStageId, stageCode, captureOrder, photoFile, thumbFile, filename, capturedAt)
            photoFile.absolutePath
        }
    }

    /**
     * Import a photo chosen from the device gallery for a repair stage.
     * Copies the picked content to local storage, then enqueues it for upload.
     * @return Result with the local file path on success.
     */
    suspend fun importFromUri(
        uri: Uri,
        repairId: String,
        repairStageId: String,
        stageCode: String,
        captureOrder: Int
    ): Result<String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (photoFile, thumbFile, filename, capturedAt) = newPhotoTarget(repairId, stageCode, captureOrder)

            if (photoFile.exists()) photoFile.delete()

            // Copy the selected image into the app's local repair directory.
            context.contentResolver.openInputStream(uri)?.use { input ->
                photoFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("No se pudo leer la imagen seleccionada")

            if (!photoFile.exists() || photoFile.length() == 0L) error("La imagen no se pudo guardar")

            finalizeAndEnqueue(repairId, repairStageId, stageCode, captureOrder, photoFile, thumbFile, filename, capturedAt)
            photoFile.absolutePath
        }
    }

    // ─── Shared pipeline ─────────────────────────────────────────

    private data class PhotoTarget(
        val photoFile: File,
        val thumbFile: File,
        val filename: String,
        val capturedAt: String
    )

    private fun newPhotoTarget(repairId: String, stageCode: String, captureOrder: Int): PhotoTarget {
        val ts = Instant.now()
        val capturedAt = DateTimeFormatter.ISO_INSTANT.format(ts)
        val filename = "${stageCode}_${String.format("%03d", captureOrder)}_${ts.toEpochMilli()}.jpg"
        val stageDir = File(File(baseDir, repairId), stageCode).apply { mkdirs() }
        return PhotoTarget(
            photoFile = File(stageDir, filename),
            thumbFile = File(stageDir, "thumb_$filename"),
            filename = filename,
            capturedAt = capturedAt
        )
    }

    /** Generate a thumbnail (best-effort) and enqueue the photo for offline sync. */
    private suspend fun finalizeAndEnqueue(
        repairId: String,
        repairStageId: String,
        stageCode: String,
        captureOrder: Int,
        photoFile: File,
        thumbFile: File,
        filename: String,
        capturedAt: String
    ) {
        val storagePath = "repairs/$repairId/$stageCode/$filename"

        // Best-effort: copiar la foto a la galería pública para que sea visible
        // en Pictures/CoreInsight. No debe afectar el pipeline offline/upload.
        saveToGallery(photoFile, filename)

        var thumbnailStoragePath: String? = null
        var thumbnailLocalPath: String? = null
        val thumbResult = cameraController.generateThumbnail(photoFile, thumbFile)
        if (thumbResult.isSuccess && thumbFile.exists()) {
            thumbnailStoragePath = "repairs/$repairId/$stageCode/thumb_$filename"
            thumbnailLocalPath = thumbFile.absolutePath
        }

        uploadManager.enqueue(
            repairId = repairId,
            repairStageId = repairStageId,
            stageCode = stageCode,
            captureOrder = captureOrder,
            localFilePath = photoFile.absolutePath,
            storagePath = storagePath,
            thumbnailLocalPath = thumbnailLocalPath,
            thumbnailStoragePath = thumbnailStoragePath,
            filename = filename,
            capturedAt = capturedAt
        )
    }

    /**
     * Copia best-effort del JPG a la galería pública (Pictures/CoreInsight) vía
     * MediaStore. En API 29+ no requiere permiso (scoped storage); en API 26-28
     * usa WRITE_EXTERNAL_STORAGE (ya declarado con maxSdkVersion=29 en el manifest).
     * Si falla, no rompe la captura ni el enqueue.
     */
    private fun saveToGallery(photoFile: File, displayName: String) {
        runCatching {
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(
                        android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_PICTURES + "/CoreInsight"
                    )
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
                android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uri = resolver.insert(collection, values) ?: return@runCatching
            resolver.openOutputStream(uri)?.use { out -> photoFile.inputStream().use { it.copyTo(out) } }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                values.clear()
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
        }
    }
}
