package com.gardavo.platform

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * A file in [directory] that only the current user can read, replaced atomically on each write. File permissions are
 * its only protection.
 */
internal class OwnerOnlyFile(
    private val directory: Path,
    private val fileName: String,
) {
    private val file: Path = directory.resolve(fileName)

    @Synchronized
    fun read(): ByteArray? = runCatching { Files.readAllBytes(file) }.getOrNull()

    @Synchronized
    fun write(contents: ByteArray) {
        createDirectory()
        // Each write gets its own temporary name, so two processes saving at once never delete or reuse each other's.
        val temporary =
            if (POSIX) {
                Files.createTempFile(directory, "$fileName.", ".tmp", PosixFilePermissions.asFileAttribute(ownerFilePermissions))
            } else {
                Files.createTempFile(directory, "$fileName.", ".tmp").also { restrictToOwner(it) }
            }
        try {
            Files.write(temporary, contents)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    @Synchronized
    fun delete() {
        Files.deleteIfExists(file)
    }

    private fun createDirectory() {
        if (POSIX) {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(ownerDirectoryPermissions))
        } else {
            Files.createDirectories(directory)
        }
    }

    private fun restrictToOwner(path: Path) {
        val target = path.toFile()
        target.setReadable(false, false)
        target.setWritable(false, false)
        target.setReadable(true, true)
        target.setWritable(true, true)
    }

    private companion object {
        val POSIX: Boolean = "posix" in FileSystems.getDefault().supportedFileAttributeViews()
        val ownerDirectoryPermissions: Set<PosixFilePermission> = PosixFilePermissions.fromString("rwx------")
        val ownerFilePermissions: Set<PosixFilePermission> = PosixFilePermissions.fromString("rw-------")
    }
}
