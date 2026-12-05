package com.gardavo.platform

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Locks a Linux desktop once a guard is armed, so whoever touches the computer meets the lock screen instead of the
 * owner's session. On macOS and Windows, or without a locking tool, it does nothing.
 */
class DesktopScreenLocker internal constructor(
    private val lockCommands: List<List<String>>,
) : ScreenLocker {
    constructor() : this(screenLockCommands(System.getProperty("os.name").orEmpty(), System.getenv("XDG_CURRENT_DESKTOP")))

    // The guard runs its effects while it holds its event lock, so a slow command must not run on the caller's thread.
    override fun lockScreen() {
        if (lockCommands.isNotEmpty()) thread(isDaemon = true, name = "gardavo-screen-lock") { lockNow() }
    }

    internal fun lockNow(): Boolean = lockCommands.any(::succeeds)

    private fun succeeds(command: List<String>): Boolean {
        val process =
            try {
                ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            } catch (_: IOException) {
                return false
            }
        if (!process.waitFor(LOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroy()
            return false
        }
        return process.exitValue() == 0
    }
}

private const val LOCK_TIMEOUT_SECONDS = 5L

/** GNOME Shell locks through its own screensaver interface. Most other desktops lock when logind asks them to. */
internal fun screenLockCommands(osName: String, currentDesktop: String?): List<List<String>> {
    if (!osName.startsWith("Linux")) return emptyList()
    val logind = listOf("loginctl", "lock-session")
    if (!isGnomeDesktop(currentDesktop)) return listOf(logind)
    val gnomeShell =
        listOf("gdbus", "call", "--session", "--dest", "org.gnome.ScreenSaver") +
            listOf("--object-path", "/org/gnome/ScreenSaver", "--method", "org.gnome.ScreenSaver.Lock")
    return listOf(gnomeShell, logind)
}
