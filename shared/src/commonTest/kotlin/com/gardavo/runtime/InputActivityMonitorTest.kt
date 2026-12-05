package com.gardavo.runtime

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.TimeProvider
import com.gardavo.sensors.InputActivityMonitor
import com.gardavo.sensors.InputCoverage
import com.gardavo.sensors.Sensors
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class InputActivityMonitorTest {
    @Test
    fun waitsForReadinessAndKeepsActivityThatArrivesImmediately() = runTest {
        var starts = 0
        val installed = CompletableDeferred<Unit>()
        val (guard, watcher) = pair { ready ->
            starts++
            installed.await()
            ready(InputCoverage.DESKTOP)
        }
        guard.requestArm("4826")
        runCurrent()
        guard.sensors.reportInput()
        advanceTimeBy(100L)
        assertEquals(0, starts)
        runCurrent()
        assertEquals(1, starts)
        assertIs<GuardedState.Arming>(guard.guardedState.value)
        assertEquals(false, watcher.watchedSession.value?.armed)

        installed.complete(Unit)
        runCurrent()
        assertEquals(TriggerReason.INPUT, assertIs<GuardedState.Suspicious>(guard.guardedState.value).reason)
        assertEquals(WatcherState.Alarm(TriggerReason.INPUT), watcher.watcherState.value)
    }

    @Test
    fun losingAnInstalledMonitorAlertsBothDevices() = runTest {
        val lost = CompletableDeferred<Unit>()
        val (guard, watcher) = pair { ready ->
            ready(InputCoverage.DESKTOP)
            lost.await()
            error("Desktop service disappeared")
        }
        arm(guard)
        assertEquals(InputCoverage.DESKTOP, guard.inputCoverage.value)
        lost.complete(Unit)
        runCurrent()
        val reason = TriggerReason.INPUT_MONITOR_LOST
        assertEquals(reason, assertIs<GuardedState.Suspicious>(guard.guardedState.value).reason)
        assertEquals(WatcherState.Alarm(reason), watcher.watcherState.value)
        assertNull(guard.inputCoverage.value)
    }

    @Test
    fun remoteDisarmRearmingAndCloseReleaseEachWatchWithoutAnAlarm() = runTest {
        var active = 0
        val (guard, watcher) = pair { ready ->
            active++
            try {
                ready(InputCoverage.WINDOW)
                awaitCancellation()
            } finally {
                active--
            }
        }
        arm(guard)
        assertEquals(1, active)
        assertEquals(InputCoverage.WINDOW, guard.inputCoverage.value)
        watcher.requestDisarm()
        runCurrent()
        assertEquals(GuardedState.Idle, guard.guardedState.value)
        assertNull(guard.inputCoverage.value)
        assertEquals(0, active)
        arm(guard)
        assertEquals(1, active)
        guard.close()
        runCurrent()
        assertEquals(0, active)
    }

    @Test
    fun failedSetupReportsOnlyTheControlsThatStillWork() = runTest {
        val (guard, _) = pair { error("No input service") }
        arm(guard)
        assertEquals(InputCoverage.SCREEN_CONTROLS, guard.inputCoverage.value)
        guard.sensors.reportInput()
        runCurrent()
        assertEquals(TriggerReason.INPUT, assertIs<GuardedState.Suspicious>(guard.guardedState.value).reason)
    }

    private fun TestScope.arm(guard: GuardRuntime) {
        guard.requestArm("4826")
        advanceTimeBy(100L)
        runCurrent()
        assertIs<GuardedState.Armed>(guard.guardedState.value)
    }

    private fun TestScope.pair(monitor: InputActivityMonitor): Pair<GuardRuntime, GuardRuntime> {
        val (guardLink, watchLink) = inMemoryTransportPair()
        val sensors = object : Sensors by SimulatedSensors() {
            override val inputMonitor = monitor
        }
        val config = GuardConfig(countdownMillis = 100L)
        val clock = TimeProvider { testScheduler.currentTime }
        return GuardRuntime(Role.GUARDED, config, sensors, guardLink, RecordingAlarmPlayer(), clock, scope = backgroundScope) to
            GuardRuntime(Role.WATCHER, config, SimulatedSensors(), watchLink, RecordingAlarmPlayer(), clock, scope = backgroundScope)
    }
}
