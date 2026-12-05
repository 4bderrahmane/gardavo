package com.gardavo.platform

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createFile
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopScreenLockerTest {
    private val canRunShell = !System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Test
    fun gnomeAsksGnomeShellBeforeLogind() {
        val commands = screenLockCommands("Linux", "ubuntu:GNOME")

        assertEquals(listOf("gdbus", "loginctl"), commands.map { it.first() })
        assertEquals("org.gnome.ScreenSaver.Lock", commands[0].last())
        assertEquals(listOf("loginctl", "lock-session"), commands[1])
    }

    @Test
    fun otherLinuxDesktopsAskLogind() {
        for (desktop in listOf("KDE", "XFCE", "", null)) {
            assertEquals(listOf(listOf("loginctl", "lock-session")), screenLockCommands("Linux", desktop))
        }
    }

    @Test
    fun macOSAndWindowsAreNotLocked() {
        assertEquals(emptyList(), screenLockCommands("Mac OS X", "GNOME"))
        assertEquals(emptyList(), screenLockCommands("Windows 11", null))
    }

    @Test
    fun aFailedOrMissingToolFallsBackAndTheFirstSuccessEndsTheSearch() {
        if (!canRunShell) return
        val ran = Files.createTempFile("gardavo-lock", ".log")
        val locker =
            DesktopScreenLocker(
                listOf(
                    listOf(MISSING_TOOL),
                    record(ran, "failed", exitCode = 1),
                    record(ran, "locked", exitCode = 0),
                    record(ran, "not needed", exitCode = 0),
                ),
            )

        assertTrue(locker.lockNow())
        assertEquals(listOf("failed", "locked"), ran.readLines())
        Files.delete(ran)
    }

    @Test
    fun withoutAWorkingToolNothingLocks() {
        assertFalse(DesktopScreenLocker(emptyList()).lockNow())
        assertFalse(DesktopScreenLocker(listOf(listOf(MISSING_TOOL))).lockNow())
    }

    @Test
    fun lockingRunsInTheBackgroundSoTheGuardIsNotHeldUp() {
        if (!canRunShell) return
        val folder = Files.createTempDirectory("gardavo-lock")
        val gate = folder.resolve("gate")
        val locked = folder.resolve("locked")
        val waitsForTheGate = "while [ ! -e '$gate' ]; do sleep 0.05; done; touch '$locked'"

        DesktopScreenLocker(listOf(listOf("sh", "-c", waitsForTheGate))).lockScreen()
        assertFalse(locked.exists())

        gate.createFile()
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!locked.exists() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(locked.exists())
        folder.toFile().deleteRecursively()
    }

    private fun record(
        log: Path,
        line: String,
        exitCode: Int,
    ) = listOf("sh", "-c", "echo '$line' >> '$log'; exit $exitCode")

    private companion object {
        const val MISSING_TOOL = "gardavo-no-such-locker"
    }
}
