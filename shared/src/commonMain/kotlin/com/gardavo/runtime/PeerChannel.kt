package com.gardavo.runtime

import com.gardavo.protocol.Message
import com.gardavo.transport.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Delivers authenticated peer messages to the runtime and isolates failed sends from the rest of a reducer
 * transition.
 */
internal class PeerChannel(
    private val transport: Transport,
) {
    private val _peerAuthFailed = MutableStateFlow(false)
    private var started = false

    /** Whether the peer has proven its identity on the current connection. */
    val peerVerified: StateFlow<Boolean> = transport.secured

    /** Whether the latest connection was refused or the peer never completed the key exchange. */
    val peerAuthFailed: StateFlow<Boolean> = _peerAuthFailed.asStateFlow()

    /**
     * Call once per runtime. [onLinkUp] runs on each secured connection and [onPayload] receives messages in
     * arrival order.
     */
    fun start(
        scope: CoroutineScope,
        onLinkUp: suspend () -> Unit,
        onPayload: suspend (Message) -> Unit,
    ) {
        check(!started) { "A peer channel can only be started once." }
        started = true
        scope.launch {
            transport.incoming.collect { message -> onPayload(message) }
        }
        scope.launch {
            var wasSecured = false
            transport.secured.collect { isSecured ->
                if (isSecured && !wasSecured) onLinkUp()
                wasSecured = isSecured
            }
        }
        scope.launch {
            transport.securityFailure.collect { failure -> _peerAuthFailed.value = failure != null }
        }
    }

    /** Drops failed sends so the caller can finish the transition. */
    suspend fun send(message: Message) {
        try {
            transport.send(message)
        } catch (_: CancellationException) {
            // A closing socket can cancel its channel while the caller is still active.
            currentCoroutineContext().ensureActive()
        } catch (_: Throwable) {
            // A failed send must not abort the caller's remaining effects.
        }
    }
}
