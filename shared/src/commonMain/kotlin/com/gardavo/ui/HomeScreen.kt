package com.gardavo.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    onGuard: () -> Unit,
    onWatch: () -> Unit,
    onPairWithCode: () -> Unit,
    canScan: Boolean = false,
    onOpenSettings: (() -> Unit)? = null,
    onOpenDemo: (() -> Unit)? = null,
    deviceFingerprint: String? = null,
    identityError: String? = null,
) {
    ScreenColumn(centered = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "Gardavo", style = MaterialTheme.typography.h3, modifier = Modifier.weight(1f))
                if (onOpenSettings != null) SecondaryButton("Settings", onClick = onOpenSettings, icon = GearIcon)
            }
            Hint("A two-device anti-theft guard. One device stays put; the other keeps watch over an encrypted link.")
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RoleOption(
                title = "Guard this device",
                description =
                    "Leave it here. It shows a code for the watcher to scan, then watches power, USB, input, " +
                        "and motion.",
                onClick = onGuard,
            )
            RoleOption(
                title = "Watch the other device",
                description =
                    "Keep it with you. It shows a code for the device to guard to scan, then raises the alarm " +
                        "if the guard is disturbed or goes silent.",
                onClick = onWatch,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(text = if (canScan) "Scan a pairing code" else "Enter a pairing code", onClick = onPairWithCode)
            Hint("When the other device already shows a code. This device takes the other role.")
        }

        if (onOpenDemo != null) {
            SecondaryButton(text = "Try both roles on this computer", onClick = onOpenDemo)
        }

        if (deviceFingerprint != null) {
            Text(
                text = "Device ID: ${deviceFingerprint.chunked(DEVICE_ID_GROUP).joinToString(" ")}",
                style = CodeTextStyle,
                color = GardavoTheme.colors.textMuted,
            )
        } else if (identityError != null) {
            ErrorText(identityError)
        }
    }
}

@Composable
private fun RoleOption(
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, GardavoTheme.colors.border, shape)
                .clickable(onClick = onClick)
                .padding(20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.h6)
            Hint(description)
        }
        Text(text = "→", style = MaterialTheme.typography.h6, color = GardavoTheme.colors.textMuted)
    }
}

private const val DEVICE_ID_GROUP = 4
