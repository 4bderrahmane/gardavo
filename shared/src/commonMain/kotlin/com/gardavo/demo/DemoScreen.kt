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
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardedState
import com.gardavo.platform.AlarmPlayer
import com.gardavo.platform.ComposeSystemThemeSource
import com.gardavo.platform.SystemThemeSource
import com.gardavo.sensors.SensorEvent
import com.gardavo.session.Appearance
import com.gardavo.ui.GardavoTheme
import com.gardavo.ui.GuardedRoleContent
import com.gardavo.ui.Hint
import com.gardavo.ui.SecondaryButton
import com.gardavo.ui.WatcherRoleContent
import com.gardavo.ui.isDark
import kotlinx.coroutines.launch

@Composable
fun DemoScreen(
    alarmPlayer: AlarmPlayer,
    onExitDemo: (() -> Unit)? = null,
    appearance: Appearance = Appearance.SYSTEM,
    systemTheme: SystemThemeSource = ComposeSystemThemeSource,
) {
    val scope = rememberCoroutineScope()
    val session = remember(alarmPlayer, scope) { DemoSession(alarmPlayer, scope) }
    DisposableEffect(session) { onDispose { session.close() } }

    GardavoTheme(darkTheme = appearance.isDark(systemTheme)) {
        val border = GardavoTheme.colors.border
        Column(modifier = Modifier.fillMaxSize()) {
            DemoControls(session = session, onExitDemo = onExitDemo)
            Divider(color = border)
            Row(modifier = Modifier.fillMaxSize()) {
                DemoPane(title = "Guarded device", modifier = Modifier.weight(1f)) {
                    GuardedRoleContent(session.guarded, session.sensors, session.link.first)
                }
                Divider(color = border, modifier = Modifier.width(1.dp).fillMaxHeight())
                DemoPane(title = "Watcher device", modifier = Modifier.weight(1f)) {
                    WatcherRoleContent(session.watcher, session.link.second)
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
            style = MaterialTheme.typography.overline,
            color = GardavoTheme.colors.textMuted,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
        )
        Divider(color = GardavoTheme.colors.border)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DemoControls(
    session: DemoSession,
    onExitDemo: (() -> Unit)?,
) {
    val reading by session.sensors.currentReading.collectAsState()
    val connected by session.link.connected.collectAsState()
    val state by session.guarded.guardedState.collectAsState()
    val armed = state is GuardedState.Armed
    val pluggedIn = reading.onExternalPower == true
    val usbAttached = DemoSession.USB_DRIVE in reading.attachedDevices
    val headphonesPlugged = !reading.pluggedHeadphones.isNullOrEmpty()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = "Demo", style = MaterialTheme.typography.h5)
                Hint("Arm the guard, then try one change per run. Both alarms share one speaker.")
            }
            if (onExitDemo != null) SecondaryButton(text = "Exit demo", onClick = onExitDemo)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SecondaryButton(
                text = if (pluggedIn) "Unplug charger" else "Plug in charger",
                onClick = { session.sensors.setPower(!pluggedIn) },
            )
            SecondaryButton(
                text = if (usbAttached) "Remove USB drive" else "Attach USB drive",
                onClick = { session.sensors.setDevices(if (usbAttached) emptySet() else setOf(DemoSession.USB_DRIVE)) },
            )
            SecondaryButton(
                text = if (headphonesPlugged) "Unplug headphones" else "Plug in headphones",
                onClick = { session.sensors.setHeadphones(if (headphonesPlugged) emptySet() else setOf(DemoSession.HEADPHONES)) },
            )
            SecondaryButton(text = "Send input", onClick = session.sensors::reportInput, enabled = armed)
            SecondaryButton(
                text = "Move device",
                onClick = { scope.launch { session.sensors.emit(SensorEvent.MotionDetected) } },
                enabled = armed,
            )
            SecondaryButton(
                text = if (connected) "Cut link" else "Restore link",
                onClick = if (connected) session.link::cutLink else session.link::restoreLink,
            )
        }
    }
}
