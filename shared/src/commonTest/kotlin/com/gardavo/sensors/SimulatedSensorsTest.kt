package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class SimulatedSensorsTest {
    @Test
    fun snapshotReflectsConfiguredPowerDevicesAndHeadphonesAndReportInputEmitsInputDetected() =
        runTest {
            val sensors = SimulatedSensors()
            assertEquals(DeviceSnapshot(null, emptySet()), sensors.snapshot())

            sensors.setPower(true)
            sensors.setDevices(setOf("usb-keyboard", "usb-dac"))
            sensors.setHeadphones(setOf("earphones"))
            assertEquals(
                DeviceSnapshot(
                    onExternalPower = true,
                    attachedDevices = setOf("usb-keyboard", "usb-dac"),
                    pluggedHeadphones = setOf("earphones"),
                ),
                sensors.snapshot(),
            )
            sensors.setHeadphones(null)
            assertNull(sensors.snapshot().pluggedHeadphones)

            var received: SensorEvent? = null
            val collector =
                backgroundScope.launch {
                    received = sensors.events.first()
                }
            runCurrent()
            sensors.reportInput()
            runCurrent()
            assertEquals(SensorEvent.InputDetected, received)
            collector.cancel()
        }
}
