package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Desktop sensor snapshots and input reporting on the JVM. */
class DesktopSensorsTest {
    /** Checks a desktop snapshot and an input event without requiring a physical action. */
    @Test
    fun desktopSensorsCapturesSnapshotAndReportsInput() {
        runBlocking {
            val sensors = DesktopSensors()
            val snapshot = sensors.snapshot()
            assertNotNull(snapshot.attachedDevices)

            var received: SensorEvent? = null
            val job =
                launch {
                    received = withTimeout(2_000L) { sensors.events.first() }
                }
            while (!job.isCompleted) {
                sensors.reportInput()
                kotlinx.coroutines.delay(10L)
            }
            assertEquals(SensorEvent.InputDetected, received)
        }
    }

    /** A full battery on mains power must read as plugged in, so that unplugging is a change. */
    @Test
    fun linuxChargerStateComesFromTheMainsSupplyAndNotFromWhetherTheBatteryIsCharging() {
        val dir = createTempDirectory("power_supply").toFile()
        try {
            val mains = supply(dir, "AC", "type" to "Mains", "online" to "1")
            val battery = supply(dir, "BAT0", "type" to "Battery", "status" to "Full")
            supply(dir, "ucsi-source-psy-USBC000:001", "type" to "USB", "online" to "0")
            supply(dir, "hidpp_battery_0", "type" to "Battery", "scope" to "Device", "status" to "Discharging")
            assertEquals(true, readLinuxExternalPower(dir))

            File(mains, "online").writeText("0\n")
            File(battery, "status").writeText("Discharging\n")
            assertEquals(false, readLinuxExternalPower(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Machines without a mains entry fall back to the battery, and nothing readable is unknown. */
    @Test
    fun linuxChargerStateFallsBackToTheSystemBatteryAndIsUnknownWithoutUsableEntries() {
        val dir = createTempDirectory("power_supply").toFile()
        try {
            assertNull(readLinuxExternalPower(File(dir, "missing")))
            assertNull(readLinuxExternalPower(dir))

            val battery = supply(dir, "BAT0", "type" to "Battery", "status" to "Not charging")
            assertEquals(true, readLinuxExternalPower(dir))
            File(battery, "status").writeText("Discharging\n")
            assertEquals(false, readLinuxExternalPower(dir))
            File(battery, "status").writeText("Unknown\n")
            assertNull(readLinuxExternalPower(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Exercises the battery flags used when Linux charger entries are unavailable. */
    @Test
    fun powerSourceFlagsReadAsPluggedOnBatteryOrUnknown() {
        val idle = PowerSourceFlags(powerOnLine = false, charging = false, discharging = false)
        assertNull(externalPowerFrom(emptyList()))
        assertNull(externalPowerFrom(listOf(idle)))
        assertEquals(true, externalPowerFrom(listOf(idle.copy(powerOnLine = true))))
        assertEquals(true, externalPowerFrom(listOf(idle.copy(charging = true))))
        assertEquals(false, externalPowerFrom(listOf(idle.copy(discharging = true))))
    }

    private fun supply(
        dir: File,
        name: String,
        vararg attributes: Pair<String, String>,
    ): File {
        val supply = File(dir, name).apply { mkdirs() }
        for ((attribute, value) in attributes) {
            File(supply, attribute).writeText(value + "\n")
        }
        return supply
    }

    /** An initial USB read failure and a transient failure after a valid reading have different outcomes. */
    @Test
    fun unreadableUsbListPreservesLastKnownReadingAfterBaselineWhileInitialFailurePropagates() {
        runBlocking {
            var usbShouldFail = true
            var powerShouldFail = false
            val baselineDevices = setOf("046d:c52b:receiver", "1050:0407:yubikey")
            val sensors =
                DesktopSensors(
                    powerReader = {
                        if (powerShouldFail) error("Power bus unavailable")
                        true
                    },
                    usbReader = {
                        if (usbShouldFail) error("USB bus unavailable")
                        baselineDevices
                    },
                )

            assertFailsWith<IllegalStateException> {
                sensors.snapshot()
            }

            usbShouldFail = false
            val baseline = sensors.snapshot()
            assertEquals(
                DeviceSnapshot(onExternalPower = true, attachedDevices = baselineDevices),
                baseline,
            )

            usbShouldFail = true
            powerShouldFail = true
            val afterTransientReadError = sensors.snapshot()
            assertEquals(baseline, afterTransientReadError)
        }
    }
}
