package com.gardavo

import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.gardavo.demo.DemoScreen
import com.gardavo.platform.DesktopAlarmPlayer
import com.gardavo.protocol.DesktopIdentityStore
import com.gardavo.sensors.DesktopSensors
import com.gardavo.session.AppSessionStore
import com.gardavo.transport.DesktopLanAddressProvider
import com.gardavo.ui.App

/** Opens the home screen, or the two-panel demo when launched with --demo. */
fun main(args: Array<String>) =
    application {
        val demo = "--demo" in args
        val alarmPlayer = remember { DesktopAlarmPlayer() }
        Window(
            onCloseRequest = {
                AppSessionStore.clear()
                alarmPlayer.stop()
                exitApplication()
            },
            title = if (demo) "Gardavo — Desktop demo" else "Gardavo",
            state = if (demo) rememberWindowState(width = 1100.dp, height = 720.dp) else rememberWindowState(),
        ) {
            if (demo) {
                DemoScreen(alarmPlayer)
            } else {
                App(
                    sensors = remember { DesktopSensors() },
                    alarmPlayer = alarmPlayer,
                    lanAddressProvider = remember { DesktopLanAddressProvider() },
                    identityStore = remember { DesktopIdentityStore() },
                )
            }
        }
    }
