package com.coreinsight.drone.data.repository

import com.coreinsight.drone.domain.util.suspendRunCatching
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.local.dao.HoistCertCacheDao
import com.coreinsight.drone.data.local.entity.*
import com.coreinsight.drone.data.remote.SupabaseHoistCertApi
import com.coreinsight.drone.data.remote.SupabaseStorageApi
import com.coreinsight.drone.data.remote.dto.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.HoistCertRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HoistCertRepositoryImpl @Inject constructor(
    private val api: SupabaseHoistCertApi,
    private val storageApi: SupabaseStorageApi,
    private val tokenStorage: TokenStorage,
    private val cacheDao: HoistCertCacheDao,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : HoistCertRepository {

    override suspend fun getHoistCampaigns(): Result<List<HoistCertCampaign>> = suspendRunCatching {
        // Cache-first (offline navigation): try the network, cache on success, and
        // fall back to the local cache ONLY on a real connectivity failure.
        try {
            val resp = api.getHoistCampaignRows()
            if (!resp.isSuccessful) error("Failed to load hoist campaigns: ${resp.code()}")

            // Photo counts fetched IN PARALLEL (was sequential N+1 → slow list load).
            val campaigns = kotlinx.coroutines.coroutineScope {
                resp.body().orEmpty()
                    .filter { it.status != "hoist_done" }
                    .map { c ->
                        async {
                            val photos = suspendRunCatching {
                                api.getHoistPhotoItemCodes("eq.${c.id}").body().orEmpty().size
                            }.getOrDefault(0)
                            HoistCertCampaign(
                                campaignId = c.id,
                                name = c.name,
                                turbineId = c.turbineId,
                                turbineName = c.turbine?.name,
                                windFarmId = c.windFarmId,
                                windFarmName = c.windFarm?.name,
                                status = c.status ?: "hoist_open",
                                photoCount = photos
                            )
                        }
                    }.awaitAll()
            }
            cacheDao.clearCampaigns()
            cacheDao.upsertCampaigns(campaigns.map { it.toEntity() })
            campaigns
        } catch (e: java.io.IOException) {
            val cached = cacheDao.getCampaigns().map { it.toModel() }
            if (cached.isEmpty()) throw e
            cached
        }
    }

    override suspend fun getHoistCert(campaignId: String): Result<HoistCert> = suspendRunCatching {
        // Offline short-circuit: serve the cache instantly instead of blocking on a timeout.
        if (!networkMonitor.isOnlineNow()) {
            val cached = cacheDao.getHoist(campaignId)
                ?: throw java.io.IOException("Sin conexión y sin datos en caché para esta certificación.")
            return@suspendRunCatching buildHoistFromCache(cached)
        }
        try {
            val campaignDto = api.getCampaignById("eq.$campaignId").body()?.firstOrNull()
                ?: error("Hoist campaign not found")

            // Photo counts per item (one row per photo).
            val countsByItem: Map<String, Int> = suspendRunCatching {
                api.getHoistPhotoItemCodes("eq.$campaignId").body().orEmpty()
                    .mapNotNull { it.itemCode }
                    .groupingBy { it }.eachCount()
            }.getOrDefault(emptyMap())

            // Typed state (passed / measurement) per item_code.
            val stateByItem: Map<String, HoistItemDto> = suspendRunCatching {
                api.getHoistItems("eq.$campaignId").body().orEmpty()
                    .mapNotNull { dto -> dto.itemCode?.let { it to dto } }
                    .toMap()
            }.getOrDefault(emptyMap())

            // Items come from the fixed Kotlin catalog (source of truth for labels / type / unit).
            val items = HoistCertItems.ALL.map { cat ->
                val count = if (cat.capturable) (countsByItem[cat.code] ?: 0) else 0
                val state = stateByItem[cat.code]
                HoistCertItem(
                    itemCode = cat.code,
                    itemLabel = cat.label,
                    parentCode = cat.parentCode,
                    itemType = cat.type,
                    capturable = cat.capturable,
                    level = cat.level,
                    sortOrder = cat.sortOrder,
                    passed = state?.passed,
                    measurementValue = state?.measurementValue,
                    // Unit is from the catalog (source of truth), fall back to stored value.
                    measurementUnit = cat.unit ?: state?.measurementUnit,
                    photoCount = count
                )
            }

            val hoist = HoistCert(
                id = campaignDto.id,
                turbineId = campaignDto.turbineId,
                turbineName = campaignDto.turbine?.name,
                status = HoistCertStatus.fromValue(campaignDto.status ?: "hoist_open"),
                items = items
            )

            // Cache hoist + items for offline access.
            cacheDao.upsertHoist(hoist.toEntity())
            cacheDao.clearItemsForHoist(hoist.id)
            cacheDao.upsertItems(hoist.items.map { it.toEntity(hoist.id) })
            hoist
        } catch (e: java.io.IOException) {
            val cached = cacheDao.getHoist(campaignId) ?: throw e
            buildHoistFromCache(cached)
        }
    }

    /** Assemble a domain HoistCert from the local cache (offline path). */
    private suspend fun buildHoistFromCache(cached: CachedHoistEntity): HoistCert {
        val items = cacheDao.getItemsForHoist(cached.campaignId).map { it.toModel() }
        return HoistCert(
            id = cached.campaignId,
            turbineId = cached.turbineId,
            turbineName = cached.turbineName,
            status = HoistCertStatus.fromValue(cached.status),
            items = items
        )
    }

    override suspend fun upsertItem(
        campaignId: String,
        itemCode: String,
        itemType: String,
        passed: Boolean?,
        measurementValue: String?,
        measurementUnit: String?
    ): Result<String?> = suspendRunCatching {
        val resp = api.upsertHoistItem(
            body = UpsertHoistItemRequest(
                campaignId = campaignId,
                itemCode = itemCode,
                itemType = itemType,
                passed = passed,
                measurementValue = measurementValue,
                measurementUnit = measurementUnit,
                // metadata omitted (null → not serialized by Gson) so merge-duplicates never
                // clobbers the web-managed metadata (selected_for_report, etc.).
                metadata = null
            )
        )
        // 409/400 tolerated as success (idempotencia): the state write goal is still met.
        if (!resp.isSuccessful && resp.code() != 409 && resp.code() != 400) {
            error("Failed to upsert hoist item: ${resp.code()}")
        }
        resp.body()?.firstOrNull()?.id
    }

    override suspend fun registerItemPhoto(
        campaignId: String,
        itemCode: String,
        hoistItemId: String?,
        storagePath: String,
        thumbnailPath: String?,
        filename: String,
        captureOrder: Int,
        capturedAt: String?,
        metadata: Map<String, Any?>?
    ): Result<Unit> = suspendRunCatching {
        val resp = api.registerHoistPhoto(
            RegisterHoistPhotoRequest(
                campaignId = campaignId,
                hoistItemId = hoistItemId,
                itemCode = itemCode,
                storagePath = storagePath,
                thumbnailPath = thumbnailPath,
                filename = filename,
                captureOrder = captureOrder,
                capturedAt = capturedAt,
                metadata = metadata ?: emptyMap()
            )
        )
        if (!resp.isSuccessful && resp.code() != 409 && resp.code() != 400) {
            error("Failed to register hoist photo: ${resp.code()}")
        }
        Unit
    }

    override suspend fun getItemId(campaignId: String, itemCode: String): Result<String?> = suspendRunCatching {
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching null
        val resp = api.getHoistItemId("eq.$campaignId", "eq.$itemCode")
        if (!resp.isSuccessful) return@suspendRunCatching null
        resp.body()?.firstOrNull()?.id
    }

    override suspend fun markInProgress(campaignId: String): Result<Unit> = suspendRunCatching {
        // Best-effort / idempotent: only promote open → in_progress. Skip offline.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        val current = api.getCampaignById("eq.$campaignId").body()?.firstOrNull()?.status
        if (current == "hoist_open") {
            api.setCampaignStatus(SetCampaignStatusRequest(campaignId, "hoist_in_progress"))
        }
        Unit
    }

    override suspend fun finalizeHoistCert(campaignId: String): Result<Unit> = suspendRunCatching {
        val resp = api.setCampaignStatus(SetCampaignStatusRequest(campaignId, "hoist_done"))
        if (!resp.isSuccessful) {
            val code = resp.code()
            val err = resp.errorBody()?.string()
            error("No se pudo finalizar la certificación (HTTP $code${if (err != null) ": $err" else ""})")
        }
        Unit
    }

    override suspend fun uploadHoistPhoto(filePath: String, storagePath: String): Result<String> = suspendRunCatching {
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
            val code = resp.code()
            val err = resp.errorBody()?.string().orEmpty()
            val duplicate = code == 409 ||
                (code == 400 && (err.contains("Duplicate", ignoreCase = true) ||
                    err.contains("already exists", ignoreCase = true)))
            if (!duplicate) error("Upload failed: $code")
        }
        "$BUCKET/$storagePath"
    }

    override suspend fun getItemPhotos(campaignId: String, itemCode: String): Result<List<HoistCertPhoto>> = suspendRunCatching {
        // Offline: no remote gallery to fetch. Optimistic locals are handled by the VM.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching emptyList()
        val resp = api.getHoistPhotos("eq.$campaignId", "eq.$itemCode")
        if (!resp.isSuccessful) error("Failed to load item photos: ${resp.code()}")
        resp.body().orEmpty()
            .filter { !it.storagePath.isNullOrBlank() }
            .map { dto ->
                val full = publicUrl(dto.storagePath!!)
                HoistCertPhoto(
                    id = dto.id ?: dto.storagePath,
                    url = full,
                    thumbnailUrl = dto.thumbnailPath?.let { publicUrl(it) } ?: full,
                    filename = dto.filename,
                    captureOrder = dto.captureOrder ?: 0
                )
            }
    }

    override suspend fun deleteItemPhoto(photoId: String): Result<Unit> = suspendRunCatching {
        val resp = api.deleteHoistPhoto("eq.$photoId")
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

private fun HoistCertCampaign.toEntity() = CachedHoistCampaignEntity(
    campaignId = campaignId,
    name = name,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmId = windFarmId,
    windFarmName = windFarmName,
    status = status,
    photoCount = photoCount
)

private fun CachedHoistCampaignEntity.toModel() = HoistCertCampaign(
    campaignId = campaignId,
    name = name,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmId = windFarmId,
    windFarmName = windFarmName,
    status = status,
    photoCount = photoCount
)

private fun HoistCert.toEntity() = CachedHoistEntity(
    campaignId = id,
    turbineId = turbineId,
    turbineName = turbineName,
    status = status.value
)

private fun HoistCertItem.toEntity(campaignId: String) = CachedHoistItemEntity(
    itemKey = "$campaignId#$itemCode",
    campaignId = campaignId,
    itemCode = itemCode,
    itemLabel = itemLabel,
    parentCode = parentCode,
    itemType = itemType.value,
    capturable = capturable,
    level = level,
    sortOrder = sortOrder,
    passed = passed,
    measurementValue = measurementValue,
    measurementUnit = measurementUnit,
    photoCount = photoCount
)

private fun CachedHoistItemEntity.toModel(): HoistCertItem {
    // Catalog is the source of truth for label / type / capturable / unit (override stale cache).
    val cat = HoistCertItems.byCode(itemCode)
    return HoistCertItem(
        itemCode = itemCode,
        itemLabel = cat?.label ?: itemLabel,
        parentCode = cat?.parentCode ?: parentCode,
        itemType = cat?.type ?: HoistItemType.fromValue(itemType),
        capturable = cat?.capturable ?: capturable,
        level = cat?.level ?: level,
        sortOrder = cat?.sortOrder ?: sortOrder,
        passed = passed,
        measurementValue = measurementValue,
        measurementUnit = cat?.unit ?: measurementUnit,
        photoCount = photoCount
    )
}
