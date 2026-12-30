package com.coreinsight.drone.di

import android.content.Context
import androidx.room.Room
import com.coreinsight.drone.data.local.AppDatabase
import com.coreinsight.drone.data.local.dao.CapturedPhotoDao
import com.coreinsight.drone.data.local.dao.FlightLogDao
import com.coreinsight.drone.data.local.dao.CleaningCacheDao
import com.coreinsight.drone.data.local.dao.CleaningSyncQueueDao
import com.coreinsight.drone.data.local.dao.HoistCertCacheDao
import com.coreinsight.drone.data.local.dao.HoistCertSyncQueueDao
import com.coreinsight.drone.data.local.dao.RepairCacheDao
import com.coreinsight.drone.data.local.dao.RepairSyncQueueDao
import com.coreinsight.drone.data.local.dao.SyncQueueDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            AppDatabase.DATABASE_NAME
        )
            // Schemas are now exported to app/schemas (see build.gradle `room.schemaLocation`).
            // Destructive fallback is retained ON PURPOSE: there is no exported migration
            // history for v1..v11, so a hand-written migration could mismatch an existing
            // device DB and crash on open. The sync queues are already purged on every app
            // upgrade (SyncPurgeOnUpgrade) and the repair/cache tables are a rebuildable
            // mirror of Supabase, so destructive recreation is non-destructive in practice.
            // TODO(migrations): once v12+ ships, add explicit Migration(11,12)… objects here
            // and drop this fallback so future upgrades preserve any new local-only tables.
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    @Singleton
    fun provideSyncQueueDao(database: AppDatabase): SyncQueueDao {
        return database.syncQueueDao()
    }

    @Provides
    @Singleton
    fun provideCapturedPhotoDao(database: AppDatabase): CapturedPhotoDao {
        return database.capturedPhotoDao()
    }

    @Provides
    @Singleton
    fun provideFlightLogDao(database: AppDatabase): FlightLogDao {
        return database.flightLogDao()
    }

    @Provides
    @Singleton
    fun provideRepairSyncQueueDao(database: AppDatabase): RepairSyncQueueDao {
        return database.repairSyncQueueDao()
    }

    @Provides
    @Singleton
    fun provideRepairCacheDao(database: AppDatabase): RepairCacheDao {
        return database.repairCacheDao()
    }

    @Provides
    @Singleton
    fun provideCleaningSyncQueueDao(database: AppDatabase): CleaningSyncQueueDao {
        return database.cleaningSyncQueueDao()
    }

    @Provides
    @Singleton
    fun provideCleaningCacheDao(database: AppDatabase): CleaningCacheDao {
        return database.cleaningCacheDao()
    }

    @Provides
    @Singleton
    fun provideHoistCertSyncQueueDao(database: AppDatabase): HoistCertSyncQueueDao {
        return database.hoistCertSyncQueueDao()
    }

    @Provides
    @Singleton
    fun provideHoistCertCacheDao(database: AppDatabase): HoistCertCacheDao {
        return database.hoistCertCacheDao()
    }
}
