package com.gardavo.protocol

/** Persists the encoded device identity, including its private signing key. */
interface IdentityStore {
    /** Returns identity bytes the caller may clear, or null when no saved identity is available. */
    fun read(): ByteArray?

    /** Saves the identity before the caller clears the supplied bytes. */
    fun write(encodedIdentity: ByteArray)

    /** Removes the saved identity so the next load creates a new one. */
    fun clear()
}
