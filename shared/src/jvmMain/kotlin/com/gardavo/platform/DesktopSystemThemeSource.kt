package com.gardavo.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Follows the Linux desktop's light or dark preference, which Compose does not read on Linux.
 *
 * It reads `color-scheme` from the XDG desktop portal, which GNOME, KDE, and most other desktops provide, through
 * `gdbus`, then watches the portal for changes. On macOS and Windows, or without `gdbus` or the portal, it reports
 * null so Compose's own reading applies.
 */
class DesktopSystemThemeSource :
    SystemThemeSource,
    AutoCloseable {
    private val state = MutableStateFlow<Boolean?>(null)
    override val prefersDark: StateFlow<Boolean?> = state.asStateFlow()

    @Volatile
    private var closed = false

    @Volatile
    private var monitor: Process? = null

    init {
        if (System.getProperty("os.name").orEmpty().startsWith("Linux")) {
            thread(isDaemon = true, name = "gardavo-system-theme") { follow() }
        }
    }

    override fun close() {
        closed = true
        monitor?.destroy()
    }

    private fun follow() {
        // Watching starts before the first read, so a change between the two is not missed.
        val process = startMonitor() ?: return
        state.value = readColorScheme()
        try {
            process.inputStream.bufferedReader().forEachLine { line ->
                parseColorSchemeChange(line)?.let { state.value = it }
            }
        } catch (_: IOException) {
            // close() destroyed the monitor while it was being read.
        }
    }

    private fun startMonitor(): Process? {
        val process = start(PORTAL_MONITOR) ?: return null
        monitor = process
        if (closed) {
            process.destroy()
            return null
        }
        try {
            // A JVM stopped without close() would otherwise leave gdbus running until the next setting change.
            Runtime.getRuntime().addShutdownHook(Thread { process.destroy() })
        } catch (_: IllegalStateException) {
            process.destroy()
            return null
        }
        return process
    }

    // ReadOne needs version 2 of the portal's Settings interface; Read is its older, deprecated form.
    private fun readColorScheme(): Boolean? =
        sequenceOf("ReadOne", "Read").firstNotNullOfOrNull { method ->
            output(portalRead(method))?.let(::parsePortalColorScheme)
        }

    private fun output(command: List<String>): String? {
        val process = start(command) ?: return null
        val text = process.inputStream.bufferedReader().readText()
        val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        return text.takeIf { finished && process.exitValue() == 0 }
    }

    private fun start(command: List<String>): Process? =
        try {
            ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: IOException) {
            null
        }

    private companion object {
        const val COMMAND_TIMEOUT_SECONDS = 5L

        val PORTAL_TARGET =
            listOf("--session", "--dest", "org.freedesktop.portal.Desktop", "--object-path", "/org/freedesktop/portal/desktop")
        val PORTAL_MONITOR = listOf("gdbus", "monitor") + PORTAL_TARGET

        fun portalRead(method: String): List<String> =
            buildList {
                addAll(listOf("gdbus", "call"))
                addAll(this@Companion.PORTAL_TARGET)
                addAll(listOf("--method", "org.freedesktop.portal.Settings.$method", "org.freedesktop.appearance", "color-scheme"))
            }
    }
}

private val PORTAL_UINT = Regex("""uint32 (\d+)""")

/** Maps the portal's `color-scheme` value: 1 prefers dark, while 0 (no preference) and 2 prefer light. */
internal fun parsePortalColorScheme(reply: String): Boolean? =
    when (PORTAL_UINT.find(reply)?.groupValues?.get(1)) {
        "1" -> true
        "0", "2" -> false
        else -> null
    }

/** Returns the new preference when a `gdbus monitor` line reports a `color-scheme` change, and null otherwise. */
internal fun parseColorSchemeChange(line: String): Boolean? =
    if ("SettingChanged ('org.freedesktop.appearance', 'color-scheme'," in line) parsePortalColorScheme(line) else null
