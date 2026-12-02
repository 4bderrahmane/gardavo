package com.gardavo.transport

import com.gardavo.protocol.hexOrNull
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

    val address: String get() = if (port == defaultPort(tls)) "$scheme://$host" else "$scheme://$host:$port"

    companion object {
        private val ORIGIN = Regex("""(wss?)://([a-z0-9.-]+)(?::([0-9]{1,5}))?/?""")
        private val HOST_LABEL = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

        val DEFAULT = parse("wss://relay.4bderrahmane.com")

        fun parse(address: String): RelayEndpoint {
            val match =
                requireNotNull(ORIGIN.matchEntire(address.trim().lowercase())) {
                    "Enter a relay address such as wss://relay.example.org, with an optional port."
                }
            val (scheme, host, port) = match.destructured
            val tls = scheme == "wss"
            return RelayEndpoint(host, port.toIntOrNull() ?: defaultPort(tls), tls)
        }

        private fun defaultPort(tls: Boolean): Int = if (tls) 443 else 80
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

/** A relay room's tickets. The listener keeps the owner ticket; the code carries only the join ticket derived from it. */
internal class RelayRoomKeys private constructor(
    private val secret: ByteArray,
) {
    val ownerTicket = secret.toHexString()
    val joinTicket =
        CryptographyProvider.Default
            .get(SHA256)
            .hasher()
            .hashBlocking(secret)
            .toHexString()

    constructor() : this(ByteArray(SECRET_BYTES).also { CryptoRand.nextBytes(it) })

    override fun equals(other: Any?): Boolean = other is RelayRoomKeys && ownerTicket == other.ownerTicket

    override fun hashCode(): Int = ownerTicket.hashCode()

    override fun toString(): String = "RelayRoomKeys(REDACTED)"

    companion object {
        private const val SECRET_BYTES = 16

        fun fromOwnerTicket(ownerTicket: String): RelayRoomKeys = RelayRoomKeys(
            requireNotNull(hexOrNull(ownerTicket, SECRET_BYTES)) { "A relay owner ticket is $SECRET_BYTES bytes of hexadecimal." },
        )
    }
}
