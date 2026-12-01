package com.gardavo.protocol

import android.content.Context
import com.gardavo.platform.KeystoreSealedFile

class AndroidIdentityStore(
    context: Context,
) : IdentityStore {
    private val file = KeystoreSealedFile(context, fileName = "identity.bin", keyAlias = "gardavo-identity")

    override fun read(): ByteArray? = file.read()

    override fun write(encodedIdentity: ByteArray) = file.write(encodedIdentity)

    override fun clear() = file.delete()
}
