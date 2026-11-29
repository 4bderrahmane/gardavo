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
        first = PlainInMemoryTransport(toFirst, toSecond, linkOpen),
        second = PlainInMemoryTransport(toSecond, toFirst, linkOpen),
        linkOpen = linkOpen,
        generation = MutableStateFlow(0),
    )
}

private class PlainInMemoryTransport(
    inbox: Channel<Message>,
    private val outbox: Channel<Message>,
    private val linkOpen: MutableStateFlow<Boolean>,
) : Transport {
    override val incoming: Flow<Message> = inbox.receiveAsFlow()

    override val connected: StateFlow<Boolean> = linkOpen.asStateFlow()

    override val secured: StateFlow<Boolean> = linkOpen.asStateFlow()

    override suspend fun send(message: Message) {
        if (linkOpen.value) {
            outbox.send(message)
        }
    }
}
