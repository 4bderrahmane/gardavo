package com.gardavo.runtime

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.platform.TimeProvider
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class GuardRuntimeScreenLockTest {
    @Test
    fun theGuardLocksTheScreenOnceWhenTheCountdownEnds() = runTest {
        var locks = 0
        val guarded =
            GuardRuntime(
                role = Role.GUARDED,
                config = GuardConfig(countdownMillis = 1_000L),
                sensors = SimulatedSensors().apply { setPower(true) },
                transport = inMemoryTransportPair().first,
                alarmPlayer = RecordingAlarmPlayer(),
                timeProvider = TimeProvider { testScheduler.currentTime },
                screenLocker = { locks++ },
                scope = backgroundScope,
                tickIntervalMillis = 100L,
            )

        guarded.requestArm(pin = "1111")
        advanceTimeBy(900L)
        runCurrent()
        assertIs<GuardedState.Arming>(guarded.guardedState.value)
        assertEquals(0, locks)

        advanceTimeBy(200L)
        runCurrent()
        assertIs<GuardedState.Armed>(guarded.guardedState.value)
        assertEquals(1, locks)

        advanceTimeBy(10_000L)
        guarded.submitPin("1111")
        runCurrent()
        assertEquals(GuardedState.Idle, guarded.guardedState.value)
        assertEquals(1, locks)
    }
}
