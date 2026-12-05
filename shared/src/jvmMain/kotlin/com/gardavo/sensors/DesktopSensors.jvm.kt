package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import oshi.SystemInfo
import oshi.hardware.UsbDevice

/**
 * Reads peripherals and power through OSHI. On Linux, ALSA reports whether wired headphones are plugged into the
 * sound card's jack.
 */
class DesktopSensors internal constructor(
    private val powerReader: () -> Boolean?,
    private val usbReader: () -> Set<String>,
    private val headphonesReader: () -> Set<String>? = { null },
) : Sensors {
    private val signals = SensorSignals()
    private val snapshotLock = Any()

    @Volatile
    private var lastOnExternalPower: Boolean? = null

    @Volatile
    private var lastAttachedDevices: Set<String>? = null

    @Volatile
    private var lastPluggedHeadphones: Set<String>? = null

    override val events: Flow<SensorEvent> = signals.events
    override val inputMonitor: InputActivityMonitor = DesktopInputActivityMonitor()

    constructor() : this(
        powerReader = { readExternalPower(defaultSystemInfo) },
        usbReader = { readOshiUsbDevices(defaultSystemInfo) },
        headphonesReader = ::readAlsaPluggedHeadphones,
    )

    /** Reuses the last successful reading of each source on failure. An unreadable first USB list fails. */
    override suspend fun snapshot(): DeviceSnapshot = withContext(Dispatchers.IO) {
        synchronized(snapshotLock) {
            val onExternalPower =
                runCatching { powerReader() }
                    .onSuccess { lastOnExternalPower = it }
                    .getOrElse { lastOnExternalPower }
            val attachedDevices =
                runCatching { usbReader() }
                    .onSuccess { lastAttachedDevices = it }
                    .getOrElse { error ->
                        lastAttachedDevices ?: throw error
                    }
            val pluggedHeadphones =
                runCatching { headphonesReader() }
                    .onSuccess { lastPluggedHeadphones = it }
                    .getOrElse { lastPluggedHeadphones }
            DeviceSnapshot(
                onExternalPower = onExternalPower,
                attachedDevices = attachedDevices,
                pluggedHeadphones = pluggedHeadphones,
            )
        }
    }

    override fun reportInput() {
        signals.reportInput()
    }

    private companion object {
        val defaultSystemInfo: SystemInfo by lazy { SystemInfo() }

        fun readExternalPower(systemInfo: SystemInfo): Boolean? = externalPowerFrom(
            systemInfo.hardware.powerSources.map { source ->
                PowerSourceFlags(
                    powerOnLine = source.isPowerOnLine,
                    charging = source.isCharging,
                    discharging = source.isDischarging,
                )
            },
        )

        fun readOshiUsbDevices(systemInfo: SystemInfo): Set<String> = systemInfo.hardware
            .getUsbDevices(false)
            .mapTo(linkedSetOf(), ::formatUsbDevice)

        fun formatUsbDevice(device: UsbDevice): String {
            val identity =
                device.serialNumber.ifBlank {
                    device.uniqueDeviceId.ifBlank { device.name }
                }
            return "${device.vendorId}:${device.productId}:$identity"
        }
    }
}

internal data class PowerSourceFlags(
    val powerOnLine: Boolean,
    val charging: Boolean,
    val discharging: Boolean,
)

/**
 * A battery discharging with no charger decides first. With the charger out, OSHI on Linux still calls a battery
 * online while its status is "Charging" or "Not charging", as a mouse on its cable or an idle second battery reports.
 */
internal fun externalPowerFrom(sources: List<PowerSourceFlags>): Boolean? = when {
    sources.any { it.discharging && !it.powerOnLine } -> false
    sources.any { it.powerOnLine || it.charging } -> true
    else -> null
}
