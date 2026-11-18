package com.gardavo.transport

import com.gardavo.protocol.DevicePublicKey
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation

/** Listener address, expected identity, and one-time pairing token. */
data class PairingDetails(
    /** Hostname or IP address of the listening device. */
    val host: String,
    /** TCP port of the listening peer. */
    val port: Int = DEFAULT_PORT,
    /** Identity the listening device must prove in the key exchange. */
    val listenerKey: DevicePublicKey,
    /** One-time token the connecting device proves to be admitted. */
    val token: PairingToken,
) {
    init {
        require(host.isNotBlank()) { "Host must not be blank." }
        require(port in 1..MAX_PORT) { "Port must be between 1 and $MAX_PORT." }
    }

    /** What a connector checks and proves when it pairs with these details. */
    fun toExpectation(): PeerExpectation = PeerExpectation.FirstPairing(listenerKey, token)

    /** Formats a `host:port:key:token` ticket for the connecting device. */
    fun toPairingTicket(): String = "${host.trim()}:$port:${listenerKey.encodeToHex()}:${token.encodeToHex()}"

    /** Formats the ticket with the token hidden, for display before the owner reveals it. */
    fun toMaskedTicket(): String = "${host.trim()}:$port:${listenerKey.fingerprint}…:$MASK"

    /** Displays the address and fingerprint while redacting the token. */
    override fun toString(): String = "PairingDetails(host=$host, port=$port, listenerKey=${listenerKey.fingerprint}, token=REDACTED)"

    /** Defaults and ticket parsing for [PairingDetails]. */
    companion object {
        /** Fallback loopback host used when no LAN interface address is available. */
        const val DEFAULT_HOST: String = "127.0.0.1"

        /** Default TCP port used by the listening device. */
        const val DEFAULT_PORT: Int = 8947

        /** WebSocket endpoint path used for the key exchange and the encrypted messages. */
        const val WEBSOCKET_PATH: String = "/gardavo"

        private const val MAX_PORT: Int = 65_535
        private const val TICKET_PARTS: Int = 4
        private const val MASK: String = "••••••••••••••••"
        private const val TICKET_FORM: String = "Pairing ticket must have the form host:port:key:token."

        /** Builds a ticket for the actual bound [port] and the address from [lanAddressProvider]. */
        fun createForLan(
            lanAddressProvider: LanAddressProvider,
            port: Int = DEFAULT_PORT,
            listenerKey: DevicePublicKey,
            token: PairingToken,
        ): PairingDetails =
            PairingDetails(
                host = lanAddressProvider.resolveLanAddress().trim(),
                port = port,
                listenerKey = listenerKey,
                token = token,
            )

        /** Parses a `host:port:key:token` ticket produced by [toPairingTicket]. */
        fun parseTicket(ticket: String): PairingDetails {
            val trimmed = ticket.trim()
            require(trimmed.isNotEmpty()) { "Pairing ticket must not be blank." }
            val parts = trimmed.split(':')
            require(parts.size >= TICKET_PARTS) { TICKET_FORM }
            val (portText, keyText, tokenText) = parts.takeLast(TICKET_PARTS - 1)
            val host = parts.dropLast(TICKET_PARTS - 1).joinToString(":")
            val port = requireNotNull(portText.toIntOrNull()) { "Pairing ticket port must be an integer." }
            val listenerKey =
                runCatching { DevicePublicKey.fromHex(keyText.lowercase()) }
                    .getOrElse { throw IllegalArgumentException("Pairing ticket key is not a device public key.") }
            val token =
                runCatching { PairingToken.fromHex(tokenText.lowercase()) }
                    .getOrElse { throw IllegalArgumentException("Pairing ticket token is not valid.") }
            return PairingDetails(host = host, port = port, listenerKey = listenerKey, token = token)
        }

        /** Parses [ticket] into [PairingDetails], returning a failure with a descriptive error if invalid. */
        fun parseTicketResult(ticket: String): Result<PairingDetails> = runCatching { parseTicket(ticket) }
    }
}
