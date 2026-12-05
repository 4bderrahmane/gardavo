package com.gardavo.protocol

interface IdentityStore {
    fun read(): ByteArray?

    fun write(encodedIdentity: ByteArray)

    fun clear()

    /**
     * Runs [action] while no other process can create an identity in this store, so two copies of the app started
     * together save one identity rather than two. A store that only one process can reach needs no lock.
     */
    fun <T> withCreationLock(action: () -> T): T = action()
}
