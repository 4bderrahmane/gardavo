package com.gardavo.platform

import com.gardavo.protocol.normalizeDeviceName
import java.net.InetAddress

class DesktopDeviceNameProvider(
    private val hostLookup: () -> String? = { runCatching { InetAddress.getLocalHost().hostName }.getOrNull() },
    private val environment: (String) -> String? = System::getenv,
    private val osName: String = System.getProperty("os.name").orEmpty(),
) : DeviceNameProvider {
    override fun deviceName(): String {
        val candidate =
            sequenceOf(
                hostLookup(),
                environment("HOSTNAME"),
                environment("COMPUTERNAME"),
            ).mapNotNull(::cleanHostName)
                .firstOrNull()
        return normalizeDeviceName(candidate.orEmpty(), fallback = fallbackDesktopName(osName))
    }
}

internal fun cleanHostName(raw: String?): String? {
    val trimmed = raw?.trim()?.removeSuffix(".")?.takeIf { it.isNotEmpty() } ?: return null
    val withoutLocalDomain =
        trimmed
            .removeSuffix(".local")
            .removeSuffix(".localdomain")
            .removeSuffix(".lan")
            .trim()
    if (withoutLocalDomain.isEmpty()) return null
    val lower = withoutLocalDomain.lowercase()
    if (lower == "localhost" || lower == "localhost.localdomain" || looksLikeIpLiteral(withoutLocalDomain)) {
        return null
    }
    return withoutLocalDomain
}

private fun looksLikeIpLiteral(value: String): Boolean =
    ':' in value || value.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 } }

internal fun fallbackDesktopName(osName: String): String {
    val os = osName.lowercase()
    return when {
        "mac" in os -> "Mac"
        "win" in os -> "Windows PC"
        "linux" in os -> "Linux computer"
        else -> "Computer"
    }
}
