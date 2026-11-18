package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Controllable sensor readings and live events for demos and tests. */
class SimulatedSensors : Sensors {
    private val reading = MutableStateFlow(DeviceSnapshot(null, emptySet()))
    private val signals = SensorSignals()

    /** Publishes simulated input and motion to active collectors. */
    override val events: Flow<SensorEvent> = signals.events

    /** Latest readings, including changes since the last runtime poll. */
    val currentReading: StateFlow<DeviceSnapshot> = reading.asStateFlow()

    /** Returns the latest readings with a copy of the peripheral set. */
    override suspend fun snapshot(): DeviceSnapshot = reading.value.let { it.copy(attachedDevices = it.attachedDevices.toSet()) }

    /** Offers an input event to current collectors without suspending the caller. */
    override fun reportInput() {
        signals.reportInput()
    }

    /** Sets the simulated external power state (`null` when unknown). */
    fun setPower(onExternalPower: Boolean?) {
        reading.update { it.copy(onExternalPower = onExternalPower) }
    }

    /** Replaces the simulated set of attached peripheral identifiers. */
    fun setDevices(devices: Set<String>) {
        val copy = devices.toSet()
        reading.update { it.copy(attachedDevices = copy) }
    }

    /** Emits a discrete [event] to active collectors of [events]. */
    suspend fun emit(event: SensorEvent) {
        signals.emit(event)
    }
}
