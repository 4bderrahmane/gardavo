package com.gardavo.transport

import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText

/** Returns the next text frame, or null once the socket has closed. */
internal suspend fun WebSocketSession.nextText(): String? {
    for (frame in incoming) {
        if (frame is Frame.Text) return frame.readText()
    }
    return null
}

internal const val KEEP_ALIVE_PING_MILLIS = 2_000L
internal const val KEEP_ALIVE_TIMEOUT_MILLIS = 6_000L
