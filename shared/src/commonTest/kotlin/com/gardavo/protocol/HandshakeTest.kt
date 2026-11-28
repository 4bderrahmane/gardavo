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

private const val NOW = 1_000L

class HandshakeTest {
    private val laptop = DeviceIdentity.generate()
    private val phone = DeviceIdentity.generate()
    private val stranger = DeviceIdentity.generate()

    @Test
    fun firstPairingAgreesOnDirectionalKeysOppositeRolesAndSignedDeviceNames() {
        val trust = ListenerTrust()
        val token = trust.openPairing(NOW)

        val outcome =
            exchange(
                pairingConnector(phone, token, deviceName = "Pixel 8"),
                ListenerHandshake(laptop, Role.GUARDED, trust, deviceName = "ThinkPad"),
            )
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
        assertEquals("ThinkPad", onPhone.peerName)
        assertEquals("Pixel 8", onLaptop.peerName)
        assertTrue(onPhone.newlyPaired && onLaptop.newlyPaired)
        assertEquals(phone.publicKey, trust.knownPeer)
        assertEquals("Pixel 8", trust.knownPeerName)
        assertFalse(trust.pairingOpen.value)
    }

    @Test
    fun connectorTakesTheGuardedRoleWhenTheListenerIsTheWatcher() {
        val trust = ListenerTrust()
        val token = trust.openPairing(NOW)

        val outcome = exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.WATCHER, trust))

        assertEquals(Role.GUARDED, outcome.connector.result().localRole)
        assertEquals(Role.GUARDED, outcome.listener.result().peerRole)
    }

    @Test
    fun rememberedPeersReconnectWithoutATokenAndNoTwoConnectionsShareAKey() {
        val trust = ListenerTrust()
        val first = exchange(pairingConnector(phone, trust.openPairing(NOW)), ListenerHandshake(laptop, Role.GUARDED, trust))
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

    @Test
    fun substitutedListenerIdentityOrExchangeKeyIsRefused() {
        val trust = ListenerTrust()
        val impostorTrust = ListenerTrust()
        val token = trust.openPairing(NOW)
        impostorTrust.openPairing(NOW)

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
        assertTrue(trust.pairingOpen.value)
    }

    @Test
    fun wrongTokenIsRefusedAndTheRealCodeStillWorks() {
        val trust = ListenerTrust()
        val token = trust.openPairing(NOW)

        val guess = exchange(pairingConnector(stranger, PairingToken.generate()), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, guess.listener.failure())
        assertEquals(HandshakeFailure.BAD_TOKEN, guess.connector.failure())
        assertNull(trust.knownPeer)
        assertTrue(trust.pairingOpen.value)

        val real = exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(phone.publicKey, real.listener.result().peerIdentity)
    }

    @Test
    fun usedOrWithdrawnTokenCannotPairAnotherDevice() {
        val trust = ListenerTrust()
        val token = trust.openPairing(NOW)
        exchange(pairingConnector(phone, token), ListenerHandshake(laptop, Role.GUARDED, trust)).listener.result()

        val reuse = exchange(pairingConnector(stranger, token), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, reuse.listener.failure())
        assertEquals(phone.publicKey, trust.knownPeer)

        val withdrawn = trust.openPairing(NOW)
        trust.closePairing()
        val late = exchange(pairingConnector(stranger, withdrawn), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, late.listener.failure())

        val replaced = trust.openPairing(NOW)
        val stale = exchange(pairingConnector(stranger, withdrawn), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertEquals(HandshakeFailure.BAD_TOKEN, stale.listener.failure())
        assertEquals(phone.publicKey, trust.knownPeer)
        assertTrue(trust.pairingOpen.value)

        // A new code deliberately pairs a replacement device.
        val newPhone = exchange(pairingConnector(stranger, replaced), ListenerHandshake(laptop, Role.GUARDED, trust))
        assertTrue(newPhone.listener.result().newlyPaired)
        assertEquals(stranger.publicKey, trust.knownPeer)
    }

    @Test
    fun expiredPairingTokenIsRefusedWithExpiredTokenWhileWrongOrUsedTokensStayBadToken() {
        val trust = ListenerTrust()
        val usedToken = trust.openPairing(nowMillis = 1_000L, ttlMillis = 60_000L)
        val beforeDeadline =
            exchange(
                pairingConnector(phone, usedToken),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                listenerNowMillis = 60_999L,
            )
        assertEquals(phone.publicKey, beforeDeadline.listener.result().peerIdentity)

        val reuseAfterDeadline =
            exchange(
                pairingConnector(stranger, usedToken),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                listenerNowMillis = 120_000L,
            )
        assertEquals(HandshakeFailure.BAD_TOKEN, reuseAfterDeadline.listener.failure())

        val expiringToken = trust.openPairing(nowMillis = 1_000L, ttlMillis = 60_000L)
        val wrongGuessAtDeadline =
            exchange(
                pairingConnector(stranger, PairingToken.generate()),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                listenerNowMillis = 61_000L,
            )
        assertEquals(HandshakeFailure.BAD_TOKEN, wrongGuessAtDeadline.listener.failure())
        assertFalse(trust.pairingOpen.value)
        assertTrue(trust.pairingExpired.value)

        val genuineExpired =
            exchange(
                pairingConnector(stranger, expiringToken),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                listenerNowMillis = 61_000L,
            )
        assertEquals(HandshakeFailure.EXPIRED_TOKEN, genuineExpired.listener.failure())
        assertEquals(HandshakeFailure.EXPIRED_TOKEN, genuineExpired.connector.failure())
        assertEquals(phone.publicKey, trust.knownPeer)

        val freshToken = trust.openPairing(nowMillis = 61_000L, ttlMillis = 60_000L)
        assertFalse(trust.pairingExpired.value)
        assertTrue(trust.pairingOpen.value)
        val freshOutcome =
            exchange(
                pairingConnector(stranger, freshToken),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                listenerNowMillis = 90_000L,
            )
        assertEquals(stranger.publicKey, freshOutcome.listener.result().peerIdentity)
    }

    @Test
    fun tamperedOrMalformedDeviceNameInHandshakeIsRefused() {
        val trust = ListenerTrust(knownPeer = phone.publicKey)

        val tamperedResponseName =
            exchange(
                knownConnector(phone),
                ListenerHandshake(laptop, Role.GUARDED, trust, deviceName = "ThinkPad"),
                toConnector = { if (it is HandshakeMessage.Response) it.copy(deviceName = "Impostor") else it },
            )
        assertEquals(HandshakeFailure.BAD_SIGNATURE, tamperedResponseName.connector.failure())

        val tamperedFinishName =
            exchange(
                knownConnector(phone, deviceName = "Pixel 8"),
                ListenerHandshake(laptop, Role.GUARDED, trust),
                toListener = { if (it is HandshakeMessage.Finish) it.copy(deviceName = "Impostor") else it },
            )
        assertEquals(HandshakeFailure.BAD_SIGNATURE, tamperedFinishName.listener.failure())

        for (invalid in listOf("", " leading", "line\nbreak", "A".repeat(MAX_DEVICE_NAME_BYTES + 1))) {
            val badResponse =
                exchange(
                    knownConnector(phone),
                    ListenerHandshake(laptop, Role.GUARDED, trust),
                    toConnector = { if (it is HandshakeMessage.Response) it.copy(deviceName = invalid) else it },
                )
            assertEquals(HandshakeFailure.MALFORMED, badResponse.connector.failure())

            val badFinish =
                exchange(
                    knownConnector(phone),
                    ListenerHandshake(laptop, Role.GUARDED, trust),
                    toListener = { if (it is HandshakeMessage.Finish) it.copy(deviceName = invalid) else it },
                )
            assertEquals(HandshakeFailure.MALFORMED, badFinish.listener.failure())
        }
    }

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
                                HandshakeTranscript.finish(
                                    connectorKey = hello!!.ephemeralKey.hexToByteArray(),
                                    listenerKey = response!!.ephemeralKey.hexToByteArray(),
                                    listener = laptop.publicKey,
                                    listenerRole = Role.GUARDED,
                                    listenerName = response.deviceName,
                                    connector = stranger.publicKey,
                                    connectorRole = message.role,
                                    connectorName = message.deviceName,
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

    @Test
    fun malformedOutOfOrderAndRepeatedMessagesAreRefused() {
        val trust = ListenerTrust(knownPeer = phone.publicKey)

        fun listener() = ListenerHandshake(laptop, Role.GUARDED, trust)
        val hello = knownConnector(phone).start()

        assertEquals(HandshakeFailure.UNSUPPORTED_VERSION, listener().receive(hello.copy(version = 2), NOW).failure())
        assertEquals(HandshakeFailure.MALFORMED, listener().receive(hello.copy(ephemeralKey = "zz"), NOW).failure())
        assertEquals(
            HandshakeFailure.MALFORMED,
            listener().receive(hello.copy(ephemeralKey = "04" + hello.ephemeralKey.drop(2)), NOW).failure(),
        )
        assertEquals(
            HandshakeFailure.UNEXPECTED_MESSAGE,
            listener().receive(HandshakeMessage.Accepted("00"), NOW).failure(),
        )

        val repeated = listener()
        assertIs<HandshakeStep.Send>(repeated.receive(hello, NOW))
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, repeated.receive(hello, NOW).failure())
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, repeated.receive(hello, NOW).failure())

        val connector = knownConnector(phone)
        val used = listener()
        val outcome = exchange(connector, used)
        outcome.connector.result()
        assertFailsWith<IllegalStateException> { connector.start() }
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, used.receive(hello, NOW).failure())

        val early = knownConnector(phone)
        assertEquals(HandshakeFailure.UNEXPECTED_MESSAGE, early.receive(HandshakeMessage.Accepted("00")).failure())
    }

    @Test
    fun exchangeKeyThatIsNotACurvePointIsRefused() {
        // No point on P-256 has an x-coordinate at or above the field prime.
        val offCurve = ByteArray(COMPRESSED_POINT_BYTES) { 0xFF.toByte() }.also { it[0] = 2 }

        assertNull(EphemeralKey.generate().agree(offCurve))
        assertNull(EphemeralKey.generate().agree(ByteArray(COMPRESSED_POINT_BYTES)))
        assertNull(EphemeralKey.generate().agree(ByteArray(0)))
    }

    @Test
    fun handshakeMessagesRoundTripThroughJson() {
        val messages =
            listOf(
                HandshakeMessage.Hello(HANDSHAKE_VERSION, "02ab"),
                HandshakeMessage.Response("02ab", "03cd", Role.GUARDED, "ThinkPad", "ef"),
                HandshakeMessage.Finish("03cd", Role.WATCHER, "Pixel 8", "ef", "01", pairingProof = "23"),
                HandshakeMessage.Finish("03cd", Role.WATCHER, "Pixel 8", "ef", "01"),
                HandshakeMessage.Accepted("45"),
                HandshakeMessage.Rejected(HandshakeFailure.BAD_TOKEN),
                HandshakeMessage.Rejected(HandshakeFailure.EXPIRED_TOKEN),
            )

        messages.forEach { assertEquals(it, decodeHandshakeMessage(encodeHandshakeMessage(it))) }
        assertTrue(encodeHandshakeMessage(messages.first()).startsWith("""{"type":"hello","""))
    }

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
        deviceName: String = DEFAULT_DEVICE_NAME,
    ) = ConnectorHandshake(device, PeerExpectation.FirstPairing(laptop.publicKey, token), deviceName = deviceName)

    private fun knownConnector(
        device: DeviceIdentity,
        deviceName: String = DEFAULT_DEVICE_NAME,
    ) = ConnectorHandshake(device, PeerExpectation.KnownPeer(laptop.publicKey), deviceName = deviceName)

    private fun freshExchangeKey(): String = EphemeralKey.generate().publicBytes.toHexString()

    private fun String.flipFirstHexDigit(): String = (if (first() == '0') '1' else '0') + drop(1)

    private class Outcome(
        val connector: HandshakeStep,
        val listener: HandshakeStep,
    )

    private fun exchange(
        connector: ConnectorHandshake,
        listener: ListenerHandshake,
        listenerNowMillis: Long = NOW,
        toListener: (HandshakeMessage) -> HandshakeMessage = { it },
        toConnector: (HandshakeMessage) -> HandshakeMessage = { it },
    ): Outcome {
        var connectorStep: HandshakeStep? = null
        var listenerStep: HandshakeStep? = null
        var outbound: HandshakeMessage? = connector.start()
        while (outbound != null) {
            val atListener = listener.receive(overTheWire(toListener(outbound)), nowMillis = listenerNowMillis)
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
