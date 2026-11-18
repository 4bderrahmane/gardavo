package com.gardavo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import com.gardavo.platform.AndroidAlarmPlayer
import com.gardavo.platform.AndroidSessionKeepAlive
import com.gardavo.protocol.AndroidIdentityStore
import com.gardavo.sensors.AndroidSensors
import com.gardavo.transport.AndroidLanAddressProvider
import com.gardavo.ui.App

/** Hosts the shared [App] with Android adapters. */
class MainActivity : ComponentActivity() {
    /** Supplies adapters for this activity instance. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val sensors = remember { AndroidSensors(applicationContext) }
            val alarmPlayer = remember { AndroidAlarmPlayer() }
            val keepAlive = remember { AndroidSessionKeepAlive(this) }
            val lanAddressProvider = remember { AndroidLanAddressProvider(applicationContext) }
            val identityStore = remember { AndroidIdentityStore(applicationContext) }
            App(
                sensors = sensors,
                alarmPlayer = alarmPlayer,
                keepAlive = keepAlive,
                lanAddressProvider = lanAddressProvider,
                identityStore = identityStore,
            )
        }
    }
}
