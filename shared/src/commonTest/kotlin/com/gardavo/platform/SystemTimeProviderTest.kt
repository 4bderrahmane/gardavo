package com.gardavo.platform

import kotlin.test.Test
import kotlin.test.assertTrue

class SystemTimeProviderTest {
    @Test
    fun systemTimeProviderReturnsPositiveEpochMilliseconds() {
        assertTrue(SystemTimeProvider.nowMillis() > 0L)
    }
}
