package com.batterytracker.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "charge_sessions")
data class ChargeSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTime: Long,
    val endTime: Long? = null,
    val startPercent: Int,
    val endPercent: Int? = null,
    val date: String, // "yyyy-MM-dd"
    val chargeType: String = "AC"
)
