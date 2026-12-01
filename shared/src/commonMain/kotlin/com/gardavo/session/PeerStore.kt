package com.gardavo.session

/**
 * Keeps the device this one last paired with, so a restarted app reconnects without a code. The saved text can
 * hold a relay ticket, so platform stores keep it where only this app and user can read it.
 */
interface PeerStore {
    /** Returns the saved peer, or null when nothing has been saved or the saved copy cannot be read. */
    fun read(): String?

    fun write(encodedPeer: String)

    fun clear()
}

class InMemoryPeerStore(
    private var saved: String? = null,
) : PeerStore {
    override fun read(): String? = saved

    override fun write(encodedPeer: String) {
        saved = encodedPeer
    }

    override fun clear() {
        saved = null
    }
}
