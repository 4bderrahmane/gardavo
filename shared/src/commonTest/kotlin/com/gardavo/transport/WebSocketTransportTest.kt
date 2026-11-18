package com.gardavo.transport

import com.gardavo.engine.GuardConfig
import com.gardavo.engine.GuardedState
import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.engine.WatcherState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.HandshakeMessage
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.decodeHandshakeMessage
import com.gardavo.protocol.encodeMessage
import com.gardavo.runtime.GuardRuntime
import com.gardavo.sensors.SensorEvent
import com.gardavo.sensors.SimulatedSensors
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pairing tickets and the WebSocket link between two loopback peers. */
class WebSocketTransportTest {
    /** Checks the exchanged ticket fields and the redaction of the token in diagnostics. */
    @Test
    fun pairingDetailsRoundTripThroughTicketAndRedactTokenInToString() {
        val created =
            PairingDetails(
                host = "192.168.1.25",
                port = 8947,
                listenerKey = DeviceIdentity.generate().publicKey,
                token = PairingToken.generate(),
            )
        val ticket = created.toPairingTicket()
        val parsed = PairingDetails.parseTicket("  ${ticket.uppercase()}  ")

        assertEquals(created, parsed)
        assertEquals(4, ticket.split(':').size)
        assertTrue("REDACTED" in created.toString())
        assertFalse(created.token.encodeToHex() in created.toString())
        assertFalse(created.token.encodeToHex() in created.toMaskedTicket())
        assertTrue(created.toMaskedTicket().startsWith("192.168.1.25:8947:"))
        val expectation = assertIs<PeerExpectation.FirstPairing>(created.toExpectation())
        assertEquals(created.listenerKey, expectation.listenerKey)
        assertEquals(created.token, expectation.token)
    }

    /** A paired client can exchange messages and reconnect after its one-time token is spent. */
    @Test
    fun webSocketServerAndClientSecureTheLinkExchangeMessagesAndReconnectWithoutTheToken() {
        runBlocking {
            val listener = Listener()
            val pairing = listener.openPairing()
            val phone = DeviceIdentity.generate()
            val client = clientFor(pairing, phone, autoReconnect = true)

            try {
                assertFalse(listener.server.connected.value || listener.server.secured.value)
                assertFalse(client.connected.value || client.secured.value)

                assertTrue(client.awaitConnected(timeoutMillis = 5_000L))
                withTimeout(5_000L) {
                    client.secured.first { it }
                    listener.server.secured.first { it }
                }
                assertTrue(listener.server.connected.value && client.connected.value)
                assertEquals(phone.publicKey, listener.trust.knownPeer)
                assertFalse(listener.trust.isPairingOpen)
                assertNull(client.securityFailure.value)
                assertNull(listener.server.securityFailure.value)

                listener.server.send(Message.Trigger(1L, TriggerReason.POWER_CHANGED))
                assertEquals(
                    Message.Trigger(1L, TriggerReason.POWER_CHANGED),
                    withTimeout(5_000L) { client.incoming.first() },
                )
                client.send(Message.Disarm(1L))
                assertEquals(Message.Disarm(1L), withTimeout(5_000L) { listener.server.incoming.first() })

                // The token is spent, so the reconnect succeeds only because each side remembers the other.
                listener.server.disconnectPeer()
                withTimeout(5_000L) {
                    client.secured.first { !it }
                    client.secured.first { it }
                    listener.server.secured.first { it }
                }
                listener.server.send(Message.Arm(2L))
                assertEquals(Message.Arm(2L), withTimeout(5_000L) { client.incoming.first() })
            } finally {
                client.close()
                listener.server.close()
            }
        }
    }

    /** Sockets without the ticket are refused and the paired session stays usable. */
    @Test
    fun unverifiedSecondConnectionLeavesEstablishedPairingIntact() {
        runBlocking {
            val listener = Listener()
            val pairing = listener.openPairing()
            val phone = DeviceIdentity.generate()
            val legitimateClient = clientFor(pairing, phone)
            val guessedTicket = pairing.copy(token = PairingToken.generate())
            val intruderClient = clientFor(guessedTicket, DeviceIdentity.generate())
            val staleClient =
                WebSocketClientTransport(
                    host = pairing.host,
                    port = pairing.port,
                    identity = DeviceIdentity.generate(),
                    expectation = PeerExpectation.KnownPeer(pairing.listenerKey),
                    autoReconnect = false,
                )

            try {
                legitimateClient.connect()
                withTimeout(5_000L) {
                    legitimateClient.secured.first { it }
                    listener.server.secured.first { it }
                }

                intruderClient.connect()
                staleClient.connect()
                withTimeout(5_000L) {
                    intruderClient.securityFailure.first { it == HandshakeFailure.BAD_TOKEN }
                    staleClient.securityFailure.first { it == HandshakeFailure.UNKNOWN_PEER }
                }
                intruderClient.send(Message.Disarm(1L))
                assertFalse(intruderClient.secured.value || staleClient.secured.value)

                val rejection = sendUnsecured(pairing, encodeMessage(Message.Disarm(1L)))
                assertEquals(HandshakeFailure.MALFORMED, rejection)

                assertTrue(listener.server.secured.value)
                assertNull(listener.server.securityFailure.value)
                assertEquals(phone.publicKey, listener.trust.knownPeer)
                listener.server.send(Message.Heartbeat)
                assertEquals(Message.Heartbeat, withTimeout(5_000L) { legitimateClient.incoming.first() })
                assertNull(withTimeoutOrNull(300L) { listener.server.incoming.first() })
            } finally {
                staleClient.close()
                intruderClient.close()
                legitimateClient.close()
                listener.server.close()
            }
        }
    }

    /** Each refusal is reported on both ends and that a silent socket is closed. */
    @Test
    fun wrongListenerSameRoleAndSilentSocketsAreRefused() {
        runBlocking {
            val listener = Listener(handshakeTimeoutMillis = 400L)
            val pairing = listener.openPairing()
            val otherLaptop = DeviceIdentity.generate()
            val wrongListener = clientFor(pairing.copy(listenerKey = otherLaptop.publicKey), DeviceIdentity.generate())
            val sameRole = clientFor(pairing, DeviceIdentity.generate(), role = Role.GUARDED)

            try {
                wrongListener.connect()
                withTimeout(5_000L) {
                    wrongListener.securityFailure.first { it == HandshakeFailure.UNEXPECTED_PEER }
                    listener.server.securityFailure.first { it == HandshakeFailure.UNEXPECTED_PEER }
                }

                sameRole.connect()
                withTimeout(5_000L) {
                    sameRole.securityFailure.first { it == HandshakeFailure.SAME_ROLE }
                    listener.server.securityFailure.first { it == HandshakeFailure.SAME_ROLE }
                }

                // A socket that connects and says nothing is closed after the time limit.
                assertNull(sendUnsecured(pairing, frame = null))
                withTimeout(5_000L) {
                    listener.server.securityFailure.first { it == HandshakeFailure.NO_ANSWER }
                    listener.server.connected.first { !it }
                }
                assertFalse(listener.server.secured.value)
                assertNull(listener.trust.knownPeer)
                assertTrue(listener.trust.isPairingOpen)
            } finally {
                sameRole.close()
                wrongListener.close()
                listener.server.close()
            }
        }
    }

    /** Covers address selection, ticket validation, and busy-port fallback. */
    @Test
    fun lanAddressSelectionAndTicketValidationHandleMalformedInputsAndPortFallback() {
        runBlocking {
            val candidates =
                listOf(
                    LanAddressCandidate(interfaceName = "lo", address = "127.0.0.1", isLoopback = true),
                    LanAddressCandidate(interfaceName = "docker0", address = "172.17.0.1"),
                    LanAddressCandidate(interfaceName = "eth0", address = "169.254.10.20"),
                    LanAddressCandidate(interfaceName = "wlan0", address = "192.168.1.42"),
                )
            assertEquals("192.168.1.42", selectPreferredLanAddress(candidates))
            assertEquals(PairingDetails.DEFAULT_HOST, selectPreferredLanAddress(emptyList()))

            val key = DeviceIdentity.generate().publicKey
            val token = PairingToken.generate()
            val lanPairing =
                PairingDetails.createForLan(
                    lanAddressProvider = { "10.0.0.18" },
                    port = 9123,
                    listenerKey = key,
                    token = token,
                )
            assertEquals("10.0.0.18", lanPairing.host)
            assertEquals(9123, lanPairing.port)

            val keyHex = key.encodeToHex()
            val tokenHex = token.encodeToHex()
            assertTrue(PairingDetails.parseTicketResult("192.168.1.1:8947:$keyHex:$tokenHex").isSuccess)
            assertTrue(PairingDetails.parseTicketResult("").isFailure)
            assertTrue(PairingDetails.parseTicketResult("missing-colons").isFailure)
            assertTrue(PairingDetails.parseTicketResult("192.168.1.1:8947:$tokenHex").isFailure)
            assertTrue(PairingDetails.parseTicketResult("192.168.1.1:notaport:$keyHex:$tokenHex").isFailure)
            assertTrue(PairingDetails.parseTicketResult("192.168.1.1:8947:$keyHex:short").isFailure)
            assertTrue(PairingDetails.parseTicketResult("192.168.1.1:8947:${keyHex.drop(2)}:$tokenHex").isFailure)
            assertTrue(PairingDetails.parseTicketResult("192.168.1.1:70000:$keyHex:$tokenHex").isFailure)
            assertTrue(PairingDetails.parseTicketResult(":8947:$keyHex:$tokenHex").isFailure)

            // Occupy the requested port to force ephemeral-port fallback.
            val primaryServer = Listener().server
            val occupiedPort = primaryServer.start()
            val fallbackServer = Listener(requestedPort = occupiedPort).server
            val fallbackPort = fallbackServer.start()
            try {
                assertTrue(fallbackPort > 0)
                assertNotEquals(occupiedPort, fallbackPort)
                assertEquals(fallbackPort, fallbackServer.listeningPort)
            } finally {
                fallbackServer.close()
                primaryServer.close()
            }

            // An unreachable endpoint should report a connection error.
            val unreachableClient = clientFor(lanPairing.copy(host = "127.0.0.1", port = 1), DeviceIdentity.generate())
            try {
                assertFalse(unreachableClient.awaitConnected(timeoutMillis = 300L))
                withTimeout(2_000L) {
                    unreachableClient.lastError.first { it != null }
                }
                assertNotNull(unreachableClient.lastError.value)
                assertNull(unreachableClient.securityFailure.value)
            } finally {
                unreachableClient.close()
            }
        }
    }

    /** Listener startup reports the actual port after a bind conflict. */
    @Test
    fun busyPortFallsBackToAFreeOneWithoutRaisingAnUncaughtException() =
        runTest {
            // runTest fails this test if the fallback leaks an uncaught coroutine exception.
            withContext(Dispatchers.Default) {
                val primaryServer = Listener().server
                val occupiedPort = primaryServer.start()
                val fallback = Listener(requestedPort = occupiedPort)
                try {
                    val pairing = fallback.openPairing()
                    assertNotEquals(occupiedPort, pairing.port)
                    val client = clientFor(pairing, DeviceIdentity.generate())
                    try {
                        assertTrue(client.awaitConnected(timeoutMillis = 5_000L))
                        withTimeout(5_000L) { client.secured.first { it } }
                    } finally {
                        client.close()
                    }
                    delay(UNCAUGHT_EXCEPTION_SETTLE_MILLIS)
                } finally {
                    fallback.server.close()
                    primaryServer.close()
                }
            }
        }

    /** Pairing, arming, and remote disarm over a loopback socket. */
    @Test
    fun twoGuardRuntimesCompleteAuthenticatedSessionAndConfirmedDisarmOverWebSocket() {
        runBlocking {
            val config =
                GuardConfig(
                    countdownMillis = 60L,
                    graceMillis = 80L,
                    heartbeatMillis = 100L,
                    missedHeartbeatThreshold = 3,
                )
            val listener = Listener()
            val pairing = listener.openPairing()
            val parsedPairing = PairingDetails.parseTicket(pairing.toPairingTicket())

            val sensors = SimulatedSensors().apply { setPower(true) }
            val noOpAlarm =
                object : AlarmPlayer {
                    override fun start() = Unit

                    override fun stop() = Unit
                }
            val guarded =
                GuardRuntime(
                    role = Role.GUARDED,
                    config = config,
                    sensors = sensors,
                    transport = listener.server,
                    alarmPlayer = noOpAlarm,
                    tickIntervalMillis = 20L,
                )

            // Try the wrong token before the intended watcher uses the ticket.
            val wrongClient = clientFor(pairing.copy(token = PairingToken.generate()), DeviceIdentity.generate())
            val wrongWatcher =
                GuardRuntime(
                    role = Role.WATCHER,
                    config = config,
                    sensors = SimulatedSensors(),
                    transport = wrongClient,
                    alarmPlayer = noOpAlarm,
                    tickIntervalMillis = 20L,
                )
            try {
                wrongClient.connect()
                withTimeout(5_000L) {
                    wrongWatcher.peerAuthFailed.first { it }
                    guarded.peerAuthFailed.first { it }
                }
                assertFalse(wrongWatcher.peerVerified.value)
                assertFalse(guarded.peerVerified.value)
            } finally {
                wrongWatcher.close()
                wrongClient.close()
            }

            // Reuse the valid ticket after the refusal.
            val client = clientFor(parsedPairing, DeviceIdentity.generate(), autoReconnect = true)
            val watcher =
                GuardRuntime(
                    role = Role.WATCHER,
                    config = config,
                    sensors = SimulatedSensors(),
                    transport = client,
                    alarmPlayer = noOpAlarm,
                    tickIntervalMillis = 20L,
                )

            try {
                assertTrue(client.awaitConnected(timeoutMillis = 5_000L))
                withTimeout(5_000L) {
                    guarded.peerVerified.first { it }
                    watcher.peerVerified.first { it }
                    guarded.peerAuthFailed.first { !it }
                }
                assertFalse(watcher.peerAuthFailed.value)

                // Wait for the arm announcement to reach the watcher.
                guarded.requestArm(pin = "7531")
                withTimeout(5_000L) {
                    guarded.guardedState.first { it is GuardedState.Armed }
                    watcher.watcherState.first { it is WatcherState.Watching }
                }

                // The watcher alarms on the trigger while the guard waits for its grace period to expire.
                sensors.emit(SensorEvent.MotionDetected)
                withTimeout(5_000L) {
                    watcher.watcherState.first { it == WatcherState.Alarm(TriggerReason.MOTION) }
                    guarded.guardedState.first { it == GuardedState.Alarm(TriggerReason.MOTION) }
                }

                // Wait for remote disarm confirmation on both devices.
                watcher.requestDisarm()
                withTimeout(5_000L) {
                    guarded.guardedState.first { it == GuardedState.Idle }
                    watcher.watcherState.first { it == WatcherState.NotWatching }
                    watcher.remoteDisarmPending.first { !it }
                }
            } finally {
                watcher.close()
                client.close()
                guarded.close()
                listener.server.close()
            }
        }
    }

    /** A listening device on loopback with its own identity and trust. */
    private class Listener(
        requestedPort: Int = 0,
        handshakeTimeoutMillis: Long = 5_000L,
    ) {
        val identity = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val server =
            WebSocketServerTransport(
                identity = identity,
                role = Role.GUARDED,
                trust = trust,
                bindHost = "127.0.0.1",
                requestedPort = requestedPort,
                handshakeTimeoutMillis = handshakeTimeoutMillis,
            )

        suspend fun openPairing(): PairingDetails =
            PairingDetails(
                host = "127.0.0.1",
                port = server.start(),
                listenerKey = identity.publicKey,
                token = trust.openPairing(),
            )
    }

    private fun clientFor(
        pairing: PairingDetails,
        identity: DeviceIdentity,
        role: Role = Role.WATCHER,
        autoReconnect: Boolean = false,
    ) = WebSocketClientTransport(
        host = pairing.host,
        port = pairing.port,
        identity = identity,
        expectation = pairing.toExpectation(),
        role = role,
        autoReconnect = autoReconnect,
        reconnectDelayMillis = 50L,
    )

    /**
     * Sends an optional frame on a bare socket and reads the rejection reason, or null if the listener closes
     * silently.
     */
    private suspend fun sendUnsecured(
        pairing: PairingDetails,
        frame: String?,
    ): HandshakeFailure? {
        val http = HttpClient(CIO) { install(WebSockets) }
        try {
            var reason: HandshakeFailure? = null
            http.webSocket(host = pairing.host, port = pairing.port, path = PairingDetails.WEBSOCKET_PATH) {
                if (frame != null) send(Frame.Text(frame))
                for (received in incoming) {
                    if (received is Frame.Text) {
                        val notice = decodeHandshakeMessage(received.readText())
                        reason = assertIs<HandshakeMessage.Rejected>(notice).reason
                    }
                }
            }
            return reason
        } finally {
            http.close()
        }
    }

    private companion object {
        const val UNCAUGHT_EXCEPTION_SETTLE_MILLIS = 300L
    }
}
