package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopSensorsTest {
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

    @Test
    fun alsaJackReadingRunsWithoutErrorOnThisMachine() {
        // A missing ALSA library or sound card reads as null. A wrong native binding throws.
        readAlsaPluggedHeadphones()
    }

    @Test
    fun headphoneJacksSkipPhantomHdmiAndMicrophoneJacksAndAreUnknownWithoutOne() {
        val laptop =
            listOf(
                JackControl(card = 0, name = "HDMI/DP,pcm=3 Jack", plugged = true),
                JackControl(card = 0, name = "Headphone Mic Jack", plugged = true),
                JackControl(card = 0, name = "Headset Mic Phantom Jack", plugged = true),
                JackControl(card = 0, name = "Internal Mic Phantom Jack", plugged = true),
                JackControl(card = 0, name = "Speaker Phantom Jack", plugged = true),
                JackControl(card = 1, name = "Mic Jack", plugged = true),
            )
        assertEquals(setOf("card 0: Headphone Mic Jack"), pluggedHeadphonesFrom(laptop))

        val unplugged = laptop.map { if (it.name == "Headphone Mic Jack") it.copy(plugged = false) else it }
        assertEquals(emptySet(), pluggedHeadphonesFrom(unplugged))

        val frontAndRear =
            listOf(
                JackControl(card = 0, name = "Front Headphone Jack", plugged = false),
                JackControl(card = 0, name = "Headphone Jack", plugged = true),
                JackControl(card = 2, name = "Headset Jack", plugged = true),
            )
        assertEquals(setOf("card 0: Headphone Jack", "card 2: Headset Jack"), pluggedHeadphonesFrom(frontAndRear))

        assertNull(pluggedHeadphonesFrom(emptyList()))
        assertNull(pluggedHeadphonesFrom(laptop.filterNot { it.name == "Headphone Mic Jack" }))
    }

    @Test
    fun powerSourceFlagsReadAsPluggedOnBatteryOrUnknown() {
        val idle = PowerSourceFlags(powerOnLine = false, charging = false, discharging = false)
        assertNull(externalPowerFrom(emptyList()))
        assertNull(externalPowerFrom(listOf(idle)))
        assertEquals(true, externalPowerFrom(listOf(idle.copy(powerOnLine = true))))
        assertEquals(true, externalPowerFrom(listOf(idle.copy(charging = true))))
        assertEquals(false, externalPowerFrom(listOf(idle.copy(discharging = true))))
    }

    @Test
    fun dischargingBatteryOutweighsOneThatOnlyLooksPluggedIn() {
        val discharging = PowerSourceFlags(powerOnLine = false, charging = false, discharging = true)
        val idleSecondBattery = PowerSourceFlags(powerOnLine = true, charging = false, discharging = false)
        val mouseOnItsCable = PowerSourceFlags(powerOnLine = true, charging = true, discharging = false)
        assertEquals(false, externalPowerFrom(listOf(idleSecondBattery, discharging)))
        assertEquals(false, externalPowerFrom(listOf(discharging, mouseOnItsCable)))
    }

    @Test
    fun batteryDrainingOnAWeakChargerCountsAsPluggedIn() {
        val draining = PowerSourceFlags(powerOnLine = true, charging = false, discharging = true)
        assertEquals(true, externalPowerFrom(listOf(draining)))
    }

    @Test
    fun unreadableReadingsPreserveLastKnownValuesAfterBaselineWhileInitialUsbFailurePropagates() {
        runBlocking {
            var usbShouldFail = true
            var powerShouldFail = false
            var headphonesShouldFail = false
            val baselineDevices = setOf("046d:c52b:receiver", "1050:0407:yubikey")
            val baselineHeadphones = setOf("card 0: Headphone Jack")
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
                    headphonesReader = {
                        if (headphonesShouldFail) error("Sound card busy")
                        baselineHeadphones
                    },
                )

            assertFailsWith<IllegalStateException> {
                sensors.snapshot()
            }

            usbShouldFail = false
            val baseline = sensors.snapshot()
            assertEquals(
                DeviceSnapshot(onExternalPower = true, attachedDevices = baselineDevices, pluggedHeadphones = baselineHeadphones),
                baseline,
            )

            usbShouldFail = true
            powerShouldFail = true
            headphonesShouldFail = true
            val afterTransientReadError = sensors.snapshot()
            assertEquals(baseline, afterTransientReadError)
        }
    }
}
