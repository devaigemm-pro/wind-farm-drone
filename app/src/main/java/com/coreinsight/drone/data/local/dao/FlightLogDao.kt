package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.FlightLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FlightLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: FlightLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<FlightLogEntity>)

    @Query("SELECT * FROM flight_log WHERE campaign_id = :campaignId ORDER BY timestamp ASC")
    suspend fun getForCampaign(campaignId: String): List<FlightLogEntity>

    @Query("SELECT * FROM flight_log WHERE campaign_id = :campaignId AND turbine_id = :turbineId ORDER BY timestamp ASC")
    suspend fun getForMission(campaignId: String, turbineId: String): List<FlightLogEntity>

    @Query("SELECT * FROM flight_log ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentLogsFlow(limit: Int = 50): Flow<List<FlightLogEntity>>

    @Query("DELETE FROM flight_log WHERE campaign_id = :campaignId")
    suspend fun clearForCampaign(campaignId: String)
}
