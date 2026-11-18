package com.gardavo.runtime

import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.Message
import com.gardavo.transport.Transport
import com.gardavo.transport.inMemoryTransportPair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Peer delivery, link notifications, authentication state, and send failures. */
@OptIn(ExperimentalCoroutinesApi::class)
class PeerChannelTest {
    /** Messages reach the peer in order and that verification follows the secured link. */
    @Test
    fun sentMessagesReachThePeerInOrderWhileTheLinkIsSecured() =
        runTest {
            val link = inMemoryTransportPair()
            val sender = PeerChannel(link.first)
            val receiver = PeerChannel(link.second)
            val received = mutableListOf<Message>()
            receiver.start(backgroundScope, onLinkUp = {}, onPayload = { received += it })
            runCurrent()

            sender.send(Message.Heartbeat)
            sender.send(Message.Arming(sessionId = 2L))
            runCurrent()

            assertEquals(listOf(Message.Heartbeat, Message.Arming(sessionId = 2L)), received)
            assertTrue(receiver.peerVerified.value)
            assertFalse(receiver.peerAuthFailed.value)

            link.cutLink()
            runCurrent()
            assertFalse(receiver.peerVerified.value)
            sender.send(Message.Heartbeat)
            runCurrent()
            assertEquals(2, received.size)
        }

    /** The callback runs once for each connection that becomes secured. */
    @Test
    fun linkUpCallbackRunsEachTimeAConnectionBecomesSecured() =
        runTest {
            val transport = ControlledTransport()
            val channel = PeerChannel(transport)
            var linkUps = 0
            channel.start(backgroundScope, onLinkUp = { linkUps++ }, onPayload = {})
            runCurrent()
            assertEquals(0, linkUps)

            // A socket that is open but not yet secured must not trigger the state sync.
            transport.connected.value = true
            runCurrent()
            assertEquals(0, linkUps)

            transport.secured.value = true
            runCurrent()
            assertEquals(1, linkUps)

            transport.secured.value = false
            runCurrent()
            transport.secured.value = true
            runCurrent()
            assertEquals(2, linkUps)
        }

    /** A refused or unanswered key exchange is reported until a connection is secured. */
    @Test
    fun refusedConnectionIsReportedUntilAConnectionIsSecured() =
        runTest {
            val transport = ControlledTransport()
            val channel = PeerChannel(transport)
            channel.start(backgroundScope, onLinkUp = {}, onPayload = {})
            runCurrent()
            assertFalse(channel.peerAuthFailed.value)

            transport.securityFailure.value = HandshakeFailure.NO_ANSWER
            runCurrent()
            assertTrue(channel.peerAuthFailed.value)
            assertFalse(channel.peerVerified.value)

            transport.securityFailure.value = HandshakeFailure.BAD_TOKEN
            runCurrent()
            assertTrue(channel.peerAuthFailed.value)

            transport.securityFailure.value = null
            transport.secured.value = true
            runCurrent()
            assertFalse(channel.peerAuthFailed.value)
            assertTrue(channel.peerVerified.value)
        }

    /** A failing transport does not throw to the caller. */
    @Test
    fun failedSendIsSwallowed() =
        runTest {
            val failures =
                listOf<Throwable>(
                    IllegalStateException("Socket closed"),
                    CancellationException("Channel was cancelled"),
                )
            for (failure in failures) {
                val transport = ControlledTransport(onSend = { throw failure })
                PeerChannel(transport).send(Message.Heartbeat)
                assertEquals(1, transport.sendAttempts)
            }
        }

    /** Cancelling the sending coroutine still cancels it. */
    @Test
    fun cancellingTheSenderPropagatesThroughSend() =
        runTest {
            val channel = PeerChannel(ControlledTransport(onSend = { awaitCancellation() }))
            var sendReturned = false
            val sender =
                launch {
                    channel.send(Message.Heartbeat)
                    sendReturned = true
                }
            runCurrent()

            sender.cancel()
            runCurrent()
            assertTrue(sender.isCancelled)
            assertFalse(sendReturned)
        }

    /** A second start is refused instead of splitting the inbound stream. */
    @Test
    fun aChannelCanOnlyBeStartedOnce() =
        runTest {
            val channel = PeerChannel(inMemoryTransportPair().first)
            channel.start(backgroundScope, onLinkUp = {}, onPayload = {})
            assertFailsWith<IllegalStateException> {
                channel.start(backgroundScope, onLinkUp = {}, onPayload = {})
            }
        }

    /** A transport whose connection flags the test sets by hand. */
    private class ControlledTransport(
        private val onSend: suspend () -> Unit = {},
    ) : Transport {
        var sendAttempts = 0
            private set

        override val incoming: Flow<Message> = emptyFlow()
        override val connected = MutableStateFlow(false)
        override val secured = MutableStateFlow(false)
        override val securityFailure = MutableStateFlow<HandshakeFailure?>(null)

        override suspend fun send(message: Message) {
            sendAttempts++
            onSend()
        }
    }
}
