package com.gardavo.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.gardavo.platform.NoOpAlarmPlayer
import com.gardavo.platform.SystemBars
import com.gardavo.platform.SystemThemeSource
import com.gardavo.sensors.SimulatedSensors
import com.gardavo.session.AppSessionController
import com.gardavo.session.Appearance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class SystemThemeUiTest {
    @Test
    fun systemAppearanceFollowsTheReportedPreferenceUntilTheOwnerOverridesIt() =
        runDesktopComposeUiTest {
            val systemTheme = FakeSystemTheme(prefersDark = true)
            val bars = RecordingSystemBars()
            val controller = AppSessionController(sensors = SimulatedSensors(), alarmPlayer = NoOpAlarmPlayer)
            try {
                setContent { App(controller = controller, systemBars = bars, systemTheme = systemTheme) }
                waitUntil { bars.darkTheme == true }

                systemTheme.prefersDark.value = false
                waitUntil { bars.darkTheme == false }

                systemTheme.prefersDark.value = true
                waitUntil { bars.darkTheme == true }

                controller.updateAppearance(Appearance.LIGHT)
                waitUntil { bars.darkTheme == false }
            } finally {
                controller.close()
            }
        }

    private class FakeSystemTheme(
        prefersDark: Boolean?,
    ) : SystemThemeSource {
        override val prefersDark = MutableStateFlow(prefersDark)
    }

    private class RecordingSystemBars : SystemBars {
        @Volatile
        var darkTheme: Boolean? = null

        override fun matchTheme(darkTheme: Boolean) {
            this.darkTheme = darkTheme
        }
    }
}
