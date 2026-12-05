package com.gardavo.session

import com.gardavo.protocol.desktopConfigDirectory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Keeps the settings in `settings.json` in the per-user configuration directory, next to the identity key. */
class DesktopSettingsStore(
    private val directory: Path = desktopConfigDirectory(),
) : SettingsStore {
    private val file: Path = directory.resolve(FILE_NAME)

    @Synchronized
    override fun read(): String? = runCatching { Files.readString(file) }.getOrNull()

    @Synchronized
    override fun write(encodedSettings: String) {
        Files.createDirectories(directory)
        // A name of its own, so a second copy of the app saving at the same time cannot delete this one's file.
        val temporary = Files.createTempFile(directory, "$FILE_NAME.", ".tmp")
        try {
            Files.writeString(temporary, encodedSettings)
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private companion object {
        const val FILE_NAME = "settings.json"
    }
}
