package com.gardavo.session

import com.gardavo.engine.Role
import com.gardavo.engine.WatcherEvent
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.InMemoryIdentityStore
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.SimulatedSensors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PairedDeviceSessionTest {
    @Test
    fun pairedDevicesReconnectWithoutACodeAfterBothAppsRestart() = runBlocking {
        val laptop = Device("ThinkPad")
        val phone = Device("Pixel 8")
        for (controller in pairWithCode(laptop.launch(), phone.launch(), Role.GUARDED)) controller.close()

        val guard = laptop.launch()
        val watcher = phone.launch()
        try {
            assertEquals("Pixel 8", guard.pairedDevice.value?.name)
            assertEquals(LinkSide.LISTENER, guard.pairedDevice.value?.side)
            assertEquals("ThinkPad", watcher.pairedDevice.value?.name)
            assertEquals("127.0.0.1:${laptop.port}", watcher.pairedDevice.value?.address)

            guard.restoreRememberedPeer()
            watcher.restoreRememberedPeer()
            assertEquals(Role.GUARDED, guard.selectedRole.value)
            assertEquals(LinkSide.LISTENER, guard.linkSide.value)
            assertFalse(guard.pairingCodeOpen.value)
            assertEquals(LinkSide.CONNECTOR, watcher.linkSide.value)
            assertNull(watcher.pairingDetails.value)

            val guardRuntime = awaitVerified(guard, Role.GUARDED)
            awaitVerified(watcher, Role.WATCHER)
            assertEquals(Role.WATCHER, watcher.selectedRole.value)
            assertEquals("Pixel 8", guard.peerName.value)

            guard.restoreRememberedPeer()
            assertSame(guardRuntime, guard.runtime.value)
        } finally {
            watcher.close()
            guard.close()
        }
    }

    @Test
    fun listenerTakesTheOtherRoleAndThePairedDeviceFollowsWithoutACode() = runBlocking {
        val laptop = Device("ThinkPad")
        val phone = Device("Pixel 8")
        val (laptopController, phoneController) = pairWithCode(laptop.launch(), phone.launch(), Role.GUARDED)
        try {
            laptopController.leaveSession()
            laptopController.startWatcherSession()
            assertFalse(laptopController.pairingCodeOpen.value)

            awaitVerified(laptopController, Role.WATCHER)
            awaitVerified(phoneController, Role.GUARDED)
            assertEquals(Role.GUARDED, phoneController.selectedRole.value)
            withTimeout(WAIT_MILLIS) {
                while (decodePeer(phone.peerStore.read())?.role != Role.GUARDED) delay(POLL_MILLIS)
            }
            assertEquals(Role.WATCHER, decodePeer(laptop.peerStore.read())?.role)
        } finally {
            phoneController.close()
            laptopController.close()
        }
    }

    @Test
    fun aBusyConnectorKeepsRunningWhenTheListenerSwitchesRolesAndFollowsOnceIdle() = runBlocking {
        val laptop = Device("ThinkPad")
        val phone = Device("Pixel 8")
        val (laptopController, phoneController) = pairWithCode(laptop.launch(), phone.launch(), Role.GUARDED)
        try {
            // An idle guard sends no heartbeats, so a long link-loss time keeps this watch from raising its alarm.
            assertTrue(phoneController.updateSettings(phoneController.config.value.copy(missedHeartbeatThreshold = 60)))
            val watchRuntime = assertNotNull(phoneController.runtime.value)
            watchRuntime.dispatchWatcher(WatcherEvent.ArmReceived)
            withTimeout(WAIT_MILLIS) {
                watchRuntime.watcherState.first { it is WatcherState.Watching }
            }

            laptopController.leaveSession()
            laptopController.startWatcherSession()
            val client = assertNotNull(phoneController.transport.value)
            withTimeout(WAIT_MILLIS) {
                client.securityFailure.first { it == HandshakeFailure.SAME_ROLE }
            }
            assertEquals(Role.WATCHER, phoneController.selectedRole.value)
            assertTrue(watchRuntime.watcherState.value is WatcherState.Watching)

            watchRuntime.requestDisarm(null)
            awaitVerified(laptopController, Role.WATCHER)
            awaitVerified(phoneController, Role.GUARDED)
            assertEquals(Role.GUARDED, phoneController.selectedRole.value)
        } finally {
            phoneController.close()
            laptopController.close()
        }
    }

    @Test
    fun aForgottenDeviceIsRefusedAndIsNotRestoredOnTheSideThatForgot() = runBlocking {
        val laptop = Device("ThinkPad")
        val phone = Device("Pixel 8")
        val (guard, watcher) = pairWithCode(laptop.launch(), phone.launch(), Role.GUARDED)
        try {
            assertTrue(guard.forgetPairedDevice())
            assertNull(guard.pairedDevice.value)
            assertNull(laptop.peerStore.read())
            assertNull(guard.selectedRole.value)

            guard.startGuardedSession()
            assertTrue(guard.pairingCodeOpen.value)
            val refused = assertNotNull(watcher.transport.value)
            withTimeout(WAIT_MILLIS) {
                refused.securityFailure.first { it == HandshakeFailure.UNKNOWN_PEER }
            }
            assertTrue(guard.pairingCodeOpen.value)

            watcher.leaveSession()
            assertTrue(watcher.forgetPairedDevice())
            assertNull(phone.peerStore.read())
        } finally {
            watcher.close()
            guard.close()
        }

        val relaunched = phone.launch()
        try {
            relaunched.restoreRememberedPeer()
            assertNull(relaunched.linkSide.value)
            assertNull(relaunched.pairedDevice.value)
        } finally {
            relaunched.close()
        }
    }

    @Test
    fun aPairedListenerThatPresentsADifferentKeyIsRefusedAndStaysRemembered() = runBlocking {
        val laptop = Device("ThinkPad")
        val phone = Device("Pixel 8")
        for (controller in pairWithCode(laptop.launch(), phone.launch(), Role.GUARDED)) controller.close()
        laptop.identityStore.clear()

        val guard = laptop.launch()
        val watcher = phone.launch()
        try {
            guard.restoreRememberedPeer()
            watcher.restoreRememberedPeer()
            val refused = assertNotNull(watcher.transport.value)
            withTimeout(WAIT_MILLIS) {
                refused.securityFailure.first { it == HandshakeFailure.UNEXPECTED_PEER }
            }
            assertNull(watcher.selectedRole.value)
            assertNull(watcher.runtime.value)
            assertEquals("ThinkPad", watcher.pairedDevice.value?.name)
            assertFalse(assertNotNull(guard.runtime.value).peerVerified.value)
        } finally {
            watcher.close()
            guard.close()
        }
    }

    @Test
    fun aNewCodeForgetsThePairedDeviceAndAPairingThatCannotBeSavedIsReported() = runBlocking {
        val laptop = Device("ThinkPad")
        val phone = Device("Pixel 8", peerStore = UnwritablePeerStore)
        val (guard, watcher) = pairWithCode(laptop.launch(), phone.launch(), Role.GUARDED, awaitSaved = false)
        try {
            withTimeout(WAIT_MILLIS) {
                watcher.peerStoreError.first { it != null }
                guard.pairedDevice.first { it != null }
            }
            assertEquals("ThinkPad", watcher.pairedDevice.value?.name)

            guard.regeneratePairingCode()
            assertNull(guard.pairedDevice.value)
            assertNull(laptop.peerStore.read())
            assertTrue(guard.pairingCodeOpen.value)
        } finally {
            watcher.close()
            guard.close()
        }
    }

    private class Device(
        val name: String,
        val peerStore: PeerStore = InMemoryPeerStore(),
    ) {
        val identityStore = InMemoryIdentityStore()
        val port: Int = ServerSocket(0).use { it.localPort }

        fun launch(): AppSessionController = AppSessionController(
            sensors = SimulatedSensors().apply { setPower(true) },
            alarmPlayer = SilentAlarmPlayer,
            lanAddressProvider = { "127.0.0.1" },
            identityStore = identityStore,
            peerStore = peerStore,
            requestedServerPort = port,
            deviceNameProvider = { name },
        )
    }

    private suspend fun pairWithCode(
        listener: AppSessionController,
        connector: AppSessionController,
        listenerRole: Role,
        awaitSaved: Boolean = true,
    ): List<AppSessionController> {
        when (listenerRole) {
            Role.GUARDED -> listener.startGuardedSession()
            Role.WATCHER -> listener.startWatcherSession()
        }
        withTimeout(WAIT_MILLIS) { listener.serverReady.first { it } }
        val code = assertNotNull(listener.pairingDetails.value).toPairingCode()
        assertTrue(connector.connectWithCode(code).isSuccess)
        awaitVerified(listener, listenerRole)
        awaitVerified(connector, listenerRole.opposite)
        if (awaitSaved) {
            withTimeout(WAIT_MILLIS) {
                listener.pairedDevice.first { it != null }
                connector.pairedDevice.first { it != null }
            }
        }
        return listOf(listener, connector)
    }

    private suspend fun awaitVerified(controller: AppSessionController, role: Role): GuardRuntime = withTimeout(WAIT_MILLIS) {
        var runtime = controller.runtime.value
        while (runtime == null || runtime.role != role || !runtime.peerVerified.value) {
            delay(POLL_MILLIS)
            runtime = controller.runtime.value
        }
        runtime
    }

    private object UnwritablePeerStore : PeerStore {
        override fun read(): String? = null

        override fun write(encodedPeer: String): Unit = throw IllegalStateException("Storage is read-only.")

        override fun clear() = Unit
    }

    private object SilentAlarmPlayer : AlarmPlayer {
        override fun start() = Unit

        override fun stop() = Unit
    }

    private companion object {
        const val WAIT_MILLIS = 10_000L
        const val POLL_MILLIS = 20L
    }
}
