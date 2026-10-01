package com.coreinsight.drone.domain.model

/**
 * A repair campaign: an approved quote for a turbine, grouping the defects to repair.
 * Shown as the top-level list for the technician.
 */
data class RepairCampaign(
    val quoteId: String,
    val turbineId: String?,
    val turbineName: String?,
    val windFarmId: String?,
    val windFarmName: String?,
    val status: String,
    val defectCount: Int,
    val completedCount: Int
)

/**
 * A defect to repair (a work order) within a repair campaign.
 * Shown when a campaign is opened.
 */
data class RepairWorkOrder(
    val workOrderId: String,
    val defectId: String?,
    val turbineId: String?,
    val turbineName: String?,
    val windFarmName: String?,
    val bladeSide: String?,
    val bladePosition: Int? = null,        // 1=A, 2=B, 3=C
    val bladeSerial: String? = null,       // blade serial_number (the "id de la pala")
    val defectType: String?,
    val defectDescription: String?,
    val defectSeverity: Int? = null,
    val defectSide: String? = null,        // LE / TE / SS / PS (blade face)
    val defectRadius: Double? = null,      // distance_from_root (meters)
    val defectCode: String? = null,        // derived: A1, A2, B1... (matches web ANALYZE screen)
    val defectIdentifier: String? = null,  // web-maintained identifier from the defect sheet
    val status: String,
    val repairId: String? = null,          // set if a repair session already exists
    val repairStatus: String? = null       // 'in_progress' | 'completed' | null
) {
    /** Blade label A/B/C from position; "?" if unknown. */
    val bladeLabel: String get() = when (bladePosition) {
        1 -> "A"; 2 -> "B"; 3 -> "C"; else -> "?"
    }

    /**
     * Composed defect name: "{type} {number}-{identifier}" (parts omitted if blank).
     * The number and identifier are joined with a hyphen; the type is separated by a space.
     * e.g. "Crack A27-XYZ", or "Crack A27" if there's no identifier.
     */
    val defectDisplayName: String get() {
        val type = defectTypeLabel(defectType).takeIf { it.isNotBlank() }
        val numberId = listOfNotNull(
            defectCode?.takeIf { it.isNotBlank() },
            defectIdentifier?.takeIf { it.isNotBlank() }
        ).joinToString("-")
        return listOfNotNull(type, numberId.takeIf { it.isNotBlank() }).joinToString(" ")
    }
}

/** Human-readable defect type in Spanish (mirrors web RepairWorkflow DEFECT_TYPE_LABELS). */
fun defectTypeLabel(type: String?): String = when (type) {
    "le_erosion" -> "Erosión LE"
    "vortex" -> "Vortex"
    "paint_defect" -> "Daños de pintura"
    "crack" -> "Grieta"
    "delamination" -> "Delaminación"
    "lightning_damage" -> "Daño por rayo"
    "other" -> "Otros"
    null, "" -> "Defecto"
    else -> type.replace('_', ' ')
}

/** Human-readable blade face/edge in Spanish. */
fun defectSideLabel(side: String?): String? = when (side?.uppercase()) {
    "LE" -> "Borde de ataque"
    "TE" -> "Borde de salida"
    "SS" -> "Succión"
    "PS" -> "Presión"
    null, "" -> null
    else -> side
}

/**
 * A stored photo of a repair stage (shown in review mode).
 * [url] is the public URL to display; [thumbnailUrl] the thumbnail if available.
 */
data class RepairPhoto(
    val id: String,
    val url: String,
    val thumbnailUrl: String,
    val filename: String?,
    val captureOrder: Int
)

/**
 * A repair session for a work order.
 */
data class Repair(
    val id: String,
    val workOrderId: String,
    val defectId: String?,
    val turbineId: String?,
    val technicianId: String?,
    val status: RepairStatus,
    val currentStage: String?,
    val stages: List<RepairStage> = emptyList()
)

enum class RepairStatus(val value: String) {
    IN_PROGRESS("in_progress"),
    COMPLETED("completed");

    companion object {
        fun fromValue(v: String) = entries.firstOrNull { it.value == v } ?: IN_PROGRESS
    }
}

/**
 * One repair stage within a repair session.
 */
data class RepairStage(
    val id: String,
    val repairId: String,
    val stageCode: String,
    val stageLabel: String,
    val sortOrder: Int,
    val note: String?,
    val status: RepairStageStatus,
    val photoCount: Int = 0,
    // Damage-analysis fields (only used on stage 2 / "analisis_falla"):
    // Z1/Z2 span; the report derives the midpoint (Z1+Z2)/2.
    val z1: Double? = null,
    val z2: Double? = null,
    // Optional-group support ("Laminación interior"): [optional] stages are seeded
    // always but only shown/counted when [enabled] (toggled on by the technician).
    val optional: Boolean = false,
    val enabled: Boolean = true
)

enum class RepairStageStatus(val value: String) {
    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    DONE("done");

    companion object {
        fun fromValue(v: String) = entries.firstOrNull { it.value == v } ?: PENDING
    }
}

/**
 * Catalog entry for a repair stage (fixed list).
 */
data class RepairStageCatalog(
    val code: String,
    val label: String,
    val sortOrder: Int,
    val optional: Boolean = false
)

/** The fixed repair stage sequence (mirrors repair_stage_catalog). */
object RepairStages {
    val ALL = listOf(
        RepairStageCatalog("etiqueta", "Etiqueta", 1),
        RepairStageCatalog("analisis_falla", "Análisis de daño", 2),
        RepairStageCatalog("saneado", "Saneado", 3),
        // ─── Optional group "Laminación interior" (toggled by the technician) ───
        RepairStageCatalog("lam_int", "Laminación interior", 4, optional = true),
        RepairStageCatalog("lam_int_vacio", "Sistema de vacío", 5, optional = true),
        RepairStageCatalog("lam_int_manta", "Manta térmica inicio postcurado", 6, optional = true),
        RepairStageCatalog("lam_int_resultado", "Resultado postcurado laminación", 7, optional = true),
        RepairStageCatalog("lam_int_ajuste", "Ajuste de laminación interior", 8, optional = true),
        // ─── Optional group "Instalación de núcleo" (toggled by the technician) ───
        RepairStageCatalog("nucleo", "Instalación de núcleo", 9, optional = true),
        RepairStageCatalog("nucleo_vacio", "Sistema de vacío", 10, optional = true),
        RepairStageCatalog("nucleo_manta", "Manta térmica inicio post-curado", 11, optional = true),
        RepairStageCatalog("nucleo_resultado", "Resultado post-curado núcleo", 12, optional = true),
        RepairStageCatalog("nucleo_ajuste", "Ajuste de núcleo", 13, optional = true),
        // ───────────────────────────────────────────────────────────────────────
        RepairStageCatalog("laminacion", "Laminación exterior", 14),
        RepairStageCatalog("sistema_vacio", "Sistema de vacío", 15),
        RepairStageCatalog("manta_termica", "Manta térmica inicio postcurado", 16),
        RepairStageCatalog("resultado_laminacion", "Resultado de laminación", 17),
        RepairStageCatalog("ajuste_post_laminado", "Ajustado de superficie post laminado", 18),
        RepairStageCatalog("aplicacion_filler", "Aplicación de filler", 19),
        RepairStageCatalog("ajuste_post_filler", "Ajustado de superficie post filler", 20),
        RepairStageCatalog("pintura_primera_mano", "Aplicación de pintura primera mano", 21)
    )

    /** The stage codes that make up the optional "Laminación interior" group. */
    val LAMINACION_INTERIOR_CODES = listOf(
        "lam_int", "lam_int_vacio", "lam_int_manta", "lam_int_resultado", "lam_int_ajuste"
    )

    /** The stage codes that make up the optional "Instalación de núcleo" group. */
    val NUCLEO_CODES = listOf(
        "nucleo", "nucleo_vacio", "nucleo_manta", "nucleo_resultado", "nucleo_ajuste"
    )

    /** All optional group header codes (rows always shown, locked until enabled). */
    val OPTIONAL_HEADERS = listOf("lam_int", "nucleo")

    /** Map each optional sub-stage/header to its group header code. */
    fun groupHeaderFor(stageCode: String): String? = when (stageCode) {
        in LAMINACION_INTERIOR_CODES -> "lam_int"
        in NUCLEO_CODES -> "nucleo"
        else -> null
    }
}
