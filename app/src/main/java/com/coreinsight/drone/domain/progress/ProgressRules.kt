package com.coreinsight.drone.domain.progress

import java.time.Instant

/**
 * "Qué cuenta como ítem hecho" por tipo de campaña (mismas reglas que la web).
 * Funciones puras: reciben filas ya parseadas y devuelven el total + doneAt de una unidad.
 */
object ProgressRules {

    // ─── Limpieza ───────────────────────────────────────────────────────────

    /** 10 zonas SIEMPRE. */
    val CLEANING_ZONES = listOf(
        "palas_a", "palas_b", "palas_c",
        "nacelle_superior", "nacelle_derecho", "nacelle_inferior",
        "nacelle_izquierdo", "nacelle_trasero",
        "hub", "torre"
    )

    /** Foto con su instante efectivo (captured_at, o created_at si es null). */
    data class PhotoRow(val code: String, val at: Instant?)

    data class UnitItems(val total: Int, val doneAt: List<Instant>)

    /** Zona hecha = ≥1 foto; doneAt = la foto más antigua. */
    fun cleaningUnit(photos: List<PhotoRow>): UnitItems {
        val byZone = photos.filter { it.at != null }.groupBy { it.code }
        val done = CLEANING_ZONES.mapNotNull { zone -> byZone[zone]?.mapNotNull { it.at }?.minOrNull() }
        return UnitItems(CLEANING_ZONES.size, done)
    }

    // ─── Polipastos ─────────────────────────────────────────────────────────

    val HOIST_PHOTO_ITEMS = listOf("prep_viento", "prep_etiqueta_polipasto", "cierre_pegatina")

    val HOIST_CHECK_ITEMS = listOf(
        "visual_caja_cadena", "visual_gancho", "visual_goma_plastico", "visual_cable_control",
        "visual_sin_ruido", "visual_lubricacion_cadena", "visual_nivel_aceite", "visual_switch_limite",
        "cadena_sin_desgaste", "cadena_espesor", "cadena_alargamiento", "cadena_rueda_guia",
        "ojales_tintas_penetrantes", "ojales_arandela_seguro", "ojales_distancia",
        "torque_caja_cadena", "torque_viga_transversal",
        "carga_dinamica", "carga_estatica"
    )

    /** Freno: dos códigos alternativos que cuentan como UN solo ítem. */
    val HOIST_BRAKE_ITEMS = listOf("freno_holgura_020_050", "freno_holgura_050_100")

    val HOIST_OTHER_MEASUREMENTS = listOf("embrague_pruebas_iniciales", "embrague_pruebas_finales")

    /** 3 fotos + 19 checks + freno(1) + 2 embrague = 25. prep_certificado_peso se ignora. */
    val HOIST_TOTAL_ITEMS: Int =
        HOIST_PHOTO_ITEMS.size + HOIST_CHECK_ITEMS.size + 1 + HOIST_OTHER_MEASUREMENTS.size

    /** Fila de hoist_cert_item ya normalizada. */
    data class HoistItemRow(
        val code: String,
        val passed: Boolean?,
        /** measurement_value no es null ni vacío. */
        val hasMeasurement: Boolean,
        val createdAt: Instant?
    )

    fun hoistUnit(items: List<HoistItemRow>, photos: List<PhotoRow>): UnitItems {
        val done = ArrayList<Instant>()

        // photo → ≥1 foto; doneAt = la más antigua
        val photosByCode = photos.filter { it.at != null }.groupBy { it.code }
        HOIST_PHOTO_ITEMS.forEach { code -> photosByCode[code]?.mapNotNull { it.at }?.minOrNull()?.let(done::add) }

        val itemsByCode = items.groupBy { it.code }
        // check → passed no es null (cumple o no)
        HOIST_CHECK_ITEMS.forEach { code ->
            itemsByCode[code]
                ?.filter { it.passed != null && it.createdAt != null }
                ?.mapNotNull { it.createdAt }?.minOrNull()
                ?.let(done::add)
        }
        // measurement → measurement_value no vacío
        HOIST_OTHER_MEASUREMENTS.forEach { code ->
            itemsByCode[code]
                ?.filter { it.hasMeasurement && it.createdAt != null }
                ?.mapNotNull { it.createdAt }?.minOrNull()
                ?.let(done::add)
        }
        // freno: cualquiera de los dos alternativos; doneAt = el más antiguo
        HOIST_BRAKE_ITEMS
            .flatMap { code -> itemsByCode[code].orEmpty() }
            .filter { it.hasMeasurement && it.createdAt != null }
            .mapNotNull { it.createdAt }.minOrNull()
            ?.let(done::add)

        return UnitItems(HOIST_TOTAL_ITEMS, done)
    }

    // ─── Reparaciones ───────────────────────────────────────────────────────

    /** Sin repair todavía: 0 de 11 etapas. */
    const val REPAIR_DEFAULT_STAGES = 11

    data class StageRow(val id: String, val optional: Boolean, val enabled: Boolean)

    /** Etapas visibles: obligatorias + opcionales activadas. Las opcionales bloqueadas no cuentan. */
    fun visibleStages(stages: List<StageRow>): List<StageRow> =
        stages.filter { !it.optional || it.enabled }

    /**
     * @param stagePhotos foto más antigua (instante efectivo) por repair_stage_id, solo con foto.
     * @param completed   repair.status == 'completed'
     * @param completedAt repair.completed_at (cuando se cuentan hechas las etapas sin foto)
     */
    fun repairUnit(
        stages: List<StageRow>,
        stagePhotos: Map<String, Instant>,
        completed: Boolean,
        completedAt: Instant?
    ): RepairUnitItems {
        val visible = visibleStages(stages)
        val done = ArrayList<Instant>()
        var missing = 0
        visible.forEach { st ->
            val at = stagePhotos[st.id]
            if (at != null) done.add(at) else missing++
        }
        if (completed) {
            // las etapas sin foto se cuentan hechas en completed_at (fallback: última foto)
            val fillAt = completedAt ?: done.maxOrNull()
            if (fillAt != null) repeat(missing) { done.add(fillAt) }
        }
        return RepairUnitItems(
            UnitItems(visible.size, done),
            forcedCompletedAt = if (completed) (completedAt ?: done.maxOrNull()) else null
        )
    }

    data class RepairUnitItems(val items: UnitItems, val forcedCompletedAt: Instant?)

    /** Unidad de reparación que aún no tiene repair. */
    fun repairUnitWithoutRepair(): UnitItems = UnitItems(REPAIR_DEFAULT_STAGES, emptyList())
}
