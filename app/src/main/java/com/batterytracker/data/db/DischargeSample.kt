package com.batterytracker.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "discharge_samples")
data class DischargeSample(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dischargeSessionId: Long,
    val timestamp: Long,
    val batteryPercent: Int,
    val isScreenOn: Boolean
)
