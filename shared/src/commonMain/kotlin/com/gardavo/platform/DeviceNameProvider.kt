package com.gardavo.platform

import com.gardavo.protocol.DEFAULT_DEVICE_NAME

fun interface DeviceNameProvider {
    fun deviceName(): String
}

object DefaultDeviceNameProvider : DeviceNameProvider {
    override fun deviceName(): String = DEFAULT_DEVICE_NAME
}
