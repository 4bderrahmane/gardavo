package com.gardavo.protocol

class InMemoryIdentityStore : IdentityStore {
    private var saved: ByteArray? = null

    override fun read(): ByteArray? = saved?.copyOf()

    override fun write(encodedIdentity: ByteArray) {
        saved?.fill(0)
        saved = encodedIdentity.copyOf()
    }

    override fun clear() {
        saved?.fill(0)
        saved = null
    }
}
