package com.gardavo.protocol

import com.gardavo.engine.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** First pairing, reconnection, directional keys, and handshake refusals. */
@OptIn(ExperimentalStdlibApi::class)
class HandshakeTest {
    private val laptop = DeviceIdentity.generate()
    private val phone = DeviceIdentity.generate()
    private val stranger = DeviceIdentity.generate()

    /** A first pairing gives both sides the same two keys, opposite roles, and a saved peer. */
    @Test
    fun firstPairingAgreesOnDirectionalKeysAndOppositeRolesAndRemembersThePeer() {
        val trust = ListenerTrust()
        val token = trust.openPairing()

        val outcome = exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.GUARDED, trust))
        val onPhone = outcome.connector.result()
        val onLaptop = outcome.listener.result()

        assertEquals(onPhone.sendKey, onLaptop.receiveKey)
        assertEquals(onPhone.receiveKey, onLaptop.sendKey)
        assertNotEquals(onPhone.sendKey, onPhone.receiveKey)
        assertEquals(Role.WATCHER, onPhone.localRole)
        assertEquals(Role.GUARDED, onPhone.peerRole)
        assertEquals(Role.GUARDED, onLaptop.localRole)
        assertEquals(Role.WATCHER, onLaptop.peerRole)
        assertEquals(laptop.publicKey, onPhone.peerIdentity)
        assertEquals(phone.publicKey, onLaptop.peerIdentity)
        assertTrue(onPhone.newlyPaired && onLaptop.newlyPaired)
        assertEquals(phone.publicKey, trust.knownPeer)
        assertFalse(trust.isPairingOpen)
    }

    /** A device reading a watcher's code becomes the guarded one. */
    @Test
    fun connectorTakesTheGuardedRoleWhenTheListenerIsTheWatcher() {
        val trust = ListenerTrust()
        val token = trust.openPairing()

        val outcome = exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.WATCHER, trust))

        assertEquals(Role.GUARDED, outcome.connector.result().localRole)
        assertEquals(Role.GUARDED, outcome.listener.result().peerRole)
    }

    /** Paired devices reconnect with no token, in swapped roles, and with new keys each time. */
    @Test
    fun rememberedPeersReconnectWithoutATokenAndNoTwoConnectionsShareAKey() {
        val trust = ListenerTrust()
        val first = exchange(pairingConnector(phone, trust.openPairing()), ListenerHandshake(laptop, Role.GUARDED, trust))
        val second = exchange(knownConnector(phone), ListenerHandshake(laptop, Role.GUARDED, trust))
        val swapped = exchange(knownConnector(phone), ListenerHandshake(laptop, Role.WATCHER, trust))

        assertFalse(second.connector.result().newlyPaired)
        assertFalse(second.listener.result().newlyPaired)
        assertEquals(second.connector.result().sendKey, second.listener.result().receiveKey)
        assertEquals(Role.GUARDED, swapped.connector.result().localRole)

        val keys =
            listOf(first, second, swapped).flatMap {
                listOf(
                    it.connector
                        .result()
                        .sendKey
                        .encodeToHex(),
                    it.connector
                        .result()
                        .receiveKey
                        .encodeToHex(),
                )
            }
        assertEquals(keys.size, keys.toSet().size)
    }

    /** A listener with another identity, or one whose fresh keys were swapped in transit, is refused. */
    @Test
    fun substitutedListenerIdentityOrExchangeKeyIsRefused() {
        val trust = ListenerTrust()
        val impostorTrust = ListenerTrust()
        val token = trust.openPairing()
        impostorTrust.openPairing()

        val impostor = exchange(pairingConnector(phone, token), ListenerHandshake(stranger, Role.GUARDED, impostorTrust))
        assertEquals(HandshakeFailure.UNEXPECTED_PEER, impostor.connector.failure())
        assertNull(impostorTrust.knownPeer)

        val swappedResponseKey =
            exchange(
                pairingConnector(phone, token),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toConnector = { if (it is HandshakeMessage.Response) it.copy(ephemeralKey = freshExchangeKey()) else it },
            )
        assertEquals(HandshakeFailure.BAD_SIGNATURE, swappedResponseKey.connector.failure())

        val swappedHelloKey =
            exchange(
                pairingConnector(phone, token),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toListener = { if (it is HandshakeMessage.Hello) it.copy(ephemeralKey = freshExchangeKey()) else it },
            )
        assertEquals(HandshakeFailure.BAD_SIGNATURE, swappedHelloKey.connector.failure())

        assertNull(trust.knownPeer)
        assertTrue(trust.isPairingOpen)
    }

    /** A wrong token is refused and leaves the code usable by the device that read it. */
    @Test
    fun wrongTokenIsRefusedAndTheRealCodeStillWorks() {
        val trust = ListenerTrust()
        val token = trust.openPairing()

        val guess = exchange(pairingConnector(stranger, PairingToken.generate()), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, guess.listener.failure())
        assertEquals(HandshakeFailure.BAD_TOKEN, guess.connector.failure())
        assertNull(trust.knownPeer)
        assertTrue(trust.isPairingOpen)

        val real = exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(phone.publicKey, real.listener.result().peerIdentity)
    }

    /** A used or withdrawn token pairs nobody and leaves the first pairing in place. */
    @Test
    fun usedOrWithdrawnTokenCannotPairAnotherDevice() {
        val trust = ListenerTrust()
        val token = trust.openPairing()
        exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.GUARDED, trust)).listener.result()

        val reuse = exchange(pairingConnector(stranger, token), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, reuse.listener.failure())
        assertEquals(phone.publicKey, trust.knownPeer)

        val withdrawn = trust.openPairing()
        trust.closePairing()
        val late = exchange(pairingConnector(stranger, withdrawn), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, late.listener.failure())

        val replaced = trust.openPairing()
        val stale = exchange(pairingConnector(stranger, withdrawn), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, stale.listener.failure())
        assertEquals(phone.publicKey, trust.knownPeer)
        assertTrue(trust.isPairingOpen)

        // A new code deliberately pairs a replacement device.
        val newPhone = exchange(pairingConnector(stranger, replaced), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertTrue(newPhone.listener.result().newlyPaired)
        assertEquals(stranger.publicKey, trust.knownPeer)
    }

    /** An unknown device is refused and the remembered peer still connects afterwards. */
    @Test
    fun unknownPeerIsRefusedWithoutDisturbingTheEstablishedPairing() {
        val trust = ListenerTrust(knownPeer = phone.publicKey)

        val intruder = exchange(knownConnector(stranger), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.UNKNOWN_PEER, intruder.listener.failure())
        assertEquals(HandshakeFailure.UNKNOWN_PEER, intruder.connector.failure())
        assertEquals(phone.publicKey, trust.knownPeer)

        val owner = exchange(knownConnector(phone), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(phone.publicKey, owner.listener.result().peerIdentity)

        trust.forgetPeer()
        val forgotten = exchange(knownConnector(phone), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.UNKNOWN_PEER, forgotten.listener.failure())
    }

    /** Each side refuses a peer that claims its own role. */
    @Test
    fun twoPeersClaimingTheSameRoleAreRefusedOnBothSides() {
        val trust = ListenerTrust(knownPeer = phone.publicKey)

        val insistent =
            exchange(
                ConnectorHandshake(phone, PeerExpectation.KnownPeer(laptop.publicKey), role = Role.GUARDED),
                ListenerHandshake(laptop, Role.GUARDED, trust),
            )
        assertEquals(HandshakeFailure.SAME_ROLE, insistent.connector.failure())

        val rewritten =
            exchange(
                knownConnector(phone),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toListener = { if (it is HandshakeMessage.Finish) it.copy(role = Role.GUARDED) else it },
            )
        assertEquals(HandshakeFailure.SAME_ROLE, rewritten.listener.failure())
        assertEquals(phone.publicKey, trust.knownPeer)
    }

    /** Changing any proof in the last two messages ends the exchange. */
    @Test
    fun tamperedSignatureConfirmationOrIdentityIsRefused() {
        val trust = ListenerTrust(knownPeer = phone.publicKey)

        fun tamperFinish(change: (HandshakeMessage.Finish) -> HandshakeMessage.Finish) =
            exchange(
                knownConnector(phone),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toListener = { if (it is HandshakeMessage.Finish) change(it) else it },
            )

        val badSignature = tamperFinish { it.copy(signature = it.signature.flipFirstHexDigit()) }
        assertEquals(HandshakeFailure.BAD_SIGNATURE, badSignature.listener.failure())

        val badConfirmation = tamperFinish { it.copy(confirmation = it.confirmation.flipFirstHexDigit()) }
        assertEquals(HandshakeFailure.BAD_CONFIRMATION, badConfirmation.listener.failure())

        val borrowedIdentity = tamperFinish { it.copy(identityKey = stranger.publicKey.encodeToHex()) }
        assertEquals(HandshakeFailure.BAD_SIGNATURE, borrowedIdentity.listener.failure())

        val badAccepted =
            exchange(
                knownConnector(phone),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toConnector = {
                    if (it is HandshakeMessage.Accepted) it.copy(confirmation = it.confirmation.flipFirstHexDigit()) else it
                },
            )
        assertEquals(HandshakeFailure.BAD_CONFIRMATION, badAccepted.connector.failure())
    }

    /** Signing someone else's transcript still leaves the signer unable to confirm the session keys. */
    @Test
    fun deviceThatSignsAnotherDevicesExchangeCannotConfirmTheKeys() {
        val trust = ListenerTrust(knownPeer = stranger.publicKey)
        var hello: HandshakeMessage.Hello? = null
        var response: HandshakeMessage.Response? = null

        val outcome =
            exchange(
                knownConnector(phone),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toConnector = { message -> message.also { if (it is HandshakeMessage.Response) response = it } },
                toListener = { message ->
                    when (message) {
                        is HandshakeMessage.Hello -> {
                            message.also { hello = it }
                        }

                        is HandshakeMessage.Finish -> {
                            val transcript =
                                finishTranscript(
                                    connectorKey = hello!!.ephemeralKey.hexToByteArray(),
                                    listenerKey = response!!.ephemeralKey.hexToByteArray(),
                                    listener = laptop.publicKey,
                                    listenerRole = Role.GUARDED,
                                    connector = stranger.publicKey,
                                    connectorRole = message.role,
                                )
                            message.copy(
                                identityKey = stranger.publicKey.encodeToHex(),
                                signature = stranger.sign(transcript).toHexString(),
                            )
                        }

                        else -> {
                            message
                        }
                    }
                },
            )

        assertEquals(HandshakeFailure.BAD_CONFIRMATION, outcome.listener.failure())
    }

    /** Refusals cover version, encoding, message order, and reuse. */
    @Test
    fun malformedOutOfOrderAndRepeatedMessagesAreRefused() {
        val trust = ListenerTrust(knownPeer = phone.publicKey)

        fun listener() = ListenerHandshake(laptop, Role.GUARDED, trust)
        val hello = knownConnector(phone).start()

        assertEquals(HandshakeFailure.UNSUPPORTED_VERSION, listener().receive(hello.copy(version = 2)).failure())
        assertEquals(HandshakeFailure.MALFORMED, listener().receive(hello.copy(ephemeralKey = "zz")).failure())
        assertEquals(
            HandshakeFailure.MALFORMED,
            listener().receive(hello.copy(ephemeralKey = "04" + hello.ephemeralKey.drop(2))).failure(),
        )
        assertEquals(
            HandshakeFailure.UNEXPECTED_MESSAGE,
            listener().receive(HandshakeMessage.Accepted("00")).failure(),
        )

        val repeated = listener()
        assertIs<HandshakeStep.Send>(repeated.receive(hello))
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, repeated.receive(hello).failure())
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, repeated.receive(hello).failure())

        val connector = knownConnector(phone)
        val used = listener()
        val outcome = exchange(connector, used)
        outcome.connector.result()
        assertFailsWith<IllegalStateException> { connector.start() }
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, used.receive(hello).failure())

        val early = knownConnector(phone)
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, early.receive(HandshakeMessage.Accepted("00")).failure())
    }

    /** A key-exchange key that is not a point on the curve yields no shared secret. */
    @Test
    fun exchangeKeyThatIsNotACurvePointIsRefused() {
        // No point on P-256 has an x-coordinate at or above the field prime.
        val offCurve = ByteArray(EXCHANGE_KEY_BYTES) { 0xFF.toByte() }.also { it[0] = 2 }

        assertNull(EphemeralKey.generate().agree(offCurve))
        assertNull(EphemeralKey.generate().agree(ByteArray(EXCHANGE_KEY_BYTES)))
        assertNull(EphemeralKey.generate().agree(ByteArray(0)))
    }

    /** Every handshake message survives its JSON form under a short type name. */
    @Test
    fun handshakeMessagesRoundTripThroughJson() {
        val messages =
            listOf(
                HandshakeMessage.Hello(HANDSHAKE_VERSION, "02ab"),
                HandshakeMessage.Response("02ab", "03cd", Role.GUARDED, "ef"),
                HandshakeMessage.Finish("03cd", Role.WATCHER, "ef", "01", pairingProof = "23"),
                HandshakeMessage.Finish("03cd", Role.WATCHER, "ef", "01"),
                HandshakeMessage.Accepted("45"),
                HandshakeMessage.Rejected(HandshakeFailure.BAD_TOKEN),
            )

        messages.forEach { assertEquals(it, decodeHandshakeMessage(encodeHandshakeMessage(it))) }
        assertTrue(encodeHandshakeMessage(messages.first()).startsWith("""{"type":"hello","""))
    }

    /** A token survives its hexadecimal form and never appears in a description. */
    @Test
    fun pairingTokenRoundTripsThroughHexAndIsRedacted() {
        val token = PairingToken.generate()

        assertEquals(token, PairingToken.fromHex(token.encodeToHex()))
        assertEquals(PairingToken.SIZE_BYTES * 2, token.encodeToHex().length)
        assertNotEquals(token, PairingToken.generate())
        assertFalse(token.encodeToHex() in token.toString())
        assertFailsWith<IllegalArgumentException> { PairingToken.fromHex("abcd") }
        assertFailsWith<IllegalArgumentException> { PairingToken.fromHex("z".repeat(PairingToken.SIZE_BYTES * 2)) }
    }

    private fun pairingConnector(
        device: DeviceIdentity,
        token: PairingToken,
    ) = ConnectorHandshake(device, PeerExpectation.FirstPairing(laptop.publicKey, token))

    private fun knownConnector(device: DeviceIdentity) = ConnectorHandshake(device, PeerExpectation.KnownPeer(laptop.publicKey))

    private fun freshExchangeKey(): String = EphemeralKey.generate().publicBytes.toHexString()

    private fun String.flipFirstHexDigit(): String = (if (first() == '0') '1' else '0') + drop(1)

    private class Outcome(
        val connector: HandshakeStep,
        val listener: HandshakeStep,
    )

    /** Carries messages between the two sides through their JSON form until neither has more to send. */
    private fun exchange(
        connector: ConnectorHandshake,
        listener: ListenerHandshake,
        toListener: (HandshakeMessage) -> HandshakeMessage = { it },
        toConnector: (HandshakeMessage) -> HandshakeMessage = { it },
    ): Outcome {
        var connectorStep: HandshakeStep? = null
        var listenerStep: HandshakeStep? = null
        var outbound: HandshakeMessage? = connector.start()
        while (outbound != null) {
            val atListener = listener.receive(overTheWire(toListener(outbound)))
            listenerStep = atListener
            val inbound = atListener.nextMessage() ?: break
            val atConnector = connector.receive(overTheWire(toConnector(inbound)))
            connectorStep = atConnector
            outbound = atConnector.nextMessage()
        }
        return Outcome(checkNotNull(connectorStep), checkNotNull(listenerStep))
    }

    private fun overTheWire(message: HandshakeMessage): HandshakeMessage = decodeHandshakeMessage(encodeHandshakeMessage(message))

    private fun HandshakeStep.nextMessage(): HandshakeMessage? =
        when (this) {
            is HandshakeStep.Send -> message
            is HandshakeStep.Complete -> reply
            is HandshakeStep.Failed -> reply
        }

    private fun HandshakeStep.result(): HandshakeResult = assertIs<HandshakeStep.Complete>(this).result

    private fun HandshakeStep.failure(): HandshakeFailure = assertIs<HandshakeStep.Failed>(this).reason
}
