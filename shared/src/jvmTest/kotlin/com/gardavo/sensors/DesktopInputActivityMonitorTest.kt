package com.gardavo.sensors

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.Canvas
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.event.MouseEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopInputActivityMonitorTest {
    @Test
    fun desktopWatchClosesAfterActivity() = runBlocking {
        val watch = TestWatch()
        val monitor = DesktopInputActivityMonitor({ watch }, { error("Unexpected fallback") })
        monitor.watch { coverage ->
            assertEquals(InputCoverage.DESKTOP, coverage)
            watch.activity.complete(Unit)
        }
        assertTrue(watch.closed)
    }

    @Test
    fun unavailableDesktopUsesWindowUntilCancellation() = runBlocking {
        val watch = TestWatch()
        val ready = CompletableDeferred<InputCoverage>()
        val monitor = DesktopInputActivityMonitor({ null }, { watch })
        val job = launch { monitor.watch { ready.complete(it) } }
        assertEquals(InputCoverage.WINDOW, ready.await())
        job.cancelAndJoin()
        assertTrue(watch.closed)
    }

    @Test
    fun windowFallbackDetectsAPressDeliveredBeforeItStartsWaiting() = runBlocking {
        if (GraphicsEnvironment.isHeadless()) return@runBlocking
        val monitor = DesktopInputActivityMonitor(openDesktopWatch = { null })
        withTimeout(5_000L) {
            monitor.watch { coverage ->
                assertEquals(InputCoverage.WINDOW, coverage)
                EventQueue.invokeAndWait {
                    val component = Canvas()
                    component.dispatchEvent(MouseEvent(component, MouseEvent.MOUSE_PRESSED, 0L, 0, 0, 0, 1, false))
                }
            }
        }
    }

    @Test
    fun losingDesktopCoveragePropagatesInsteadOfSilentlySwitchingToWindow() = runBlocking {
        val watch = TestWatch()
        val monitor = DesktopInputActivityMonitor({ watch }, { error("Unexpected fallback") })
        val failure = assertFailsWith<IllegalStateException> {
            monitor.watch { watch.activity.completeExceptionally(IllegalStateException("Lost watch")) }
        }
        assertEquals("Lost watch", failure.message)
        assertTrue(watch.closed)
    }

    private class TestWatch : InputWatch {
        val activity = CompletableDeferred<Unit>()
        var closed = false

        override suspend fun awaitActivity() = activity.await()

        override fun close() {
            closed = true
        }
    }
}
