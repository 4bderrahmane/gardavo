package com.gardavo.transport

import android.content.Context
import android.net.ConnectivityManager

/** Reads candidate LAN addresses from Android's active network via [ConnectivityManager]. */
class AndroidLanAddressProvider(
    context: Context,
) : LanAddressProvider {
    private val appContext = context.applicationContext

    /** Selects an IPv4 address from the active network and falls back to loopback when unavailable. */
    override fun resolveLanAddress(): String {
        val candidates =
            runCatching {
                val manager =
                    appContext.getSystemService(ConnectivityManager::class.java)
                        ?: return@runCatching emptyList()
                val activeNetwork = manager.activeNetwork ?: return@runCatching emptyList()
                val properties = manager.getLinkProperties(activeNetwork) ?: return@runCatching emptyList()
                val interfaceName = properties.interfaceName ?: "wlan0"
                buildList {
                    for (linkAddress in properties.linkAddresses) {
                        val rawAddress =
                            linkAddress.address
                                ?.hostAddress
                                ?.substringBefore('%')
                                .orEmpty()
                        if (rawAddress.isNotEmpty()) {
                            add(
                                LanAddressCandidate(
                                    interfaceName = interfaceName,
                                    address = rawAddress,
                                    isLoopback = linkAddress.address?.isLoopbackAddress == true,
                                    isUp = true,
                                    isVirtual = false,
                                ),
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        return selectPreferredLanAddress(candidates)
    }
}
