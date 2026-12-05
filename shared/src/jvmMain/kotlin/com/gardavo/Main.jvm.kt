package com.gardavo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.gardavo.demo.DemoScreen
import com.gardavo.platform.DesktopAlarmPlayer
import com.gardavo.platform.DesktopDeviceNameProvider
import com.gardavo.platform.DesktopScreenLocker
import com.gardavo.platform.DesktopSessionKeepAlive
import com.gardavo.platform.DesktopSystemThemeSource
import com.gardavo.protocol.DesktopIdentityStore
import com.gardavo.resources.Res
import com.gardavo.resources.gardavo_icon
import com.gardavo.sensors.DesktopSensors
import com.gardavo.session.AppSessionStore
import com.gardavo.session.DesktopPeerStore
import com.gardavo.session.DesktopSettingsStore
import com.gardavo.session.decodeSettings
import com.gardavo.transport.DesktopLanAddressProvider
import com.gardavo.ui.App
import org.jetbrains.compose.resources.painterResource

fun main(args: Array<String>) {
    application {
        val startedInDemo = "--demo" in args
        var inDemo by remember { mutableStateOf(startedInDemo) }
        val alarmPlayer = remember { DesktopAlarmPlayer() }
        val keepAlive = remember { DesktopSessionKeepAlive() }
        val settingsStore = remember { DesktopSettingsStore() }
        val systemTheme = remember { DesktopSystemThemeSource() }
        Window(
            onCloseRequest = {
                AppSessionStore.clear()
                alarmPlayer.stop()
                keepAlive.release()
                systemTheme.close()
                exitApplication()
            },
            title = if (inDemo) "Gardavo — Desktop demo" else "Gardavo",
            icon = painterResource(Res.drawable.gardavo_icon),
            state = rememberWindowState(width = 1120.dp, height = 760.dp),
        ) {
            if (inDemo) {
                DemoScreen(
                    alarmPlayer = alarmPlayer,
                    // Read each time the demo opens, so it uses the theme last chosen in the settings.
                    appearance = remember { decodeSettings(settingsStore.read()).appearance },
                    systemTheme = systemTheme,
                    onExitDemo = if (startedInDemo) {
                        null
                    } else {
                        {
                            alarmPlayer.stop()
                            inDemo = false
                        }
                    },
                )
            } else {
                App(
                    sensors = remember { DesktopSensors() },
                    alarmPlayer = alarmPlayer,
                    keepAlive = keepAlive,
                    screenLocker = remember { DesktopScreenLocker() },
                    lanAddressProvider = remember { DesktopLanAddressProvider() },
                    deviceNameProvider = remember { DesktopDeviceNameProvider() },
                    identityStore = remember { DesktopIdentityStore() },
                    settingsStore = settingsStore,
                    peerStore = remember { DesktopPeerStore() },
                    systemTheme = systemTheme,
                    onOpenDemo = { inDemo = true },
                )
            }
        }
    }
}
