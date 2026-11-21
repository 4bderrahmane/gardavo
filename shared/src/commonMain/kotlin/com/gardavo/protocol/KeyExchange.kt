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

internal const val DERIVED_KEY_BYTES: Int = 32

internal class EphemeralKey private constructor(
    private val privateKey: ECDH.PrivateKey,
    val publicBytes: ByteArray,
) {
    /**
     * Returns the shared secret, or null if the provider rejects the peer's key during decoding or agreement.
     */
    fun agree(peerPublicBytes: ByteArray): ByteArray? {
        if (!isCompressedPoint(peerPublicBytes)) return null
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
        fun generate(): EphemeralKey {
            val keyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKeyBlocking()
            val publicBytes = keyPair.publicKey.encodeToByteArrayBlocking(EC.PublicKey.Format.RAW.Compressed)
            return EphemeralKey(keyPair.privateKey, publicBytes)
        }
    }
}

/** Directional traffic keys and the codes each side sends to prove it derived them. */
internal class ExchangeKeys private constructor(
    val connectorToListener: ByteArray,
    val listenerToConnector: ByteArray,
    val connectorConfirmation: ByteArray,
    val listenerConfirmation: ByteArray,
) {
    companion object {
        private const val CONNECTOR_KEY_LABEL = "connector-to-listener"
        private const val LISTENER_KEY_LABEL = "listener-to-connector"
        private const val CONFIRMATION_KEY_LABEL = "confirmation"
        private const val CONNECTOR_LABEL = "connector"
        private const val LISTENER_LABEL = "listener"
        private val HKDF_SALT: ByteArray = HANDSHAKE_DOMAIN.encodeToByteArray()

        /** Clears [sharedSecret] once the keys are derived. */
        fun derive(
            sharedSecret: ByteArray,
            transcript: ByteArray,
        ): ExchangeKeys =
            try {
                val confirmationKey = deriveKey(sharedSecret, CONFIRMATION_KEY_LABEL, transcript)
                try {
                    ExchangeKeys(
                        connectorToListener = deriveKey(sharedSecret, CONNECTOR_KEY_LABEL, transcript),
                        listenerToConnector = deriveKey(sharedSecret, LISTENER_KEY_LABEL, transcript),
                        connectorConfirmation = confirmationCode(confirmationKey, CONNECTOR_LABEL, transcript),
                        listenerConfirmation = confirmationCode(confirmationKey, LISTENER_LABEL, transcript),
                    )
                } finally {
                    confirmationKey.fill(0)
                }
            } finally {
                sharedSecret.fill(0)
            }

        /** HKDF uses [label] to separate key purposes and [transcript] to bind the key to this exchange. */
        private fun deriveKey(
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
    }
}

internal fun confirmationCode(
    key: ByteArray,
    label: String,
    transcript: ByteArray,
): ByteArray = HmacSHA256(key).doFinal(label.encodeToByteArray() + transcript)
