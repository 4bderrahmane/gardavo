package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Network visibility of handshake messages and encrypted frames. */
class WireCaptureTest {
    /**
     * A visible handshake response confirms that the relay recorded traffic before checking the encrypted
     * messages.
     */
    @Test
    fun bytesOnTheSocketShowNoMessageTypeOrTriggerReason() {
        runBlocking {
            val identity = DeviceIdentity.generate()
            val trust = ListenerTrust()
            val server = WebSocketServerTransport(identity, Role.GUARDED, trust, bindHost = "127.0.0.1", requestedPort = 0)
            val relay = RecordingRelay(targetPort = server.start())
            val pairing =
                PairingDetails(
                    host = "127.0.0.1",
                    port = relay.port,
                    listenerKey = identity.publicKey,
                    token = trust.openPairing(),
                )
            val client =
                WebSocketClientTransport(
                    host = pairing.host,
                    port = pairing.port,
                    identity = DeviceIdentity.generate(),
                    expectation = pairing.toExpectation(),
                    autoReconnect = false,
                )

            try {
                client.connect()
                withTimeout(5_000L) { client.secured.first { it } }
                val sent =
                    listOf(
                        Message.Arming(4_242L),
                        Message.Arm(4_242L),
                        Message.Heartbeat,
                        Message.Trigger(4_242L, TriggerReason.POWER_CHANGED),
                    )
                for (message in sent) {
                    server.send(message)
                    assertEquals(message, withTimeout(5_000L) { client.incoming.first() })
                }

                val captured = relay.fromListener()
                assertTrue("\"type\":\"response\"" in captured, "the key exchange should be visible to the relay")
                assertEquals(sent.size, Regex("\"box\":\"[0-9a-f]+\"").findAll(captured).count())
                listOf("Arming", "Arm\"", "Heartbeat", "Trigger", "POWER_CHANGED", "sessionId", "reason").forEach { word ->
                    assertFalse(word in captured, "'$word' must not be readable on the wire")
                }
            } finally {
                client.close()
                server.close()
                relay.close()
            }
        }
    }

    /** Records the listener's bytes while forwarding traffic in both directions. */
    private class RecordingRelay(
        private val targetPort: Int,
    ) {
        private val loopback = InetAddress.getLoopbackAddress()
        private val accepting = ServerSocket(0, 1, loopback)
        private val recorded = ByteArrayOutputStream()
        private val sockets = mutableListOf<Socket>()

        val port: Int = accepting.localPort

        init {
            thread(isDaemon = true) {
                runCatching {
                    val fromClient = accepting.accept()
                    val toListener = Socket(loopback, targetPort)
                    synchronized(sockets) { sockets += listOf(fromClient, toListener) }
                    thread(isDaemon = true) { pump(fromClient.getInputStream(), toListener.getOutputStream(), record = false) }
                    pump(toListener.getInputStream(), fromClient.getOutputStream(), record = true)
                }
            }
        }

        fun fromListener(): String = synchronized(recorded) { recorded.toString(Charsets.ISO_8859_1) }

        fun close() {
            synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }
            runCatching { accepting.close() }
        }

        private fun pump(
            input: InputStream,
            output: OutputStream,
            record: Boolean,
        ) {
            runCatching {
                val buffer = ByteArray(BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (record) synchronized(recorded) { recorded.write(buffer, 0, read) }
                    output.write(buffer, 0, read)
                    output.flush()
                }
            }
        }

        private companion object {
            const val BUFFER_BYTES = 4_096
        }
    }
}
