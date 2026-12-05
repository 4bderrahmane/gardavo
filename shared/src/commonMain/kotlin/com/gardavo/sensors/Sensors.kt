package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.Flow

interface Sensors {
    val events: Flow<SensorEvent>

    /** Optional monitoring beyond events delivered by the app itself. */
    val inputMonitor: InputActivityMonitor? get() = null

    suspend fun snapshot(): DeviceSnapshot

    fun reportInput() {}
}
