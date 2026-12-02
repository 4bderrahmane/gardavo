package com.gardavo.relay

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.ChannelOverflow
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.util.UUID
import kotlin.system.exitProcess

private const val DEFAULT_HOST = "127.0.0.1"
private const val DEFAULT_PORT = 8080
private val logger = LoggerFactory.getLogger("com.gardavo.relay")

fun main() {
    val address =
        try {
            relayBindAddress(System.getenv("GARDAVO_RELAY_HOST"), System.getenv("GARDAVO_RELAY_PORT"))
        } catch (e: IllegalArgumentException) {
            logger.error("{}", e.message)
            exitProcess(2)
        }
    logger.info("Starting Gardavo relay on {}:{}", address.host, address.port)
    embeddedServer(CIO, host = address.host, port = address.port, module = Application::gardavoRelay)
        .start(wait = true)
}

data class RelayBindAddress(
    val host: String,
    val port: Int,
)

/**
 * Treats a blank value like an unset one, because shells and service files often expand a missing override to "".
 */
fun relayBindAddress(rawHost: String?, rawPort: String?): RelayBindAddress {
    val host = if (rawHost.isNullOrBlank()) DEFAULT_HOST else rawHost.trim()
    val port = if (rawPort.isNullOrBlank()) DEFAULT_PORT else rawPort.trim().toIntOrNull()
    require(port != null && port in 1..65535) {
        "GARDAVO_RELAY_PORT must be a whole number from 1 to 65535, but is \"$rawPort\"."
    }
    return RelayBindAddress(host, port)
}

private class Room {
    val logId: UUID = UUID.randomUUID()
    val guest = CompletableDeferred<WebSocketSession>()
    val replaced = CompletableDeferred<Unit>()
    val finished = CompletableDeferred<Unit>()
}

private const val MAX_ROOMS = 256
private const val MAX_FRAME_BYTES = 64 * 1024L
private const val WAIT_FOR_GUEST_MILLIS = 120_000L
private const val KEEP_ALIVE_PING_MILLIS = 2_000L
private const val KEEP_ALIVE_TIMEOUT_MILLIS = 6_000L
private val OWNER_AUTH = Regex("Bearer ([0-9a-f]{32})")
private val JOIN_AUTH = Regex("Bearer ([0-9a-f]{64})")

/**
 * [waitForGuestMillis] is how long a room waits for its guest before the relay closes the listener's socket.
 * [pingPeriodMillis] and [pingTimeoutMillis] match the app's keep-alive limits so a silently dropped peer frees
 * its room promptly.
 */
fun Application.gardavoRelay(
    waitForGuestMillis: Long = WAIT_FOR_GUEST_MILLIS,
    pingPeriodMillis: Long = KEEP_ALIVE_PING_MILLIS,
    pingTimeoutMillis: Long = KEEP_ALIVE_TIMEOUT_MILLIS,
) {
    val rooms = mutableMapOf<String, Room>()
    install(WebSockets) {
        maxFrameSize = MAX_FRAME_BYTES
        channels {
            incoming = bounded(8, ChannelOverflow.CLOSE)
            outgoing = bounded(8)
        }
        this.pingPeriodMillis = pingPeriodMillis
        timeoutMillis = pingTimeoutMillis
    }
    routing {
        webSocket("/relay/listen") { hostRoom(rooms, waitForGuestMillis) }
        webSocket("/relay/join") { joinRoom(rooms) }
    }
}

/** Opens a room for the owner ticket's holder and bridges it to the first guest that joins. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun DefaultWebSocketServerSession.hostRoom(rooms: MutableMap<String, Room>, waitForGuestMillis: Long) {
    val ticket =
        OWNER_AUTH.matchEntire(call.request.headers["Authorization"].orEmpty())?.groupValues?.get(1)
            ?: return refuse("listener", "invalid_ticket")
    val joinTicket = MessageDigest.getInstance("SHA-256").digest(ticket.hexToByteArray()).toHexString()
    val room = Room()
    // Only the holder of the owner ticket can present this preimage, so a reconnect replaces any stale
    // half-open room immediately instead of waiting for keep-alive expiry.
    val (registered, previous) =
        synchronized(rooms) {
            val existing = rooms[joinTicket]
            if (existing == null && rooms.size >= MAX_ROOMS) {
                false to null
            } else {
                rooms[joinTicket] = room
                true to existing
            }
        }
    if (!registered) return refuse("listener", "capacity_reached")
    logger.info("room_opened room={}", room.logId)
    if (previous != null) logger.info("room_replaced room={} replacement={}", previous.logId, room.logId)
    previous?.replaced?.complete(Unit)

    try {
        send(Frame.Text("WAITING"))
        val guest =
            select<WebSocketSession?> {
                room.replaced.onAwait { null }
                room.guest.onAwait { it }
                incoming.onReceiveCatching { null }
                onTimeout(waitForGuestMillis) {
                    logger.info("guest_wait_expired room={}", room.logId)
                    null
                }
            } ?: return
        if (room.replaced.isCompleted) return
        send(Frame.Text("READY"))
        guest.send(Frame.Text("READY"))
        logger.info("sockets_connected room={}", room.logId)
        room.bridge(this, guest)
    } finally {
        synchronized(rooms) { rooms.remove(joinTicket, room) }
        room.finished.complete(Unit)
        logger.info("room_closed room={}", room.logId)
    }
}

private suspend fun DefaultWebSocketServerSession.joinRoom(rooms: MutableMap<String, Room>) {
    val ticket =
        JOIN_AUTH.matchEntire(call.request.headers["Authorization"].orEmpty())?.groupValues?.get(1)
            ?: return refuse("guest", "invalid_ticket")
    val room = synchronized(rooms) { rooms[ticket] } ?: return refuse("guest", "room_missing")
    if (!room.guest.complete(this)) return refuse("guest", "room_occupied", room.logId)
    room.finished.await()
}

private suspend fun WebSocketSession.refuse(
    side: String,
    reason: String,
    roomId: UUID? = null,
) {
    logger.warn("socket_refused side={} reason={} room={}", side, reason, roomId ?: "-")
    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Room unavailable"))
}

private suspend fun Room.bridge(listener: WebSocketSession, guest: WebSocketSession) = coroutineScope {
    val toGuest = async { forward(listener, guest, "listener_to_guest") }
    val toListener = async { forward(guest, listener, "guest_to_listener") }
    try {
        select {
            toGuest.onAwait {}
            toListener.onAwait {}
            replaced.onAwait {}
        }
    } finally {
        toGuest.cancel()
        toListener.cancel()
    }
}

private suspend fun Room.forward(
    from: WebSocketSession,
    to: WebSocketSession,
    direction: String,
) {
    try {
        for (frame in from.incoming) {
            if (frame !is Frame.Text || frame.data.size > MAX_FRAME_BYTES) {
                logger.warn("frame_rejected room={} direction={} reason=invalid_frame", logId, direction)
                return
            }
            to.send(frame)
        }
    } catch (error: Exception) {
        // A peer timeout can cancel a socket channel while the forwarding coroutine is still active.
        currentCoroutineContext().ensureActive()
        logger.warn("forward_failed room={} direction={} exception={}", logId, direction, error.javaClass.simpleName)
    }
}
