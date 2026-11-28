package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.protocol.DEFAULT_DEVICE_NAME
import com.gardavo.protocol.DevicePublicKey
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.decodeDeviceNameHexOrNull
import com.gardavo.protocol.encodeDeviceNameHex
import com.gardavo.protocol.isValidDeviceName

/**
 * What a pairing code carries: the LAN or relay address, the showing device's name and identity key, the
 * one-time token, and its role for this session. The device that reads the code connects and takes the other role.
 */
data class PairingDetails(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val listenerKey: DevicePublicKey,
    val token: PairingToken,
    val listenerRole: Role,
    val relay: RelayRoute? = null,
    val listenerName: String = DEFAULT_DEVICE_NAME,
) {
    val relayEndpoint: RelayEndpoint? = relay?.let { RelayEndpoint(host, port, it.tls) }

    init {
        require(host.isNotBlank()) { "The pairing code has no address." }
        require(port in 1..MAX_PORT) { "The pairing code's port must be between 1 and $MAX_PORT." }
        require(isValidDeviceName(listenerName)) { "The pairing code's device name is not valid." }
    }

    /** The role the device that reads the code takes. */
    val connectorRole: Role
        get() = listenerRole.opposite

    fun toExpectation(): PeerExpectation = PeerExpectation.FirstPairing(listenerKey, token)

    /**
     * The text form, also drawn as the QR code. It is upper case so that every character fits the QR
     * alphanumeric mode, which keeps the symbol small.
     */
    fun toPairingCode(): String = formatCode(masked = false)

    fun toMaskedCode(): String = formatCode(masked = true)

    private fun formatCode(masked: Boolean): String =
        buildList {
            add(CODE_PREFIX)
            add(if (relay == null) CODE_VERSION else RELAY_VERSION)
            add(listenerRole.codeLetter())
            relayEndpoint?.let { add(it.scheme) }
            add(host.trim())
            add(port.toString())
            relay?.let { add(if (masked) MASK else it.joinTicket) }
            add(encodeDeviceNameHex(listenerName))
            add(if (masked) "${listenerKey.fingerprint}…" else listenerKey.encodeToHex())
            add(if (masked) MASK else token.encodeToHex())
        }.joinToString(":").uppercase()

    override fun toString(): String =
        "PairingDetails(host=$host, port=$port, listenerName=$listenerName, listenerKey=${listenerKey.fingerprint}, " +
            "token=REDACTED, listenerRole=$listenerRole)"

    companion object {
        const val DEFAULT_HOST: String = "127.0.0.1"

        const val DEFAULT_PORT: Int = 8947

        const val WEBSOCKET_PATH: String = "/gardavo"

        private const val CODE_PREFIX: String = "GARDAVO"
        private const val CODE_VERSION: String = "1"
        private const val RELAY_VERSION = "2"
        private const val RELAY_FIELDS = 10
        private const val CODE_FIELDS_AROUND_HOST: Int = 7
        private const val MAX_PORT: Int = 65_535
        private const val MASK: String = "••••••••••••••••"

        fun createForLan(
            lanAddressProvider: LanAddressProvider,
            port: Int = DEFAULT_PORT,
            listenerKey: DevicePublicKey,
            token: PairingToken,
            listenerRole: Role,
            listenerName: String = DEFAULT_DEVICE_NAME,
        ): PairingDetails =
            PairingDetails(
                host = lanAddressProvider.resolveLanAddress().trim(),
                port = port,
                listenerKey = listenerKey,
                token = token,
                listenerRole = listenerRole,
                listenerName = listenerName,
            )

        /**
         * Reads a version 1 LAN code or a version 2 relay code in any letter case. A LAN host may contain colons.
         */
        fun parseCode(code: String): PairingDetails {
            val parts = code.trim().split(':')
            require(parts.size > CODE_FIELDS_AROUND_HOST && parts[0].equals(CODE_PREFIX, ignoreCase = true)) {
                "This is not a Gardavo pairing code."
            }
            val viaRelay = parts[1] == RELAY_VERSION
            require(parts[1] == CODE_VERSION || viaRelay) { "This pairing code comes from a different version of Gardavo." }
            val listenerRole =
                requireNotNull(Role.entries.firstOrNull { it.codeLetter().equals(parts[2], ignoreCase = true) }) {
                    "The pairing code names an unknown role."
                }
            // Host names and IPv6 hexadecimal ignore case; the code carries them in upper case.
            val relay =
                if (viaRelay) {
                    require(parts.size == RELAY_FIELDS) { "The relay pairing code is incomplete." }
                    val scheme = parts[3].lowercase()
                    require(scheme == "ws" || scheme == "wss") { "Unknown relay address scheme." }
                    RelayRoute(tls = scheme == "wss", joinTicket = parts[6].lowercase())
                } else {
                    null
                }
            val host = if (viaRelay) parts[4].lowercase() else parts.subList(3, parts.size - 4).joinToString(":").lowercase()
            val portText = if (viaRelay) parts[5] else parts[parts.size - 4]
            val (nameText, keyText, tokenText) = parts.takeLast(3)
            val port = requireNotNull(portText.toIntOrNull()) { "The pairing code's port is not a number." }
            val listenerName =
                requireNotNull(decodeDeviceNameHexOrNull(nameText)) {
                    "The pairing code's device name is not valid."
                }
            val listenerKey =
                runCatching { DevicePublicKey.fromHex(keyText.lowercase()) }
                    .getOrElse { throw IllegalArgumentException("The pairing code's key is not a device key.") }
            val token =
                runCatching { PairingToken.fromHex(tokenText.lowercase()) }
                    .getOrElse { throw IllegalArgumentException("The pairing code's token is not valid.") }
            return PairingDetails(
                host = host,
                port = port,
                listenerKey = listenerKey,
                token = token,
                listenerRole = listenerRole,
                relay = relay,
                listenerName = listenerName,
            )
        }

        fun parseCodeResult(code: String): Result<PairingDetails> = runCatching { parseCode(code) }

        private fun Role.codeLetter(): String =
            when (this) {
                Role.GUARDED -> "G"
                Role.WATCHER -> "W"
            }
    }
}
