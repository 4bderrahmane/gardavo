package com.gardavo.sensors

sealed interface SensorEvent {
    data object InputDetected : SensorEvent

    data object MotionDetected : SensorEvent
}
