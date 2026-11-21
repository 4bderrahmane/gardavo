package com.gardavo.protocol

interface IdentityStore {
    fun read(): ByteArray?

    fun write(encodedIdentity: ByteArray)

    fun clear()
}
