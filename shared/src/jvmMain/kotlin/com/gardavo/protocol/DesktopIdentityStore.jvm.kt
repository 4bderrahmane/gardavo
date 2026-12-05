package com.gardavo.protocol

import com.gardavo.platform.OwnerOnlyFile
import java.nio.file.Path
import java.nio.file.Paths

/** Stores the identity unencrypted on disk and relies on filesystem permissions for privacy. */
class DesktopIdentityStore(
    directory: Path = desktopConfigDirectory(),
) : IdentityStore {
    private val file = OwnerOnlyFile(directory, FILE_NAME)

    override fun read(): ByteArray? = file.read()

    override fun write(encodedIdentity: ByteArray) = file.write(encodedIdentity)

    override fun clear() = file.delete()

    override fun <T> withCreationLock(action: () -> T): T = file.withLock(action)

    private companion object {
        const val FILE_NAME = "identity.key"
    }
}

/**
 * Uses [DATA_DIRECTORY_VARIABLE] when it is set, so a second window on one machine can have its own identity and
 * paired device. Otherwise it uses the per-user configuration directory on Linux, Application Support on macOS, and
 * AppData on Windows.
 */
fun desktopConfigDirectory(
    osName: String = System.getProperty("os.name").orEmpty(),
    userHome: String = System.getProperty("user.home").orEmpty(),
    environment: (String) -> String? = System::getenv,
): Path {
    environment(DATA_DIRECTORY_VARIABLE)?.takeIf { it.isNotBlank() }?.let { return Paths.get(it) }
    val os = osName.lowercase()
    return when {
        "win" in os -> {
            val appData = environment("APPDATA")?.takeIf { it.isNotBlank() }
            if (appData != null) Paths.get(appData, "Gardavo") else Paths.get(userHome, "AppData", "Roaming", "Gardavo")
        }

        "mac" in os -> Paths.get(userHome, "Library", "Application Support", "Gardavo")

        else -> {
            val xdg = environment("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
            if (xdg != null) Paths.get(xdg, "gardavo") else Paths.get(userHome, ".config", "gardavo")
        }
    }
}

const val DATA_DIRECTORY_VARIABLE: String = "GARDAVO_DATA_DIR"
