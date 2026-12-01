package com.gardavo.session

import android.content.Context
import com.gardavo.platform.KeystoreSealedFile

class AndroidPeerStore(
    context: Context,
) : PeerStore {
    private val file = KeystoreSealedFile(context, fileName = "peer.bin", keyAlias = "gardavo-peer")

    override fun read(): String? = file.read()?.decodeToString()

    override fun write(encodedPeer: String) = file.write(encodedPeer.encodeToByteArray())

    override fun clear() = file.delete()
}
