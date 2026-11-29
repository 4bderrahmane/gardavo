package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.MAX_DEVICE_NAME_BYTES
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation
import com.gardavo.protocol.encodeDeviceNameHex
import com.gardavo.qr.ALPHANUMERIC_CHARACTERS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PairingDetailsTest {
    private val key = DeviceIdentity.generate().publicKey
    private val token = PairingToken.generate()

    private fun details(role: Role, name: String = "ThinkPad") = PairingDetails(
        host = "192.168.1.25",
        port = 8947,
        listenerKey = key,
        token = token,
        listenerRole = role,
        listenerName = name,
    )

    @Test
    fun codeRoundTripsForBothRolesAndGivesTheReaderTheOtherRole() {
        for (role in Role.entries) {
            val created = details(role)
            val code = created.toPairingCode()

            assertEquals(created, PairingDetails.parseCode(code))
            assertEquals(created, PairingDetails.parseCode("  ${code.lowercase()}  "))
            assertEquals(role.opposite, created.connectorRole)
        }
        assertTrue(details(Role.GUARDED).toPairingCode().startsWith("GARDAVO:1:G:192.168.1.25:8947:"))
        assertTrue(details(Role.WATCHER).toPairingCode().startsWith("GARDAVO:1:W:192.168.1.25:8947:"))
    }

    @Test
    fun codeUsesOnlyQRAlphanumericCharactersAndPreservesDeviceNamesWithPunctuationAndUtf8() {
        val names =
            listOf(
                "Pixel 8",
                "Abderrahmane's Laptop",
                "sdk_gphone64_x86_64",
                "Café — Bureau",
                "host:1",
                "Phone 📱",
            )
        for (name in names) {
            val lan = details(Role.WATCHER, name = name)
            val lanCode = lan.toPairingCode()
            assertTrue(lanCode.all { it in ALPHANUMERIC_CHARACTERS }, lanCode)
            assertEquals(lan, PairingDetails.parseCode(lanCode))
            assertEquals(lan, PairingDetails.parseCode(lanCode.lowercase()))

            val relay = lan.copy(
                host = "relay.example.org",
                port = 443,
                relay = RelayRoute(tls = true, joinTicket = RelayRoomKeys().joinTicket),
            )
            val relayCode = relay.toPairingCode()
            assertTrue(relayCode.all { it in ALPHANUMERIC_CHARACTERS }, relayCode)
            assertEquals(relay, PairingDetails.parseCode(relayCode.lowercase()))
        }
    }

    @Test
    fun codeExpectsTheListenerKeyAndToken() {
        val expectation = assertIs<PeerExpectation.FirstPairing>(details(Role.GUARDED).toExpectation())

        assertEquals(key, expectation.listenerKey)
        assertEquals(token, expectation.token)
    }

    @Test
    fun maskedCodeAndToStringNeverShowTheToken() {
        val created = details(Role.GUARDED)
        val tokenHex = token.encodeToHex()

        assertFalse(tokenHex in created.toMaskedCode().lowercase())
        assertTrue(created.toMaskedCode().startsWith("GARDAVO:1:G:192.168.1.25:8947:"))
        assertFalse(tokenHex in created.toString().lowercase())
        assertTrue("REDACTED" in created.toString())
    }

    @Test
    fun hostMayContainColons() {
        val created = details(Role.GUARDED).copy(host = "fd00::1")

        assertEquals(created, PairingDetails.parseCode(created.toPairingCode()))
    }

    @Test
    fun relayCodesRoundTripWithoutRevealingTheRoomOwnerTicketOrMaskingTheServerAddress() {
        val keys = RelayRoomKeys()
        val created = details(Role.WATCHER).copy(
            host = "relay.example.org",
            port = 443,
            relay = RelayRoute(tls = true, joinTicket = keys.joinTicket),
        )
        val code = created.toPairingCode()
        assertEquals(created, PairingDetails.parseCode(code.lowercase()))
        assertEquals(RelayEndpoint.parse("wss://relay.example.org"), created.relayEndpoint)
        assertTrue(code.all { it in ALPHANUMERIC_CHARACTERS })
        assertFalse(keys.ownerTicket in code.lowercase())
        assertTrue("RELAY.EXAMPLE.ORG" in created.toMaskedCode())
        assertFalse(keys.joinTicket in created.toMaskedCode().lowercase())
        assertFalse(token.encodeToHex() in created.toMaskedCode().lowercase())
        assertFalse(keys.joinTicket in created.toString().lowercase())
        assertTrue(PairingDetails.parseCodeResult(code.replace(":WSS:", ":WS:")).isFailure)
        assertTrue(PairingDetails.parseCodeResult(code.replace(keys.joinTicket.uppercase(), "BAD")).isFailure)
    }

    @Test
    fun onlyLoopbackMayUseAnUnencryptedRelaySocket() {
        assertEquals(RelayEndpoint("127.0.0.1", 8080, false), RelayEndpoint.parse("ws://127.0.0.1:8080"))
        for (address in listOf(
            "ws://relay.example.org",
            "wss://user@host",
            "wss://host:99999",
            "wss://host/path",
            "ws://127.0.0.1.example.org",
        )) {
            assertFailsWith<IllegalArgumentException> { RelayEndpoint.parse(address) }
        }
    }

    @Test
    fun malformedCodesAreRefusedWithAReason() {
        val nameHex = encodeDeviceNameHex("ThinkPad")
        val keyHex = key.encodeToHex()
        val tokenHex = token.encodeToHex()
        val overlongNameHex = "41".repeat(MAX_DEVICE_NAME_BYTES + 1)
        val refused =
            listOf(
                "",
                "not-a-code",
                "192.168.1.1:8947:$nameHex:$keyHex:$tokenHex",
                "OTHER:1:G:192.168.1.1:8947:$nameHex:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:$keyHex:$tokenHex",
                "GARDAVO:2:G:192.168.1.1:8947:$nameHex:$keyHex:$tokenHex",
                "GARDAVO:1:X:192.168.1.1:8947:$nameHex:$keyHex:$tokenHex",
                "GARDAVO:1:G::8947:$nameHex:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:port:$nameHex:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:70000:$nameHex:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947::$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:414:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:ZZ:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:FF:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:20:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:0A:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:$overlongNameHex:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:$nameHex:${keyHex.drop(2)}:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:$nameHex:$keyHex:short",
            )

        for (code in refused) {
            val result = PairingDetails.parseCodeResult(code)
            assertTrue(result.isFailure, code)
            assertFalse(result.exceptionOrNull()?.message.isNullOrBlank(), code)
        }
        assertTrue(PairingDetails.parseCodeResult("GARDAVO:1:G:192.168.1.1:8947:$nameHex:$keyHex:$tokenHex").isSuccess)
    }
}
