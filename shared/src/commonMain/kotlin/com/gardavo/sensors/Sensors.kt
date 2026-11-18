package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.Flow

/** Supplies power and peripheral readings and reports local input or motion. */
interface Sensors {
    /** Stream of discrete input and motion events detected on the guarded device. */
    val events: Flow<SensorEvent>

    /** Captures the current power source and attached peripheral identifiers. */
    suspend fun snapshot(): DeviceSnapshot

    /** Reports user interaction with the guarded device while armed. */
    fun reportInput() {}
}
