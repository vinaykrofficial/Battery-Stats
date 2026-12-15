package com.batterytracker.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "charge_telemetry_points",
    foreignKeys = [
        ForeignKey(
            entity = ChargeSession::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["date"])
    ]
)
data class ChargeTelemetryPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val date: String, // "yyyy-MM-dd"
    val timestamp: Long,
    val batteryPercent: Int, // 0..100
    val currentMa: Int, // charging current in mA (positive magnitude while charging)
    val voltageMv: Int, // battery voltage in mV
    val powerWatts: Float, // (currentMa * voltageMv) / 1_000_000f
    val temperatureC: Float,
    val detectedProtocol: String
)
