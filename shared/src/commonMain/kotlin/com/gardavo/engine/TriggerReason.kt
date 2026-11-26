package com.gardavo.engine

import kotlinx.serialization.Serializable

@Serializable
enum class TriggerReason {
    POWER_CHANGED,

    DEVICE_CHANGED,

    HEADPHONES_CHANGED,

    INPUT,

    MOTION,

    LINK_LOST,
    ;

    fun description(): String =
        when (this) {
            POWER_CHANGED -> "Charger plugged in or unplugged"
            DEVICE_CHANGED -> "Attached peripheral changed"
            HEADPHONES_CHANGED -> "Headphones plugged in or unplugged"
            INPUT -> "Interaction detected on the armed device"
            MOTION -> "Device movement detected"
            LINK_LOST -> "Connection lost (missed heartbeats)"
        }
}
