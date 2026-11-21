package com.gardavo.sensors

import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SimulatedSensorsTest {
    @Test
    fun snapshotReflectsConfiguredPowerAndDevicesAndReportInputEmitsInputDetected() =
        runTest {
            val sensors = SimulatedSensors()
            assertEquals(DeviceSnapshot(null, emptySet()), sensors.snapshot())

            sensors.setPower(true)
            sensors.setDevices(setOf("usb-keyboard", "usb-dac"))
            assertEquals(
                DeviceSnapshot(onExternalPower = true, attachedDevices = setOf("usb-keyboard", "usb-dac")),
                sensors.snapshot(),
            )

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
