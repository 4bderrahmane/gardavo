package com.gardavo.protocol

import dev.whyoleg.cryptography.BinarySize.Companion.bytes
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.HKDF
import dev.whyoleg.cryptography.algorithms.SHA256
import org.kotlincrypto.macs.hmac.sha2.HmacSHA256

private val ecdh: ECDH by lazy { CryptographyProvider.Default.get(ECDH) }
private val hkdf: HKDF by lazy { CryptographyProvider.Default.get(HKDF) }
private val sha256 by lazy { CryptographyProvider.Default.get(SHA256).hasher() }

/** Length of a compressed P-256 point on the wire. */
internal const val EXCHANGE_KEY_BYTES: Int = 33

/** Byte length shared by derived keys, confirmation codes, and pairing proofs. */
internal const val DERIVED_KEY_BYTES: Int = 32

private const val EVEN_POINT_PREFIX: Byte = 2
private const val ODD_POINT_PREFIX: Byte = 3
private val HKDF_SALT: ByteArray = "gardavo-handshake-v1".encodeToByteArray()

/** Ephemeral key pair for a single connection. */
internal class EphemeralKey private constructor(
    private val privateKey: ECDH.PrivateKey,
    /** Public half in its wire form. */
    val publicBytes: ByteArray,
) {
    /**
     * Returns the shared secret, or null if the provider rejects the peer's key during decoding or agreement.
     */
    fun agree(peerPublicBytes: ByteArray): ByteArray? {
        if (!isWellFormedExchangeKey(peerPublicBytes)) return null
        return runCatching {
            val peerKey =
                ecdh
                    .publicKeyDecoder(EC.Curve.P256)
                    .decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed, peerPublicBytes)
            privateKey.sharedSecretGenerator().generateSharedSecretToByteArrayBlocking(peerKey)
        }.getOrNull()
    }

    override fun toString(): String = "EphemeralKey(REDACTED)"

    companion object {
        /** Creates a fresh key pair from the platform's secure random source. */
        fun generate(): EphemeralKey {
            val keyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
            val publicBytes = keyPair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed)
            return EphemeralKey(keyPair.privateKey, publicBytes)
        }
    }
}

/** Checks the length and sign byte of a key-exchange public key before the platform sees it. */
internal fun isWellFormedExchangeKey(bytes: ByteArray): Boolean =
    bytes.size == EXCHANGE_KEY_BYTES && (bytes[0] == EVEN_POINT_PREFIX || bytes[0] == ODD_POINT_PREFIX)

/** Hashes the concatenation of [parts] with SHA-256. */
internal fun transcriptHash(vararg parts: ByteArray): ByteArray = sha256.hashBlocking(parts.fold(ByteArray(0)) { all, part -> all + part })

/** HKDF uses [label] to separate key purposes and [transcript] to bind the key to this exchange. */
internal fun deriveKey(
    sharedSecret: ByteArray,
    label: String,
    transcript: ByteArray,
): ByteArray =
    hkdf
        .secretDerivation(
            digest = SHA256,
            outputSize = DERIVED_KEY_BYTES.bytes,
            salt = HKDF_SALT,
            info = label.encodeToByteArray() + transcript,
        ).deriveSecretToByteArrayBlocking(sharedSecret)

/** Computes HMAC-SHA256 of [label] followed by [transcript] under [key]. */
internal fun confirmationCode(
    key: ByteArray,
    label: String,
    transcript: ByteArray,
): ByteArray = HmacSHA256(key).doFinal(label.encodeToByteArray() + transcript)

/** Decodes lowercase or uppercase hexadecimal of exactly [sizeBytes] bytes, or returns `null`. */
@OptIn(ExperimentalStdlibApi::class)
internal fun hexOrNull(
    hex: String,
    sizeBytes: Int,
): ByteArray? = if (hex.length != sizeBytes * 2) null else runCatching { hex.hexToByteArray() }.getOrNull()
