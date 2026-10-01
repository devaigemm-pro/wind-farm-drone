package com.coreinsight.drone.data.local.dao

import androidx.room.*
import com.coreinsight.drone.data.local.entity.CapturedPhotoEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CapturedPhotoDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CapturedPhotoEntity): Long

    @Update
    suspend fun update(entity: CapturedPhotoEntity)

    @Query("SELECT * FROM captured_photos WHERE campaign_id = :campaignId ORDER BY flight_plan_order ASC")
    suspend fun getForCampaign(campaignId: String): List<CapturedPhotoEntity>

    @Query("SELECT * FROM captured_photos WHERE campaign_id = :campaignId AND blade_id = :bladeId AND face = :face ORDER BY flight_plan_order ASC")
    suspend fun getForBladeFace(campaignId: String, bladeId: String, face: String): List<CapturedPhotoEntity>

    @Query("SELECT COUNT(*) FROM captured_photos WHERE campaign_id = :campaignId")
    suspend fun getCountForCampaign(campaignId: String): Int

    @Query("SELECT COUNT(*) FROM captured_photos WHERE campaign_id = :campaignId AND uploaded = 1")
    suspend fun getUploadedCount(campaignId: String): Int

    @Query("SELECT * FROM captured_photos WHERE uploaded = 0 ORDER BY created_at ASC")
    suspend fun getNotUploaded(): List<CapturedPhotoEntity>

    @Query("SELECT * FROM captured_photos WHERE campaign_id = :campaignId ORDER BY flight_plan_order DESC LIMIT :limit")
    fun getRecentPhotosFlow(campaignId: String, limit: Int = 10): Flow<List<CapturedPhotoEntity>>

    @Query("UPDATE captured_photos SET uploaded = 1, remote_storage_path = :storagePath WHERE id = :id")
    suspend fun markUploaded(id: Long, storagePath: String)

    @Query("UPDATE captured_photos SET registered = 1 WHERE id = :id")
    suspend fun markRegistered(id: Long)

    @Query("SELECT COUNT(*) FROM captured_photos WHERE campaign_id = :campaignId AND quality != 'ok'")
    suspend fun getFailedQualityCount(campaignId: String): Int

    @Query("DELETE FROM captured_photos WHERE campaign_id = :campaignId")
    suspend fun clearForCampaign(campaignId: String)
}
