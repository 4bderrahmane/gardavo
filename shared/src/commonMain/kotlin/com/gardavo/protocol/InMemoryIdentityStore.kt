package com.gardavo.protocol

/** Retains a device identity only for this store's lifetime. */
class InMemoryIdentityStore : IdentityStore {
    private var saved: ByteArray? = null

    /** Returns a copy so the caller can clear it after loading the identity. */
    override fun read(): ByteArray? = saved?.copyOf()

    /** Copies the new identity and clears the previous buffer. */
    override fun write(encodedIdentity: ByteArray) {
        saved?.fill(0)
        saved = encodedIdentity.copyOf()
    }

    /** Overwrites the saved bytes before dropping the reference. */
    override fun clear() {
        saved?.fill(0)
        saved = null
    }
}
