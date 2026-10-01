package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.*

interface WindFarmRepository {
    suspend fun getWindFarms(): Result<List<WindFarm>>
    suspend fun getTurbinesForFarm(windFarmId: String): Result<List<Turbine>>
    suspend fun getTurbineWithBlades(turbineId: String): Result<Turbine>
    suspend fun getFlightConfig(modelName: String): Result<TurbineModelFlightConfig>
    suspend fun getAllFlightConfigs(): Result<List<TurbineModelFlightConfig>>
}
