package com.batterytracker.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "discharge_sessions")
data class DischargeSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTime: Long,
    val endTime: Long? = null,
    val startPercent: Int,
    val endPercent: Int? = null,
    val startChargeUah: Long = 0L,
    val endChargeUah: Long = 0L,
    val screenOnMs: Long = 0L,
    val screenOffMs: Long = 0L,
    val deepSleepMs: Long = 0L,
    val wifiScreenOnMs: Long = 0L,
    val wifiScreenOffMs: Long = 0L,
    val mobileScreenOnMs: Long = 0L,
    val mobileScreenOffMs: Long = 0L,
    val fromFull: Boolean = false,
    val date: String
)
