package com.gardavo.sensors

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Delivers events to current collectors. Re-arming starts with no past input. */
internal class SensorSignals {
    private val signals = MutableSharedFlow<SensorEvent>(extraBufferCapacity = 16)
    val events = signals.asSharedFlow()

    fun reportInput() {
        signals.tryEmit(SensorEvent.InputDetected)
    }

    suspend fun emit(event: SensorEvent) {
        signals.emit(event)
    }
}
