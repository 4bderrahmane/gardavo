package com.gardavo.engine

/** Power and peripherals sampled together for comparison while armed. */
data class DeviceSnapshot(
    /** Null when the power source is unknown. */
    val onExternalPower: Boolean?,
    /** Stable peripheral IDs used to detect additions and removals. */
    val attachedDevices: Set<String>,
)
