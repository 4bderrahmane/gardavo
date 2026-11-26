package com.gardavo.transport

import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.ReceiveChannel

internal suspend fun ReceiveChannel<Frame>.nextText(maxBytes: Int? = null): String? {
    for (frame in this) {
        if (frame is Frame.Text) {
            if (maxBytes != null && frame.data.size > maxBytes) return null
            return frame.readText()
        }
    }
    return null
}

internal const val KEEP_ALIVE_PING_MILLIS = 2_000L
internal const val KEEP_ALIVE_TIMEOUT_MILLIS = 6_000L
