package com.coreinsight.drone.domain.model

import com.google.gson.annotations.SerializedName

/**
 * Faces of a wind turbine blade for inspection.
 * Order matches the web platform sidebar: LE → TE → SS → PS
 */
enum class BladeFace(val value: String, val displayName: String) {
    @SerializedName("leading_edge")
    LEADING_EDGE("leading_edge", "Leading Edge"),

    @SerializedName("trailing_edge")
    TRAILING_EDGE("trailing_edge", "Trailing Edge"),

    @SerializedName("suction_side")
    SUCTION_SIDE("suction_side", "Suction Side"),

    @SerializedName("pressure_side")
    PRESSURE_SIDE("pressure_side", "Pressure Side");

    companion object {
        fun fromValue(value: String): BladeFace =
            entries.firstOrNull { it.value == value } ?: LEADING_EDGE

        /** Inspection order consistent with the web platform */
        val inspectionOrder = listOf(LEADING_EDGE, TRAILING_EDGE, SUCTION_SIDE, PRESSURE_SIDE)
    }
}

/**
 * Campaign status reflecting the drone workflow stages.
 */
enum class CampaignStatus(val value: String) {
    @SerializedName("awaiting_photos")
    AWAITING_PHOTOS("awaiting_photos"),

    @SerializedName("photos_uploaded")
    PHOTOS_UPLOADED("photos_uploaded"),

    @SerializedName("annotating")
    ANNOTATING("annotating"),

    @SerializedName("repair_open")
    REPAIR_OPEN("repair_open"),

    @SerializedName("completed")
    COMPLETED("completed"),

    // Fallback for any status not explicitly handled by the app
    @SerializedName("unknown")
    UNKNOWN("unknown");

    companion object {
        /** Tolerant: never throws — unknown values map to UNKNOWN. */
        fun fromValue(value: String): CampaignStatus =
            entries.firstOrNull { it.value == value } ?: UNKNOWN
    }
}

/**
 * Inspection stage (workflow steps in the web platform).
 */
enum class InspectionStage(val value: String) {
    @SerializedName("planned")
    PLANNED("planned"),

    @SerializedName("inspect")
    INSPECT("inspect"),

    @SerializedName("annotate")
    ANNOTATE("annotate"),

    @SerializedName("analyze")
    ANALYZE("analyze"),

    @SerializedName("results")
    RESULTS("results"),

    @SerializedName("report")
    REPORT("report"),

    @SerializedName("unknown")
    UNKNOWN("unknown");

    companion object {
        /** Tolerant: never throws — unknown values map to UNKNOWN. */
        fun fromValue(value: String): InspectionStage =
            entries.firstOrNull { it.value == value } ?: UNKNOWN
    }
}

/**
 * Connection state for the app's connectivity indicator.
 */
enum class ConnectionState {
    ONLINE,
    OFFLINE,
    SYNCING
}

/**
 * Photo quality validation result.
 */
enum class PhotoQuality {
    OK,
    BLURRY,
    OVEREXPOSED,
    UNDEREXPOSED
}

/**
 * Mission execution state.
 */
enum class MissionState {
    IDLE,
    UPLOADING_MISSION,
    READY,
    EXECUTING,
    PAUSED,
    COMPLETED,
    ERROR
}

/**
 * Preferred camera for inspection capture.
 */
enum class PreferredCamera(val value: String, val focalMm: Int) {
    WIDE_24MM("wide_24mm", 24),
    TELE_70MM("tele_70mm", 70),
    TELE_168MM("tele_168mm", 168);

    companion object {
        fun fromValue(value: String): PreferredCamera =
            entries.firstOrNull { it.value == value } ?: TELE_70MM
    }
}
