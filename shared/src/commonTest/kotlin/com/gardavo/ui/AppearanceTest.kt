package com.gardavo.ui

import com.gardavo.session.Appearance
import kotlin.test.Test
import kotlin.test.assertEquals

class AppearanceTest {
    @Test
    fun systemFollowsTheSystemWhileLightAndDarkOverrideIt() {
        for (systemPrefersDark in listOf(false, true)) {
            assertEquals(systemPrefersDark, Appearance.SYSTEM.isDark(systemPrefersDark))
            assertEquals(false, Appearance.LIGHT.isDark(systemPrefersDark))
            assertEquals(true, Appearance.DARK.isDark(systemPrefersDark))
        }
    }
}
