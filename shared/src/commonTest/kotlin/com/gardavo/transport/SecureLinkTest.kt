package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.HandshakeMessage
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.SecureConnection
import com.gardavo.protocol.decodeHandshakeMessage
import com.gardavo.protocol.encodeMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The shared connection loop handles handshake deadlines and delivers authenticated messages. */
@OptIn(ExperimentalCoroutinesApi::class)
class SecureLinkTest {
    private val laptop = DeviceIdentity.generate()
    private val phone = DeviceIdentity.generate()

    /** A peer that never speaks is given up after the time limit. */
    @Test
    fun silentPeerIsGivenUpAfterTheHandshakeTimeout() =
        runTest {
            val sent = mutableListOf<String>()
            var secured = false

            val failure =
                SecureConnection.listener(laptop, Role.GUARDED, ListenerTrust()).serve(
                    nextFrame = { awaitCancellation() },
                    sendFrame = { sent += it },
                    handshakeTimeoutMillis = 5_000L,
                    onSecured = { secured = true },
                    onMessage = {},
                )

            assertEquals(HandshakeFailure.NO_ANSWER, failure)
            assertEquals(5_000L, testScheduler.currentTime)
            assertTrue(sent.isEmpty())
            assertFalse(secured)
        }

    /** A refused connector is told why, and that nothing it sends is delivered. */
    @Test
    fun refusedPeerIsToldWhyAndDeliversNothing() =
        runTest {
            val trust = ListenerTrust()
            trust.openPairing()
            val toListener = Channel<String>(Channel.UNLIMITED)
            val toConnector = Channel<String>(Channel.UNLIMITED)
            val delivered = mutableListOf<Message>()
            val guess = PeerExpectation.FirstPairing(laptop.publicKey, PairingToken.generate())

            val connector =
                launch {
                    SecureConnection.connector(phone, guess).serve(
                        nextFrame = { toConnector.receiveCatching().getOrNull() },
                        sendFrame = { toListener.send(it) },
                        handshakeTimeoutMillis = 5_000L,
                        onSecured = {},
                        onMessage = {},
                    )
                }
            val failure =
                SecureConnection.listener(laptop, Role.GUARDED, trust).serve(
                    nextFrame = { toListener.receiveCatching().getOrNull() },
                    sendFrame = { toConnector.send(it) },
                    handshakeTimeoutMillis = 5_000L,
                    onSecured = {},
                    onMessage = { delivered += it },
                )
            connector.join()

            assertEquals(HandshakeFailure.BAD_TOKEN, failure)
            assertTrue(delivered.isEmpty())
            assertNull(trust.knownPeer)
            assertTrue(trust.isPairingOpen)
        }

    /** A plain message sent in place of the key exchange is refused and answered. */
    @Test
    fun plainMessageBeforeTheKeyExchangeIsRefused() =
        runTest {
            val frames = Channel<String>(Channel.UNLIMITED)
            val sent = mutableListOf<String>()
            val delivered = mutableListOf<Message>()
            frames.send(encodeMessage(Message.Disarm(1L)))

            val failure =
                SecureConnection.listener(laptop, Role.GUARDED, ListenerTrust(knownPeer = phone.publicKey)).serve(
                    nextFrame = { frames.receiveCatching().getOrNull() },
                    sendFrame = { sent += it },
                    handshakeTimeoutMillis = 5_000L,
                    onSecured = {},
                    onMessage = { delivered += it },
                )

            assertEquals(HandshakeFailure.MALFORMED, failure)
            assertTrue(delivered.isEmpty())
            val notice = assertIs<HandshakeMessage.Rejected>(decodeHandshakeMessage(sent.single()))
            assertEquals(HandshakeFailure.MALFORMED, notice.reason)
        }

    /** Two sides secure the link, deliver in order, and end quietly when it closes. */
    @Test
    fun securedLinkDeliversMessagesUntilTheConnectionCloses() =
        runTest {
            val trust = ListenerTrust(knownPeer = phone.publicKey)
            val toListener = Channel<String>(Channel.UNLIMITED)
            val toConnector = Channel<String>(Channel.UNLIMITED)
            val atListener = mutableListOf<Message>()
            val listenerSide = SecureConnection.listener(laptop, Role.GUARDED, trust)
            val connectorSide = SecureConnection.connector(phone, PeerExpectation.KnownPeer(laptop.publicKey))

            val connector =
                launch {
                    val end =
                        connectorSide.serve(
                            nextFrame = { toConnector.receiveCatching().getOrNull() },
                            sendFrame = { toListener.send(it) },
                            handshakeTimeoutMillis = 5_000L,
                            onSecured = {
                                toListener.send(checkNotNull(connectorSide.seal(Message.Heartbeat)))
                                toListener.send(checkNotNull(connectorSide.seal(Message.Disarm(2L))))
                                toListener.close()
                            },
                            onMessage = {},
                        )
                    assertNull(end)
                }
            val end =
                listenerSide.serve(
                    nextFrame = { toListener.receiveCatching().getOrNull() },
                    sendFrame = { toConnector.send(it) },
                    handshakeTimeoutMillis = 5_000L,
                    onSecured = { result -> assertEquals(phone.publicKey, result.peerIdentity) },
                    onMessage = { atListener += it },
                )
            toConnector.close()
            connector.join()

            assertNull(end)
            assertEquals(listOf(Message.Heartbeat, Message.Disarm(2L)), atListener)
        }
}
