package com.gardavo.protocol

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.operations.IvAuthenticatedCipher
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val NONCE_BYTES = 12
private const val COUNTER_BYTES = 8
private const val BITS_PER_BYTE = 8
private const val BYTE_MASK = 0xFF

@Serializable
data class SealedFrame(
    /** Per-direction sequence number used to derive the nonce and reject replayed frames. */
    val counter: Long,
    /** Hexadecimal ciphertext followed by its GCM tag, carried in the JSON field `box`. */
    @SerialName("box")
    val ciphertextAndTag: String,
)

/**
 * Each direction has its own AES-GCM key and increasing nonce counter. Construction takes ownership of both
 * supplied keys and clears them after import.
 */
@OptIn(DelicateCryptographyApi::class)
class SessionCipher(
    sendKey: SessionKey,
    receiveKey: SessionKey,
) {
    private val lock = SynchronizedObject()
    private val sealer = gcm(sendKey)
    private val opener = gcm(receiveKey)
    private var lastSealed = 0L
    private var lastOpened = 0L

    fun seal(message: Message): SealedFrame = synchronized(lock) {
        val counter = ++lastSealed
        val box =
            sealer.encryptWithIvBlocking(
                nonceFor(counter),
                encodeMessage(message).encodeToByteArray(),
            )
        SealedFrame(counter, box.toHexString())
    }

    /**
     * Returns null for an invalid, replayed, or out-of-order frame. Only a successfully opened frame advances
     * the receive counter.
     */
    fun open(frame: SealedFrame): Message? = synchronized(lock) {
        val message = if (frame.counter > lastOpened) decryptOrNull(frame) else null
        if (message != null) lastOpened = frame.counter
        message
    }

    private fun decryptOrNull(frame: SealedFrame): Message? = runCatching {
        val plain = opener.decryptWithIvBlocking(nonceFor(frame.counter), frame.ciphertextAndTag.hexToByteArray())
        decodeMessage(plain.decodeToString())
    }.getOrNull()

    override fun toString(): String = "SessionCipher(REDACTED)"

    private fun nonceFor(counter: Long): ByteArray = ByteArray(NONCE_BYTES).also { nonce ->
        for (index in 0..<COUNTER_BYTES) {
            nonce[NONCE_BYTES - 1 - index] = ((counter ushr (index * BITS_PER_BYTE)) and BYTE_MASK.toLong()).toByte()
        }
    }

    private fun gcm(key: SessionKey): IvAuthenticatedCipher {
        val bytes = key.toByteArray()
        try {
            return CryptographyProvider.Default
                .get(AES.GCM)
                .keyDecoder()
                .decodeFromByteArrayBlocking(AES.Key.Format.RAW, bytes)
                .cipher()
        } finally {
            bytes.fill(0)
            key.clear()
        }
    }
}
