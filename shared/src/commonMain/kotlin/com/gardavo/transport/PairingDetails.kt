package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.protocol.DevicePublicKey
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation

/**
 * What a pairing code carries: where the device that shows it listens, its identity key, the one-time token,
 * and its role for this session. The device that reads the code connects and takes the other role.
 */
data class PairingDetails(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val listenerKey: DevicePublicKey,
    val token: PairingToken,
    val listenerRole: Role,
) {
    init {
        require(host.isNotBlank()) { "The pairing code has no address." }
        require(port in 1..MAX_PORT) { "The pairing code's port must be between 1 and $MAX_PORT." }
    }

    /** The role the device that reads the code takes. */
    val connectorRole: Role
        get() = listenerRole.opposite

    fun toExpectation(): PeerExpectation = PeerExpectation.FirstPairing(listenerKey, token)

    /**
     * The text form, also drawn as the QR code. It is upper case so that every character fits the QR
     * alphanumeric mode, which keeps the symbol small.
     */
    fun toPairingCode(): String =
        listOf(CODE_PREFIX, CODE_VERSION, listenerRole.codeLetter(), host.trim(), port, listenerKey.encodeToHex(), token.encodeToHex())
            .joinToString(":")
            .uppercase()

    fun toMaskedCode(): String =
        listOf(CODE_PREFIX, CODE_VERSION, listenerRole.codeLetter(), host.trim(), port, "${listenerKey.fingerprint}…", MASK)
            .joinToString(":")
            .uppercase()

    override fun toString(): String =
        "PairingDetails(host=$host, port=$port, listenerKey=${listenerKey.fingerprint}, token=REDACTED, " +
            "listenerRole=$listenerRole)"

    companion object {
        const val DEFAULT_HOST: String = "127.0.0.1"

        const val DEFAULT_PORT: Int = 8947

        const val WEBSOCKET_PATH: String = "/gardavo"

        private const val CODE_PREFIX: String = "GARDAVO"
        private const val CODE_VERSION: String = "1"
        private const val CODE_FIELDS_AROUND_HOST: Int = 6
        private const val MAX_PORT: Int = 65_535
        private const val MASK: String = "••••••••••••••••"

        fun createForLan(
            lanAddressProvider: LanAddressProvider,
            port: Int = DEFAULT_PORT,
            listenerKey: DevicePublicKey,
            token: PairingToken,
            listenerRole: Role,
        ): PairingDetails =
            PairingDetails(
                host = lanAddressProvider.resolveLanAddress().trim(),
                port = port,
                listenerKey = listenerKey,
                token = token,
                listenerRole = listenerRole,
            )

        /**
         * Reads `GARDAVO:1:role:host:port:key:token` in any letter case. The role is `G` for a guarded device
         * and `W` for a watcher. The host may itself contain colons.
         */
        fun parseCode(code: String): PairingDetails {
            val parts = code.trim().split(':')
            require(parts.size > CODE_FIELDS_AROUND_HOST && parts[0].equals(CODE_PREFIX, ignoreCase = true)) {
                "This is not a Gardavo pairing code."
            }
            require(parts[1] == CODE_VERSION) { "This pairing code comes from a different version of Gardavo." }
            val listenerRole =
                requireNotNull(Role.entries.firstOrNull { it.codeLetter().equals(parts[2], ignoreCase = true) }) {
                    "The pairing code names an unknown role."
                }
            // Host names and IPv6 hexadecimal ignore case; the code carries them in upper case.
            val host = parts.subList(3, parts.size - 3).joinToString(":").lowercase()
            val (portText, keyText, tokenText) = parts.takeLast(3)
            val port = requireNotNull(portText.toIntOrNull()) { "The pairing code's port is not a number." }
            val listenerKey =
                runCatching { DevicePublicKey.fromHex(keyText.lowercase()) }
                    .getOrElse { throw IllegalArgumentException("The pairing code's key is not a device key.") }
            val token =
                runCatching { PairingToken.fromHex(tokenText.lowercase()) }
                    .getOrElse { throw IllegalArgumentException("The pairing code's token is not valid.") }
            return PairingDetails(host = host, port = port, listenerKey = listenerKey, token = token, listenerRole = listenerRole)
        }

        fun parseCodeResult(code: String): Result<PairingDetails> = runCatching { parseCode(code) }

        private fun Role.codeLetter(): String =
            when (this) {
                Role.GUARDED -> "G"
                Role.WATCHER -> "W"
            }
    }
}
