package com.gardavo.platform

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSessionKeepAliveTest {
    private val canRunCat = !System.getProperty("os.name").orEmpty().startsWith("Windows")

    @Test
    fun gnomeAsksGnomeSessionToHoldSuspendBeforeTryingLogind() {
        val commands = suspendInhibitorCommands("Linux", "ubuntu:GNOME")

        assertEquals(listOf("gnome-session-inhibit", "systemd-inhibit"), commands.map { it.first() })
        assertTrue("--inhibit=suspend" in commands[0])
        assertTrue("--what=sleep" in commands[1])
    }

    @Test
    fun otherLinuxDesktopsTakeALogindSleepLock() {
        for (desktop in listOf("KDE", "XFCE", "", null)) {
            assertEquals(listOf("systemd-inhibit"), suspendInhibitorCommands("Linux", desktop).map { it.first() })
        }
    }

    @Test
    fun noInhibitorBlocksIdleSoTheScreenStillLocks() {
        val arguments = suspendInhibitorCommands("Linux", "GNOME").flatten()

        assertTrue(arguments.none { "idle" in it })
    }

    @Test
    fun everyInhibitorLastsUntilGardavoClosesItsPipe() {
        for (command in suspendInhibitorCommands("Linux", "GNOME")) {
            assertEquals("cat", command.last())
        }
    }

    @Test
    fun macOSAndWindowsHaveNoInhibitor() {
        assertEquals(emptyList(), suspendInhibitorCommands("Mac OS X", "GNOME"))
        assertEquals(emptyList(), suspendInhibitorCommands("Windows 11", null))
    }

    @Test
    fun eachSessionHoldsOneInhibitorUntilItIsReleased() {
        if (!canRunCat) return
        val keepAlive = DesktopSessionKeepAlive(listOf(listOf("cat")))

        keepAlive.acquire()
        val first = assertNotNull(keepAlive.inhibitorProcess)
        keepAlive.acquire()
        assertEquals(first.pid(), keepAlive.inhibitorProcess?.pid())

        keepAlive.release()
        assertNull(keepAlive.inhibitorProcess)
        first.onExit().get(5, TimeUnit.SECONDS)
        assertFalse(first.isAlive)

        keepAlive.acquire()
        val second = assertNotNull(keepAlive.inhibitorProcess)
        assertTrue(second.isAlive)
        keepAlive.release()
        second.onExit().get(5, TimeUnit.SECONDS)
    }

    @Test
    fun aMissingToolFallsBackToTheNextOne() {
        if (!canRunCat) return
        val keepAlive = DesktopSessionKeepAlive(listOf(listOf(MISSING_TOOL), listOf("cat")))

        keepAlive.acquire()
        val inhibitor = assertNotNull(keepAlive.inhibitorProcess)
        assertTrue(inhibitor.isAlive)

        keepAlive.release()
        inhibitor.onExit().get(5, TimeUnit.SECONDS)
    }

    @Test
    fun withoutAnyToolASessionRunsWithNoInhibitor() {
        for (commands in listOf(emptyList(), listOf(listOf(MISSING_TOOL)))) {
            val keepAlive = DesktopSessionKeepAlive(commands)

            keepAlive.acquire()
            assertNull(keepAlive.inhibitorProcess)
            keepAlive.release()
        }
    }

    private companion object {
        const val MISSING_TOOL = "gardavo-no-such-inhibitor"
    }
}
