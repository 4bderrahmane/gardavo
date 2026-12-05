package com.gardavo.sensors

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import oshi.util.PlatformEnum
import java.awt.AWTEvent
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent

internal class DesktopInputActivityMonitor(
    private val openDesktopWatch: () -> InputWatch? = ::openDesktopWatch,
    private val openWindowWatch: () -> InputWatch = ::WindowInputWatch,
) : InputActivityMonitor {
    override suspend fun watch(onReady: (InputCoverage) -> Unit) = withContext(Dispatchers.IO) {
        val desktop = openDesktopWatch()
        (desktop ?: openWindowWatch()).use { watch ->
            onReady(if (desktop != null) InputCoverage.DESKTOP else InputCoverage.WINDOW)
            watch.awaitActivity()
        }
    }
}

internal interface InputWatch : AutoCloseable {
    suspend fun awaitActivity()
}

private fun openDesktopWatch(): InputWatch? = when (PlatformEnum.getCurrentPlatform()) {
    PlatformEnum.LINUX -> openGnomeInputWatch()
    else -> null
}

private class WindowInputWatch : InputWatch {
    private val activity = CompletableDeferred<Unit>()
    private val toolkit = Toolkit.getDefaultToolkit()
    private val listener = AWTEventListener { event ->
        when (event.id) {
            KeyEvent.KEY_PRESSED, MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_WHEEL -> activity.complete(Unit)
        }
    }

    init {
        check(!GraphicsEnvironment.isHeadless()) { "No desktop window is available" }
        val mask = AWTEvent.KEY_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_WHEEL_EVENT_MASK
        toolkit.addAWTEventListener(listener, mask)
    }

    override suspend fun awaitActivity() = activity.await()

    override fun close() = toolkit.removeAWTEventListener(listener)
}
