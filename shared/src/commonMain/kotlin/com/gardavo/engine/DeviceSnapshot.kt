package com.gardavo.engine

data class DeviceSnapshot(
    /** Null when the power source is unknown. */
    val onExternalPower: Boolean?,
    val attachedDevices: Set<String>,
)
