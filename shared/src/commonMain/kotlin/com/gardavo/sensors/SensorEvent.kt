package com.gardavo.sensors

/** A discrete input from a guarded device. */
sealed interface SensorEvent {
    /** Input occurred on the armed screen. */
    data object InputDetected : SensorEvent

    /** The phone moved. */
    data object MotionDetected : SensorEvent
}
