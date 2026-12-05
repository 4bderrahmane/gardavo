package com.gardavo.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceIdentityTest {
    @Test
    fun generatedIdentitiesHaveDistinctPublicKeysOfTheWireSize() {
        val identities = List(8) { DeviceIdentity.generate() }

        assertEquals(identities.size, identities.map { it.publicKey }.toSet().size)
        assertEquals(identities.size, identities.map { it.publicKey.fingerprint }.toSet().size)
        for (identity in identities) assertEquals(DevicePublicKey.ENCODED_SIZE_BYTES, identity.publicKey.toByteArray().size)
    }

    @Test
    fun identityLoadedFromTheSameStoreKeepsItsPublicKeyAcrossLaunches() {
        val store = InMemoryIdentityStore()

        val firstLaunch = DeviceIdentity.loadOrCreate(store)
        val secondLaunch = DeviceIdentity.loadOrCreate(store)

        assertEquals(firstLaunch.publicKey, secondLaunch.publicKey)
        val message = "restart".encodeToByteArray()
        assertTrue(firstLaunch.publicKey.verify(message, secondLaunch.sign(message)))
    }

    @Test
    fun separateStoresProduceDifferentIdentities() {
        val laptop = DeviceIdentity.loadOrCreate(InMemoryIdentityStore())
        val phone = DeviceIdentity.loadOrCreate(InMemoryIdentityStore())

        assertNotEquals(laptop.publicKey, phone.publicKey)
    }

    @Test
    fun clearedOrUnreadableStoreYieldsANewIdentityThatIsSaved() {
        val store = InMemoryIdentityStore()
        val original = DeviceIdentity.loadOrCreate(store)

        store.clear()
        assertNull(store.read())
        val afterClear = DeviceIdentity.loadOrCreate(store)
        assertNotEquals(original.publicKey, afterClear.publicKey)

        store.write(byteArrayOf(1, 2, 3))
        val afterCorruption = DeviceIdentity.loadOrCreate(store)
        assertNotEquals(afterClear.publicKey, afterCorruption.publicKey)
        assertEquals(afterCorruption.publicKey, DeviceIdentity.loadOrCreate(store).publicKey)
    }

    @Test
    fun signatureVerifiesOnlyWithTheSignersKeyAndUnchangedData() {
        val signer = DeviceIdentity.generate()
        val stranger = DeviceIdentity.generate()
        val data = "handshake transcript".encodeToByteArray()
        val signature = signer.sign(data)

        assertTrue(signer.publicKey.verify(data, signature))
        assertFalse(stranger.publicKey.verify(data, signature))
        assertFalse(signer.publicKey.verify("another transcript".encodeToByteArray(), signature))

        val tampered = signature.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(signer.publicKey.verify(data, tampered))
        assertFalse(signer.publicKey.verify(data, signature.copyOf(signature.size - 1)))
        assertFalse(signer.publicKey.verify(data, ByteArray(0)))
    }

    @Test
    fun publicKeyRoundTripsThroughBytesAndHex() {
        val identity = DeviceIdentity.generate()
        val data = "pairing".encodeToByteArray()
        val signature = identity.sign(data)

        val fromBytes = DevicePublicKey.decode(identity.publicKey.toByteArray())
        val fromHex = DevicePublicKey.fromHex(identity.publicKey.encodeToHex())

        assertEquals(identity.publicKey, fromBytes)
        assertEquals(identity.publicKey, fromHex)
        assertEquals(identity.publicKey.hashCode(), fromHex.hashCode())
        assertEquals(identity.publicKey.fingerprint, fromBytes.fingerprint)
        assertTrue(fromBytes.verify(data, signature))
        assertTrue(fromHex.verify(data, signature))
    }

    @Test
    fun malformedPublicKeysAreRejected() {
        val valid = DeviceIdentity.generate().publicKey.toByteArray()

        assertFailsWith<IllegalArgumentException> { DevicePublicKey.decode(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { DevicePublicKey.decode(valid.copyOf(valid.size - 1)) }
        assertFailsWith<IllegalArgumentException> { DevicePublicKey.decode(valid + 0) }
        assertFailsWith<IllegalArgumentException> { DevicePublicKey.decode(valid.copyOf().also { it[0] = 4 }) }
        assertFailsWith<IllegalArgumentException> { DevicePublicKey.fromHex("not hexadecimal") }
    }

    @Test
    fun publicKeyThatIsNotACurvePointVerifiesNothing() {
        val signer = DeviceIdentity.generate()
        val data = "handshake transcript".encodeToByteArray()
        // No point on P-256 has an x-coordinate at or above the field prime.
        val offCurve = ByteArray(DevicePublicKey.ENCODED_SIZE_BYTES) { 0xFF.toByte() }.also { it[0] = 2 }

        runCatching { DevicePublicKey.decode(offCurve) }
            .onSuccess { assertFalse(it.verify(data, signer.sign(data))) }
            .onFailure { assertIs<IllegalArgumentException>(it) }
    }

    @Test
    fun storedIdentityWithMismatchedHalvesIsReplaced() {
        val laptopStore = InMemoryIdentityStore()
        val phoneStore = InMemoryIdentityStore()
        val laptop = DeviceIdentity.loadOrCreate(laptopStore)
        val phone = DeviceIdentity.loadOrCreate(phoneStore)
        val publicSize = DevicePublicKey.ENCODED_SIZE_BYTES
        val mixed = phoneStore.read()!!.copyOf(publicSize) + laptopStore.read()!!.drop(publicSize)

        laptopStore.write(mixed)
        val reloaded = DeviceIdentity.loadOrCreate(laptopStore)

        assertNotEquals(laptop.publicKey, reloaded.publicKey)
        assertNotEquals(phone.publicKey, reloaded.publicKey)
    }

    @Test
    fun toStringShowsTheFingerprintAndNoPrivateKeyBytes() {
        val store = InMemoryIdentityStore()
        val identity = DeviceIdentity.loadOrCreate(store)
        val privateHex =
            store
                .read()!!
                .drop(DevicePublicKey.ENCODED_SIZE_BYTES)
                .toByteArray()
                .toHexString()
        val label = identity.toString()

        assertTrue("REDACTED" in label)
        assertTrue(identity.publicKey.fingerprint in label)
        assertEquals("DevicePublicKey(${identity.publicKey.fingerprint})", identity.publicKey.toString())
        assertFalse(privateHex.windowed(16).any { it in label })
    }

    @Test
    fun inMemoryStoreReturnsCopiesOfTheSavedKey() {
        val store = InMemoryIdentityStore()
        val identity = DeviceIdentity.loadOrCreate(store)

        store.read()!!.fill(0)

        assertEquals(identity.publicKey, DeviceIdentity.loadOrCreate(store).publicKey)
    }

    @Test
    fun identitySavedByAnotherCopyWhileWaitingForTheLockIsUsedInsteadOfANewOne() {
        val otherCopy = InMemoryIdentityStore()
        val otherIdentity = DeviceIdentity.loadOrCreate(otherCopy)
        val store =
            object : IdentityStore by InMemoryIdentityStore() {
                // The other copy saves its identity after this one found none, before this one gets the lock.
                override fun <T> withCreationLock(action: () -> T): T {
                    write(otherCopy.read()!!)
                    return action()
                }
            }

        assertEquals(otherIdentity.publicKey, DeviceIdentity.loadOrCreate(store).publicKey)
    }
}
