package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import oshi.SystemInfo
import oshi.hardware.UsbDevice
import java.awt.AWTEvent
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.io.File

/**
 * Reads peripherals and power through OSHI. On Linux the kernel exposes the charger directly, including when
 * the battery is full.
 */
class DesktopSensors internal constructor(
    private val powerReader: () -> Boolean?,
    private val usbReader: () -> Set<String>,
) : Sensors {
    /** Creates a [DesktopSensors] instance backed by OSHI hardware queries and AWT input listeners. */
    constructor() : this(
        powerReader = { readExternalPower(defaultSystemInfo) },
        usbReader = { readOshiUsbDevices(defaultSystemInfo) },
    )

    private val signals = SensorSignals()
    private val snapshotLock = Any()

    @Volatile
    private var lastOnExternalPower: Boolean? = null

    @Volatile
    private var lastAttachedDevices: Set<String>? = null

    private val awtInput: Flow<SensorEvent> =
        callbackFlow {
            if (GraphicsEnvironment.isHeadless()) {
                awaitClose {}
                return@callbackFlow
            }
            val listener =
                AWTEventListener { event ->
                    val isInputTrigger =
                        when (event.id) {
                            KeyEvent.KEY_PRESSED,
                            MouseEvent.MOUSE_PRESSED,
                            MouseEvent.MOUSE_WHEEL,
                            -> true

                            else -> false
                        }
                    if (isInputTrigger) {
                        trySend(SensorEvent.InputDetected)
                    }
                }
            val mask =
                AWTEvent.KEY_EVENT_MASK or
                    AWTEvent.MOUSE_EVENT_MASK or
                    AWTEvent.MOUSE_WHEEL_EVENT_MASK
            val toolkit = runCatching { Toolkit.getDefaultToolkit() }.getOrNull()
            toolkit?.addAWTEventListener(listener, mask)
            awaitClose {
                toolkit?.removeAWTEventListener(listener)
            }
        }

    /** Merges guarded-screen input reports with mouse and keyboard events from AWT. */
    override val events: Flow<SensorEvent> = merge(signals.events, awtInput)

    /** Reuses the last successful USB reading on failure. An unreadable first snapshot fails. */
    override suspend fun snapshot(): DeviceSnapshot =
        withContext(Dispatchers.IO) {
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
                DeviceSnapshot(
                    onExternalPower = onExternalPower,
                    attachedDevices = attachedDevices,
                )
            }
        }

    /** Offers an input event to active collectors when the shared armed screen is used. */
    override fun reportInput() {
        signals.reportInput()
    }

    private companion object {
        val defaultSystemInfo: SystemInfo by lazy { SystemInfo() }

        val linuxPowerSupplyDir = File("/sys/class/power_supply")

        fun readExternalPower(systemInfo: SystemInfo): Boolean? =
            readLinuxExternalPower(linuxPowerSupplyDir)
                ?: externalPowerFrom(
                    systemInfo.hardware.powerSources.map { source ->
                        PowerSourceFlags(
                            powerOnLine = source.isPowerOnLine,
                            charging = source.isCharging,
                            discharging = source.isDischarging,
                        )
                    },
                )

        fun readOshiUsbDevices(systemInfo: SystemInfo): Set<String> =
            systemInfo.hardware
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

/** Charger-related flags of one power source, as a platform reports them. */
internal data class PowerSourceFlags(
    val powerOnLine: Boolean,
    val charging: Boolean,
    val discharging: Boolean,
)

/** Returns null when the power flags leave the source unknown. */
internal fun externalPowerFrom(sources: List<PowerSourceFlags>): Boolean? =
    when {
        sources.any { it.powerOnLine || it.charging } -> true
        sources.any { it.discharging } -> false
        else -> null
    }

/**
 * Prefers the charger's online flag. If it is unavailable, a full or charge-limited system battery counts as
 * plugged in. Unusable readings return null.
 */
internal fun readLinuxExternalPower(powerSupplyDir: File): Boolean? {
    val supplies = powerSupplyDir.listFiles()?.filter { it.isDirectory }.orEmpty()
    val chargers = supplies.filter { it.attribute("type") in LINUX_CHARGER_TYPES }
    val chargerStates = chargers.mapNotNull { it.attribute("online") }
    if (chargerStates.isNotEmpty()) {
        return chargerStates.any { it == "1" }
    }
    val batteryStatuses =
        supplies
            .filter { it.attribute("type") == "Battery" && it.attribute("scope") != "Device" }
            .mapNotNull { it.attribute("status") }
    return when {
        batteryStatuses.any { it == "Discharging" } -> false
        batteryStatuses.any { it in LINUX_PLUGGED_BATTERY_STATUSES } -> true
        else -> null
    }
}

private fun File.attribute(name: String): String? =
    runCatching {
        File(this, name).readText().trim()
    }.getOrNull()?.takeIf { it.isNotEmpty() }

private val LINUX_CHARGER_TYPES = setOf("Mains", "USB", "Wireless")
private val LINUX_PLUGGED_BATTERY_STATUSES = setOf("Charging", "Full", "Not charging")
