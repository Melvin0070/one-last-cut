package com.onelastcut.app

import android.content.SharedPreferences
import com.onelastcut.core.model.LogEntry
import com.onelastcut.core.model.OrderId
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The "Use CPU" switch. It outlives the app, and every change is written to the run log. */
internal class BackendPreference(private val saved: SharedPreferences, private val record: (LogEntry) -> Unit) {
    private val current = MutableStateFlow(saved.getBoolean(CPU_ONLY, false))
    val cpuOnly = current.asStateFlow()

    fun useCpu(only: Boolean, order: OrderId? = null) {
        if (current.value == only) return
        saved.edit().putBoolean(CPU_ONLY, only).apply()
        current.value = only
        record(LogEntry.BackendChoice(Clock.System.now(), order, null, only))
    }

    private companion object {
        const val CPU_ONLY = "cpu-only"
    }
}
