package com.gardavo.transport

import kotlin.test.Test
import kotlin.test.assertTrue

class DesktopLanAddressProviderTest {
    @Test
    fun desktopLanAddressProviderReturnsValidIpv4Address() {
        val address = DesktopLanAddressProvider().resolveLanAddress()
        val parts = address.split('.')
        assertTrue(parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 })
    }
}
