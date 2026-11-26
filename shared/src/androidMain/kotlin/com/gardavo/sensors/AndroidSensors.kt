package com.gardavo.sensors

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import com.gardavo.engine.DeviceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

class AndroidSensors(
    context: Context,
) : Sensors {
    private val appContext: Context = context.applicationContext
    private val signals = SensorSignals()

    private val motionEvents: Flow<SensorEvent> =
        callbackFlow {
            val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sensorManager == null || accelerometer == null) {
                awaitClose {}
                return@callbackFlow
            }

            val detector = MotionDetector()

            val listener =
                object : SensorEventListener {
                    override fun onSensorChanged(event: android.hardware.SensorEvent?) {
                        val values = event?.values ?: return
                        if (values.size < 3) return
                        if (detector.moved(values[0], values[1], values[2])) {
                            trySend(SensorEvent.MotionDetected)
                        }
                    }

                    override fun onAccuracyChanged(
                        sensor: Sensor?,
                        accuracy: Int,
                    ) = Unit
                }

            sensorManager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_UI)
            awaitClose {
                sensorManager.unregisterListener(listener)
            }
        }

    override val events: Flow<SensorEvent> = merge(signals.events, motionEvents)

    override suspend fun snapshot(): DeviceSnapshot =
        withContext(Dispatchers.IO) {
            val batteryIntent =
                appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            // Read the charger flag directly. A full battery or one held at a charge limit can report a
            // misleading charge status.
            val onExternalPower =
                batteryIntent
                    ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, PLUGGED_UNKNOWN)
                    ?.takeIf { it != PLUGGED_UNKNOWN }
                    ?.let { plugged -> plugged != 0 }

            val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
            val attachedUsb =
                usbManager
                    ?.deviceList
                    ?.values
                    ?.mapTo(linkedSetOf()) { device ->
                        "${device.vendorId}:${device.productId}:${device.deviceName}"
                    }
                    ?: emptySet()

            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val pluggedHeadphones =
                audioManager
                    ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.filter { it.type in WIRED_HEADPHONE_TYPES }
                    ?.mapTo(linkedSetOf()) { device -> "${device.type}:${device.productName}:${device.address}" }

            DeviceSnapshot(
                onExternalPower = onExternalPower,
                attachedDevices = attachedUsb,
                pluggedHeadphones = pluggedHeadphones,
            )
        }

    override fun reportInput() {
        signals.reportInput()
    }

    private companion object {
        const val PLUGGED_UNKNOWN = -1

        // A 3.5 mm jack, or USB-C earphones, whether analog through an adapter or digital.
        val WIRED_HEADPHONE_TYPES =
            setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET,
            )
    }
}
