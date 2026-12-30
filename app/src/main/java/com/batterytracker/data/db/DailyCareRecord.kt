package com.batterytracker.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "daily_care_records")
data class DailyCareRecord(
    @PrimaryKey val date: String,
    val timeAt100Ms: Long = 0L,
    val minPercentSeen: Int = 100,
    val maxTempC: Float = 0f
)
