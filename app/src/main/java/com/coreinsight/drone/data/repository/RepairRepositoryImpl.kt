package com.coreinsight.drone.data.repository

import com.coreinsight.drone.domain.util.suspendRunCatching
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.local.dao.RepairCacheDao
import com.coreinsight.drone.data.local.entity.*
import com.coreinsight.drone.data.remote.SupabaseRepairApi
import com.coreinsight.drone.data.remote.SupabaseStorageApi
import com.coreinsight.drone.data.remote.dto.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.RepairRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RepairRepositoryImpl @Inject constructor(
    private val api: SupabaseRepairApi,
    private val storageApi: SupabaseStorageApi,
    private val tokenStorage: TokenStorage,
    private val cacheDao: RepairCacheDao,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : RepairRepository {



    override suspend fun getRepairCampaigns(): Result<List<RepairCampaign>> = suspendRunCatching {
        // Cache-first (offline navigation): try the network, cache on success, and
        // fall back to the local cache when there's no signal.
        try {
            val resp = api.getRepairCampaignRows()
            if (!resp.isSuccessful) error("Failed to load repair campaigns: ${resp.code()}")

            // Work orders fetched IN PARALLEL (was sequential N+1 → slow list load).
            val campaigns = kotlinx.coroutines.coroutineScope {
                resp.body().orEmpty()
                    .filter { !it.quoteId.isNullOrBlank() }
                    // Defensive: only active campaigns (open / in progress), never finalized.
                    .filter { it.status != "repair_done" }
                    .map { c ->
                        async {
                            val wos = api.getWorkOrdersByQuote("eq.${c.quoteId}").body().orEmpty()
                            val completed = wos.count { it.repair?.status == "completed" }
                            RepairCampaign(
                                quoteId = c.quoteId!!,
                                turbineId = c.turbineId,
                                turbineName = c.turbine?.name,
                                windFarmId = c.windFarmId,
                                windFarmName = c.windFarm?.name,
                                status = c.status ?: "repair_open",
                                defectCount = wos.size,
                                completedCount = completed
                            )
                        }
                    }.awaitAll()
            }
            // Refresh the cache with what we just loaded.
            cacheDao.clearCampaigns()
            cacheDao.upsertCampaigns(campaigns.map { it.toEntity() })
            campaigns
        } catch (e: java.io.IOException) {
            // Fall back to cache ONLY on a real connectivity failure — not on parse
            // errors / HTTP 4xx-5xx / RLS, which must surface instead of serving stale data.
            val cached = cacheDao.getCampaigns().map { it.toModel() }
            if (cached.isEmpty()) throw e   // nothing cached → surface the error
            cached
        }
    }

    override suspend fun getWorkOrdersForCampaign(quoteId: String): Result<List<RepairWorkOrder>> = suspendRunCatching {
        try {
            getWorkOrdersFromNetwork(quoteId).also { orders ->
                cacheDao.clearWorkOrdersForQuote(quoteId)
                cacheDao.upsertWorkOrders(orders.map { it.toEntity(quoteId) })
            }
        } catch (e: java.io.IOException) {
            // Offline fallback only on real connectivity failure (see getRepair).
            val cached = cacheDao.getWorkOrdersForQuote(quoteId).map { it.toModel() }
            if (cached.isEmpty()) throw e
            cached
        }
    }

    private suspend fun getWorkOrdersFromNetwork(quoteId: String): List<RepairWorkOrder> {
        val resp = api.getWorkOrdersByQuote("eq.$quoteId")
        if (!resp.isSuccessful) error("Failed to load work orders: ${resp.code()}")
        val raw = resp.body().orEmpty()

        // Derive defect codes (A1, A2, B1...) like the web ANALYZE screen:
        // per blade, numbered by distance_from_root ascending.
        // (mirrors useTurbineInspection: .order('distance_from_root') + per-blade counter)
        val bladeCounters = mutableMapOf<String, Int>()
        val codeByWorkOrder = raw
            .sortedWith(
                compareBy(
                    { it.defect?.inspection?.blade?.position ?: Int.MAX_VALUE },
                    { it.defect?.distanceFromRoot ?: Double.MAX_VALUE }
                )
            )
            .associate { wo ->
                val letter = when (wo.defect?.inspection?.blade?.position) {
                    1 -> "A"; 2 -> "B"; 3 -> "C"; else -> "?"
                }
                val n = (bladeCounters[letter] ?: 0) + 1
                bladeCounters[letter] = n
                wo.id to "$letter$n"
            }

        // Source of truth for the visible code = defect.defect_number + defect_identifier
        // (maintained by the web, loaded from the defect sheet). Best-effort: the columns
        // may not exist yet, so query separately and ignore failures.
        val defectNumberById = mutableMapOf<String, String>()
        val defectIdentifierById = mutableMapOf<String, String>()
        suspendRunCatching {
            val ids = raw.mapNotNull { it.defectId }.distinct()
            if (ids.isNotEmpty()) {
                val defectResp = api.getDefectNumbers("in.(${ids.joinToString(",")})")
                if (defectResp.isSuccessful) {
                    defectResp.body().orEmpty().forEach { d ->
                        if (!d.defectNumber.isNullOrBlank()) defectNumberById[d.id] = d.defectNumber
                        if (!d.defectIdentifier.isNullOrBlank()) defectIdentifierById[d.id] = d.defectIdentifier
                    }
                }
            }
        }

        return raw.map { wo ->
            val existingRepair = wo.repair
            // Prefer the web-maintained defect_number; fall back to the derived code.
            val code = wo.defectId?.let { defectNumberById[it] } ?: codeByWorkOrder[wo.id]
            val identifier = wo.defectId?.let { defectIdentifierById[it] }
            RepairWorkOrder(
                workOrderId = wo.id,
                defectId = wo.defectId,
                turbineId = wo.turbineId,
                turbineName = wo.turbine?.name,
                windFarmName = null,
                bladeSide = wo.bladeSide,
                bladePosition = wo.defect?.inspection?.blade?.position,
                bladeSerial = wo.defect?.inspection?.blade?.serialNumber,
                defectType = wo.defect?.type,
                defectDescription = wo.defect?.description,
                defectSeverity = wo.defect?.severity,
                defectSide = wo.defect?.side,
                defectRadius = wo.defect?.distanceFromRoot,
                defectCode = code,
                defectIdentifier = identifier,
                status = wo.status ?: "open",
                repairId = existingRepair?.id,
                repairStatus = existingRepair?.status
            )
        }
    }

    override suspend fun startOrGetRepair(
        workOrderId: String,
        defectId: String?,
        turbineId: String?,
        technicianId: String
    ): Result<Repair> = suspendRunCatching {
        // Offline short-circuit: don't wait for a network timeout. Serve the cached repair
        // instantly if it was already opened online at least once.
        if (!networkMonitor.isOnlineNow()) {
            val cached = cacheDao.getRepairByWorkOrder(workOrderId)
                ?: throw IllegalStateException(
                    "Sin conexión: esta reparación aún no se ha abierto con señal. " +
                        "Ábrela una vez con internet para poder trabajarla offline."
                )
            return@suspendRunCatching buildRepairFromCache(cached)
        }
        try {
            // Reuse existing repair if present
            val existing = api.getRepairByWorkOrder("eq.$workOrderId").body()?.firstOrNull()
            val repairDto = existing ?: run {
                val created = api.createRepair(
                    CreateRepairRequest(workOrderId, defectId, turbineId, technicianId)
                )
                if (!created.isSuccessful) error("Failed to create repair: ${created.code()}")
                created.body()?.firstOrNull() ?: error("Empty repair response")
            }

            // Ensure stages exist (seed from catalog on first creation)
            val stages = api.getStages("eq.${repairDto.id}").body().orEmpty()
            if (stages.isEmpty()) {
                // San Pedro has 2 extra optional groups after "Saneado"; other parks use the base catalog.
                val parkResp = api.getWorkOrderPark("eq.$workOrderId")
                if (!parkResp.isSuccessful) error("Failed to resolve wind farm: ${parkResp.code()}")
                val parkName = parkResp.body()?.firstOrNull()?.turbine?.windFarm?.name
                val seed = RepairStages.catalogFor(parkName).map {
                    CreateRepairStageRequest(
                        repairId = repairDto.id,
                        stageCode = it.code,
                        stageLabel = it.label,
                        sortOrder = it.sortOrder,
                        // Optional stages ("Laminación interior" group) are seeded disabled;
                        // the technician turns them on with the toggle. Mandatory stages stay enabled.
                        optional = it.optional,
                        enabled = !it.optional
                    )
                }
                api.createStages(seed)
            } else if (repairDto.status != "completed") {
                reconcileSanPedroStages(repairDto.id, workOrderId, stages)
            }

            getRepair(repairDto.id).getOrThrow()
        } catch (e: java.io.IOException) {
            // Connectivity dropped mid-flight: reuse a repair already created (and cached)
            // for this work order. Non-IO errors (HTTP 4xx-5xx, parse) must surface, not
            // be masked as "offline". Option A does NOT create new repairs offline.
            val cachedRepair = cacheDao.getRepairByWorkOrder(workOrderId)
                ?: throw IllegalStateException(
                    "Sin conexión: esta reparación aún no se ha abierto con señal. " +
                        "Ábrela una vez con internet para poder trabajarla offline."
                )
            buildRepairFromCache(cachedRepair)
        }
    }

    /**
     * Brings an in-progress San Pedro repair up to the San Pedro catalog: inserts the missing
     * stages (locked optional groups included) and fixes sort_order/label/optional of the existing ones.
     * Idempotent: it only writes what differs from the target, so a partial failure is
     * completed on the next open. Completed repairs and other parks are left untouched.
     */
    private suspend fun reconcileSanPedroStages(
        repairId: String, workOrderId: String, stages: List<RepairStageDto>
    ) {
        if (stages.none { it.stageCode == RepairStages.SAN_PEDRO_MARKER }) {
            val parkResp = api.getWorkOrderPark("eq.$workOrderId")
            if (!parkResp.isSuccessful) error("Failed to resolve wind farm: ${parkResp.code()}")
            val parkName = parkResp.body()?.firstOrNull()?.turbine?.windFarm?.name
            if (!RepairStages.isSanPedro(parkName)) return
        }
        val target = RepairStages.SAN_PEDRO_ALL
        val existing = stages.filter { it.stageCode != null }.associateBy { it.stageCode!! }
        val missing = target.filter { it.code !in existing }
        if (missing.isNotEmpty()) {
            val resp = api.createStages(missing.map {
                CreateRepairStageRequest(
                    repairId = repairId,
                    stageCode = it.code,
                    stageLabel = it.label,
                    sortOrder = it.sortOrder,
                    optional = it.optional,
                    enabled = !it.optional
                )
            })
            if (!resp.isSuccessful) error("Failed to add San Pedro stages: ${resp.code()}")
        }
        // Existing rows (incl. reused base codes): align order, label and optional flag.
        target.forEach { cat ->
            val st = existing[cat.code] ?: return@forEach
            val becomesOptional = cat.optional && st.optional != true
            if (st.sortOrder != cat.sortOrder || st.stageLabel != cat.label || becomesOptional) {
                val resp = api.updateStage(
                    "eq.${st.id}",
                    UpdateRepairStageRequest(
                        sortOrder = cat.sortOrder,
                        stageLabel = cat.label,
                        optional = if (becomesOptional) true else null,
                        // A row that was mandatory and already worked stays open; untouched ones start locked.
                        enabled = if (becomesOptional) (st.status != null && st.status != "pending") else null
                    )
                )
                if (!resp.isSuccessful) error("Failed to update stage ${cat.code}: ${resp.code()}")
            }
        }
    }

    override suspend fun getRepair(repairId: String): Result<Repair> = suspendRunCatching {
        // Offline short-circuit: serve the cache instantly instead of blocking on a
        // network timeout that ends in a white loading screen.
        if (!networkMonitor.isOnlineNow()) {
            val cached = cacheDao.getRepair(repairId)
                ?: throw java.io.IOException("Sin conexión y sin datos en caché para esta reparación.")
            return@suspendRunCatching buildRepairFromCache(cached)
        }
        try {
            val repairDto = api.getRepairById("eq.$repairId").body()?.firstOrNull()
                ?: error("Repair not found")
            val stageDtos = api.getStages("eq.$repairId").body().orEmpty()

            // Single call for all photo counts (avoids the N+1 per-stage requests).
            val countsByStage: Map<String, Int> = suspendRunCatching {
                api.getRepairPhotoStageIds("eq.$repairId").body().orEmpty()
                    .mapNotNull { it.repairStageId }
                    .groupingBy { it }.eachCount()
            }.getOrDefault(emptyMap())

            val sanPedroFlow = RepairStages.isSanPedroFlow(stageDtos.mapNotNull { it.stageCode })
            val stages = stageDtos.map { s ->
                val count = countsByStage[s.id] ?: 0
                val code = s.stageCode ?: ""
                // The Kotlin catalog is the source of truth for the visible stage name.
                // Existing repairs seeded before a rename keep the old stage_label in the DB,
                // so we override the label from RepairStages.ALL by code (fallback to DB label).
                val cat = RepairStages.find(code, sanPedroFlow)
                val label = cat?.label ?: s.stageLabel ?: ""
                // In the San Pedro flow the catalog decides optional (reused base codes such as
                // "laminacion" are mandatory in the DB of legacy rows but optional here).
                val catalogOptional = cat?.optional ?: false
                val isOptional = if (sanPedroFlow && cat != null) cat.optional else (s.optional ?: catalogOptional)
                RepairStage(
                    id = s.id,
                    repairId = repairId,
                    stageCode = code,
                    stageLabel = label,
                    sortOrder = s.sortOrder ?: 0,
                    note = s.note,
                    status = RepairStageStatus.fromValue(s.status ?: "pending"),
                    photoCount = count,
                    z1 = s.z1,
                    z2 = s.z2,
                    optional = isOptional,
                    // Mandatory stages are always enabled; optional ones follow the stored flag
                    // (default disabled if the column/value is missing).
                    enabled = if (isOptional) (s.enabled ?: false) else true
                )
            }.sortedBy { it.sortOrder }

            val repair = Repair(
                id = repairDto.id,
                workOrderId = repairDto.workOrderId ?: "",
                defectId = repairDto.defectId,
                turbineId = repairDto.turbineId,
                technicianId = repairDto.technicianId,
                status = RepairStatus.fromValue(repairDto.status ?: "in_progress"),
                currentStage = repairDto.currentStage,
                stages = stages
            )

            // Cache repair + stages for offline access.
            cacheDao.upsertRepair(repair.toEntity())
            cacheDao.clearStagesForRepair(repair.id)
            cacheDao.upsertStages(repair.stages.map { it.toEntity() })
            repair
        } catch (e: java.io.IOException) {
            // Only fall back to cache on a real connectivity failure — NOT on parse errors,
            // HTTP 4xx/5xx, or a partial failure of getStagePhotoCount. Otherwise we'd serve
            // stale cached data (e.g. optional stages with a stale enabled=true).
            val cachedRepair = cacheDao.getRepair(repairId) ?: throw e
            buildRepairFromCache(cachedRepair)
        }
    }

    /** Assemble a domain Repair from the local cache (offline path). */
    private suspend fun buildRepairFromCache(cached: CachedRepairEntity): Repair {
        val cachedStages = cacheDao.getStagesForRepair(cached.repairId)
        val sanPedroFlow = RepairStages.isSanPedroFlow(cachedStages.map { it.stageCode })
        val stages = cachedStages.map { it.toModel(sanPedroFlow) }
        return Repair(
            id = cached.repairId,
            workOrderId = cached.workOrderId,
            defectId = cached.defectId,
            turbineId = cached.turbineId,
            technicianId = cached.technicianId,
            status = RepairStatus.fromValue(cached.status),
            currentStage = cached.currentStage,
            stages = stages
        )
    }

    override suspend fun setCurrentStage(repairId: String, stageCode: String): Result<Unit> = suspendRunCatching {
        // Offline short-circuit: best-effort write. The current stage is recomputed/re-read
        // online, so skipping it offline is non-critical and avoids a 20s callTimeout hang.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        val resp = api.updateRepair("eq.$repairId", UpdateRepairRequest(currentStage = stageCode))
        if (!resp.isSuccessful) error("Failed to set current stage: ${resp.code()}")
        Unit
    }

    override suspend fun saveStageZ(repairStageId: String, z1: Double?, z2: Double?): Result<Unit> = suspendRunCatching {
        // Offline short-circuit: best-effort write. Z1/Z2 already live in the ViewModel's
        // local state; they persist when there's signal or on reopen online.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        val resp = api.updateStage("eq.$repairStageId", UpdateRepairStageRequest(z1 = z1, z2 = z2))
        if (!resp.isSuccessful) error("Failed to save Z values: ${resp.code()}")
        Unit
    }

    override suspend fun setStageGroupEnabled(
        repairId: String, stageCodes: List<String>, enabled: Boolean
    ): Result<Unit> = suspendRunCatching {
        // Offline short-circuit: best-effort write. The toggle is already reflected in the
        // ViewModel's optimistic local state; skipping the PATCH offline avoids a hang.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        // Enable/disable the optional stages of a group in one PATCH:
        // repair_id=eq.X & stage_code=in.(a,b,c). No rows are deleted → photos are preserved.
        val codes = stageCodes.joinToString(",")
        val resp = api.updateStagesByCodes(
            "eq.$repairId", "in.($codes)", UpdateRepairStageRequest(enabled = enabled)
        )
        if (!resp.isSuccessful) error("Failed to toggle optional group: ${resp.code()}")
        Unit
    }

    override suspend fun saveStageNote(repairStageId: String, note: String): Result<Unit> = suspendRunCatching {
        // Offline short-circuit: best-effort write. The note lives in local state; it persists
        // when there's signal or on reopen online.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        val resp = api.updateStage("eq.$repairStageId", UpdateRepairStageRequest(note = note))
        if (!resp.isSuccessful) error("Failed to save note: ${resp.code()}")
        Unit
    }

    override suspend fun updateStageStatus(
        repairStageId: String, status: RepairStageStatus
    ): Result<Unit> = suspendRunCatching {
        // Offline short-circuit: best-effort write invoked after each capture. Skipping it
        // offline avoids piling up hung 20s callTimeout coroutines that freeze the UI.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching Unit
        val resp = api.updateStage("eq.$repairStageId", UpdateRepairStageRequest(status = status.value))
        if (!resp.isSuccessful) error("Failed to update stage status: ${resp.code()}")
        Unit
    }

    override suspend fun registerStagePhoto(
        repairId: String,
        repairStageId: String,
        stageCode: String,
        storagePath: String,
        thumbnailPath: String?,
        filename: String,
        captureOrder: Int,
        capturedAt: String?,
        metadata: Map<String, Any?>?
    ): Result<Unit> = suspendRunCatching {
        val resp = api.registerRepairPhoto(
            RegisterRepairPhotoRequest(
                repairId = repairId,
                repairStageId = repairStageId,
                stageCode = stageCode,
                storagePath = storagePath,
                thumbnailPath = thumbnailPath,
                filename = filename,
                captureOrder = captureOrder,
                capturedAt = capturedAt,
                metadata = metadata
            )
        )
        // A duplicate register (unique repair_id/stage/capture_order) means the photo was
        // ALREADY registered — the goal is met. Treat 409/400 as success, mirroring
        // uploadRepairPhoto, so a retry of an existing row never becomes a stuck zombie.
        if (!resp.isSuccessful && resp.code() != 409 && resp.code() != 400) {
            error("Failed to register repair photo: ${resp.code()}")
        }
        Unit
    }

    override suspend fun finalizeRepair(repairId: String, workOrderId: String): Result<Unit> = suspendRunCatching {
        val now = DateTimeFormatter.ISO_INSTANT.format(Instant.now())

        // 1. Complete the repair session.
        val resp = api.updateRepair(
            "eq.$repairId",
            UpdateRepairRequest(status = "completed", completedAt = now)
        )
        // A 2xx status means the update succeeded. Do not require a non-empty body,
        // since PostgREST may omit it and Gson could fail on unexpected fields.
        if (!resp.isSuccessful) {
            val code = resp.code()
            val err = resp.errorBody()?.string()
            error("No se pudo finalizar la reparación (HTTP $code${if (err != null) ": $err" else ""})")
        }

        // 2. Resolve the work order → defect_id + quote_id.
        val wo = api.getWorkOrderById("eq.$workOrderId").body()?.firstOrNull()
        val defectId = wo?.defectId
        val quoteId = wo?.quoteId

        // 3. Mark the defect as repaired (resolved = true) and the work order completed.
        //    Best-effort: a failure here must not undo the finalized repair.
        if (defectId != null) {
            suspendRunCatching { api.updateDefect("eq.$defectId", UpdateDefectRequest(resolved = true)) }
        }
        suspendRunCatching { api.updateWorkOrder("eq.$workOrderId", UpdateWorkOrderRequest(status = "completed")) }

        // 4. If every defect of the campaign is now repaired, finalize the campaign.
        if (quoteId != null) {
            suspendRunCatching { refreshCampaignStatus(quoteId) }
        }

        Unit
    }

    /**
     * Recompute the repair campaign status from its work orders:
     * - all repairs completed  → "repair_done"  (campaign finalized)
     * - at least one completed  → "repair_in_progress"
     * - none                    → "repair_open"
     *
     * Mirrors the web's RepairCampaignStatus. Scoped to the campaign row bound
     * to this quote (campaign.quote_id = quoteId).
     */
    private suspend fun refreshCampaignStatus(quoteId: String) {
        val wos = api.getWorkOrdersByQuote("eq.$quoteId").body().orEmpty()
        if (wos.isEmpty()) return

        val completed = wos.count { it.repair?.status == "completed" }
        val newStatus = when {
            completed == wos.size -> "repair_done"
            completed > 0 -> "repair_in_progress"
            else -> "repair_open"
        }
        api.updateCampaign("eq.$quoteId", UpdateCampaignRequest(status = newStatus))
    }

    override suspend fun uploadRepairPhoto(filePath: String, storagePath: String): Result<String> = suspendRunCatching {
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
            // 400 with a body containing statusCode "409"/"Duplicate", so inspect it (once).
            val code = resp.code()
            val errBody = resp.errorBody()?.string().orEmpty()
            val alreadyExists = code == 409 ||
                (code == 400 && (errBody.contains("Duplicate", ignoreCase = true) ||
                    errBody.contains("already exists", ignoreCase = true)))
            if (!alreadyExists) error("Upload failed: $code")
        }
        "$BUCKET/$storagePath"
    }

    override suspend fun getStagePhotoCount(repairStageId: String): Result<Int> = suspendRunCatching {
        val resp = api.getStagePhotoCount("eq.$repairStageId")
        val range = resp.headers()["content-range"]
        range?.substringAfter("/")?.toIntOrNull() ?: resp.body()?.size ?: 0
    }

    override suspend fun deleteStagePhoto(photoId: String): Result<Unit> = suspendRunCatching {
        val resp = api.deleteRepairPhoto("eq.$photoId")
        if (!resp.isSuccessful) error("Failed to delete photo: ${resp.code()}")
        Unit
    }

    override suspend fun getStagePhotos(repairStageId: String): Result<List<RepairPhoto>> = suspendRunCatching {
        // Offline: there is no remote gallery to fetch. Local optimistic photos are
        // handled by the ViewModel, so return empty instead of blocking on the network.
        if (!networkMonitor.isOnlineNow()) return@suspendRunCatching emptyList()
        val resp = api.getStagePhotos("eq.$repairStageId")
        if (!resp.isSuccessful) error("Failed to load stage photos: ${resp.code()}")
        resp.body().orEmpty()
            .filter { !it.storagePath.isNullOrBlank() }
            .map { dto ->
                val full = publicUrl(dto.storagePath!!)
                RepairPhoto(
                    id = dto.id ?: dto.storagePath,
                    url = full,
                    thumbnailUrl = dto.thumbnailPath?.let { publicUrl(it) } ?: full,
                    filename = dto.filename,
                    captureOrder = dto.captureOrder ?: 0
                )
            }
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

// ─── Offline cache mappers (Option A) ─────────────────────────────

private fun RepairCampaign.toEntity() = CachedRepairCampaignEntity(
    quoteId = quoteId,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmId = windFarmId,
    windFarmName = windFarmName,
    status = status,
    defectCount = defectCount,
    completedCount = completedCount
)

private fun CachedRepairCampaignEntity.toModel() = RepairCampaign(
    quoteId = quoteId,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmId = windFarmId,
    windFarmName = windFarmName,
    status = status,
    defectCount = defectCount,
    completedCount = completedCount
)

private fun RepairWorkOrder.toEntity(quoteId: String) = CachedWorkOrderEntity(
    workOrderId = workOrderId,
    quoteId = quoteId,
    defectId = defectId,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmName = windFarmName,
    bladeSide = bladeSide,
    bladePosition = bladePosition,
    bladeSerial = bladeSerial,
    defectType = defectType,
    defectDescription = defectDescription,
    defectSeverity = defectSeverity,
    defectSide = defectSide,
    defectRadius = defectRadius,
    defectCode = defectCode,
    defectIdentifier = defectIdentifier,
    status = status,
    repairId = repairId,
    repairStatus = repairStatus
)

private fun CachedWorkOrderEntity.toModel() = RepairWorkOrder(
    workOrderId = workOrderId,
    defectId = defectId,
    turbineId = turbineId,
    turbineName = turbineName,
    windFarmName = windFarmName,
    bladeSide = bladeSide,
    bladePosition = bladePosition,
    bladeSerial = bladeSerial,
    defectType = defectType,
    defectDescription = defectDescription,
    defectSeverity = defectSeverity,
    defectSide = defectSide,
    defectRadius = defectRadius,
    defectCode = defectCode,
    defectIdentifier = defectIdentifier,
    status = status,
    repairId = repairId,
    repairStatus = repairStatus
)

private fun Repair.toEntity() = CachedRepairEntity(
    repairId = id,
    workOrderId = workOrderId,
    defectId = defectId,
    turbineId = turbineId,
    technicianId = technicianId,
    status = status.value,
    currentStage = currentStage
)

private fun RepairStage.toEntity() = CachedRepairStageEntity(
    stageId = id,
    repairId = repairId,
    stageCode = stageCode,
    stageLabel = stageLabel,
    sortOrder = sortOrder,
    note = note,
    status = status.value,
    photoCount = photoCount,
    z1 = z1,
    z2 = z2,
    optional = optional,
    enabled = enabled
)

private fun CachedRepairStageEntity.toModel(sanPedroFlow: Boolean = false): RepairStage {
    // Catalog is the source of truth for optional/label (override stale cached values).
    val cat = RepairStages.find(stageCode, sanPedroFlow)
    val isOptional = cat?.optional ?: optional
    return RepairStage(
        id = stageId,
        repairId = repairId,
        stageCode = stageCode,
        stageLabel = cat?.label ?: stageLabel,
        sortOrder = sortOrder,
        note = note,
        status = RepairStageStatus.fromValue(status),
        photoCount = photoCount,
        z1 = z1,
        z2 = z2,
        optional = isOptional,
        // Mandatory stages are always enabled. Optional ones follow the cached flag —
        // but guard against stale caches (pre-migration) that defaulted enabled=true:
        // if the entity was written before the optional column existed, treat as disabled.
        enabled = if (isOptional) enabled else true
    )
}
