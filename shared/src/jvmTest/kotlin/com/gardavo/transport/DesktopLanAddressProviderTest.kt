package com.gardavo.transport

import kotlin.test.Test
import kotlin.test.assertTrue

/** LAN address selection on the JVM's available interfaces. */
class DesktopLanAddressProviderTest {
    /** The selected local address has a valid IPv4 representation. */
    @Test
    fun desktopLanAddressProviderReturnsValidIpv4Address() {
        val address = DesktopLanAddressProvider().resolveLanAddress()
        val parts = address.split('.')
        assertTrue(parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 })
    }
}
