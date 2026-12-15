package com.batterytracker.ui

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.batterytracker.utils.BatteryUtils

class SharedCalendarViewModel : ViewModel() {

    private val _syncedDate = MutableLiveData(BatteryUtils.todayDateString())
    val syncedDate: LiveData<String> = _syncedDate

    private val _selectedSessionId = MutableLiveData<Long?>(null)
    val selectedSessionId: LiveData<Long?> = _selectedSessionId

    fun selectDate(date: String, sessionId: Long? = null) {
        _syncedDate.value = date
        _selectedSessionId.value = sessionId
    }

    fun selectSession(sessionId: Long?) {
        _selectedSessionId.value = sessionId
    }
}
