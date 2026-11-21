package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.Flow

interface Sensors {
    val events: Flow<SensorEvent>

    suspend fun snapshot(): DeviceSnapshot

    fun reportInput() {}
}
