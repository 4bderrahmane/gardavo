package com.gardavo.protocol

import com.gardavo.engine.Role
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.operations.Hasher

/** The hashes each side signs. Every field has a fixed length, so concatenating them is unambiguous. */
internal object HandshakeTranscript {
    private const val RESPONSE_STAGE: Byte = 0x02
    private const val FINISH_STAGE: Byte = 0x03

    private val sha256: Hasher = CryptographyProvider.Default.get(SHA256).hasher()

    /** The listener signs both ephemeral keys, its identity, its role, and its name. */
    fun response(
        connectorKey: ByteArray,
        listenerKey: ByteArray,
        listener: DevicePublicKey,
        listenerRole: Role,
        listenerName: String,
    ): ByteArray =
        hash(
            HANDSHAKE_DOMAIN.encodeToByteArray(),
            byteArrayOf(RESPONSE_STAGE, HANDSHAKE_VERSION.toByte()),
            connectorKey,
            listenerKey,
            listener.toByteArray(),
            byteArrayOf(listenerRole.wireTag),
            nameDigest(listenerName),
        )

    /** Adds the connector's identity, role, and name. The connector signs this hash and both peers derive keys from it. */
    fun finish(
        connectorKey: ByteArray,
        listenerKey: ByteArray,
        listener: DevicePublicKey,
        listenerRole: Role,
        listenerName: String,
        connector: DevicePublicKey,
        connectorRole: Role,
        connectorName: String,
    ): ByteArray =
        hash(
            HANDSHAKE_DOMAIN.encodeToByteArray(),
            byteArrayOf(FINISH_STAGE, HANDSHAKE_VERSION.toByte()),
            connectorKey,
            listenerKey,
            listener.toByteArray(),
            byteArrayOf(listenerRole.wireTag),
            nameDigest(listenerName),
            connector.toByteArray(),
            byteArrayOf(connectorRole.wireTag),
            nameDigest(connectorName),
        )

    private fun nameDigest(name: String): ByteArray = sha256.hashBlocking(name.encodeToByteArray())

    private fun hash(vararg parts: ByteArray): ByteArray = sha256.hashBlocking(parts.fold(ByteArray(0)) { all, part -> all + part })

    private val Role.wireTag: Byte
        get() =
            when (this) {
                Role.GUARDED -> 0x01
                Role.WATCHER -> 0x02
            }
}
