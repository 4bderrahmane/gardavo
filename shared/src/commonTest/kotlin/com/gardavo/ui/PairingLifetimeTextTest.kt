package com.gardavo.ui

import com.gardavo.protocol.ListenerTrust
import kotlin.test.Test
import kotlin.test.assertEquals

class PairingLifetimeTextTest {
    @Test
    fun lifetimeReadsInWholeMinutesOrRoundedUpSeconds() {
        assertEquals("5 minutes", pairingLifetimeText(ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS))
        assertEquals("1 minute", pairingLifetimeText(60_000L))
        assertEquals("90 seconds", pairingLifetimeText(90_000L))
        assertEquals("1 second", pairingLifetimeText(200L))
        assertEquals("2 seconds", pairingLifetimeText(1_001L))
    }
}
