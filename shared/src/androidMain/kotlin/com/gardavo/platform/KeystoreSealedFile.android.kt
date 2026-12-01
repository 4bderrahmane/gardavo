package com.gardavo.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A file in the app's no-backup directory, sealed with AES-GCM under the Android Keystore key [keyAlias]. The
 * no-backup directory keeps a restored backup from copying it onto another device.
 */
internal class KeystoreSealedFile(
    context: Context,
    private val fileName: String,
    private val keyAlias: String,
) {
    private val file = File(context.applicationContext.noBackupFilesDir, fileName)

    @Synchronized
    fun read(): ByteArray? = runCatching {
        val stored = file.readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(TAG_BITS, stored, 0, NONCE_BYTES))
        cipher.doFinal(stored, NONCE_BYTES, stored.size - NONCE_BYTES)
    }.getOrNull()

    @Synchronized
    fun write(contents: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val sealed = cipher.iv + cipher.doFinal(contents)
        val temporary = File(file.parentFile, "$fileName.tmp")
        try {
            temporary.writeBytes(sealed)
            check(temporary.renameTo(file)) { "The file $fileName could not be replaced." }
        } finally {
            temporary.delete()
        }
    }

    /** Deletes the file and its Keystore key. */
    @Synchronized
    fun delete() {
        Files.deleteIfExists(file.toPath())
        keyStore().deleteEntry(keyAlias)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun wrappingKey(): SecretKey {
        (keyStore().getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec
                .Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val NONCE_BYTES = 12
    }
}
