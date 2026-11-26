package com.gardavo.demo

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.Role
import com.gardavo.platform.AlarmPlayer
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.transport.Transport
import com.gardavo.transport.secureInMemoryTransportPair
import kotlinx.coroutines.CoroutineScope

internal class DemoSession(
    output: AlarmPlayer,
    private val scope: CoroutineScope,
) {
    val link = secureInMemoryTransportPair(scope)
    val sensors =
        SimulatedSensors().apply {
            setPower(true)
            setDevices(setOf(USB_DRIVE))
            setHeadphones(setOf(HEADPHONES))
        }
    private val config = GuardConfig(countdownMillis = 3_000L, graceMillis = 8_000L, heartbeatMillis = 1_000L)
    private val siren = DemoSiren(output)

    private fun runtime(
        role: Role,
        endpoint: Transport,
        sensors: SimulatedSensors,
    ) = GuardRuntime(
        role = role,
        config = config,
        sensors = sensors,
        transport = endpoint,
        alarmPlayer = siren.playerFor(role),
        scope = scope,
    )

    val guarded = runtime(Role.GUARDED, link.first, sensors)
    val watcher = runtime(Role.WATCHER, link.second, SimulatedSensors())

    fun close() {
        guarded.close()
        watcher.close()
    }

    companion object {
        const val USB_DRIVE = "Demo USB drive"
        const val HEADPHONES = "Demo headphones"
    }
}

/** Plays a single tone from the first role to alarm until the last role is silenced. */
private class DemoSiren(
    private val output: AlarmPlayer,
) {
    private val sounding = mutableSetOf<Role>()

    fun playerFor(role: Role): AlarmPlayer =
        object : AlarmPlayer {
            override val audioAvailable: Boolean get() = output.audioAvailable

            override fun start() {
                if (sounding.add(role) && sounding.size == 1) output.start()
            }

            override fun stop() {
                if (sounding.remove(role) && sounding.isEmpty()) output.stop()
            }
        }
}
