package com.gardavo.session

import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.DefaultDeviceNameProvider
import com.gardavo.platform.DeviceNameProvider
import com.gardavo.platform.NoOpScreenLocker
import com.gardavo.platform.ScreenLocker
import com.gardavo.platform.SessionKeepAlive
import com.gardavo.protocol.IdentityStore
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.sensors.Sensors
import com.gardavo.transport.LanAddressProvider
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Retains the controller across recomposition and Android activity recreation within one process. */
object AppSessionStore {
    private val lock = SynchronizedObject()
    private var retained: AppSessionController? = null

    fun getOrCreate(
        sensors: Sensors,
        alarmPlayer: AlarmPlayer,
        keepAlive: SessionKeepAlive,
        lanAddressProvider: LanAddressProvider,
        screenLocker: ScreenLocker = NoOpScreenLocker,
        identityStore: IdentityStore = InMemoryIdentityStore(),
        settingsStore: SettingsStore = InMemorySettingsStore(),
        peerStore: PeerStore = InMemoryPeerStore(),
        deviceNameProvider: DeviceNameProvider = DefaultDeviceNameProvider,
    ): AppSessionController = synchronized(lock) {
        val existing = retained
        if (existing != null) {
            existing.updateAdapters(
                sensors = sensors,
                alarmPlayer = alarmPlayer,
                keepAlive = keepAlive,
                screenLocker = screenLocker,
                lanAddressProvider = lanAddressProvider,
                deviceNameProvider = deviceNameProvider,
            )
            existing
        } else {
            AppSessionController(
                sensors = sensors,
                alarmPlayer = alarmPlayer,
                keepAlive = keepAlive,
                screenLocker = screenLocker,
                lanAddressProvider = lanAddressProvider,
                identityStore = identityStore,
                settingsStore = settingsStore,
                peerStore = peerStore,
                deviceNameProvider = deviceNameProvider,
            ).also { retained = it }
        }
    }

    fun clear() {
        synchronized(lock) {
            retained?.close()
            retained = null
        }
    }
}
