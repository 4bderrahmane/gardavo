package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class SimulatedSensors : Sensors {
    private val _currentReading = MutableStateFlow(DeviceSnapshot(null, emptySet()))
    private val signals = SensorSignals()

    override val events: Flow<SensorEvent> = signals.events

    val currentReading: StateFlow<DeviceSnapshot> = _currentReading.asStateFlow()

    override suspend fun snapshot(): DeviceSnapshot = _currentReading.value.let { reading ->
        reading.copy(attachedDevices = reading.attachedDevices.toSet(), pluggedHeadphones = reading.pluggedHeadphones?.toSet())
    }

    override fun reportInput() {
        signals.reportInput()
    }

    fun setPower(onExternalPower: Boolean?) {
        _currentReading.update { it.copy(onExternalPower = onExternalPower) }
    }

    fun setDevices(devices: Set<String>) {
        val copy = devices.toSet()
        _currentReading.update { it.copy(attachedDevices = copy) }
    }

    fun setHeadphones(headphones: Set<String>?) {
        val copy = headphones?.toSet()
        _currentReading.update { it.copy(pluggedHeadphones = copy) }
    }

    suspend fun emit(event: SensorEvent) {
        signals.emit(event)
    }
}
