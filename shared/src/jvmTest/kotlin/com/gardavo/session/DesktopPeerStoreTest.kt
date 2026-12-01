package com.gardavo.session

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.transport.RelayEndpoint
import com.gardavo.transport.RelayRoomKeys
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopPeerStoreTest {
    private val peer =
        RememberedPeer(
            key = DeviceIdentity.generate().publicKey,
            name = "Pixel 8",
            role = Role.GUARDED,
            route = PeerRoute.ListenViaRelay(RelayEndpoint("relay.example.org", 443, tls = true), RelayRoomKeys()),
        )

    @Test
    fun pairedDeviceIsTheSameAfterTheStoreIsReopenedAndGoneOnceCleared() = withTemporaryDirectory { parent ->
        val directory = parent.resolve("not-created-yet")
        val firstLaunch = DesktopPeerStore(directory)
        assertNull(firstLaunch.read())

        firstLaunch.write(encodePeer(peer))
        assertEquals(peer, decodePeer(DesktopPeerStore(directory).read()))

        firstLaunch.clear()
        assertNull(DesktopPeerStore(directory).read())
        firstLaunch.clear()
    }

    @Test
    fun peerFileIsReadableByTheOwnerOnlyAndSitsNextToTheIdentity() = withTemporaryDirectory { parent ->
        if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) return@withTemporaryDirectory
        val directory = parent.resolve("gardavo")
        val store = DesktopPeerStore(directory)
        store.write(encodePeer(peer))
        store.write(encodePeer(peer.copy(name = "Pixel 9")))

        val files = Files.list(directory).use { stream -> stream.toList() }
        assertEquals(listOf("peer.json"), files.map { it.fileName.toString() })
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(files.single())))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
    }

    private fun withTemporaryDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("gardavo-peer-test")
        try {
            block(directory)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
