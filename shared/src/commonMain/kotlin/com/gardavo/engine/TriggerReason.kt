package com.gardavo.engine

import kotlinx.serialization.Serializable

/** Cause shown to the owner when either device detects an alarm condition. */
@Serializable
enum class TriggerReason {
    /** External power differs from the armed baseline. */
    POWER_CHANGED,

    /** A peripheral was attached or removed after arming. */
    DEVICE_CHANGED,

    /** The guarded device reported user input while armed. */
    INPUT,

    /** The motion detector reported movement while armed. */
    MOTION,

    /** The watcher reached its heartbeat deadline. */
    LINK_LOST,
    ;

    /** Text shown on the alarm screen and in notifications. */
    fun description(): String =
        when (this) {
            POWER_CHANGED -> "Charger plugged in or unplugged"
            DEVICE_CHANGED -> "Attached peripheral changed"
            INPUT -> "Interaction detected on the armed device"
            MOTION -> "Device movement detected"
            LINK_LOST -> "Connection lost (missed heartbeats)"
        }
}
