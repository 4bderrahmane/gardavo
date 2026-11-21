package com.gardavo.transport

import com.gardavo.protocol.DevicePublicKey
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation

data class PairingDetails(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val listenerKey: DevicePublicKey,
    val token: PairingToken,
) {
    init {
        require(host.isNotBlank()) { "Host must not be blank." }
        require(port in 1..MAX_PORT) { "Port must be between 1 and $MAX_PORT." }
    }

    fun toExpectation(): PeerExpectation = PeerExpectation.FirstPairing(listenerKey, token)

    fun toPairingTicket(): String = "${host.trim()}:$port:${listenerKey.encodeToHex()}:${token.encodeToHex()}"

    fun toMaskedTicket(): String = "${host.trim()}:$port:${listenerKey.fingerprint}…:$MASK"

    override fun toString(): String = "PairingDetails(host=$host, port=$port, listenerKey=${listenerKey.fingerprint}, token=REDACTED)"

    companion object {
        const val DEFAULT_HOST: String = "127.0.0.1"

        const val DEFAULT_PORT: Int = 8947

        const val WEBSOCKET_PATH: String = "/gardavo"

        private const val MAX_PORT: Int = 65_535
        private const val TICKET_PARTS: Int = 4
        private const val MASK: String = "••••••••••••••••"
        private const val TICKET_FORM: String = "Pairing ticket must have the form host:port:key:token."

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

        fun parseTicketResult(ticket: String): Result<PairingDetails> = runCatching { parseTicket(ticket) }
    }
}
