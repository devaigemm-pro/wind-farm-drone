package com.coreinsight.drone.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.coreinsight.drone.data.local.dao.*
import com.coreinsight.drone.data.local.entity.*

@Database(
    entities = [
        SyncQueueEntity::class,
        CapturedPhotoEntity::class,
        FlightLogEntity::class,
        RepairSyncQueueEntity::class,
        CachedRepairCampaignEntity::class,
        CachedWorkOrderEntity::class,
        CachedRepairEntity::class,
        CachedRepairStageEntity::class,
        // ─── Cleaning module ───
        CleaningSyncQueueEntity::class,
        CachedCleaningCampaignEntity::class,
        CachedCleaningEntity::class,
        CachedCleaningZoneEntity::class,
        // ─── Hoist-certification module ───
        HoistCertSyncQueueEntity::class,
        CachedHoistCampaignEntity::class,
        CachedHoistEntity::class,
        CachedHoistItemEntity::class
    ],
    // v13: added the hoist-certification module tables (hoist_sync_queue + cached_hoist*).
    // Room validates the schema HASH, so this bump is MANDATORY in the same change
    // as the new @Entity classes. From v13 on, changes need an explicit Migration in
    // AppMigrations (the sync queues hold un-uploaded photos and must be preserved).
    version = 13,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun capturedPhotoDao(): CapturedPhotoDao
    abstract fun flightLogDao(): FlightLogDao
    abstract fun repairSyncQueueDao(): RepairSyncQueueDao
    abstract fun repairCacheDao(): RepairCacheDao
    abstract fun cleaningSyncQueueDao(): CleaningSyncQueueDao
    abstract fun cleaningCacheDao(): CleaningCacheDao
    abstract fun hoistCertSyncQueueDao(): HoistCertSyncQueueDao
    abstract fun hoistCertCacheDao(): HoistCertCacheDao

    companion object {
        const val DATABASE_NAME = "core_insight_drone.db"
    }
}
