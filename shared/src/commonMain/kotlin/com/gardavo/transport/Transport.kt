package com.gardavo.transport

import com.gardavo.protocol.HandshakeFailure
import com.gardavo.protocol.Message
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Ordered messages over an authenticated, encrypted connection. */
interface Transport {
    /** Messages received from the authenticated peer, in arrival order. */
    val incoming: Flow<Message>

    /** True when the underlying link is open, even while authentication is pending. */
    val connected: StateFlow<Boolean>

    /** True once this connection can carry authenticated messages. */
    val secured: StateFlow<Boolean>

    /** Latest handshake refusal, cleared when a connection becomes secured. */
    val securityFailure: StateFlow<HandshakeFailure?>
        get() = noSecurityFailure

    /** Latest connection error for display, or null when none is reported. */
    val lastError: StateFlow<String?>
        get() = noTransportError

    /** Sends [message] to the peer. It is dropped while no secured connection is open. */
    suspend fun send(message: Message)
}

private val noTransportError: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()
private val noSecurityFailure: StateFlow<HandshakeFailure?> = MutableStateFlow<HandshakeFailure?>(null).asStateFlow()
