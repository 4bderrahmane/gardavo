package com.gardavo.transport

import com.gardavo.protocol.Message
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/** Test endpoints pass messages directly. Their secured state follows the link without a key exchange. */
fun inMemoryTransportPair(): InMemoryTransportPair {
    val toFirst = Channel<Message>(Channel.BUFFERED)
    val toSecond = Channel<Message>(Channel.BUFFERED)
    val linkOpen = MutableStateFlow(true)
    return InMemoryTransportPair(
        first = InMemoryTransport(toFirst, toSecond, linkOpen),
        second = InMemoryTransport(toSecond, toFirst, linkOpen),
        linkOpen = linkOpen,
        generation = MutableStateFlow(0),
    )
}

/** A plain in-memory [Transport] endpoint backed by buffered coroutine channels. */
private class InMemoryTransport(
    inbox: Channel<Message>,
    private val outbox: Channel<Message>,
    private val linkOpen: MutableStateFlow<Boolean>,
) : Transport {
    /** Receives messages from the opposite endpoint's buffered channel. */
    override val incoming: Flow<Message> = inbox.receiveAsFlow()

    /** Tracks the simulated link state shared by both endpoints. */
    override val connected: StateFlow<Boolean> = linkOpen.asStateFlow()

    /** Follows the link: this double has no key exchange to wait for. */
    override val secured: StateFlow<Boolean> = linkOpen.asStateFlow()

    /** Queues the message for the peer if the link is open and drops it while disconnected. */
    override suspend fun send(message: Message) {
        if (linkOpen.value) {
            outbox.send(message)
        }
    }
}
