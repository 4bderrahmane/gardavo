package com.gardavo.engine

data class DeviceSnapshot(
    /** Null when the power source is unknown. */
    val onExternalPower: Boolean?,
    val attachedDevices: Set<String>,
    /** One entry per wired headphone connection in use. Null when the device cannot tell. */
    val pluggedHeadphones: Set<String>? = null,
)
