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
    val optional: Boolean = false,
    // Visible number override (San Pedro catalog: "6.1", "13.4"…). Null = derived elsewhere.
    val number: String? = null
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
        RepairStageCatalog("pintura_primera_mano", "Aplicación de pintura", 21)
    )

    /** The stage codes that make up the optional "Laminación interior" group. */
    val LAMINACION_INTERIOR_CODES = listOf(
        "lam_int", "lam_int_vacio", "lam_int_manta", "lam_int_resultado", "lam_int_ajuste"
    )

    /** The stage codes that make up the optional "Instalación de núcleo" group. */
    val NUCLEO_CODES = listOf(
        "nucleo", "nucleo_vacio", "nucleo_manta", "nucleo_resultado", "nucleo_ajuste"
    )

    // ─── Parque "San Pedro": flujo propio (16 pasos, con grupos opcionales con candado) ───
    // Reutiliza los códigos del flujo base cuando el paso es equivalente (etiqueta, análisis,
    // laminación interna → lam_int*, núcleo → nucleo*, laminación externa → laminacion…,
    // filler, pintura) para conservar fotos de reparaciones ya iniciadas.
    /** Presente en todas las reparaciones San Pedro: marca que usan el catálogo propio. */
    const val SAN_PEDRO_MARKER = "sp_rem_shell_danado"

    val SAN_PEDRO_ALL: List<RepairStageCatalog> = run {
        var order = 0
        val list = mutableListOf<RepairStageCatalog>()
        fun add(code: String, label: String, number: String, optional: Boolean = false) {
            list.add(RepairStageCatalog(code, label, ++order, optional, number))
        }
        add("etiqueta", "Etiqueta", "1")
        add("analisis_falla", "Análisis de daño", "2")
        add("sp_rem_shell_danado", "Remoción shell dañado", "3")
        add("sp_rem_shell_donante", "Remoción shell pala donante", "4")
        add("sp_rem_shortcut", "Remoción de shortcut y saneado de viga", "5")
        add("sp_viga", "Preparación de viga y material para laminación", "6", true)
        add("sp_viga_carbono", "Laminación de carbono", "6.1", true)
        add("sp_viga_vacio", "Sistema de vacío", "6.2", true)
        add("sp_viga_manta", "Manta térmica", "6.3", true)
        add("sp_viga_postcurado", "Inicio de postcurado 70°", "6.4", true)
        add("sp_viga_resultado", "Resultado de laminación de carbono", "6.5", true)
        add("sp_mesh", "Laminación de mesh, shortcut y biax", "7", true)
        add("sp_mesh_vacio", "Sistema de vacío", "7.1", true)
        add("sp_mesh_postcurado", "Inicio de postcurado 70°", "7.2", true)
        add("sp_mesh_resultado", "Resultado de laminación mesh, shortcut y biax", "7.3", true)
        add("sp_union_cables", "Unión de cables shortcut", "8")
        add("sp_pegado_shell", "Ajuste, posicionamiento y pegado de shell", "9")
        add("sp_rem_telas_nucleo", "Remoción de telas externas y núcleo", "10")
        add("lam_int", "Laminación interna", "11", true)
        add("lam_int_vacio", "Sistema de vacío", "11.1", true)
        add("lam_int_manta", "Manta térmica inicio de postcurado 70°", "11.2", true)
        add("lam_int_resultado", "Resultado de laminación interna", "11.3", true)
        add("nucleo", "Instalación de núcleo", "12", true)
        add("nucleo_vacio", "Sistema de vacío", "12.1", true)
        add("nucleo_manta", "Manta térmica inicio de postcurado núcleo 70°", "12.2", true)
        add("nucleo_resultado", "Resultado de postcurado núcleo", "12.3", true)
        add("nucleo_ajuste", "Ajuste y perfilado de núcleo", "12.4", true)
        add("laminacion", "Laminación externa", "13", true)
        add("sistema_vacio", "Sistema de vacío", "13.1", true)
        add("manta_termica", "Manta térmica, inicio de postcurado 70°", "13.2", true)
        add("resultado_laminacion", "Resultado de laminación externa", "13.3", true)
        add("ajuste_post_laminado", "Ajuste y perfilado de laminación exterior", "13.4", true)
        add("aplicacion_filler", "Aplicación de filler", "14")
        add("ajuste_post_filler", "Ajuste de superficie post filler", "15")
        add("pintura_primera_mano", "Aplicación de pintura 1ra y 2da capa", "16")
        list
    }

    private val SP_VIGA_CODES = listOf("sp_viga", "sp_viga_carbono", "sp_viga_vacio", "sp_viga_manta", "sp_viga_postcurado", "sp_viga_resultado")
    private val SP_MESH_CODES = listOf("sp_mesh", "sp_mesh_vacio", "sp_mesh_postcurado", "sp_mesh_resultado")
    private val EXTERIOR_CODES = listOf("laminacion", "sistema_vacio", "manta_termica", "resultado_laminacion", "ajuste_post_laminado")

    /** True si el nombre del parque corresponde a San Pedro (I/II). */
    fun isSanPedro(windFarmName: String?): Boolean =
        windFarmName?.contains("san pedro", ignoreCase = true) == true

    /** True si las etapas de la reparación pertenecen al flujo San Pedro. */
    fun isSanPedroFlow(stageCodes: Collection<String>): Boolean = SAN_PEDRO_MARKER in stageCodes

    /** Catálogo a sembrar según el parque. */
    fun catalogFor(windFarmName: String?): List<RepairStageCatalog> =
        if (isSanPedro(windFarmName)) SAN_PEDRO_ALL else ALL

    /** Busca una etapa por código en el catálogo que corresponde (San Pedro o base). */
    fun find(code: String, sanPedro: Boolean = false): RepairStageCatalog? =
        (if (sanPedro) SAN_PEDRO_ALL else ALL).firstOrNull { it.code == code }

    /**
     * All optional group header codes (rows always shown, locked until enabled). Only
     * meaningful for rows flagged optional ("laminacion" is mandatory in the base flow).
     */
    val OPTIONAL_HEADERS = listOf("lam_int", "nucleo", "sp_viga", "sp_mesh", "laminacion")

    /** Stage codes (header + sub-stages) of an optional group, or null if unknown. */
    fun groupCodes(headerCode: String): List<String>? = when (headerCode) {
        "lam_int" -> LAMINACION_INTERIOR_CODES
        "nucleo" -> NUCLEO_CODES
        "sp_viga" -> SP_VIGA_CODES
        "sp_mesh" -> SP_MESH_CODES
        "laminacion" -> EXTERIOR_CODES
        else -> null
    }

    /** Map each optional sub-stage/header to its group header code. */
    fun groupHeaderFor(stageCode: String): String? = when (stageCode) {
        in LAMINACION_INTERIOR_CODES -> "lam_int"
        in NUCLEO_CODES -> "nucleo"
        in SP_VIGA_CODES -> "sp_viga"
        in SP_MESH_CODES -> "sp_mesh"
        in EXTERIOR_CODES -> "laminacion"
        else -> null
    }

    /**
     * Stages shown in the list (single source of truth). Group HEADERS are always shown (locked
     * when disabled); sub-stages only when their header is enabled; mandatory always. In the
     * San Pedro flow, legacy rows not in its catalog are hidden (kept in DB, photos intact).
     */
    fun visibleOf(stages: List<RepairStage>): List<RepairStage> {
        val sp = isSanPedroFlow(stages.map { it.stageCode })
        val spCodes = if (sp) SAN_PEDRO_ALL.map { it.code }.toSet() else emptySet()
        fun headerEnabled(code: String) = stages.any { it.stageCode == code && it.enabled }
        return stages.filter { st ->
            when {
                sp && st.stageCode !in spCodes -> false
                !st.optional -> true
                st.stageCode in OPTIONAL_HEADERS -> true
                else -> groupHeaderFor(st.stageCode)?.let { headerEnabled(it) } ?: false
            }
        }
    }

    /**
     * Visible stage number. Standard flow: optional groups are 4 and 5, mandatory continue 6..13.
     * San Pedro flow: number comes from its own catalog (1..16 with sub-numbers).
     */
    fun displayNumber(stageCode: String?, sortOrder: Int?, sanPedro: Boolean): String {
        if (sanPedro) {
            SAN_PEDRO_ALL.firstOrNull { it.code == stageCode }?.number?.let { return it }
        }
        return when (stageCode) {
            "etiqueta" -> "1"
            "analisis_falla" -> "2"
            "saneado" -> "3"
            "lam_int" -> "4"
            "lam_int_vacio" -> "4.1"
            "lam_int_manta" -> "4.2"
            "lam_int_resultado" -> "4.3"
            "lam_int_ajuste" -> "4.4"
            "nucleo" -> "5"
            "nucleo_vacio" -> "5.1"
            "nucleo_manta" -> "5.2"
            "nucleo_resultado" -> "5.3"
            "nucleo_ajuste" -> "5.4"
            "laminacion" -> "6"
            "sistema_vacio" -> "7"
            "manta_termica" -> "8"
            "resultado_laminacion" -> "9"
            "ajuste_post_laminado" -> "10"
            "aplicacion_filler" -> "11"
            "ajuste_post_filler" -> "12"
            "pintura_primera_mano" -> "13"
            else -> "${sortOrder ?: ""}"
        }
    }
}
