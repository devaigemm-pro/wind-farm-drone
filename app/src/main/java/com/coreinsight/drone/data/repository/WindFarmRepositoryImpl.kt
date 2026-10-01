package com.coreinsight.drone.data.repository

import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.dto.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.WindFarmRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WindFarmRepositoryImpl @Inject constructor(
    private val api: SupabaseRestApi,
    private val tokenStorage: TokenStorage
) : WindFarmRepository {

    private fun getToken(): String =
        tokenStorage.getBearerToken() ?: throw IllegalStateException("Not authenticated")

    override suspend fun getWindFarms(): Result<List<WindFarm>> {
        return try {
            val response = api.getWindFarms(token = getToken())

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch wind farms: ${response.code()}"))
            }

            val farms = response.body()?.map { it.toDomain() } ?: emptyList()
            Result.success(farms)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getTurbinesForFarm(windFarmId: String): Result<List<Turbine>> {
        return try {
            val response = api.getTurbines(
                token = getToken(),
                windFarmFilter = "eq.$windFarmId"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch turbines: ${response.code()}"))
            }

            val turbines = response.body()?.map { it.toDomain() } ?: emptyList()
            Result.success(turbines)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getTurbineWithBlades(turbineId: String): Result<Turbine> {
        return try {
            val response = api.getTurbineById(
                token = getToken(),
                idFilter = "eq.$turbineId"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch turbine: ${response.code()}"))
            }

            val turbine = response.body()?.firstOrNull()?.toDomain()
                ?: return Result.failure(Exception("Turbine not found"))

            Result.success(turbine)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getFlightConfig(modelName: String): Result<TurbineModelFlightConfig> {
        return try {
            val response = api.getFlightConfigByModel(
                token = getToken(),
                modelFilter = "eq.$modelName"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch flight config: ${response.code()}"))
            }

            val config = response.body()?.firstOrNull()?.toDomain()
                ?: return Result.failure(Exception("Flight config not found for model: $modelName"))

            Result.success(config)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getAllFlightConfigs(): Result<List<TurbineModelFlightConfig>> {
        return try {
            val response = api.getFlightConfigs(token = getToken())

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to fetch flight configs: ${response.code()}"))
            }

            val configs = response.body()?.map { it.toDomain() } ?: emptyList()
            Result.success(configs)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ─── Mappers ─────────────────────────────────────────────────

    private fun WindFarmDto.toDomain() = WindFarm(
        id = id,
        name = name,
        latitude = latitude,
        longitude = longitude,
        country = country
    )

    private fun TurbineDto.toDomain() = Turbine(
        id = id,
        windFarmId = windFarmId,
        name = name,
        model = model,
        powerKw = powerKw,
        latitude = latitude ?: 0.0,
        longitude = longitude ?: 0.0,
        hubHeight = hubHeight,
        anticlockwise = anticlockwise ?: false,
        blades = blades?.map { it.toDomain() } ?: emptyList()
    )

    private fun BladeDto.toDomain() = Blade(
        id = id,
        turbineId = turbineId,
        position = position,
        serialNumber = serialNumber,
        lengthMeters = lengthMeters
    )

    private fun FlightConfigDto.toDomain() = TurbineModelFlightConfig(
        id = id,
        modelName = modelName,
        hubHeightM = hubHeightM ?: 80.0,
        rotorDiameterM = rotorDiameterM ?: 90.0,
        bladeLengthM = bladeLengthM ?: 44.0,
        captureDistanceM = captureDistanceM ?: 4.0,
        overlapPercent = overlapPercent ?: 75.0,
        photosPerFace = photosPerFace ?: 20,
        preferredCamera = PreferredCamera.fromValue(preferredCamera ?: "tele_70mm"),
        flightSpeedMs = flightSpeedMs ?: 2.0,
        gimbalPitchLe = gimbalPitchLe ?: -90.0,
        gimbalPitchTe = gimbalPitchTe ?: -90.0,
        gimbalPitchSs = gimbalPitchSs ?: 0.0,
        gimbalPitchPs = gimbalPitchPs ?: 0.0,
        notes = notes
    )
}
