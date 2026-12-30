package com.coreinsight.drone.di

import com.coreinsight.drone.data.repository.AuthRepositoryImpl
import com.coreinsight.drone.data.repository.CampaignRepositoryImpl
import com.coreinsight.drone.data.repository.PhotoRepositoryImpl
import com.coreinsight.drone.data.repository.WindFarmRepositoryImpl
import com.coreinsight.drone.domain.repository.AuthRepository
import com.coreinsight.drone.domain.repository.CampaignRepository
import com.coreinsight.drone.domain.repository.PhotoRepository
import com.coreinsight.drone.domain.repository.WindFarmRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: AuthRepositoryImpl): AuthRepository

    @Binds
    @Singleton
    abstract fun bindCampaignRepository(impl: CampaignRepositoryImpl): CampaignRepository

    @Binds
    @Singleton
    abstract fun bindWindFarmRepository(impl: WindFarmRepositoryImpl): WindFarmRepository

    @Binds
    @Singleton
    abstract fun bindPhotoRepository(impl: PhotoRepositoryImpl): PhotoRepository

    @Binds
    @Singleton
    abstract fun bindRepairRepository(
        impl: com.coreinsight.drone.data.repository.RepairRepositoryImpl
    ): com.coreinsight.drone.domain.repository.RepairRepository

    @Binds
    @Singleton
    abstract fun bindCleaningRepository(
        impl: com.coreinsight.drone.data.repository.CleaningRepositoryImpl
    ): com.coreinsight.drone.domain.repository.CleaningRepository

    @Binds
    @Singleton
    abstract fun bindHoistCertRepository(
        impl: com.coreinsight.drone.data.repository.HoistCertRepositoryImpl
    ): com.coreinsight.drone.domain.repository.HoistCertRepository
}
