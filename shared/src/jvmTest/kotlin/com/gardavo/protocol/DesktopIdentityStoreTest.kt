package com.gardavo.protocol

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Desktop identity persistence, file permissions, and deletion. */
class DesktopIdentityStoreTest {
    /** A new store over the same directory, as after a restart, restores the identity. */
    @Test
    fun identityIsTheSameAfterTheStoreIsReopened() =
        withTemporaryDirectory { directory ->
            val firstLaunch = DeviceIdentity.loadOrCreate(DesktopIdentityStore(directory))
            val secondLaunch = DeviceIdentity.loadOrCreate(DesktopIdentityStore(directory))

            assertEquals(firstLaunch.publicKey, secondLaunch.publicKey)
            val message = "restart".encodeToByteArray()
            assertTrue(firstLaunch.publicKey.verify(message, secondLaunch.sign(message)))
        }

    /** Two data directories, like two devices, hold different identities. */
    @Test
    fun separateDirectoriesHoldDifferentIdentities() =
        withTemporaryDirectory { first ->
            withTemporaryDirectory { second ->
                val laptop = DeviceIdentity.loadOrCreate(DesktopIdentityStore(first))
                val other = DeviceIdentity.loadOrCreate(DesktopIdentityStore(second))

                assertNotEquals(laptop.publicKey, other.publicKey)
            }
        }

    /** Reads before creation, after replacement, and after deletion. */
    @Test
    fun storeReadsBackWhatItWroteAndForgetsItWhenCleared() =
        withTemporaryDirectory { directory ->
            val store = DesktopIdentityStore(directory.resolve("not-created-yet"))
            assertNull(store.read())

            store.write(byteArrayOf(1, 2, 3))
            assertContentEquals(byteArrayOf(1, 2, 3), store.read())
            store.write(byteArrayOf(4, 5))
            assertContentEquals(byteArrayOf(4, 5), DesktopIdentityStore(directory.resolve("not-created-yet")).read())

            store.clear()
            assertNull(store.read())
            store.clear()
        }

    /** Only the owner can read the file and its directory, and no temporary file stays. */
    @Test
    fun identityFileAndItsDirectoryAreReadableByTheOwnerOnly() =
        withTemporaryDirectory { parent ->
            if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) return@withTemporaryDirectory
            val directory = parent.resolve("gardavo")
            val store = DesktopIdentityStore(directory)

            DeviceIdentity.loadOrCreate(store)
            // A second write replaces the file and must leave it just as private.
            store.write(store.read()!!)

            val files = Files.list(directory).use { stream -> stream.toList() }
            assertEquals(listOf("identity.key"), files.map { it.fileName.toString() })
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(files.single())))
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
        }

    /** The stored bytes never appear in the store's or the identity's description. */
    @OptIn(ExperimentalStdlibApi::class)
    @Test
    fun descriptionsDoNotContainTheStoredKey() =
        withTemporaryDirectory { directory ->
            val store = DesktopIdentityStore(directory)
            val identity = DeviceIdentity.loadOrCreate(store)
            val storedHex =
                store
                    .read()!!
                    .drop(DevicePublicKey.ENCODED_SIZE_BYTES)
                    .toByteArray()
                    .toHexString()

            assertFalse(storedHex.windowed(16).any { it in store.toString() || it in identity.toString() })
        }

    /** Platform-specific paths use injected OS and environment values. */
    @Test
    fun configDirectoryFollowsEachOperatingSystemsConvention() {
        val none: (String) -> String? = { null }

        assertEquals(Paths.get("/home/sam", ".config", "gardavo"), desktopConfigDirectory("Linux", "/home/sam", none))
        assertEquals(
            Paths.get("/data/config", "gardavo"),
            desktopConfigDirectory("Linux", "/home/sam") { name -> "/data/config".takeIf { name == "XDG_CONFIG_HOME" } },
        )
        assertEquals(
            Paths.get("/Users/sam", "Library", "Application Support", "Gardavo"),
            desktopConfigDirectory("Mac OS X", "/Users/sam", none),
        )
        assertEquals(
            Paths.get("C:/Users/sam/AppData/Roaming", "Gardavo"),
            desktopConfigDirectory("Windows 11", "C:/Users/sam") { name ->
                "C:/Users/sam/AppData/Roaming".takeIf { name == "APPDATA" }
            },
        )
        assertEquals(
            Paths.get("C:/Users/sam", "AppData", "Roaming", "Gardavo"),
            desktopConfigDirectory("Windows 11", "C:/Users/sam", none),
        )
    }

    private fun withTemporaryDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("gardavo-identity-test")
        try {
            block(directory)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
