package com.gardavo.transport

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import org.kotlincrypto.random.CryptoRand

data class RelayEndpoint(
    val host: String,
    val port: Int,
    val tls: Boolean,
) {
    init {
        require(host.length <= 253 && host.split('.').all(HOST_LABEL::matches)) { "Enter a relay hostname or IPv4 address." }
        require(port in 1..65535) { "The relay port must be between 1 and 65535." }
        require(tls || host == PairingDetails.DEFAULT_HOST) { "Use wss:// for a remote relay." }
    }

    internal val scheme: String get() = if (tls) "wss" else "ws"

    companion object {
        private val ORIGIN = Regex("""(wss?)://([a-z0-9.-]+)(?::([0-9]{1,5}))?/?""")
        private val HOST_LABEL = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

        fun parse(address: String): RelayEndpoint {
            val match =
                requireNotNull(ORIGIN.matchEntire(address.trim().lowercase())) {
                    "Enter a relay address such as wss://relay.example.org, with an optional port."
                }
            val (scheme, host, port) = match.destructured
            val tls = scheme == "wss"
            return RelayEndpoint(host, port.toIntOrNull() ?: if (tls) 443 else 80, tls)
        }
    }
}

data class RelayRoute(
    val tls: Boolean,
    val joinTicket: String,
) {
    init {
        require(JOIN_TICKET.matches(joinTicket)) { "The relay invitation is invalid." }
    }

    override fun toString(): String = "RelayRoute(tls=$tls, joinTicket=REDACTED)"

    companion object {
        private val JOIN_TICKET = Regex("[0-9a-f]{64}")
    }
}

internal class RelayRoomKeys {
    private val secret = ByteArray(16).also { CryptoRand.Default.nextBytes(it) }
    val ownerTicket = secret.toHexString()
    val joinTicket =
        CryptographyProvider.Default
            .get(SHA256)
            .hasher()
            .hashBlocking(secret)
            .toHexString()
}
