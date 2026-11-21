package com.gardavo.protocol

import com.gardavo.engine.TriggerReason
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WireFormatTest {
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

    @Test
    fun disarmRequiresASessionIdOnTheWire() {
        assertFailsWith<SerializationException> {
            decodeMessage("""{"type":"com.gardavo.protocol.Message.Disarm"}""")
        }
    }
}
