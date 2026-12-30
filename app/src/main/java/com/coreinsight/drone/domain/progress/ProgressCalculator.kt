package com.coreinsight.drone.domain.progress

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure (Android-free) model + formulas of the "Avance de campañas" dashboard.
 * Must produce the same numbers as the web, so every rule lives here and is unit-tested.
 *
 * Vocabulary: Unidad = lo que se completa (turbina o work_order). Ítem = pieza mínima de
 * avance. doneAt = instante en que quedó hecho el ítem. Día = fecha LOCAL de doneAt.
 */
enum class CampaignKind(val title: String) {
    REPAIR("Reparaciones"),
    CLEANING("Limpieza"),
    HOIST("Certificación de polipastos")
}

enum class ProgressPeriod(val label: String, val days: Int?) {
    ALL("Desde el inicio", null),
    LAST_30("Últimos 30 días", 30),
    LAST_7("Últimos 7 días", 7)
}

/**
 * @param total       ítems que componen la unidad (denominador).
 * @param doneAt      un instante por ítem hecho.
 * @param completedAt si no es null la unidad está completada por estado (repair.status='completed')
 *                    y vale 100% desde ese día.
 */
data class ProgressUnit(
    val id: String,
    val label: String,
    val total: Int,
    val doneAt: List<Instant>,
    val completedAt: Instant? = null
)

data class ProgressCampaign(
    val id: String,
    val name: String,
    val createdAt: Instant?,
    val units: List<ProgressUnit>
)

data class ProgressSection(val kind: CampaignKind, val campaigns: List<ProgressCampaign>)

// ─── Results ────────────────────────────────────────────────────────────────

data class UnitStats(
    val label: String,
    val itemsDone: Int,
    val itemsTotal: Int,
    val progressPct: Double,
    val completed: Boolean,
    val lastActivity: Instant?
)

data class CampaignStats(
    val id: String,
    val name: String,
    val unitsCompleted: Int,
    val unitsTotal: Int,
    val progressPct: Double,
    val variation7d: Double,
    val lastActivity: Instant?,
    /** % acumulado por cada día de [SectionStats.days]. */
    val series: List<Double>,
    /** ítems hechos por cada día de [SectionStats.days]. */
    val itemsPerDay: List<Int>,
    val units: List<UnitStats>
)

data class SectionStats(
    val kind: CampaignKind,
    val days: List<LocalDate>,
    val campaignCount: Int,
    val unitsCompleted: Int,
    val unitsTotal: Int,
    val progressPct: Double,
    val variation7d: Double,
    val itemsToday: Int,
    val campaigns: List<CampaignStats>,
    /** Línea "Total" (todas las unidades del tipo); se muestra solo si hay más de una campaña. */
    val totalSeries: List<Double>
)

object ProgressCalculator {

    fun localDay(instant: Instant, zone: ZoneId): LocalDate = instant.atZone(zone).toLocalDate()

    /** Avance 0..1 de una unidad al cierre de [day]. */
    fun unitProgress(unit: ProgressUnit, day: LocalDate, zone: ZoneId): Double {
        if (unit.completedAt != null && localDay(unit.completedAt, zone) <= day) return 1.0
        if (unit.total <= 0) return 0.0
        val done = unit.doneAt.count { localDay(it, zone) <= day }
        return minOf(1.0, done.toDouble() / unit.total)
    }

    /**
     * Avance % (1 decimal) de un conjunto de unidades: promedio POR UNIDAD (cada unidad pesa
     * igual; total=0 aporta 0 pero cuenta en el divisor).
     */
    fun progressAt(units: List<ProgressUnit>, day: LocalDate, zone: ZoneId): Double {
        if (units.isEmpty()) return 0.0
        val sum = units.sumOf { unitProgress(it, day, zone) }
        return Math.round(sum / units.size * 1000) / 10.0
    }

    /** Ítems hechos exactamente en [day] (fecha local). */
    fun itemsOn(units: List<ProgressUnit>, day: LocalDate, zone: ZoneId): Int =
        units.sumOf { u -> u.doneAt.count { localDay(it, zone) == day } }

    /** Instante en que la unidad quedó completa, o null si no lo está. */
    fun completionInstant(unit: ProgressUnit): Instant? {
        unit.completedAt?.let { return it }
        if (unit.total > 0 && unit.doneAt.size >= unit.total) return unit.doneAt.max()
        return null
    }

    /** Unidades completadas cuyo último doneAt (fecha de completado) es <= [day]. */
    fun completedAt(units: List<ProgressUnit>, day: LocalDate, zone: ZoneId): Int =
        units.count { u -> completionInstant(u)?.let { localDay(it, zone) <= day } == true }

    fun variation(units: List<ProgressUnit>, today: LocalDate, zone: ZoneId, days: Long = 7): Double {
        val diff = progressAt(units, today, zone) - progressAt(units, today.minusDays(days), zone)
        return Math.round(diff * 10) / 10.0
    }

    fun lastActivity(units: List<ProgressUnit>): Instant? =
        units.flatMap { it.doneAt }.maxOrNull()

    /**
     * Eje X: desde la fecha más antigua entre campaign.created_at y los doneAt hasta hoy,
     * recortado a los últimos 30/7 días según el periodo (incluye hoy).
     */
    fun axis(
        campaigns: List<ProgressCampaign>,
        period: ProgressPeriod,
        today: LocalDate,
        zone: ZoneId
    ): List<LocalDate> {
        val candidates = campaigns.flatMap { c ->
            listOfNotNull(c.createdAt) + c.units.flatMap { it.doneAt + listOfNotNull(it.completedAt) }
        }.map { localDay(it, zone) }
        var start = candidates.minOrNull() ?: today
        if (start > today) start = today
        period.days?.let { n ->
            val limit = today.minusDays((n - 1).toLong())
            if (start < limit) start = limit
        }
        val out = ArrayList<LocalDate>()
        var d = start
        while (!d.isAfter(today)) {
            out.add(d); d = d.plusDays(1)
        }
        return out
    }

    fun computeSection(
        section: ProgressSection,
        period: ProgressPeriod,
        today: LocalDate,
        zone: ZoneId
    ): SectionStats {
        val days = axis(section.campaigns, period, today, zone)
        val allUnits = section.campaigns.flatMap { it.units }

        val campaignStats = section.campaigns.map { c ->
            CampaignStats(
                id = c.id,
                name = c.name,
                unitsCompleted = completedAt(c.units, today, zone),
                unitsTotal = c.units.size,
                progressPct = progressAt(c.units, today, zone),
                variation7d = variation(c.units, today, zone),
                lastActivity = lastActivity(c.units),
                series = days.map { progressAt(c.units, it, zone) },
                itemsPerDay = days.map { itemsOn(c.units, it, zone) },
                units = c.units.map { u ->
                    UnitStats(
                        label = u.label,
                        itemsDone = if (u.completedAt != null && localDay(u.completedAt, zone) <= today) u.total
                        else minOf(u.total, u.doneAt.count { localDay(it, zone) <= today }),
                        itemsTotal = u.total,
                        progressPct = Math.round(unitProgress(u, today, zone) * 1000) / 10.0,
                        completed = completionInstant(u)?.let { localDay(it, zone) <= today } == true,
                        lastActivity = u.doneAt.maxOrNull()
                    )
                }
            )
        }

        return SectionStats(
            kind = section.kind,
            days = days,
            campaignCount = section.campaigns.size,
            unitsCompleted = completedAt(allUnits, today, zone),
            unitsTotal = allUnits.size,
            progressPct = progressAt(allUnits, today, zone),
            variation7d = variation(allUnits, today, zone),
            itemsToday = itemsOn(allUnits, today, zone),
            campaigns = campaignStats,
            totalSeries = days.map { progressAt(allUnits, it, zone) }
        )
    }
}
