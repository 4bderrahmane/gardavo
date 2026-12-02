package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import com.gardavo.platform.SystemTimeProvider
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.ListenerTrust
import com.gardavo.protocol.Message
import com.gardavo.protocol.PairingToken
import com.gardavo.relay.RelayBindAddress
import com.gardavo.relay.gardavoRelay
import com.gardavo.relay.relayBindAddress
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.url
import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets

class RelayTransportTest {
    private fun server(port: Int, module: Application.() -> Unit = { gardavoRelay() }) =
        embeddedServer(CIO, host = "127.0.0.1", port = port, module = module).start(wait = false)

    @Test
    fun relayLogsBothSocketsAndFailuresUnderAnIndependentRoomId() = runBlocking {
        val relay = server(0)
        val port = relay.engine.resolvedConnectors().single().port
        val client = HttpClient(ClientCIO) { install(ClientWebSockets) }
        val keys = RelayRoomKeys()
        val payload = "private frame contents"
        val output = ByteArrayOutputStream()
        val stderr = System.err
        try {
            System.setErr(PrintStream(output, true, Charsets.UTF_8))
            withTimeout(10_000) {
                client.webSocket("ws://127.0.0.1:$port/relay/join", { bearerAuth(keys.joinTicket) }) {
                    assertEquals("Room unavailable", closeReason.await()?.message)
                }
                client.webSocket("ws://127.0.0.1:$port/relay/listen", { bearerAuth(keys.ownerTicket) }) {
                    val listener = this
                    assertEquals("WAITING", incoming.nextText())
                    client.webSocket("ws://127.0.0.1:$port/relay/join", { bearerAuth(keys.joinTicket) }) {
                        assertEquals("READY", incoming.nextText())
                        assertEquals("READY", listener.incoming.nextText())
                        send(Frame.Text(payload))
                        assertEquals(payload, listener.incoming.nextText())
                        send(Frame.Binary(true, byteArrayOf(1)))
                        closeReason.await()
                    }
                }
            }
        } finally {
            try {
                client.close()
                relay.stop(0, 500)
            } finally {
                System.setErr(stderr)
            }
        }
        val logs = output.toString(Charsets.UTF_8)
        val room = assertNotNull(Regex("""room_opened room=([0-9a-f-]{36})""").find(logs)).groupValues[1]
        assertTrue("socket_refused side=guest reason=room_missing" in logs)
        assertTrue("sockets_connected room=$room" in logs)
        assertTrue("frame_rejected room=$room direction=guest_to_listener" in logs)
        assertTrue("room_closed room=$room" in logs)
        assertTrue(listOf(keys.ownerTicket, keys.joinTicket, payload, "Authorization").none { it in logs })
    }

    @Test
    fun onlyThePairedDevicesExchangeMessagesAndReconnectAfterTheRelayRestarts() = runBlocking {
        var relay = server(0)
        val endpoint =
            RelayEndpoint(
                "127.0.0.1",
                relay.engine
                    .resolvedConnectors()
                    .single()
                    .port,
                false,
            )
        val keys = RelayRoomKeys()
        val identity = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val role = Role.GUARDED
        val details =
            PairingDetails(
                endpoint.host,
                endpoint.port,
                identity.publicKey,
                trust.openPairing(SystemTimeProvider.nowMillis()),
                role,
                RelayRoute(tls = false, joinTicket = keys.joinTicket),
            )
        val listener = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this)
        val guest = WebSocketClientTransport.fromCode(details, DeviceIdentity.generate(), this)
        val invalidCode = details.copy(token = PairingToken.generate())
        val stranger = WebSocketClientTransport.fromCode(invalidCode, DeviceIdentity.generate(), this)
        try {
            withTimeout(25_000) {
                listener.connect()
                listener.relayRegistered.first { it }
                delay(DEFAULT_HANDSHAKE_TIMEOUT_MILLIS + 100)
                assertTrue(listener.relayRegistered.value)
                assertFalse(listener.connected.value)
                stranger.connect()
                stranger.securityFailure.first { it == HandshakeFailure.BAD_TOKEN }
                assertTrue(trust.pairingOpen.value)

                guest.connect()
                guest.secured.first { it }
                listener.secured.first { it }
                assertFalse(trust.pairingOpen.value)
                stranger.retry()
                stranger.lastError.first { it != null }
                assertFalse(stranger.secured.value)
                stranger.close()
                val trigger = Message.Trigger(1, TriggerReason.POWER_CHANGED)
                listener.send(trigger)
                assertEquals(trigger, guest.incoming.first())

                relay.stop(0, 500)
                guest.secured.first { !it }
                listener.secured.first { !it }
                guest.send(Message.Disarm(1))
                relay = server(endpoint.port)
                guest.secured.first { it }
                listener.secured.first { it }
                assertNotNull(trust.knownPeer)
                guest.send(Message.Disarm(2))
                assertEquals(Message.Disarm(2), listener.incoming.first())
            }
        } finally {
            stranger.close()
            guest.close()
            listener.close()
            relay.stop(0, 500)
        }
    }

    @Test
    fun listenerStaysRegisteredWithoutAnErrorWhileTheRelayClosesItsUnusedRoom() = runBlocking {
        val relay = server(0) { gardavoRelay(waitForGuestMillis = 200) }
        val endpoint =
            RelayEndpoint(
                "127.0.0.1",
                relay.engine
                    .resolvedConnectors()
                    .single()
                    .port,
                false,
            )
        val keys = RelayRoomKeys()
        val identity = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val role = Role.WATCHER
        val details =
            PairingDetails(
                endpoint.host,
                endpoint.port,
                identity.publicKey,
                trust.openPairing(SystemTimeProvider.nowMillis()),
                role,
                RelayRoute(tls = false, joinTicket = keys.joinTicket),
            )
        val listener = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this)
        val guest = WebSocketClientTransport.fromCode(details, DeviceIdentity.generate(), this)
        try {
            withTimeout(15_000) {
                listener.connect()
                listener.relayRegistered.first { it }
                val glitches = mutableListOf<Pair<Boolean, String?>>()
                val recorder =
                    launch {
                        combine(listener.relayRegistered, listener.lastError, ::Pair)
                            .collect { if (!it.first || it.second != null) glitches += it }
                    }
                delay(1_500)
                recorder.cancel()
                assertEquals(emptyList(), glitches)

                guest.connect()
                guest.secured.first { it }
                listener.secured.first { it }
                assertFalse(trust.pairingOpen.value)
            }
        } finally {
            guest.close()
            listener.close()
            relay.stop(0, 500)
        }
    }

    @Test
    fun reconnectingOwnerReplacesAStaleRoomAndLetsTheGuestReconnect() = runBlocking {
        val relay = server(0) { gardavoRelay(pingPeriodMillis = 60_000, pingTimeoutMillis = 60_000) }
        val endpoint =
            RelayEndpoint(
                "127.0.0.1",
                relay.engine
                    .resolvedConnectors()
                    .single()
                    .port,
                false,
            )
        val keys = RelayRoomKeys()
        val identity = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val role = Role.GUARDED
        val details =
            PairingDetails(
                endpoint.host,
                endpoint.port,
                identity.publicKey,
                trust.openPairing(SystemTimeProvider.nowMillis()),
                role,
                RelayRoute(tls = false, joinTicket = keys.joinTicket),
            )
        val rawClient = HttpClient(ClientCIO) { install(ClientWebSockets) }
        val listener = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this)
        val replacement = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this)
        val guest = WebSocketClientTransport.fromCode(details, DeviceIdentity.generate(), this)
        try {
            withTimeout(15_000) {
                val staleWaiting = CompletableDeferred<Unit>()
                val staleClosed = CompletableDeferred<Unit>()
                val staleJob =
                    launch {
                        rawClient.webSocket(
                            request = {
                                url("ws", endpoint.host, endpoint.port, "/relay/listen")
                                bearerAuth(keys.ownerTicket)
                            },
                        ) {
                            assertEquals("WAITING", incoming.nextText())
                            staleWaiting.complete(Unit)
                            incoming.nextText()
                        }
                        staleClosed.complete(Unit)
                    }
                staleWaiting.await()

                listener.connect()
                staleClosed.await()
                listener.relayRegistered.first { it }
                staleJob.join()

                guest.connect()
                guest.secured.first { it }
                listener.secured.first { it }
                listener.send(Message.Trigger(1, TriggerReason.POWER_CHANGED))
                assertEquals(Message.Trigger(1, TriggerReason.POWER_CHANGED), guest.incoming.first())

                // Replacing an actively bridged room must close the old pair and let the guest reconnect on its own.
                replacement.connect()
                listener.secured.first { !it }
                listener.close()
                replacement.secured.first { it }
                guest.secured.first { it }
                guest.send(Message.Disarm(1))
                assertEquals(Message.Disarm(1), replacement.incoming.first())
            }
        } finally {
            guest.close()
            replacement.close()
            listener.close()
            rawClient.close()
            relay.stop(0, 500)
        }
    }

    @Test
    fun silentlyDroppedGuestFreesTheRoomAfterKeepAliveTimeout() = runBlocking {
        val relay = server(0) { gardavoRelay(pingPeriodMillis = 150, pingTimeoutMillis = 300) }
        val endpoint =
            RelayEndpoint(
                "127.0.0.1",
                relay.engine
                    .resolvedConnectors()
                    .single()
                    .port,
                false,
            )
        val keys = RelayRoomKeys()
        val identity = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val role = Role.GUARDED
        val details =
            PairingDetails(
                endpoint.host,
                endpoint.port,
                identity.publicKey,
                trust.openPairing(SystemTimeProvider.nowMillis()),
                role,
                RelayRoute(tls = false, joinTicket = keys.joinTicket),
            )
        val rawClient = HttpClient(ClientCIO) { install(ClientWebSockets) }
        val listener = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this)
        val guest = WebSocketClientTransport.fromCode(details, DeviceIdentity.generate(), this)
        var silentSocket: Socket? = null
        try {
            withTimeout(10_000) {
                val waiting = CompletableDeferred<Unit>()
                val ready = CompletableDeferred<Unit>()
                val listenerClosed = CompletableDeferred<Unit>()
                val listenerJob =
                    launch {
                        rawClient.webSocket(
                            request = {
                                url("ws", endpoint.host, endpoint.port, "/relay/listen")
                                bearerAuth(keys.ownerTicket)
                            },
                        ) {
                            assertEquals("WAITING", incoming.nextText())
                            waiting.complete(Unit)
                            assertEquals("READY", incoming.nextText())
                            ready.complete(Unit)
                            incoming.nextText()
                        }
                        listenerClosed.complete(Unit)
                    }
                waiting.await()

                // A raw upgraded socket that stops reading never answers pings, simulating a silent drop.
                silentSocket = openSilentWebSocket(endpoint.host, endpoint.port, "/relay/join", keys.joinTicket)
                ready.await()
                withTimeout(3_000) { listenerClosed.await() }
                listenerJob.join()

                listener.connect()
                listener.relayRegistered.first { it }
                guest.connect()
                guest.secured.first { it }
                listener.secured.first { it }
                listener.send(Message.Heartbeat)
                assertEquals(Message.Heartbeat, guest.incoming.first())
            }
        } finally {
            runCatching { silentSocket?.close() }
            guest.close()
            listener.close()
            rawClient.close()
            relay.stop(0, 500)
        }
    }

    private suspend fun openSilentWebSocket(
        host: String,
        port: Int,
        path: String,
        bearerToken: String,
    ): Socket = withContext(Dispatchers.IO) {
        val socket = Socket(host, port)
        val wsKey = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
        val request =
            "GET $path HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $wsKey\r\n" +
                "Sec-WebSocket-Version: 13\r\n" +
                "Authorization: Bearer $bearerToken\r\n\r\n"
        socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().flush()
        val input = socket.getInputStream()
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val byte = input.read()
            check(byte >= 0) { "Socket closed before WebSocket upgrade completed." }
            header.append(byte.toChar())
        }
        check(header.startsWith("HTTP/1.1 101")) { "Unexpected upgrade response: ${header.lineSequence().first()}" }
        socket
    }

    @Test
    fun wssRelayConnectsOverTls13RejectsUntrustedCertificatesAndRefusesRedirects() = runBlocking {
        val tls = createEphemeralLoopbackTls()
        val relay = server(0)
        val relayPort =
            relay.engine
                .resolvedConnectors()
                .single()
                .port
        val proxy = Tls13RelayProxy(tls.serverContext, relayPort)
        val redirectTrap = Tls13RedirectServer(tls.serverContext)
        val endpoint = RelayEndpoint("127.0.0.1", proxy.port, tls = true)
        val keys = RelayRoomKeys()
        val identity = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val role = Role.GUARDED
        val details =
            PairingDetails(
                endpoint.host,
                endpoint.port,
                identity.publicKey,
                trust.openPairing(SystemTimeProvider.nowMillis()),
                role,
                RelayRoute(tls = true, joinTicket = keys.joinTicket),
            )
        val untrustedListener = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this)
        val trustedClients = OkHttpTlsClientFactory(tls.trustManager)
        val listener = WebSocketClientTransport.relayListener(endpoint, keys.ownerTicket, identity, role, trust, this, trustedClients)
        val guest = WebSocketClientTransport.fromCode(details, DeviceIdentity.generate(), this, trustedClients)
        val redirectEndpoint = RelayEndpoint("127.0.0.1", redirectTrap.port, tls = true)
        val redirectedListener =
            WebSocketClientTransport.relayListener(
                redirectEndpoint,
                RelayRoomKeys().ownerTicket,
                identity,
                role,
                ListenerTrust(),
                this,
                trustedClients,
            )
        try {
            withTimeout(25_000) {
                untrustedListener.connect()
                untrustedListener.lastError.first { it != null }
                assertFalse(untrustedListener.relayRegistered.value)
                untrustedListener.close()

                listener.connect()
                listener.relayRegistered.first { it }
                guest.connect()
                guest.secured.first { it }
                listener.secured.first { it }
                assertFalse(trust.pairingOpen.value)
                assertEquals(listOf("TLSv1.3", "TLSv1.3"), proxy.negotiatedProtocols.toList())

                listener.send(Message.Trigger(1, TriggerReason.POWER_CHANGED))
                assertEquals(Message.Trigger(1, TriggerReason.POWER_CHANGED), guest.incoming.first())

                // A stall under the 6-second deadline must not drop the wss:// sockets, even across the 3-second mark.
                var droppedDuringStall = false
                val watchDrops =
                    launch {
                        combine(listener.secured, guest.secured, Boolean::and).collect { bothSecured ->
                            if (!bothSecured) droppedDuringStall = true
                        }
                    }
                delay(2_750)
                proxy.stallFor(3_500)
                delay(3_750)
                watchDrops.cancel()
                assertFalse(droppedDuringStall)
                assertEquals(2, proxy.negotiatedProtocols.size)

                guest.send(Message.Disarm(1))
                assertEquals(Message.Disarm(1), listener.incoming.first())

                redirectedListener.connect()
                redirectedListener.lastError.first { it != null }
                assertFalse(redirectedListener.relayRegistered.value)
                assertEquals(0, redirectTrap.trapHits.get())
            }
        } finally {
            redirectedListener.close()
            guest.close()
            listener.close()
            untrustedListener.close()
            redirectTrap.close()
            proxy.close()
            relay.stop(0, 500)
        }
    }

    @Test
    fun relayBindAddressTreatsBlankValuesAsUnset() {
        val defaults = RelayBindAddress("127.0.0.1", 8080)
        assertEquals(defaults, relayBindAddress(null, null))
        assertEquals(defaults, relayBindAddress("", ""))
        assertEquals(defaults, relayBindAddress("   ", "   "))
        assertEquals(RelayBindAddress("0.0.0.0", 9090), relayBindAddress(" 0.0.0.0 ", " 9090 "))
    }

    @Test
    fun relayBindAddressRejectsInvalidPortsNamingTheValue() {
        for (invalidPort in listOf("0", "-1", "65536", "abc", "80 80")) {
            val error = assertFailsWith<IllegalArgumentException> { relayBindAddress(null, invalidPort) }
            assertEquals(
                "GARDAVO_RELAY_PORT must be a whole number from 1 to 65535, but is \"$invalidPort\".",
                error.message,
            )
        }
    }

    private class EphemeralTls(
        val serverContext: SSLContext,
        val trustManager: X509TrustManager,
    )

    private fun createEphemeralLoopbackTls(): EphemeralTls {
        val keystoreFile = Files.createTempFile("gardavo-relay-tls-", ".p12")
        Files.delete(keystoreFile)
        val password = "changeit".toCharArray()
        val keytool =
            Path
                .of(
                    System.getProperty("java.home"),
                    "bin",
                    if ("win" in
                        System.getProperty("os.name").lowercase()
                    ) {
                        "keytool.exe"
                    } else {
                        "keytool"
                    },
                )
                .toString()
        try {
            val command =
                listOf(
                    keytool,
                    "-genkeypair",
                    "-alias",
                    "gardavo-relay-test",
                    "-keyalg",
                    "EC",
                    "-groupname",
                    "secp256r1",
                    "-sigalg",
                    "SHA256withECDSA",
                    "-validity",
                    "1",
                    "-dname",
                    "CN=127.0.0.1",
                    "-ext",
                    "SAN=IP:127.0.0.1",
                    "-keystore",
                    keystoreFile.toString(),
                    "-storetype",
                    "PKCS12",
                    "-storepass",
                    String(password),
                )
            val process = ProcessBuilder(command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor() == 0) { "keytool failed: $output" }

            val keyStore =
                KeyStore.getInstance("PKCS12").apply {
                    Files.newInputStream(keystoreFile).use { load(it, password) }
                }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, password) }
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keyStore) }
            val serverContext = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
            val trustManager = tmf.trustManagers.filterIsInstance<X509TrustManager>().single()
            return EphemeralTls(serverContext, trustManager)
        } finally {
            Files.deleteIfExists(keystoreFile)
        }
    }

    private class Tls13RelayProxy(
        sslContext: SSLContext,
        private val targetPort: Int,
    ) {
        private val loopback: InetAddress = InetAddress.getLoopbackAddress()
        private val serverSocket =
            (sslContext.serverSocketFactory.createServerSocket(0, 16, loopback) as SSLServerSocket).apply {
                enabledProtocols = arrayOf("TLSv1.3")
            }
        private val sockets: MutableList<Socket> = Collections.synchronizedList(mutableListOf())
        private val stallUntilNanos = AtomicLong(0L)
        val negotiatedProtocols: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val port: Int = serverSocket.localPort

        init {
            thread(isDaemon = true) {
                while (!serverSocket.isClosed) {
                    val client = runCatching { serverSocket.accept() as SSLSocket }.getOrNull() ?: break
                    sockets += client
                    thread(isDaemon = true) {
                        var upstream: Socket? = null
                        try {
                            client.startHandshake()
                            negotiatedProtocols += client.session.protocol
                            upstream = Socket(loopback, targetPort).also { sockets += it }
                            val t1 = thread(isDaemon = true) { pump(client.inputStream, upstream.outputStream) }
                            pump(upstream.inputStream, client.outputStream)
                            t1.join(1_000)
                        } catch (_: Throwable) {
                        } finally {
                            runCatching { upstream?.close() }
                            runCatching { client.close() }
                        }
                    }
                }
            }
        }

        fun stallFor(millis: Long) {
            stallUntilNanos.set(System.nanoTime() + millis * 1_000_000L)
        }

        fun close() {
            runCatching { serverSocket.close() }
            synchronized(sockets) { for (socket in sockets) runCatching { socket.close() } }
        }

        private fun pump(input: InputStream, output: OutputStream) {
            runCatching {
                val buffer = ByteArray(4_096)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    val remainingMillis = (stallUntilNanos.get() - System.nanoTime()) / 1_000_000L
                    if (remainingMillis > 0) Thread.sleep(remainingMillis)
                    output.write(buffer, 0, read)
                    output.flush()
                }
            }
            runCatching { output.close() }
        }
    }

    private class Tls13RedirectServer(
        sslContext: SSLContext,
    ) {
        private val loopback: InetAddress = InetAddress.getLoopbackAddress()
        private val trap = ServerSocket(0, 8, loopback)
        private val serverSocket =
            (sslContext.serverSocketFactory.createServerSocket(0, 8, loopback) as SSLServerSocket).apply {
                enabledProtocols = arrayOf("TLSv1.3")
            }
        val trapHits = AtomicInteger(0)
        val port: Int = serverSocket.localPort

        init {
            thread(isDaemon = true) {
                while (!trap.isClosed) {
                    val hit = runCatching { trap.accept() }.getOrNull() ?: break
                    trapHits.incrementAndGet()
                    runCatching { hit.close() }
                }
            }
            thread(isDaemon = true) {
                while (!serverSocket.isClosed) {
                    val client = runCatching { serverSocket.accept() as SSLSocket }.getOrNull() ?: break
                    thread(isDaemon = true) {
                        runCatching {
                            client.startHandshake()
                            client.inputStream.read(ByteArray(4_096))
                            val response =
                                "HTTP/1.1 302 Found\r\n" +
                                    "Location: wss://127.0.0.1:${trap.localPort}/steal\r\n" +
                                    "Content-Length: 0\r\n" +
                                    "Connection: close\r\n\r\n"
                            client.outputStream.write(response.toByteArray(Charsets.US_ASCII))
                            client.outputStream.flush()
                        }
                        runCatching { client.close() }
                    }
                }
            }
        }

        fun close() {
            runCatching { serverSocket.close() }
            runCatching { trap.close() }
        }
    }
}
