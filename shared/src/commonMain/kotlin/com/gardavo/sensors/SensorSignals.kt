package com.gardavo.sensors

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Delivers events to current collectors. Re-arming starts with no past input. */
internal class SensorSignals {
    private val _events = MutableSharedFlow<SensorEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun reportInput() {
        _events.tryEmit(SensorEvent.InputDetected)
    }

    suspend fun emit(event: SensorEvent) {
        _events.emit(event)
    }
}
