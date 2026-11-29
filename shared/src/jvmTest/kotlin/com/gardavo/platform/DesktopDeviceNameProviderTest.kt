package com.gardavo.platform

import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.MAX_DEVICE_NAME_BYTES
import com.gardavo.protocol.isValidDeviceName
import com.gardavo.protocol.normalizeDeviceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopDeviceNameProviderTest {
    @Test
    fun desktopProviderPrefersCleanHostNameThenEnvironmentThenOSFallback() {
        val fromHost =
            DesktopDeviceNameProvider(
                hostLookup = { "thinkpad.local" },
                environment = { null },
                osName = "Linux",
            )
        assertEquals("thinkpad", fromHost.deviceName())

        val fromEnvWhenLocalhost =
            DesktopDeviceNameProvider(
                hostLookup = { "localhost" },
                environment = { if (it == "HOSTNAME") "studio-box.lan" else null },
                osName = "Linux",
            )
        assertEquals("studio-box", fromEnvWhenLocalhost.deviceName())

        val fallbackWhenIPLiteral =
            DesktopDeviceNameProvider(
                hostLookup = { "127.0.1.1" },
                environment = { "::1" },
                osName = "Mac OS X",
            )
        assertEquals("Mac", fallbackWhenIPLiteral.deviceName())
        assertEquals("Windows PC", fallbackDesktopName("Windows 11"))
        assertEquals("Linux computer", fallbackDesktopName("Linux"))
    }

    @Test
    fun normalizeDeviceNameStripsControlCharactersAndTruncatesCleanlyOnCodePointBoundaries() {
        assertEquals("Pixel 8 Pro", normalizeDeviceName("  Pixel\n8\t\tPro  "))
        assertEquals(DEFAULT_DEVICE_NAME, normalizeDeviceName(" \u0000 \n "))

        val truncated = normalizeDeviceName("📱".repeat(13))
        assertTrue(isValidDeviceName(truncated))
        assertEquals(MAX_DEVICE_NAME_BYTES, truncated.encodeToByteArray().size)
        assertEquals("📱".repeat(12), truncated)
    }
}
