package com.gardavo.platform

import java.io.IOException

/**
 * Stops a Linux computer from suspending itself while a guard or watch session runs, so its idle timer cannot cut the
 * link. The screen still blanks and locks, and closing a laptop's lid still suspends it. On macOS and Windows, or
 * without an inhibitor tool, it does nothing.
 */
class DesktopSessionKeepAlive internal constructor(
    private val inhibitorCommands: List<List<String>>,
) : SessionKeepAlive {
    private var inhibitor: Process? = null

    internal val inhibitorProcess: ProcessHandle?
        @Synchronized get() = inhibitor?.toHandle()

    constructor() : this(suspendInhibitorCommands(System.getProperty("os.name").orEmpty(), System.getenv("XDG_CURRENT_DESKTOP")))

    override fun holdLink() = Unit

    override fun releaseLink() = Unit

    @Synchronized
    override fun acquire() {
        if (inhibitor?.isAlive == true) return
        inhibitor = inhibitorCommands.firstNotNullOfOrNull(::startOrNull)
    }

    @Synchronized
    override fun release() {
        val process = inhibitor ?: return
        inhibitor = null
        try {
            process.outputStream.close()
        } catch (_: IOException) {
            // The pipe is closed already.
        }
        process.destroy()
    }

    private fun startOrNull(command: List<String>): Process? = try {
        ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    } catch (_: IOException) {
        null
    }
}

private const val APP_NAME = "Gardavo"
private const val REASON = "A guard or watch session is running"

// Both tools hold their lock until their command ends. cat ends when Gardavo closes its end of the pipe, which the
// kernel also does when the JVM dies, so a crash cannot leave the computer unable to suspend.
private const val UNTIL_PIPE_CLOSES = "cat"

/**
 * GNOME's power daemon suspends an idle computer unless gnome-session holds a suspend inhibitor, and it does not read
 * logind's locks, so GNOME asks gnome-session first. Neither command inhibits idle.
 */
internal fun suspendInhibitorCommands(osName: String, currentDesktop: String?): List<List<String>> {
    if (!osName.startsWith("Linux")) return emptyList()
    val logind = listOf("systemd-inhibit", "--what=sleep", "--who=$APP_NAME", "--why=$REASON", "--mode=block", UNTIL_PIPE_CLOSES)
    val onGnome = currentDesktop.orEmpty().split(':').any { it.equals("GNOME", ignoreCase = true) }
    if (!onGnome) return listOf(logind)
    val gnomeSession = listOf("gnome-session-inhibit", "--app-id=$APP_NAME", "--reason=$REASON", "--inhibit=suspend", UNTIL_PIPE_CLOSES)
    return listOf(gnomeSession, logind)
}
