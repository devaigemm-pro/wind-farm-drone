package com.coreinsight.drone.domain.model

/**
 * A cleaning campaign for a turbine (campaign table, type = 'cleaning').
 * Shown as the top-level list for the technician. Created by the web; the app
 * only reads it and writes photos / updates its status.
 */
data class CleaningCampaign(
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
 * A stored photo of a cleaning zone (shown in review / thumbnail strip).
 * [url] is the public URL to display; [thumbnailUrl] the thumbnail if available.
 */
data class CleaningPhoto(
    val id: String,
    val url: String,
    val thumbnailUrl: String,
    val filename: String?,
    val captureOrder: Int
)

/**
 * A cleaning session for a campaign: the campaign + its zones with photo counts.
 * (Cleaning has no defect/work-order layer — zones are a fixed catalog.)
 */
data class Cleaning(
    val id: String,              // = campaignId
    val turbineId: String?,
    val turbineName: String?,
    val status: CleaningStatus,
    val zones: List<CleaningZone> = emptyList()
)

enum class CleaningStatus(val value: String) {
    OPEN("cleaning_open"),
    IN_PROGRESS("cleaning_in_progress"),
    DONE("cleaning_done");

    companion object {
        fun fromValue(v: String) = entries.firstOrNull { it.value == v } ?: OPEN
    }
}

/**
 * One cleaning zone within a session (runtime model, enriched from the catalog).
 * Container zones ("palas", "nacelle") are headers only: [capturable] = false, they
 * never receive photos. Their children and the leaf zones (hub, torre) are capturable.
 */
data class CleaningZone(
    val zoneCode: String,
    val zoneLabel: String,
    val parentCode: String?,       // null = top-level; set = child of a container header
    val capturable: Boolean,       // false for container headers (palas, nacelle)
    val sortOrder: Int,
    val status: CleaningZoneStatus = CleaningZoneStatus.PENDING,
    val photoCount: Int = 0
) {
    /** True for a container header (palas / nacelle): shown as a group title, not navigable. */
    val isHeader: Boolean get() = !capturable
}

enum class CleaningZoneStatus(val value: String) {
    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    DONE("done");

    companion object {
        fun fromValue(v: String) = entries.firstOrNull { it.value == v } ?: PENDING
    }
}

/**
 * Catalog entry for a cleaning zone (fixed, hierarchical list).
 * Container headers have [capturable] = false; everything else is capturable.
 */
data class CleaningZoneCatalog(
    val code: String,
    val label: String,
    val parentCode: String?,
    val capturable: Boolean,
    val sortOrder: Int
)

/**
 * The fixed cleaning-zone tree (source of truth for the visible label by zone_code).
 * Container headers (palas, nacelle) only group their children and never receive photos.
 */
object CleaningZones {
    val ALL = listOf(
        // ─── Palas (container) ───────────────────────────────────
        CleaningZoneCatalog("palas", "Palas", null, capturable = false, sortOrder = 1),
        CleaningZoneCatalog("palas_a", "Pala A", "palas", capturable = true, sortOrder = 2),
        CleaningZoneCatalog("palas_b", "Pala B", "palas", capturable = true, sortOrder = 3),
        CleaningZoneCatalog("palas_c", "Pala C", "palas", capturable = true, sortOrder = 4),
        // ─── Nacelle (container) ─────────────────────────────────
        CleaningZoneCatalog("nacelle", "Nacelle", null, capturable = false, sortOrder = 5),
        CleaningZoneCatalog("nacelle_techo", "Nacelle · Lado superior (techo)", "nacelle", capturable = true, sortOrder = 6),
        CleaningZoneCatalog("nacelle_derecho", "Nacelle · Lado derecho", "nacelle", capturable = true, sortOrder = 7),
        CleaningZoneCatalog("nacelle_inferior", "Nacelle · Lado inferior", "nacelle", capturable = true, sortOrder = 8),
        CleaningZoneCatalog("nacelle_izquierdo", "Nacelle · Lado izquierdo", "nacelle", capturable = true, sortOrder = 9),
        CleaningZoneCatalog("nacelle_trasero", "Nacelle · Lado trasero", "nacelle", capturable = true, sortOrder = 10),
        // ─── Leaf zones ──────────────────────────────────────────
        CleaningZoneCatalog("hub", "Hub", null, capturable = true, sortOrder = 11),
        CleaningZoneCatalog("torre", "Torre", null, capturable = true, sortOrder = 12)
    )

    /** The catalog entry for a zone_code (source of truth for label / capturable). */
    fun byCode(code: String): CleaningZoneCatalog? = ALL.firstOrNull { it.code == code }

    /** All capturable zone codes (the ones that may own a photo). */
    val CAPTURABLE_CODES: List<String> = ALL.filter { it.capturable }.map { it.code }
}
