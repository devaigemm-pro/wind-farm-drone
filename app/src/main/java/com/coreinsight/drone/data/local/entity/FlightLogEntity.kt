package com.coreinsight.drone.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Flight telemetry log entry for auditing purposes (NFR-008).
 */
@Entity(tableName = "flight_log")
data class FlightLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "campaign_id")
    val campaignId: String,

    @ColumnInfo(name = "turbine_id")
    val turbineId: String,

    @ColumnInfo(name = "event_type")
    val eventType: String,              // "takeoff", "waypoint", "photo", "rth", "landing", "error", "pause", "resume"

    @ColumnInfo(name = "latitude")
    val latitude: Double?,

    @ColumnInfo(name = "longitude")
    val longitude: Double?,

    @ColumnInfo(name = "altitude_agl")
    val altitudeAgl: Double?,

    @ColumnInfo(name = "battery_percent")
    val batteryPercent: Int?,

    @ColumnInfo(name = "wind_speed_ms")
    val windSpeedMs: Double?,

    @ColumnInfo(name = "message")
    val message: String?,

    @ColumnInfo(name = "timestamp")
    val timestamp: Long = System.currentTimeMillis()
)
