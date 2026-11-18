package com.gardavo.protocol

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the identity with an Android Keystore key. The no-backup directory keeps a restored backup from
 * cloning the identity onto another device.
 */
class AndroidIdentityStore(
    context: Context,
) : IdentityStore {
    private val file = File(context.applicationContext.noBackupFilesDir, FILE_NAME)

    /** Returns the saved identity, or `null` when it is missing or can no longer be decrypted. */
    @Synchronized
    override fun read(): ByteArray? =
        runCatching {
            val stored = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(TAG_BITS, stored, 0, NONCE_BYTES))
            cipher.doFinal(stored, NONCE_BYTES, stored.size - NONCE_BYTES)
        }.getOrNull()

    /** Encrypts [encodedIdentity] and replaces the saved file with the result. */
    @Synchronized
    override fun write(encodedIdentity: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val sealed = cipher.iv + cipher.doFinal(encodedIdentity)
        val temporary = File(file.parentFile, "$FILE_NAME.tmp")
        try {
            temporary.writeBytes(sealed)
            check(temporary.renameTo(file)) { "The identity file could not be replaced." }
        } finally {
            temporary.delete()
        }
    }

    /** Deletes the identity file and the Keystore key that encrypted it. */
    @Synchronized
    override fun clear() {
        file.delete()
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun wrappingKey(): SecretKey {
        (keyStore().getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec
                .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val FILE_NAME = "identity.bin"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "gardavo-identity"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val NONCE_BYTES = 12
    }
}
