package com.gardavo.transport

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

/** Desktop [LanAddressProvider] that inspects local JVM network interfaces for a reachable LAN IPv4 address. */
class DesktopLanAddressProvider : LanAddressProvider {
    /** Selects an IPv4 address from the available JVM interfaces, with loopback as the fallback. */
    override fun resolveLanAddress(): String {
        val candidates =
            runCatching {
                val interfaces =
                    NetworkInterface
                        .getNetworkInterfaces()
                        ?.let { Collections.list(it) }
                        .orEmpty()
                buildList {
                    for (networkInterface in interfaces) {
                        val isUp = runCatching { networkInterface.isUp }.getOrDefault(false)
                        val isLoopback = runCatching { networkInterface.isLoopback }.getOrDefault(false)
                        val isVirtual =
                            runCatching {
                                networkInterface.isVirtual || networkInterface.isPointToPoint
                            }.getOrDefault(false)
                        val addresses = Collections.list(networkInterface.inetAddresses)
                        for (inetAddress in addresses) {
                            if (inetAddress is Inet4Address) {
                                add(
                                    LanAddressCandidate(
                                        interfaceName = networkInterface.name.orEmpty(),
                                        address = inetAddress.hostAddress.orEmpty(),
                                        isLoopback = isLoopback || inetAddress.isLoopbackAddress,
                                        isUp = isUp,
                                        isVirtual = isVirtual,
                                    ),
                                )
                            }
                        }
                    }
                }
            }.getOrDefault(emptyList())
        return selectPreferredLanAddress(candidates)
    }
}
