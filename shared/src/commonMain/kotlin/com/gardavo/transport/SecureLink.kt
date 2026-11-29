package com.gardavo.transport

import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.HandshakeResult
import com.gardavo.protocol.Inbound
import com.gardavo.protocol.Message
import com.gardavo.protocol.SecureConnection
import kotlinx.coroutines.withTimeoutOrNull

/** Time limit for the entire key exchange. */
internal const val DEFAULT_HANDSHAKE_TIMEOUT_MILLIS: Long = 5_000L

/** Returns the connection's next text frame, or null once the connection has closed. */
internal typealias FrameReader = suspend () -> String?

internal typealias FrameWriter = suspend (String) -> Unit

private sealed interface ExchangeEnd {
    data object Secured : ExchangeEnd

    data object Closed : ExchangeEnd

    class Refused(
        val reason: HandshakeFailure,
    ) : ExchangeEnd
}

/**
 * Runs the timed handshake and then delivers opened messages until [nextFrame] returns null. Returns a
 * handshake failure reason, or null on ordinary closure.
 */
internal suspend fun SecureConnection.serve(
    nextFrame: FrameReader,
    sendFrame: FrameWriter,
    handshakeTimeoutMillis: Long,
    nowMillis: () -> Long,
    onSecured: suspend (HandshakeResult) -> Unit,
    onMessage: suspend (Message) -> Unit,
): HandshakeFailure? {
    val end =
        withTimeoutOrNull(handshakeTimeoutMillis) {
            open()?.let { sendFrame(it) }
            exchangeKeys(nextFrame, sendFrame, nowMillis)
        } ?: ExchangeEnd.Refused(HandshakeFailure.NO_ANSWER)
    when (end) {
        ExchangeEnd.Closed -> return null
        is ExchangeEnd.Refused -> return end.reason
        ExchangeEnd.Secured -> onSecured(checkNotNull(result))
    }
    while (true) {
        val frame = nextFrame() ?: return null
        val inbound = receive(frame, nowMillis())
        if (inbound is Inbound.Delivered) onMessage(inbound.message)
    }
}

private suspend fun SecureConnection.exchangeKeys(
    nextFrame: FrameReader,
    sendFrame: FrameWriter,
    nowMillis: () -> Long,
): ExchangeEnd {
    while (true) {
        val frame = nextFrame() ?: return ExchangeEnd.Closed
        when (val inbound = receive(frame, nowMillis())) {
            is Inbound.Exchange -> {
                inbound.reply?.let { sendFrame(it) }
                if (inbound.secured != null) return ExchangeEnd.Secured
            }

            is Inbound.Failed -> {
                inbound.reply?.let { reply -> runCatching { sendFrame(reply) } }
                return ExchangeEnd.Refused(inbound.reason)
            }

            is Inbound.Delivered, Inbound.Dropped -> {}
        }
    }
}
