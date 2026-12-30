package com.coreinsight.drone.di

import android.content.Context
import androidx.room.Room
import com.coreinsight.drone.data.local.AppDatabase
import com.coreinsight.drone.data.local.AppMigrations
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
            // Offline sync queues live in this DB (photos captured but not yet uploaded),
            // so a blanket destructive fallback would lose field data on upgrade.
            // - v1..v12 have no exported schema history, so they cannot be migrated:
            //   those (old) installs are recreated.
            // - From v13 on, every schema change MUST ship an explicit Migration added to
            //   `addMigrations(...)`; without it Room throws at open and CI/tests catch it
            //   (schemas are exported to app/schemas).
            // - Downgrade (dev installing an older build) recreates the DB.
            .addMigrations(*AppMigrations.ALL)
            .fallbackToDestructiveMigrationFrom(*(1..12).toList().toIntArray())
            .fallbackToDestructiveMigrationOnDowngrade()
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
