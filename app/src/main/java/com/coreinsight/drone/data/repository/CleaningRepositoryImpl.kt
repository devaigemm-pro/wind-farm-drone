package com.coreinsight.drone.data.repository

import com.coreinsight.drone.domain.util.suspendRunCatching
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.local.dao.CleaningCacheDao
import com.coreinsight.drone.data.local.entity.*
import com.coreinsight.drone.data.remote.SupabaseCleaningApi
import com.coreinsight.drone.data.remote.SupabaseStorageApi
import com.coreinsight.drone.data.remote.dto.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.CleaningRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CleaningRepositoryImpl @Inject constructor(
    private val api: SupabaseCleaningApi,
    private val storageApi: SupabaseStorageApi,
    private val tokenStorage: TokenStorage,
    private val cacheDao: CleaningCacheDao,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : CleaningRepository {

    override suspend fun getCleaningCampaigns(): Result<List<CleaningCampaign>> = suspendRunCatching {
        // Cache-first (offline navigation): try the network, cache on success, and
        // fall back to the local cache when there's no signal.
        try {
            val resp = api.getCleaningCampaignRows()
            if (!resp.isSuccessful) error("Failed to load cleaning campaigns: ${resp.code()}")

            // Photo counts fetched IN PARALLEL (was sequential N+1 → slow list load).
            val campaigns = kotlinx.coroutines.coroutineScope {
                resp.body().orEmpty()
                    // Defensive: only active campaigns, never finalized.
                    .filter { it.status != "cleaning_done" }
                    .map { c ->
                        async {
                            val photos = suspendRunCatching {
                                api.getCleaningPhotoZoneCodes("eq.${c.id}").body().orEmpty().size
                            }.getOrDefault(0)
                            CleaningCampaign(
                                campaignId = c.id,
                                name = c.name,
                                turbineId = c.turbineId,
                                turbineName = c.turbine?.name,
                                windFarmId = c.windFarmId,
                                windFarmName = c.windFarm?.name,
                                status = c.status ?: "cleaning_open",
                                photoCount = photos
                            )
                        }
                    }.awaitAll()
            }
            cacheDao.clearCampaigns()
            cacheDao.upsertCampaigns(campaigns.map { it.toEntity() })
            campaigns
        } catch (e: java.io.IOException) {
            // Fall back to cache ONLY on a real connectivity failure — not on parse
            // errors / HTTP 4xx-5xx / RLS, which must surface instead of serving stale data.
            val cached = cacheDao.getCampaigns().map { it.toModel() }
            if (cached.isEmpty()) throw e
            cached
        }
    }

    override suspend fun getCleaning(campaignId: String): Result<Cleaning> = suspendRunCatching {
        // Offline short-circuit: serve the cache instantly instead of blocking on a timeout.
        if (!networkMonitor.isOnlineNow()) {
            val cached = cacheDao.getCleaning(campaignId)
                ?: throw java.io.IOException("Sin conexión y sin datos en caché para esta limpieza.")
            return@suspendRunCatching buildCleaningFromCache(cached)
        }
        try {
            val campaignDto = api.getCampaignById("eq.$campaignId").body()?.firstOrNull()
                ?: error("Cleaning campaign not found")

            // Single call for all photo zone codes → counts per zone in memory.
            val countsByZone: Map<String, Int> = suspendRunCatching {
                api.getCleaningPhotoZoneCodes("eq.$campaignId").body().orEmpty()
                    .mapNotNull { it.zoneCode }
                    .groupingBy { it }.eachCount()
            }.getOrDefault(emptyMap())

            // Zones come from the fixed Kotlin catalog (source of truth for labels).
            val zones = CleaningZones.ALL.map { cat ->
                val count = if (cat.capturable) (countsByZone[cat.code] ?: 0) else 0
                CleaningZone(
                    zoneCode = cat.code,
                    zoneLabel = cat.label,
                    parentCode = cat.parentCode,
                    capturable = cat.capturable,
                    sortOrder = cat.sortOrder,
                    status = if (count > 0) CleaningZoneStatus.IN_PROGRESS else CleaningZoneStatus.PENDING,
                    photoCount = count
                )
            }

            val cleaning = Cleaning(
                id = campaignDto.id,
                turbineId = campaignDto.turbineId,
                turbineName = campaignDto.turbine?.name,
                status = CleaningStatus.fromValue(campaignDto.status ?: "cleaning_open"),
                zones = zones
            )

            // Cache cleaning + zones for offline access.
            cacheDao.upsertCleaning(cleaning.toEntity())
            cacheDao.clearZonesForCleaning(cleaning.id)
            cacheDao.upsertZones(cleaning.zones.map { it.toEntity(cleaning.id) })
            cleaning
        } catch (e: java.io.IOException) {
            // Only fall back to cache on a real connectivity failure — NOT on parse errors
            // or HTTP 4xx/5xx, which would otherwise serve stale data.
            val cached = cacheDao.getCleaning(campaignId) ?: throw e
            buildCleaningFromCache(cached)
        }
    }

    /** Assemble a domain Cleaning from the local cache (offline path). */
    private suspend fun buildCleaningFromCache(cached: CachedCleaningEntity): Cleaning {
        val zones = cacheDao.getZonesForCleaning(cached.campaignId).map { it.toModel() }
        return Cleaning(
            id = cached.campaignId,
            turbineId = cached.turbineId,
            turbineName = cached.turbineName,
            status = CleaningStatus.fromValue(cached.status),
            zones = zones
        )
    }

    override suspend fun registerZonePhoto(
        campaignId: String,
        zoneCode: String,
        storagePath: String,
        thumbnailPath: String?,
        filename: String,
        captureOrder: Int,
        capturedAt: String?,
        metadata: Map<String, Any?>?
    ): Result<Unit> = suspendRunCatching {
        val resp = api.registerCleaningPhoto(
            RegisterCleaningPhotoRequest(
                campaignId = campaignId,
                zoneCode = zoneCode,
                storagePath = storagePath,
                thumbnailPath = thumbnailPath,
                filename = filename,
                captureOrder = captureOrder,
                capturedAt = capturedAt,
                // metadata inicial = {} (la web maneja selected_for_report, no la app).
                metadata = metadata ?: emptyMap()
            )
        )
        // A duplicate register means the photo was ALREADY registered — the goal is met.
        // Treat 409/400 as success (idempotencia), so a retry never becomes a stuck zombie.
        if (!resp.isSuccessful && resp.code() != 409 && resp.code() != 400) {
            error("Failed to register cleaning photo: ${resp.code()}")
        }
        Unit
    }

    override suspend fun markInProgress(campaignId: String): Result<Unit> = suspendRunCatching {
        // Best-effort / idempotent: only promote open → in_progress. Skip offline.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        val current = api.getCampaignById("eq.$campaignId").body()?.firstOrNull()?.status
        if (current == "cleaning_open") {
            api.setCampaignStatus(SetCampaignStatusRequest(campaignId, "cleaning_in_progress"))
        }
        Unit
    }

    override suspend fun finalizeCleaning(campaignId: String): Result<Unit> = suspendRunCatching {
        val resp = api.setCampaignStatus(SetCampaignStatusRequest(campaignId, "cleaning_done"))
        if (!resp.isSuccessful) {
            val code = resp.code()
            val err = resp.errorBody()?.string()
            error("No se pudo finalizar la limpieza (HTTP $code${if (err != null) ": $err" else ""})")
        }
        Unit
    }

    override suspend fun uploadCleaningPhoto(filePath: String, storagePath: String): Result<String> = suspendRunCatching {
        val file = File(filePath)
        if (!file.exists()) error("File not found: $filePath")
        val body = file.asRequestBody("image/jpeg".toMediaType())
        val resp = storageApi.uploadFile(
            contentType = "image/jpeg",
            bucket = BUCKET,
            path = storagePath,
            file = body
        )
        if (!resp.isSuccessful) {
            // Only "object already exists" counts as success. Some Storage versions answer
            // 400 with a body containing "Duplicate", so inspect it (once).
            val code = resp.code()
            val errBody = resp.errorBody()?.string().orEmpty()
            val alreadyExists = code == 409 ||
                (code == 400 && (errBody.contains("Duplicate", ignoreCase = true) ||
                    errBody.contains("already exists", ignoreCase = true)))
            if (!alreadyExists) error("Upload failed: $code")
        }
        "$BUCKET/$storagePath"
    }

    override suspend fun getZonePhotos(campaignId: String, zoneCode: String): Result<List<CleaningPhoto>> = suspendRunCatching {
        // Offline: there is no remote gallery to fetch. Local optimistic photos are
        // handled by the ViewModel, so return empty instead of blocking on the network.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching emptyList()
        val resp = api.getCleaningPhotos("eq.$campaignId", "eq.$zoneCode")
        if (!resp.isSuccessful) error("Failed to load zone photos: ${resp.code()}")
        resp.body().orEmpty()
            .filter { !it.storagePath.isNullOrBlank() }
            .map { dto ->
                val full = publicUrl(dto.storagePath!!)
                CleaningPhoto(
                    id = dto.id ?: dto.storagePath,
                    url = full,
                    thumbnailUrl = dto.thumbnailPath?.let { publicUrl(it) } ?: full,
                    filename = dto.filename,
                    captureOrder = dto.captureOrder ?: 0
                )
            }
    }

    override suspend fun deleteZonePhoto(photoId: String): Result<Unit> = suspendRunCatching {
        val resp = api.deleteCleaningPhoto("eq.$photoId")
        if (!resp.isSuccessful) error("Failed to delete photo: ${resp.code()}")
        Unit
    }

    /** Public Storage URL for a path relative to the (public) inspection-photos bucket. */
    private fun publicUrl(storagePath: String): String {
        val base = com.coreinsight.drone.BuildConfig.SUPABASE_URL.trimEnd('/')
        val clean = storagePath.removePrefix("$BUCKET/")
        return "$base/storage/v1/object/public/$BUCKET/$clean"
    }

    companion object {
        private const val BUCKET = "inspection-photos"
    }
}

// ─── Offline cache mappers ────────────────────────────────────────

private fun CleaningCampaign.toEntity() = CachedCleaningCampaignEntity(
    campaignId = campaignId,
    name = name,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmId = windFarmId,
    windFarmName = windFarmName,
    status = status,
    photoCount = photoCount
)

private fun CachedCleaningCampaignEntity.toModel() = CleaningCampaign(
    campaignId = campaignId,
    name = name,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmId = windFarmId,
    windFarmName = windFarmName,
    status = status,
    photoCount = photoCount
)

private fun Cleaning.toEntity() = CachedCleaningEntity(
    campaignId = id,
    turbineId = turbineId,
    turbineName = turbineName,
    status = status.value
)

private fun CleaningZone.toEntity(campaignId: String) = CachedCleaningZoneEntity(
    zoneKey = "$campaignId#$zoneCode",
    campaignId = campaignId,
    zoneCode = zoneCode,
    zoneLabel = zoneLabel,
    parentCode = parentCode,
    capturable = capturable,
    sortOrder = sortOrder,
    status = status.value,
    photoCount = photoCount
)

private fun CachedCleaningZoneEntity.toModel(): CleaningZone {
    // Catalog is the source of truth for label / capturable (override stale cached values).
    val cat = CleaningZones.byCode(zoneCode)
    return CleaningZone(
        zoneCode = zoneCode,
        zoneLabel = cat?.label ?: zoneLabel,
        parentCode = cat?.parentCode ?: parentCode,
        capturable = cat?.capturable ?: capturable,
        sortOrder = cat?.sortOrder ?: sortOrder,
        status = CleaningZoneStatus.fromValue(status),
        photoCount = photoCount
    )
}
