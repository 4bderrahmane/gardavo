package com.gardavo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import com.gardavo.platform.AndroidAlarmPlayer
import com.gardavo.platform.AndroidCodeScanner
import com.gardavo.platform.AndroidDeviceNameProvider
import com.gardavo.platform.AndroidSessionKeepAlive
import com.gardavo.platform.AndroidSystemBars
import com.gardavo.protocol.AndroidIdentityStore
import com.gardavo.sensors.AndroidSensors
import com.gardavo.session.AndroidPeerStore
import com.gardavo.session.AndroidSettingsStore
import com.gardavo.transport.AndroidLanAddressProvider
import com.gardavo.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val sensors = remember { AndroidSensors(applicationContext) }
            val alarmPlayer = remember { AndroidAlarmPlayer() }
            val keepAlive = remember { AndroidSessionKeepAlive(this) }
            val lanAddressProvider = remember { AndroidLanAddressProvider(applicationContext) }
            val deviceNameProvider = remember { AndroidDeviceNameProvider(applicationContext) }
            val identityStore = remember { AndroidIdentityStore(applicationContext) }
            val settingsStore = remember { AndroidSettingsStore(applicationContext) }
            val peerStore = remember { AndroidPeerStore(applicationContext) }
            val systemBars = remember { AndroidSystemBars(this) }
            val codeScanner = remember { AndroidCodeScanner(applicationContext) }
            App(
                sensors = sensors,
                alarmPlayer = alarmPlayer,
                keepAlive = keepAlive,
                lanAddressProvider = lanAddressProvider,
                deviceNameProvider = deviceNameProvider,
                identityStore = identityStore,
                settingsStore = settingsStore,
                peerStore = peerStore,
                systemBars = systemBars,
                codeScanner = codeScanner,
            )
        }
    }
}
