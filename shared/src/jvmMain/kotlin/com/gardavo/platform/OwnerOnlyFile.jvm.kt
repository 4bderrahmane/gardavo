package com.gardavo.platform

import java.nio.channels.FileChannel
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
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
    private val lockFile: Path = directory.resolve("$fileName.lock")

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

    /**
     * Runs [action] while holding an exclusive lock on a `.lock` file beside this one, which other processes calling
     * this for the same file wait for. The lock file stays in place: deleting it could let two processes lock
     * different files.
     */
    fun <T> withLock(action: () -> T): T = synchronized(processLock) {
        createDirectory()
        openLockFile().use { channel ->
            channel.lock().use { action() }
        }
    }

    private fun createDirectory() {
        if (POSIX) {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(ownerDirectoryPermissions))
        } else {
            Files.createDirectories(directory)
        }
    }

    private fun openLockFile(): FileChannel {
        val options = setOf(StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        return if (POSIX) {
            FileChannel.open(lockFile, options, PosixFilePermissions.asFileAttribute(ownerFilePermissions))
        } else {
            FileChannel.open(lockFile, options)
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

        // A JVM allows one lock on a file at a time, so threads of this process take turns before locking.
        val processLock = Any()
    }
}
