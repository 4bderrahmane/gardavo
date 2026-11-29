package com.gardavo.transport

import android.content.Context
import android.net.ConnectivityManager

class AndroidLanAddressProvider(
    context: Context,
) : LanAddressProvider {
    private val appContext: Context = context.applicationContext

    override fun resolveLanAddress(): String {
        val candidates = runCatching { activeNetworkCandidates() }.getOrDefault(emptyList())
        return selectPreferredLanAddress(candidates)
    }

    private fun activeNetworkCandidates(): List<LanAddressCandidate> {
        val manager = appContext.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val activeNetwork = manager.activeNetwork ?: return emptyList()
        val properties = manager.getLinkProperties(activeNetwork) ?: return emptyList()
        val interfaceName = properties.interfaceName ?: "wlan0"
        return buildList {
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
    }
}
