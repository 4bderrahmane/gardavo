package com.gardavo.session

import com.gardavo.platform.OwnerOnlyFile
import com.gardavo.protocol.desktopConfigDirectory
import java.nio.file.Path

class DesktopPeerStore(
    directory: Path = desktopConfigDirectory(),
) : PeerStore {
    private val file = OwnerOnlyFile(directory, FILE_NAME)

    override fun read(): String? = file.read()?.decodeToString()

    override fun write(encodedPeer: String) = file.write(encodedPeer.encodeToByteArray())

    override fun clear() = file.delete()

    private companion object {
        const val FILE_NAME = "peer.json"
    }
}
