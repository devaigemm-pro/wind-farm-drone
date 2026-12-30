package com.coreinsight.drone.data.repository

import com.coreinsight.drone.data.remote.SupabaseProgressApi
import com.coreinsight.drone.data.remote.dto.ProgressCampaignDto
import com.coreinsight.drone.domain.progress.CampaignKind
import com.coreinsight.drone.domain.progress.ProgressCampaign
import com.coreinsight.drone.domain.progress.ProgressRules
import com.coreinsight.drone.domain.progress.ProgressSection
import com.coreinsight.drone.domain.progress.ProgressUnit
import com.google.gson.JsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import retrofit2.Response
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import javax.inject.Inject

data class WindFarmRef(val id: String, val name: String)

/** Non-network failure of a read (HTTP 4xx/5xx, e.g. RLS or missing column). */
class ProgressHttpException(val code: Int, val table: String) :
    Exception("HTTP $code al leer $table")

/**
 * Online-only reads for "Avance de campañas". NO cache: network failures propagate
 * (IOException) so the UI shows an error + retry instead of stale data.
 */
class ProgressRepository @Inject constructor(
    private val api: SupabaseProgressApi
) {

    suspend fun getWindFarms(): List<WindFarmRef> =
        paged("wind_farm") { off -> api.getWindFarms(offset = off) }
            .mapNotNull { dto -> dto.id?.let { WindFarmRef(it, dto.name ?: "—") } }

    /** Sections of the park, only for the campaign types it actually has. */
    suspend fun loadSections(windFarmId: String): List<ProgressSection> = coroutineScope {
        val cleaning = async { loadCleaning(windFarmId) }
        val hoist = async { loadHoist(windFarmId) }
        val repair = async { loadRepair(windFarmId) }
        listOf(
            ProgressSection(CampaignKind.REPAIR, repair.await()),
            ProgressSection(CampaignKind.CLEANING, cleaning.await()),
            ProgressSection(CampaignKind.HOIST, hoist.await())
        ).filter { it.campaigns.isNotEmpty() }
    }

    // ─── Limpieza ───────────────────────────────────────────────────────────

    private suspend fun loadCleaning(wf: String): List<ProgressCampaign> {
        val rows = paged("campaign") { off ->
            api.getCampaigns(
                select = "id,name,created_at,turbine:turbine_id(name)",
                windFarmFilter = "eq.$wf", typeFilter = "eq.cleaning", offset = off
            )
        }.filter { it.id != null }
        if (rows.isEmpty()) return emptyList()

        val photos = chunked("cleaning_photo", rows.map { it.id!! }) { f, off ->
            api.getCleaningPhotos(campaignFilter = f, offset = off)
        }.groupBy { it.campaignId }

        // Each campaign row is ONE turbine; same name = same campaign (ej. "Limpieza Octubre 2026").
        return rows.groupBy { it.name?.takeIf { n -> n.isNotBlank() } ?: "Sin nombre" }
            .map { (name, group) ->
                val units = group.map { c ->
                    val items = ProgressRules.cleaningUnit(
                        photos[c.id].orEmpty().mapNotNull { p ->
                            val code = p.zoneCode ?: return@mapNotNull null
                            ProgressRules.PhotoRow(code, effective(p.capturedAt, p.createdAt))
                        }
                    )
                    ProgressUnit(c.id!!, c.turbine?.name ?: "Turbina", items.total, items.doneAt)
                }.sortedBy { it.label }
                ProgressCampaign(name, name, group.mapNotNull { parseInstant(it.createdAt) }.minOrNull(), units)
            }
            .sortedBy { it.createdAt }
    }

    // ─── Polipastos ─────────────────────────────────────────────────────────

    private suspend fun loadHoist(wf: String): List<ProgressCampaign> {
        val parents = paged("campaign") { off ->
            api.getCampaigns(
                select = "id,name,created_at",
                windFarmFilter = "eq.$wf", typeFilter = "eq.hoist_certification_group", offset = off
            )
        }.filter { it.id != null }
        if (parents.isEmpty()) return emptyList()

        val children = chunked("campaign", parents.map { it.id!! }) { f, off ->
            api.getCampaigns(
                select = "id,parent_campaign_id,type,turbine:turbine_id(name)",
                typeFilter = "eq.hoist_certification", parentFilter = f, offset = off
            )
        }.filter { it.id != null }
        val childIds = children.map { it.id!! }

        val items: Map<String?, List<ProgressRules.HoistItemRow>>
        val photos: Map<String?, List<ProgressRules.PhotoRow>>
        if (childIds.isEmpty()) {
            items = emptyMap(); photos = emptyMap()
        } else {
            val (rawItems, rawPhotos) = coroutineScope {
                val i = async {
                    chunked("hoist_cert_item", childIds) { f, off -> api.getHoistItems(campaignFilter = f, offset = off) }
                }
                val p = async {
                    chunked("hoist_cert_photo", childIds) { f, off -> api.getHoistPhotos(campaignFilter = f, offset = off) }
                }
                i.await() to p.await()
            }
            items = rawItems.groupBy({ it.campaignId }) { r ->
                ProgressRules.HoistItemRow(
                    code = r.itemCode.orEmpty(),
                    passed = r.passed,
                    hasMeasurement = hasValue(r.measurementValue),
                    createdAt = parseInstant(r.createdAt)
                )
            }
            photos = rawPhotos.groupBy({ it.campaignId }) { r ->
                ProgressRules.PhotoRow(r.itemCode.orEmpty(), effective(r.capturedAt, r.createdAt))
            }
        }

        val byParent = children.groupBy { it.parentCampaignId }
        return parents.map { p ->
            val units = byParent[p.id].orEmpty().map { c ->
                val u = ProgressRules.hoistUnit(items[c.id].orEmpty(), photos[c.id].orEmpty())
                ProgressUnit(c.id!!, c.turbine?.name ?: "Turbina", u.total, u.doneAt)
            }.sortedBy { it.label }
            ProgressCampaign(p.id!!, p.name ?: "Sin nombre", parseInstant(p.createdAt), units)
        }.sortedBy { it.createdAt }
    }

    // ─── Reparaciones ───────────────────────────────────────────────────────

    private suspend fun loadRepair(wf: String): List<ProgressCampaign> {
        val campaigns: List<ProgressCampaignDto> = paged("campaign") { off ->
            api.getCampaigns(
                select = "id,name,created_at,quote_id",
                windFarmFilter = "eq.$wf", typeFilter = "eq.repair", offset = off
            )
        }.filter { it.id != null }
        if (campaigns.isEmpty()) return emptyList()

        val quoteIds = campaigns.mapNotNull { it.quoteId }
        val workOrders = if (quoteIds.isEmpty()) emptyList() else
            chunked("work_order", quoteIds) { f, off -> api.getWorkOrders(quoteFilter = f, offset = off) }
                .filter { it.id != null }
        val woIds = workOrders.map { it.id!! }

        val repairs = if (woIds.isEmpty()) emptyList() else
            chunked("repair", woIds) { f, off -> api.getRepairs(workOrderFilter = f, offset = off) }
                .filter { it.id != null }
        val repairByWo = repairs.groupBy { it.workOrderId }
            .mapValues { (_, list) -> list.firstOrNull { it.status.equals("completed", true) } ?: list.first() }
        val repairIds = repairByWo.values.mapNotNull { it.id }

        val stages = if (repairIds.isEmpty()) emptyList() else
            chunked("repair_stage", repairIds) { f, off -> api.getRepairStages(repairFilter = f, offset = off) }
                .filter { it.id != null }
        // Only visible stages matter (optional=false, or optional=true && enabled=true).
        val visibleStageIds = stages
            .filter { it.optional != true || it.enabled == true }
            .map { it.id!! }
        val photoByStage: Map<String, Instant> = if (visibleStageIds.isEmpty()) emptyMap() else
            chunked("repair_photo", visibleStageIds) { f, off -> api.getRepairPhotos(stageFilter = f, offset = off) }
                .mapNotNull { p ->
                    val sid = p.repairStageId ?: return@mapNotNull null
                    val at = effective(p.capturedAt, p.createdAt) ?: return@mapNotNull null
                    sid to at
                }
                .groupBy({ it.first }) { it.second }
                .mapValues { (_, v) -> v.min() }
        val stagesByRepair = stages.groupBy { it.repairId }

        val woByQuote = workOrders.groupBy { it.quoteId }
        return campaigns.map { c ->
            val createdAt = parseInstant(c.createdAt)
            val units = woByQuote[c.quoteId].orEmpty().map { wo ->
                val turbine = wo.turbine?.name ?: "Turbina"
                val label = wo.bladeSide?.takeIf { it.isNotBlank() }?.let { "$turbine · $it" } ?: turbine
                val repair = repairByWo[wo.id]
                if (repair == null) {
                    val u = ProgressRules.repairUnitWithoutRepair()
                    ProgressUnit(wo.id!!, label, u.total, u.doneAt)
                } else {
                    val completed = repair.status.equals("completed", true)
                    val r = ProgressRules.repairUnit(
                        stages = stagesByRepair[repair.id].orEmpty().map {
                            ProgressRules.StageRow(it.id!!, it.optional == true, it.enabled == true)
                        },
                        stagePhotos = photoByStage,
                        completed = completed,
                        completedAt = parseInstant(repair.completedAt) ?: if (completed) createdAt else null
                    )
                    ProgressUnit(wo.id!!, label, r.items.total, r.items.doneAt, r.forcedCompletedAt)
                }
            }.sortedBy { it.label }
            ProgressCampaign(c.id!!, c.name ?: "Sin nombre", createdAt, units)
        }.sortedBy { it.createdAt }
    }

    // ─── Helpers ────────────────────────────────────────────────────────────

    private companion object {
        const val PAGE = 1000
        const val CHUNK = 50

        /** Reads every page of a query (PostgREST caps at 1000 rows). */
        suspend fun <T> paged(
            table: String,
            fetch: suspend (offset: Int) -> Response<List<T>>
        ): List<T> {
            val out = ArrayList<T>()
            var offset = 0
            while (true) {
                val resp = fetch(offset)
                if (!resp.isSuccessful) throw ProgressHttpException(resp.code(), table)
                val body = resp.body().orEmpty()
                out.addAll(body)
                if (body.size < PAGE) break
                offset += PAGE
            }
            return out
        }

        /** Splits `in.(...)` filters into blocks of ~50 ids, run concurrently, each one paged. */
        suspend fun <T> chunked(
            table: String,
            ids: List<String>,
            fetch: suspend (filter: String, offset: Int) -> Response<List<T>>
        ): List<T> = coroutineScope {
            ids.distinct().chunked(CHUNK).map { chunk ->
                val filter = "in.(${chunk.joinToString(",")})"
                async { paged(table) { off -> fetch(filter, off) } }
            }.awaitAll().flatten()
        }
    }
}

// ─── Parsing (top-level so unit tests can reach them) ───────────────────────

/** Parses a PostgREST timestamp (with or without offset / fraction / only date). */
fun parseInstant(raw: String?): Instant? {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty()) return null
    return try {
        OffsetDateTime.parse(s).toInstant()
    } catch (e1: DateTimeParseException) {
        try {
            LocalDateTime.parse(s).toInstant(ZoneOffset.UTC)
        } catch (e2: DateTimeParseException) {
            try {
                LocalDate.parse(s).atStartOfDay().toInstant(ZoneOffset.UTC)
            } catch (e3: DateTimeParseException) {
                null
            }
        }
    }
}

/** Photo date: captured_at, if null created_at. */
fun effective(capturedAt: String?, createdAt: String?): Instant? =
    parseInstant(capturedAt) ?: parseInstant(createdAt)

/** measurement_value is neither null nor empty. */
fun hasValue(v: JsonElement?): Boolean = when {
    v == null || v.isJsonNull -> false
    v.isJsonPrimitive -> v.asString.isNotBlank()
    else -> true
}
