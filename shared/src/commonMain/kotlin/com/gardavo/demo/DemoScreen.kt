package com.gardavo.demo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardedState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.sensors.SensorEvent
import com.gardavo.ui.GardavoTheme
import com.gardavo.ui.GuardedRoleContent
import com.gardavo.ui.WatcherRoleContent
import kotlinx.coroutines.launch

/** Runs the real guarded and watcher screens with simulated sensors, a local link and one siren. */
@Composable
fun DemoScreen(alarmPlayer: AlarmPlayer) {
    val scope = rememberCoroutineScope()
    val session = remember(alarmPlayer, scope) { DemoSession(alarmPlayer, scope) }
    DisposableEffect(session) { onDispose { session.close() } }

    GardavoTheme {
        Column(modifier = Modifier.fillMaxSize()) {
            DemoControls(session)
            Divider()
            Row(modifier = Modifier.fillMaxSize()) {
                DemoPane("Guarded device", Modifier.weight(1f)) {
                    GuardedRoleContent(session.guarded, session.sensors, session.link.first)
                }
                Divider(modifier = Modifier.width(1.dp).fillMaxHeight())
                DemoPane("Watcher", Modifier.weight(1f)) {
                    WatcherRoleContent(session.watcher, session.link.second, requireTicketPairing = false)
                }
            }
        }
    }
}

@Composable
private fun DemoPane(
    title: String,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = title,
            style = MaterialTheme.typography.subtitle2,
            color = MaterialTheme.colors.primary,
            modifier = Modifier.padding(start = 20.dp, top = 12.dp),
        )
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DemoControls(session: DemoSession) {
    val reading by session.sensors.currentReading.collectAsState()
    val connected by session.link.connected.collectAsState()
    val state by session.guarded.guardedState.collectAsState()
    val armed = state is GuardedState.Armed
    val scope = rememberCoroutineScope()
    Surface(color = MaterialTheme.colors.surface) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Text("Simulated controls", style = MaterialTheme.typography.h6)
            Text(
                "Arm the guarded device, then try one change per run. Both alarms share one speaker.",
                style = MaterialTheme.typography.body2,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val pluggedIn = reading.onExternalPower == true
                OutlinedButton(onClick = { session.sensors.setPower(!pluggedIn) }) {
                    Text(if (pluggedIn) "Unplug charger" else "Plug in charger")
                }
                val usbAttached = DemoSession.USB_DRIVE in reading.attachedDevices
                OutlinedButton(onClick = { session.sensors.setDevices(if (usbAttached) emptySet() else setOf(DemoSession.USB_DRIVE)) }) {
                    Text(if (usbAttached) "Remove USB drive" else "Attach USB drive")
                }
                OutlinedButton(onClick = session.sensors::reportInput, enabled = armed) {
                    Text("Send input")
                }
                OutlinedButton(onClick = { scope.launch { session.sensors.emit(SensorEvent.MotionDetected) } }, enabled = armed) {
                    Text("Move device")
                }
                OutlinedButton(onClick = if (connected) session.link::cutLink else session.link::restoreLink) {
                    Text(if (connected) "Cut link" else "Restore link")
                }
            }
        }
    }
}
