package com.gardavo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.gardavo.engine.GuardConfig
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SettingsScreenUITest {
    @Test
    fun theSirenSwitchSilencesThisDeviceAndRestoreDefaultsTurnsItBackOn() = runDesktopComposeUiTest {
        var settings by mutableStateOf(GuardConfig())
        setContent {
            GardavoTheme(darkTheme = false) {
                SettingsScreen(settings = settings, onChange = { settings = it }, onDone = {})
            }
        }

        onNodeWithText(SIREN).performScrollTo().assertIsOn().performClick()
        onNodeWithText(SIREN).assertIsOff()
        assertEquals(GuardConfig(sirenEnabled = false), settings)

        onNodeWithText("Restore defaults").performScrollTo().performClick()
        onNodeWithText(SIREN).assertIsOn()
        assertEquals(GuardConfig(), settings)
    }

    private companion object {
        const val SIREN = "Siren on this device"
    }
}
