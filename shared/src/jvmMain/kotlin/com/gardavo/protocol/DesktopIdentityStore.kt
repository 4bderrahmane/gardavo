package com.gardavo.protocol

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/** Stores the identity unencrypted on disk and relies on filesystem permissions for privacy. */
class DesktopIdentityStore(
    private val directory: Path = desktopConfigDirectory(),
) : IdentityStore {
    private val file: Path = directory.resolve(FILE_NAME)

    /** Returns the saved identity, or `null` when the file is missing or cannot be read. */
    @Synchronized
    override fun read(): ByteArray? = runCatching { Files.readAllBytes(file) }.getOrNull()

    /** Writes [encodedIdentity] to a private temporary file and moves it over the saved one. */
    @Synchronized
    override fun write(encodedIdentity: ByteArray) {
        if (POSIX) {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(OWNER_DIRECTORY))
        } else {
            Files.createDirectories(directory)
        }
        val temporary = directory.resolve("$FILE_NAME.tmp")
        Files.deleteIfExists(temporary)
        if (POSIX) {
            Files.createFile(temporary, PosixFilePermissions.asFileAttribute(OWNER_FILE))
        } else {
            Files.createFile(temporary)
            restrictToOwner(temporary)
        }
        try {
            Files.write(temporary, encodedIdentity)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** Deletes the identity file. */
    @Synchronized
    override fun clear() {
        Files.deleteIfExists(file)
    }

    private fun restrictToOwner(path: Path) {
        val target = path.toFile()
        target.setReadable(false, false)
        target.setWritable(false, false)
        target.setReadable(true, true)
        target.setWritable(true, true)
    }

    private companion object {
        const val FILE_NAME = "identity.key"
        val POSIX: Boolean = "posix" in FileSystems.getDefault().supportedFileAttributeViews()
        val OWNER_DIRECTORY = PosixFilePermissions.fromString("rwx------")
        val OWNER_FILE = PosixFilePermissions.fromString("rw-------")
    }
}

/**
 * Uses the per-user configuration directory on Linux, Application Support on macOS, and AppData on Windows.
 */
fun desktopConfigDirectory(
    osName: String = System.getProperty("os.name").orEmpty(),
    userHome: String = System.getProperty("user.home").orEmpty(),
    environment: (String) -> String? = System::getenv,
): Path {
    val os = osName.lowercase()
    return when {
        "win" in os -> {
            val appData = environment("APPDATA")?.takeIf { it.isNotBlank() }
            if (appData != null) Paths.get(appData, "Gardavo") else Paths.get(userHome, "AppData", "Roaming", "Gardavo")
        }

        "mac" in os -> {
            Paths.get(userHome, "Library", "Application Support", "Gardavo")
        }

        else -> {
            val xdg = environment("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
            if (xdg != null) Paths.get(xdg, "gardavo") else Paths.get(userHome, ".config", "gardavo")
        }
    }
}
