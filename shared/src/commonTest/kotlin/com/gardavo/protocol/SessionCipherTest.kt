package com.gardavo.protocol

import com.gardavo.engine.Role
import com.gardavo.engine.TriggerReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Frame confidentiality, tamper detection, replay rejection, and directional keys. */
class SessionCipherTest {
    /** The peer opens what was sealed and the frame shows nothing of the message. */
    @Test
    fun sealedFrameOpensForThePeerAndHidesTheMessage() {
        val (guard, watch) = cipherPair()
        val trigger = Message.Trigger(42L, TriggerReason.POWER_CHANGED)

        val frame = guard.seal(trigger)
        val wire = encodeSealedFrame(frame)

        assertEquals(trigger, watch.open(decodeSealedFrame(wire)))
        assertEquals(1L, frame.counter)
        listOf("Trigger", "POWER_CHANGED", "sessionId", "reason").forEach { assertFalse(it in wire, it) }
        assertNotEquals(frame.ciphertextAndTag, guard.seal(trigger).ciphertextAndTag)
    }

    /** Changing the ciphertext, counter, or receiving key makes the frame fail to open. */
    @Test
    fun tamperedFrameOrWrongKeyIsRefused() {
        val (guard, watch) = cipherPair()
        val (_, otherWatch) = cipherPair()
        val frame = guard.seal(Message.Disarm(7L))
        val flipped = (if (frame.ciphertextAndTag.first() == '0') '1' else '0') + frame.ciphertextAndTag.drop(1)

        assertNull(watch.open(frame.copy(ciphertextAndTag = flipped)))
        assertNull(watch.open(frame.copy(counter = frame.counter + 1)))
        assertNull(watch.open(frame.copy(ciphertextAndTag = "not hexadecimal")))
        assertNull(watch.open(frame.copy(ciphertextAndTag = frame.ciphertextAndTag.dropLast(2))))
        assertNull(otherWatch.open(frame))

        // None of the refused frames moved the counter, so the intact frame still opens.
        assertEquals(Message.Disarm(7L), watch.open(frame))
    }

    /** Each frame opens once and never after a later one. */
    @Test
    fun replayedAndOutOfOrderFramesAreRefused() {
        val (guard, watch) = cipherPair()
        val first = guard.seal(Message.Heartbeat)
        val second = guard.seal(Message.Arm(1L))
        val third = guard.seal(Message.Heartbeat)

        assertEquals(Message.Arm(1L), watch.open(second))
        assertNull(watch.open(second))
        assertNull(watch.open(first))
        assertEquals(Message.Heartbeat, watch.open(third))
        assertEquals(listOf(1L, 2L, 3L), listOf(first, second, third).map { it.counter })
    }

    /** A frame sent back to its sender does not open there. */
    @Test
    fun frameReflectedToItsSenderIsRefused() {
        val (guard, watch) = cipherPair()
        val fromGuard = guard.seal(Message.Disarm(1L))
        val fromWatch = watch.seal(Message.Disarm(1L))

        assertNull(guard.open(fromGuard))
        assertNull(watch.open(fromWatch))
        assertEquals(Message.Disarm(1L), watch.open(fromGuard))
        assertEquals(Message.Disarm(1L), guard.open(fromWatch))
    }

    /** Many coroutines opening one frame accept it exactly once. */
    @Test
    fun simultaneousOpensAcceptAFrameOnlyOnce() =
        runTest {
            val (guard, watch) = cipherPair()
            val frame = guard.seal(Message.Heartbeat)

            val opened = List(32) { async(Dispatchers.Default) { watch.open(frame) } }.awaitAll()

            assertEquals(1, opened.count { it != null })
        }

    /** The cipher clears the keys it was given and prints none of them. */
    @Test
    fun cipherClearsItsKeysAndRedactsItsDescription() {
        val sendKey = SessionKey.generate()
        val receiveKey = SessionKey.generate()
        val sendHex = sendKey.encodeToHex()

        val cipher = SessionCipher(sendKey, receiveKey)

        assertTrue(sendKey.isCleared && receiveKey.isCleared)
        assertFailsWith<IllegalStateException> { sendKey.encodeToHex() }
        assertFalse(sendHex in cipher.toString())
        assertEquals("SessionKey(REDACTED)", sendKey.toString())
        assertFailsWith<IllegalArgumentException> { SessionKey(ByteArray(8)) }
    }

    /** Only post-handshake traffic reaches the peer as an application message. */
    @Test
    fun connectionCarriesSealedMessagesOnlyAfterTheKeyExchange() {
        val laptop = DeviceIdentity.generate()
        val phone = DeviceIdentity.generate()
        val trust = ListenerTrust()
        val token = trust.openPairing()
        val listener = SecureConnection.listener(laptop, Role.GUARDED, trust)
        val connector = SecureConnection.connector(phone, PeerExpectation.FirstPairing(laptop.publicKey, token))

        assertNull(listener.open())
        assertNull(listener.seal(Message.Heartbeat))
        assertNull(connector.seal(Message.Heartbeat))

        val hello = checkNotNull(connector.open())
        val response = assertIs<Inbound.Exchange>(listener.receive(hello))
        val finish = assertIs<Inbound.Exchange>(connector.receive(checkNotNull(response.reply)))
        val accepted = assertIs<Inbound.Exchange>(listener.receive(checkNotNull(finish.reply)))
        assertEquals(phone.publicKey, checkNotNull(accepted.secured).peerIdentity)
        val done = assertIs<Inbound.Exchange>(connector.receive(checkNotNull(accepted.reply)))
        assertEquals(Role.WATCHER, checkNotNull(done.secured).localRole)
        assertNull(done.reply)

        val frame = checkNotNull(listener.seal(Message.Trigger(5L, TriggerReason.MOTION)))
        assertFalse("MOTION" in frame || "Trigger" in frame)
        assertEquals(Message.Trigger(5L, TriggerReason.MOTION), assertIs<Inbound.Delivered>(connector.receive(frame)).message)
        assertIs<Inbound.Dropped>(connector.receive(frame))
        assertIs<Inbound.Dropped>(listener.receive(frame))
        assertIs<Inbound.Dropped>(connector.receive(encodeMessage(Message.Disarm(5L))))
        assertIs<Inbound.Dropped>(connector.receive(hello))

        val back = checkNotNull(connector.seal(Message.Disarm(5L)))
        assertEquals(Message.Disarm(5L), assertIs<Inbound.Delivered>(listener.receive(back)).message)
    }

    /** A plain message or junk sent before the key exchange ends the connection. */
    @Test
    fun connectionRefusesAnythingButTheKeyExchangeAtFirst() {
        val laptop = DeviceIdentity.generate()
        val listener = SecureConnection.listener(laptop, Role.GUARDED, ListenerTrust())

        val refused = assertIs<Inbound.Failed>(listener.receive(encodeMessage(Message.Disarm(1L))))

        assertEquals(HandshakeFailure.MALFORMED, refused.reason)
        assertIs<Inbound.Dropped>(listener.receive(encodeMessage(Message.Disarm(1L))))
        assertNull(listener.result)
    }

    private fun cipherPair(): Pair<SessionCipher, SessionCipher> {
        val guardToWatch = SessionKey.generate()
        val watchToGuard = SessionKey.generate()
        val guard = SessionCipher(SessionKey.fromHex(guardToWatch.encodeToHex()), SessionKey.fromHex(watchToGuard.encodeToHex()))
        val watch = SessionCipher(watchToGuard, guardToWatch)
        return guard to watch
    }
}
