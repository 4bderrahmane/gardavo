package com.gardavo.transport

import com.gardavo.engine.TriggerReason
import com.gardavo.protocol.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Message delivery and reconnect behavior for plain and encrypted in-memory links. */
class InMemoryTransportTest {
    /** Checks delivery in both directions of the paired channels. */
    @Test
    fun eachEndpointReceivesTheMessageSentByItsPeer() =
        runTest {
            val (guarded, watcher) = inMemoryTransportPair()

            assertTrue(guarded.connected.value && watcher.connected.value)
            assertTrue(guarded.secured.value && watcher.secured.value)
            guarded.send(Message.Heartbeat)
            watcher.send(Message.Disarm(1L))

            assertEquals(Message.Heartbeat, watcher.incoming.first())
            assertEquals(Message.Disarm(1L), guarded.incoming.first())
        }

    /** Checks connection status and which sends reach the peer before, during and after a cut. */
    @Test
    fun cuttingAndRestoringLinkUpdatesConnectedStateAndControlsDelivery() =
        runTest {
            val link = inMemoryTransportPair()
            val (guarded, watcher) = link

            link.cutLink()
            assertFalse(link.connected.value)
            assertFalse(guarded.connected.value)
            assertFalse(watcher.connected.value)
            assertFalse(guarded.secured.value)

            guarded.send(Message.Heartbeat)

            link.restoreLink()
            assertTrue(link.connected.value)
            assertTrue(guarded.connected.value)
            assertTrue(watcher.connected.value)
            assertTrue(watcher.secured.value)

            guarded.send(Message.Arm(1L))
            assertEquals(Message.Arm(1L), watcher.incoming.first())
        }

    /** A link without error reporting publishes stable flows that stay empty. */
    @Test
    fun linkWithoutErrorReportingPublishesNoConnectionError() {
        val (guarded, watcher) = inMemoryTransportPair()

        assertNull(guarded.lastError.value)
        assertNull(watcher.lastError.value)
        assertNull(guarded.securityFailure.value)
        assertSame(guarded.lastError, guarded.lastError)
        assertSame(guarded.securityFailure, guarded.securityFailure)
    }

    /** The secured pair exchanges keys, delivers both ways, and re-keys after a cut. */
    @Test
    fun securedPairExchangesKeysDeliversBothWaysAndReconnectsAfterACut() =
        withSecuredScope { scope ->
            val link = secureInMemoryTransportPair(scope)
            val (guarded, watcher) = link

            assertFalse(guarded.secured.value && watcher.secured.value)
            guarded.send(Message.Heartbeat)
            awaitSecured(guarded, watcher)

            guarded.send(Message.Trigger(3L, TriggerReason.INPUT))
            watcher.send(Message.Disarm(3L))
            assertEquals(Message.Trigger(3L, TriggerReason.INPUT), watcher.incoming.first())
            assertEquals(Message.Disarm(3L), guarded.incoming.first())

            link.cutLink()
            guarded.secured.first { !it }
            watcher.secured.first { !it }
            guarded.send(Message.Arm(3L))

            link.restoreLink()
            awaitSecured(guarded, watcher)
            guarded.send(Message.Arm(4L))
            assertEquals(Message.Arm(4L), watcher.incoming.first())
            assertNull(guarded.securityFailure.value)
        }

    private fun withSecuredScope(block: suspend (CoroutineScope) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                withTimeout(10_000L) { block(scope) }
            } finally {
                scope.cancel()
            }
        }

    private suspend fun awaitSecured(vararg endpoints: Transport) {
        endpoints.forEach { endpoint -> endpoint.secured.first { it } }
    }
}
