package com.coreinsight.drone.di

import android.content.Context
import androidx.room.Room
import com.coreinsight.drone.data.local.AppDatabase
import com.coreinsight.drone.data.local.dao.CapturedPhotoDao
import com.coreinsight.drone.data.local.dao.FlightLogDao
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
}
