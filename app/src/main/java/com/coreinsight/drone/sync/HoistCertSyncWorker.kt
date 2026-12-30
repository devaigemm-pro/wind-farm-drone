package com.coreinsight.drone.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import com.coreinsight.drone.data.local.dao.HoistCertSyncQueueDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * WorkManager worker that drains the HOIST-CERT sync queue when the network is available —
 * even if the app is closed. OS-level safety net, mirroring [CleaningSyncWorker].
 *
 * It reuses [HoistCertUploadManager] so the ordering (upload → thumbnail → register /
 * upsert_item → finalize) and the "hold finalize until everything synced" rule are applied
 * consistently.
 */
@HiltWorker
class HoistCertSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val hoistUploadManager: HoistCertUploadManager,
    private val queueDao: HoistCertSyncQueueDao
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (queueDao.getPendingCount() == 0) return Result.success()

        hoistUploadManager.startProcessing()
        hoistUploadManager.state.first {
            it == UploadState.COMPLETED || it == UploadState.ERROR || it == UploadState.IDLE
        }

        return if (queueDao.getPendingCount() > 0) Result.retry() else Result.success()
    }

    companion object {
        const val WORK_NAME = "hoist_cert_photo_sync"

        fun schedulePeriodicSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<HoistCertSyncWorker>(
                15, TimeUnit.MINUTES,
                5, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** One-time drain, gated on CONNECTED. Safe to call repeatedly (KEEP). */
        fun triggerImmediateSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<HoistCertSyncWorker>()
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("${WORK_NAME}_immediate", ExistingWorkPolicy.KEEP, request)
        }

        /** Cancel all hoist-cert sync work (periodic + immediate). */
        fun cancelSync(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(WORK_NAME)
            wm.cancelUniqueWork("${WORK_NAME}_immediate")
        }
    }
}
