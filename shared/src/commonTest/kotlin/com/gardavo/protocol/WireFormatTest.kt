package com.gardavo.protocol

import com.gardavo.engine.TriggerReason
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** JSON round trips for [Message] variants and [SealedFrame]. */
class WireFormatTest {
    /** Decoding preserves every message type and the fields of a sealed frame. */
    @Test
    fun jsonRoundTripPreservesEveryMessageTypeAndSealedFrame() {
        val messages =
            buildList {
                add(Message.Heartbeat)
                add(Message.Arming(1L))
                add(Message.Arm(1L))
                add(Message.Disarm(1L))
                for (reason in TriggerReason.entries) {
                    add(Message.Trigger(1L, reason))
                }
            }

        messages.forEach { message -> assertEquals(message, decodeMessage(encodeMessage(message))) }

        val frame = SealedFrame(counter = 9L, ciphertextAndTag = "00ff")
        assertEquals("""{"counter":9,"box":"00ff"}""", encodeSealedFrame(frame))
        assertEquals(frame, decodeSealedFrame(encodeSealedFrame(frame)))
    }

    /** Rejects an old unscoped disarm before the runtime can act on it. */
    @Test
    fun disarmRequiresASessionIdOnTheWire() {
        assertFailsWith<SerializationException> {
            decodeMessage("""{"type":"com.gardavo.protocol.Message.Disarm"}""")
        }
    }
}
