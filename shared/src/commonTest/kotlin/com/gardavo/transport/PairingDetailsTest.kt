package com.gardavo.transport

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.PairingToken
import com.gardavo.protocol.PeerExpectation
import com.gardavo.qr.ALPHANUMERIC_CHARACTERS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PairingDetailsTest {
    private val key = DeviceIdentity.generate().publicKey
    private val token = PairingToken.generate()

    private fun details(role: Role) =
        PairingDetails(host = "192.168.1.25", port = 8947, listenerKey = key, token = token, listenerRole = role)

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
    fun codeUsesOnlyQrAlphanumericCharactersSoTheSymbolStaysSmall() {
        val code = details(Role.WATCHER).toPairingCode()

        assertTrue(code.all { it in ALPHANUMERIC_CHARACTERS }, code)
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
    fun malformedCodesAreRefusedWithAReason() {
        val keyHex = key.encodeToHex()
        val tokenHex = token.encodeToHex()
        val refused =
            listOf(
                "",
                "not-a-code",
                "192.168.1.1:8947:$keyHex:$tokenHex",
                "OTHER:1:G:192.168.1.1:8947:$keyHex:$tokenHex",
                "GARDAVO:2:G:192.168.1.1:8947:$keyHex:$tokenHex",
                "GARDAVO:1:X:192.168.1.1:8947:$keyHex:$tokenHex",
                "GARDAVO:1:G::8947:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:port:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:70000:$keyHex:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:${keyHex.drop(2)}:$tokenHex",
                "GARDAVO:1:G:192.168.1.1:8947:$keyHex:short",
            )

        for (code in refused) {
            val result = PairingDetails.parseCodeResult(code)
            assertTrue(result.isFailure, code)
            assertFalse(result.exceptionOrNull()?.message.isNullOrBlank(), code)
        }
        assertTrue(PairingDetails.parseCodeResult("GARDAVO:1:G:192.168.1.1:8947:$keyHex:$tokenHex").isSuccess)
    }
}
