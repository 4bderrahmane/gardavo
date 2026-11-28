package com.gardavo.platform

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.gardavo.protocol.normalizeDeviceName

class AndroidDeviceNameProvider(
    context: Context,
) : DeviceNameProvider {
    private val appContext = context.applicationContext

    override fun deviceName(): String {
        val configured =
            runCatching {
                Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)
            }.getOrNull()?.takeIf { it.isNotBlank() }
        val raw = configured ?: buildModelName(Build.MANUFACTURER, Build.MODEL)
        return normalizeDeviceName(raw, fallback = "Android device")
    }

    private fun buildModelName(
        manufacturer: String?,
        model: String?,
    ): String {
        val cleanModel = model?.trim().orEmpty()
        val cleanManufacturer = manufacturer?.trim().orEmpty()
        return when {
            cleanModel.isEmpty() -> cleanManufacturer
            cleanManufacturer.isEmpty() || cleanModel.startsWith(cleanManufacturer, ignoreCase = true) -> cleanModel
            else -> "${cleanManufacturer.replaceFirstChar { it.uppercase() }} $cleanModel"
        }
    }
}
