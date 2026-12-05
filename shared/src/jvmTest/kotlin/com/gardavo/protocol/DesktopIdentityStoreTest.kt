package com.gardavo.protocol

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopIdentityStoreTest {
    @Test
    fun identityIsTheSameAfterTheStoreIsReopened() = withTemporaryDirectory { directory ->
        val firstLaunch = DeviceIdentity.loadOrCreate(DesktopIdentityStore(directory))
        val secondLaunch = DeviceIdentity.loadOrCreate(DesktopIdentityStore(directory))

        assertEquals(firstLaunch.publicKey, secondLaunch.publicKey)
        val message = "restart".encodeToByteArray()
        assertTrue(firstLaunch.publicKey.verify(message, secondLaunch.sign(message)))
    }

    @Test
    fun launchesThatStartTogetherSaveAndUseOneIdentity() = withTemporaryDirectory { directory ->
        val launches = 8
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(launches)
        try {
            // Each launch has a store of its own, as two copies of the app would.
            val results =
                List(launches) {
                    pool.submit(
                        Callable {
                            start.await()
                            DeviceIdentity.loadOrCreate(DesktopIdentityStore(directory)).publicKey
                        },
                    )
                }
            start.countDown()
            val keys = results.map { it.get(30, TimeUnit.SECONDS) }

            assertEquals(1, keys.toSet().size)
            assertEquals(keys.first(), DeviceIdentity.loadOrCreate(DesktopIdentityStore(directory)).publicKey)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun separateDirectoriesHoldDifferentIdentities() = withTemporaryDirectory { first ->
        withTemporaryDirectory { second ->
            val laptop = DeviceIdentity.loadOrCreate(DesktopIdentityStore(first))
            val other = DeviceIdentity.loadOrCreate(DesktopIdentityStore(second))

            assertNotEquals(laptop.publicKey, other.publicKey)
        }
    }

    @Test
    fun storeReadsBackWhatItWroteAndForgetsItWhenCleared() = withTemporaryDirectory { directory ->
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

    @Test
    fun identityFileAndItsDirectoryAreReadableByTheOwnerOnly() = withTemporaryDirectory { parent ->
        if ("posix" !in FileSystems.getDefault().supportedFileAttributeViews()) return@withTemporaryDirectory
        val directory = parent.resolve("gardavo")
        val store = DesktopIdentityStore(directory)

        DeviceIdentity.loadOrCreate(store)
        // A second write replaces the file and must leave it just as private.
        store.write(store.read()!!)

        val files = Files.list(directory).use { stream -> stream.toList() }.sortedBy { it.fileName.toString() }
        // The lock taken while creating the identity leaves its empty file beside the key.
        assertEquals(listOf("identity.key", "identity.key.lock"), files.map { it.fileName.toString() })
        for (file in files) assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
    }

    @Test
    fun descriptionsDoNotContainTheStoredKey() = withTemporaryDirectory { directory ->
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

    @Test
    fun dataDirectoryVariableOverridesTheConventionOnEveryOperatingSystem() {
        val environment: (String) -> String? = { name ->
            when (name) {
                DATA_DIRECTORY_VARIABLE -> "/tmp/gardavo-second"
                "XDG_CONFIG_HOME", "APPDATA" -> "/data/config"
                else -> null
            }
        }

        for (os in listOf("Linux", "Mac OS X", "Windows 11")) {
            assertEquals(Paths.get("/tmp/gardavo-second"), desktopConfigDirectory(os, "/home/sam", environment))
        }
        assertEquals(
            Paths.get("/home/sam", ".config", "gardavo"),
            desktopConfigDirectory("Linux", "/home/sam") { name -> " ".takeIf { name == DATA_DIRECTORY_VARIABLE } },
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
