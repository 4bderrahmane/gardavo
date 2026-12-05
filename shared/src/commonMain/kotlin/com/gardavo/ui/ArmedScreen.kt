package com.gardavo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gardavo.engine.DeviceSnapshot
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.TriggerReason
import com.gardavo.sensors.InputCoverage

@Composable
fun ArmedScreen(
    snapshot: DeviceSnapshot = DeviceSnapshot(onExternalPower = null, attachedDevices = emptySet()),
    triggers: Set<TriggerReason> = GuardConfig.GUARD_TRIGGERS,
    peerConnected: Boolean = false,
    peerVerified: Boolean = false,
    watcherName: String? = null,
    inputCoverage: InputCoverage? = null,
    onInteraction: () -> Unit = {},
) {
    val interactionSource = remember { MutableInteractionSource() }
    val power =
        when {
            TriggerReason.POWER_CHANGED !in triggers -> NOT_WATCHED
            snapshot.onExternalPower == true -> "On external power"
            snapshot.onExternalPower == false -> "On battery"
            else -> NOT_REPORTED
        }
    val usb =
        if (TriggerReason.DEVICE_CHANGED in triggers) "${snapshot.attachedDevices.size} attached" else NOT_WATCHED
    val pluggedHeadphones = snapshot.pluggedHeadphones
    val headphones =
        when {
            TriggerReason.HEADPHONES_CHANGED !in triggers -> NOT_WATCHED
            pluggedHeadphones == null -> NOT_REPORTED
            pluggedHeadphones.isEmpty() -> "None plugged in"
            else -> "Plugged in"
        }
    val (watcher, watcherTone) =
        when {
            peerConnected && peerVerified -> (if (watcherName != null) "Connected ($watcherName)" else "Connected") to Tone.SUCCESS
            peerConnected -> "Verifying…" to Tone.NEUTRAL
            else -> "Not connected" to Tone.WARNING
        }

    // Back counts as touching the screen, so it opens the PIN prompt instead of leaving the app.
    SystemBackHandler(onBack = onInteraction)

    ScreenColumn(
        modifier = Modifier.clickable(interactionSource = interactionSource, indication = null, onClick = onInteraction),
        centered = true,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = "This device is armed", style = MaterialTheme.typography.h4)
            Hint("Watching ${describeTriggers(triggers)}. Any change opens a short window to enter the PIN.")
        }

        Column {
            BaselineRow("Power") { Text(power, style = MaterialTheme.typography.body2) }
            Divider(color = GardavoTheme.colors.border)
            BaselineRow("USB devices") {
                Text(usb, style = MaterialTheme.typography.body2)
            }
            Divider(color = GardavoTheme.colors.border)
            BaselineRow("Headphones") { Text(headphones, style = MaterialTheme.typography.body2) }
            Divider(color = GardavoTheme.colors.border)
            if (inputCoverage != null) {
                BaselineRow("Input") {
                    when (inputCoverage) {
                        InputCoverage.DESKTOP -> StatusLine("Desktop, including pointer movement", Tone.SUCCESS)
                        InputCoverage.WINDOW -> StatusLine("Gardavo window only", Tone.WARNING)
                        InputCoverage.SCREEN_CONTROLS -> StatusLine("Armed screen controls only", Tone.WARNING)
                    }
                }
                Divider(color = GardavoTheme.colors.border)
            }
            BaselineRow("Watcher") { StatusLine(watcher, watcherTone) }
        }

        PrimaryButton(text = "Enter PIN", onClick = onInteraction)
    }
}

@Composable
private fun BaselineRow(label: String, value: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.body2, color = GardavoTheme.colors.textSecondary)
        value()
    }
}

internal fun describeTriggers(triggers: Set<TriggerReason>): String {
    val names =
        TriggerReason.entries.mapNotNull { reason ->
            when (reason) {
                TriggerReason.POWER_CHANGED -> "power"
                TriggerReason.DEVICE_CHANGED -> "USB devices"
                TriggerReason.HEADPHONES_CHANGED -> "headphones"
                TriggerReason.INPUT -> "input"
                TriggerReason.MOTION -> "movement"
                TriggerReason.INPUT_MONITOR_LOST, TriggerReason.LINK_LOST -> null
            }?.takeIf { reason in triggers }
        }
    return if (names.size <= 1) names.joinToString() else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"
}

private const val NOT_WATCHED = "Not watched"
private const val NOT_REPORTED = "Not reported"
