package com.coreinsight.drone.sync

import android.content.Context
import android.util.Log
import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.data.local.dao.CleaningSyncQueueDao
import com.coreinsight.drone.data.local.dao.HoistCertSyncQueueDao
import com.coreinsight.drone.data.local.dao.RepairSyncQueueDao
import com.coreinsight.drone.data.local.dao.SyncQueueDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On app startup, detects when the app is running a NEW versionCode (greater
 * than the last one seen) and, when so, STOPS and CLEARS all pending syncs:
 *  - cancels both WorkManager sync workers (inspection + repair),
 *  - empties both Room sync queues (intentionally destructive — pending uploads
 *    from a previous version are discarded),
 *  - persists the new versionCode so the purge runs only once per version.
 *
 * Uses a plain SharedPreferences for the "last seen versionCode" marker,
 * mirroring the simple persistence pattern already used in the project.
 */
@Singleton
class SyncPurgeOnUpgrade @Inject constructor(
    @ApplicationContext private val context: Context,
    private val syncQueueDao: SyncQueueDao,
    private val repairSyncQueueDao: RepairSyncQueueDao,
    private val cleaningSyncQueueDao: CleaningSyncQueueDao,
    private val hoistCertSyncQueueDao: HoistCertSyncQueueDao
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Runs the upgrade check. The destructive DB work is done on an IO scope;
     * the worker cancellation is done immediately (WorkManager is thread-safe).
     * Safe to call once from Application.onCreate BEFORE re-scheduling workers.
     */
    fun purgeIfUpgraded() {
        val lastSeen = prefs.getInt(KEY_LAST_VERSION_CODE, -1)
        val current = BuildConfig.VERSION_CODE

        if (current <= lastSeen) return

        Log.i(TAG, "New version detected (last=$lastSeen, current=$current). Purging pending syncs.")

        // Cancel both workers (periodic + immediate).
        SyncWorker.cancelSync(context)
        RepairSyncWorker.cancelSync(context)
        CleaningSyncWorker.cancelSync(context)
        HoistCertSyncWorker.cancelSync(context)

        // Clear all queues off the main thread, then persist the new versionCode
        // once the destructive work has actually completed.
        CoroutineScope(Dispatchers.IO).launch {
            syncQueueDao.clearAll()
            repairSyncQueueDao.clearAll()
            cleaningSyncQueueDao.clearAll()
            hoistCertSyncQueueDao.clearAll()
            prefs.edit().putInt(KEY_LAST_VERSION_CODE, current).apply()
            Log.i(TAG, "Pending syncs purged; last seen versionCode set to $current.")
        }
    }

    companion object {
        private const val TAG = "SyncPurgeOnUpgrade"
        private const val PREFS_NAME = "core_insight_sync_prefs"
        private const val KEY_LAST_VERSION_CODE = "last_version_code"
    }
}
