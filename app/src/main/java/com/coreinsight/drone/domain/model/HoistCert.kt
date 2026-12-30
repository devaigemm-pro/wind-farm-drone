package com.coreinsight.drone.domain.model

/**
 * A hoist-certification campaign for a turbine (campaign table, type = 'hoist_certification').
 * Shown as the top-level list for the technician. Created by the web; the app only reads it
 * and writes hoist_cert_item / hoist_cert_photo rows + updates its status.
 *
 * Mirrors [CleaningCampaign]; the only extra domain concept is that each item is TYPED
 * (photo / check / measurement), handled through [HoistCertItem].
 */
data class HoistCertCampaign(
    val campaignId: String,
    val name: String?,
    val turbineId: String?,
    val turbineName: String?,
    val windFarmId: String?,
    val windFarmName: String?,
    val status: String,
    val photoCount: Int = 0
)

/**
 * A stored photo of a hoist-cert item (shown in review / thumbnail strip).
 * [url] is the public URL to display; [thumbnailUrl] the thumbnail if available.
 */
data class HoistCertPhoto(
    val id: String,
    val url: String,
    val thumbnailUrl: String,
    val filename: String?,
    val captureOrder: Int
)

/**
 * A hoist-certification session for a campaign: the campaign + its items (typed) with
 * per-item state (passed / measurement_value) and photo counts.
 */
data class HoistCert(
    val id: String,              // = campaignId
    val turbineId: String?,
    val turbineName: String?,
    val status: HoistCertStatus,
    val items: List<HoistCertItem> = emptyList()
)

enum class HoistCertStatus(val value: String) {
    OPEN("hoist_open"),
    IN_PROGRESS("hoist_in_progress"),
    DONE("hoist_done");

    companion object {
        fun fromValue(v: String) = entries.firstOrNull { it.value == v } ?: OPEN
    }
}

/** The kind of a hoist-cert item: a photo-only item, a pass/fail check, or a measurement. */
enum class HoistItemType(val value: String) {
    PHOTO("photo"),
    CHECK("check"),
    MEASUREMENT("measurement");

    companion object {
        fun fromValue(v: String?) = entries.firstOrNull { it.value == v } ?: PHOTO
    }
}

/**
 * One hoist-cert item within a session (runtime model, enriched from the catalog).
 *
 * Hierarchy has 2 levels of non-capturable headers:
 *  - level 0 = step (e.g. "preparativos") — a section title.
 *  - level 1 = subgroup (e.g. "cadena_carga", only inside step 3) — indented title.
 *  - leaf items are capturable/selectable and the only ones that receive data.
 *
 * Per-type state:
 *  - PHOTO       → completed when [photoCount] ≥ 1.
 *  - CHECK       → [passed] is true/false once marked; completed when non-null.
 *  - MEASUREMENT → [measurementValue] set; completed when non-blank.
 */
data class HoistCertItem(
    val itemCode: String,
    val itemLabel: String,
    val parentCode: String?,       // null = top-level step; set = child of a step/subgroup
    val itemType: HoistItemType,
    val capturable: Boolean,       // false for step/subgroup headers
    val level: Int,                // 0 = step, 1 = subgroup, 2 = leaf item
    val sortOrder: Int,
    val passed: Boolean? = null,            // CHECK state
    val measurementValue: String? = null,   // MEASUREMENT value (number as text)
    val measurementUnit: String? = null,    // e.g. "%" (from the catalog)
    val photoCount: Int = 0
) {
    /** True for a step / subgroup header: shown as a title, not navigable, never owns data. */
    val isHeader: Boolean get() = !capturable

    /** Whether this leaf item is considered complete for finalize purposes. */
    val isComplete: Boolean get() = when {
        !capturable -> true
        itemType == HoistItemType.PHOTO -> photoCount > 0
        itemType == HoistItemType.CHECK -> passed != null
        itemType == HoistItemType.MEASUREMENT -> !measurementValue.isNullOrBlank()
        else -> false
    }
}

/**
 * Catalog entry for a hoist-cert item (fixed, 2-level hierarchy).
 * Step/subgroup headers have [capturable] = false; leaf items are capturable.
 */
data class HoistCertItemCatalog(
    val code: String,
    val label: String,
    val parentCode: String?,
    val type: HoistItemType,
    val capturable: Boolean,
    val level: Int,
    val sortOrder: Int,
    val unit: String? = null
)

/**
 * The fixed hoist-certification item tree (source of truth for the visible label / type / unit
 * by item_code). Steps (level 0) and subgroups (level 1) only group their children and never
 * receive data; only leaf items (level 2) are capturable.
 */
object HoistCertItems {
    val ALL: List<HoistCertItemCatalog> = buildList {
        var order = 0
        fun step(code: String, label: String) =
            add(HoistCertItemCatalog(code, label, null, HoistItemType.PHOTO, capturable = false, level = 0, sortOrder = order++))
        fun subgroup(code: String, label: String, parent: String) =
            add(HoistCertItemCatalog(code, label, parent, HoistItemType.PHOTO, capturable = false, level = 1, sortOrder = order++))
        fun item(code: String, label: String, parent: String, type: HoistItemType, unit: String? = null) =
            add(HoistCertItemCatalog(code, label, parent, type, capturable = true, level = 2, sortOrder = order++, unit = unit))

        // ─── PASO 1: Preparativos ─────────────────────────────────
        step("preparativos", "Preparativos")
        item("prep_viento", "Viento inferior a 15 m/s", "preparativos", HoistItemType.PHOTO)
        item("prep_etiqueta_polipasto", "Etiqueta polipasto", "preparativos", HoistItemType.PHOTO)

        // ─── PASO 2: Inspección visual y mecánica ─────────────────
        step("inspeccion_visual", "Inspección visual y mecánica")
        item("visual_caja_cadena", "Caja de cadena y suspensión", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_gancho", "Gancho", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_goma_plastico", "Piezas de goma y plásticas", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_cable_control", "Cable de control y colgante", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_sin_ruido", "Funcionamiento sin ruido", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_lubricacion_cadena", "Lubricación de cadena", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_nivel_aceite", "Nivel de aceite", "inspeccion_visual", HoistItemType.CHECK)
        item("visual_switch_limite", "Switch de límite de carrera", "inspeccion_visual", HoistItemType.CHECK)

        // ─── PASO 3: Inspección crítica (dos sub-grupos) ──────────
        step("inspeccion_critica", "Inspección crítica")
        item("critica_holgura_freno_020_050", "Verificación holgura de freno entre 0.20mm a 0.50mm", "inspeccion_critica", HoistItemType.MEASUREMENT, unit = "mm")
        item("critica_holgura_freno_050_100", "Verificación holgura de freno entre 0.50mm a 1mm", "inspeccion_critica", HoistItemType.MEASUREMENT, unit = "mm")
        item("critica_embrague_inicial", "Pruebas iniciales de conjunto de embrague", "inspeccion_critica", HoistItemType.MEASUREMENT)
        item("critica_embrague_final", "Pruebas finales de conjunto de embrague", "inspeccion_critica", HoistItemType.MEASUREMENT)
        subgroup("cadena_carga", "Cadena de carga", "inspeccion_critica")
        item("cadena_sin_desgaste", "Sin desgaste, abrasión, grietas, deformación ni eslabones rígidos", "cadena_carga", HoistItemType.CHECK)
        item("cadena_espesor", "Espesor no inferior al 10%", "cadena_carga", HoistItemType.CHECK)
        item("cadena_alargamiento", "Alargamiento no mayor al 5% o 2% en 11 eslabones", "cadena_carga", HoistItemType.CHECK)
        item("cadena_rueda_guia", "Rueda y guía de cadena sin desgaste excesivo", "cadena_carga", HoistItemType.CHECK)
        subgroup("ojales_aluminio", "Ojales de aluminio fundido", "inspeccion_critica")
        item("ojales_tintas_penetrantes", "Inspección de grietas tintas penetrantes", "ojales_aluminio", HoistItemType.CHECK)
        item("ojales_arandela_seguro", "Reemplazar arandela y seguro", "ojales_aluminio", HoistItemType.CHECK)
        item("ojales_distancia", "Medir distancia de ojales y suspensión (menor a 2mm)", "ojales_aluminio", HoistItemType.CHECK)

        // ─── PASO 4: Verificación de torques ──────────────────────
        step("verificacion_torques", "Verificación de torques")
        item("torque_caja_cadena", "Caja de cadena y suspensión", "verificacion_torques", HoistItemType.CHECK)
        item("torque_viga_transversal", "Viga transversal", "verificacion_torques", HoistItemType.CHECK)

        // ─── PASO 5: Prueba de carga ──────────────────────────────
        step("prueba_carga", "Prueba de carga")
        item("carga_dinamica", "Prueba dinámica", "prueba_carga", HoistItemType.CHECK)
        item("carga_estatica", "Prueba estática (peso patrón)", "prueba_carga", HoistItemType.CHECK)

        // ─── PASO 6: Certificación y cierre ───────────────────────
        step("certificacion_cierre", "Certificación y cierre")
        item("cierre_pegatina", "Pegatina de certificación (verde ó rojo)", "certificacion_cierre", HoistItemType.PHOTO)
    }

    /** The catalog entry for an item_code (source of truth for label / type / capturable / unit). */
    fun byCode(code: String): HoistCertItemCatalog? = ALL.firstOrNull { it.code == code }

    /** All capturable (leaf) item codes — the ones that may own data. */
    val CAPTURABLE_CODES: List<String> = ALL.filter { it.capturable }.map { it.code }
}
