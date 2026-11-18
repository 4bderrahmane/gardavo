package com.gardavo.session

import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.sensors.Sensors
import com.gardavo.transport.LanAddressProvider

/** Retains the controller across recomposition and Android activity recreation within one process. */
object AppSessionStore {
    private val lock = Any()
    private var retained: AppSessionController? = null

    /** Returns the retained [AppSessionController] or creates one with the supplied adapters. */
    fun getOrCreate(
        sensors: Sensors,
        alarmPlayer: AlarmPlayer,
        keepAlive: SessionKeepAlive,
        lanAddressProvider: LanAddressProvider,
        identityStore: IdentityStore = InMemoryIdentityStore(),
    ): AppSessionController =
        synchronized(lock) {
            val existing = retained
            if (existing != null) {
                existing.updateAdapters(
                    sensors = sensors,
                    alarmPlayer = alarmPlayer,
                    keepAlive = keepAlive,
                    lanAddressProvider = lanAddressProvider,
                )
                existing
            } else {
                AppSessionController(
                    sensors = sensors,
                    alarmPlayer = alarmPlayer,
                    keepAlive = keepAlive,
                    lanAddressProvider = lanAddressProvider,
                    identityStore = identityStore,
                ).also { retained = it }
            }
        }

    /** Disposes and clears any retained [AppSessionController]. */
    fun clear() {
        synchronized(lock) {
            retained?.close()
            retained = null
        }
    }
}
