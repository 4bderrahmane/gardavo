package com.gardavo.transport

/** Interface and address information used to choose a pairing host. */
data class LanAddressCandidate(
    /** System name of the network interface, such as `wlan0` or `eth0`. */
    val interfaceName: String,
    /** Numeric IP address string without a scope suffix. */
    val address: String,
    /** Whether this address belongs to a loopback interface. */
    val isLoopback: Boolean = false,
    /** Whether the owning network interface is currently up. */
    val isUp: Boolean = true,
    /** Includes virtual and point-to-point interfaces. */
    val isVirtual: Boolean = false,
)

/** Resolves the local device's preferred LAN IPv4 address for pairing tickets. */
fun interface LanAddressProvider {
    /** Returns a LAN IPv4 address, falling back to [PairingDetails.DEFAULT_HOST]. */
    fun resolveLanAddress(): String
}

/** Fallback [LanAddressProvider] that always returns [PairingDetails.DEFAULT_HOST]. */
object LoopbackLanAddressProvider : LanAddressProvider {
    /** Returns the loopback host for a pairing confined to one machine. */
    override fun resolveLanAddress(): String = PairingDetails.DEFAULT_HOST
}

/**
 * Prefers usable physical LAN interfaces over virtual or tunnel interfaces and returns [fallback] if none is
 * usable.
 */
fun selectPreferredLanAddress(
    candidates: List<LanAddressCandidate>,
    fallback: String = PairingDetails.DEFAULT_HOST,
): String {
    val usable =
        candidates.filter { candidate ->
            candidate.isUp &&
                !candidate.isLoopback &&
                isUsableIpv4Literal(candidate.address)
        }
    return usable.minByOrNull(::candidatePriority)?.address ?: fallback
}

private fun candidatePriority(candidate: LanAddressCandidate): Int {
    val name = candidate.interfaceName.lowercase()
    val isContainerOrTunnel =
        candidate.isVirtual ||
            VIRTUAL_INTERFACE_PREFIXES.any { prefix -> name.startsWith(prefix) }
    val interfaceScore =
        when {
            isContainerOrTunnel -> 30
            name.startsWith("wl") || name.startsWith("wlan") || name.startsWith("en") || name.startsWith("eth") -> 0
            else -> 10
        }
    val addressScore =
        when {
            candidate.address.startsWith("192.168.") -> 0
            candidate.address.startsWith("10.") -> 1
            isPrivate172Range(candidate.address) -> 2
            else -> 5
        }
    return interfaceScore + addressScore
}

private fun isUsableIpv4Literal(address: String): Boolean {
    val parts = address.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { part -> part.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    // Exclude loopback (127.0.0.0/8), unspecified (0.0.0.0/8), and link-local (169.254.0.0/16).
    if (octets[0] == 0 || octets[0] == 127) return false
    if (octets[0] == 169 && octets[1] == 254) return false
    return true
}

private fun isPrivate172Range(address: String): Boolean {
    val parts = address.split('.')
    if (parts.size != 4) return false
    val first = parts[0].toIntOrNull() ?: return false
    val second = parts[1].toIntOrNull() ?: return false
    return first == 172 && second in 16..31
}

private val VIRTUAL_INTERFACE_PREFIXES =
    listOf(
        "docker",
        "br-",
        "veth",
        "virbr",
        "vboxnet",
        "vmnet",
        "tun",
        "tap",
        "wg",
        "tailscale",
        "lo",
    )
