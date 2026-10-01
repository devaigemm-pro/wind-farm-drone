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
        CachedRepairStageEntity::class
    ],
    version = 11,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun capturedPhotoDao(): CapturedPhotoDao
    abstract fun flightLogDao(): FlightLogDao
    abstract fun repairSyncQueueDao(): RepairSyncQueueDao
    abstract fun repairCacheDao(): RepairCacheDao

    companion object {
        const val DATABASE_NAME = "core_insight_drone.db"
    }
}
