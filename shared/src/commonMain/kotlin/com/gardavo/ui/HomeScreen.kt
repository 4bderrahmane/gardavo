package com.gardavo.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.session.LinkSide
import com.gardavo.session.PairedDevice

/** A connector's attempt to reach the paired device from the home screen, before the key exchange gives it a role. */
class PairedLinkAttempt(
    val connected: Boolean,
    val connectionError: String?,
    failure: HandshakeFailure?,
) {
    /** Why the paired device refused this device. Retrying stops until the owner acts. */
    val refusal: HandshakeFailure? = failure?.takeIf { it != HandshakeFailure.NO_ANSWER }

    /** The paired device accepted the connection but did not finish the key exchange in time. Retrying goes on. */
    val unanswered: Boolean = failure == HandshakeFailure.NO_ANSWER
}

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
    pairedDevice: PairedDevice? = null,
    pairedLinkAttempt: PairedLinkAttempt? = null,
    peerStoreError: String? = null,
    onReconnect: () -> Unit = {},
    onForget: () -> Unit = {},
) {
    ScreenColumn(centered = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TitleRow(title = "Gardavo", style = MaterialTheme.typography.h3) {
                if (onOpenSettings != null) SettingsButton(onClick = onOpenSettings)
            }
            Hint("A two-device anti-theft guard. One device stays put; the other keeps watch over an encrypted link.")
        }

        if (pairedDevice != null) {
            PairedDeviceSection(
                device = pairedDevice,
                attempt = pairedLinkAttempt,
                onReconnect = onReconnect,
                onForget = onForget,
            )
        }

        // A device that connects to its paired device takes whichever role that device does not hold.
        if (pairedDevice?.side != LinkSide.CONNECTOR) {
            val waitsFor = pairedDevice?.name
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RoleOption(
                    title = "Guard this device",
                    description = if (waitsFor != null) {
                        "Leave it here. It waits for $waitsFor to connect, then watches power, USB, input, and motion."
                    } else {
                        "Leave it here. It shows a code for the watcher to scan, then watches power, USB, input, and motion."
                    },
                    onClick = onGuard,
                )
                RoleOption(
                    title = "Watch the other device",
                    description = if (waitsFor != null) {
                        "Keep it with you. It waits for $waitsFor to connect, then raises the alarm if $waitsFor is " +
                            "disturbed or goes silent."
                    } else {
                        "Keep it with you. It shows a code for the device to guard to scan, then raises the alarm if the " +
                            "guard is disturbed or goes silent."
                    },
                    onClick = onWatch,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(text = if (canScan) "Scan a pairing code" else "Enter a pairing code", onClick = onPairWithCode)
            Hint(
                if (pairedDevice != null) {
                    "To pair with a device that shows a code. It replaces ${pairedDevice.name} once it pairs."
                } else {
                    "When the other device already shows a code. This device takes the other role."
                },
            )
        }

        if (onOpenDemo != null) {
            SecondaryButton(text = "Try both roles on this computer", onClick = onOpenDemo)
        }

        if (deviceFingerprint != null) {
            Text(
                text = "Device ID: ${groupDeviceId(deviceFingerprint)}",
                style = CODE_TEXT_STYLE,
                color = GardavoTheme.colors.textMuted,
            )
        } else if (identityError != null) {
            ErrorText(identityError)
        }
        peerStoreError?.let { ErrorText(it) }
    }
}

@Composable
private fun PairedDeviceSection(
    device: PairedDevice,
    attempt: PairedLinkAttempt?,
    onReconnect: () -> Unit,
    onForget: () -> Unit,
) {
    val unreachable = attempt?.connectionError != null && !attempt.connected && attempt.refusal == null
    Section(title = "Paired device") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = device.name, style = MaterialTheme.typography.subtitle1)
            Text(
                text = "Device ID: ${groupDeviceId(device.fingerprint)}",
                style = CODE_TEXT_STYLE,
                color = GardavoTheme.colors.textMuted,
            )
        }
        when (device.side) {
            LinkSide.LISTENER -> Hint("Pick a role below. ${device.name} reconnects on its own, with no code.")

            LinkSide.CONNECTOR -> {
                val (status, tone) =
                    when {
                        attempt == null -> "Not connected" to Tone.WARNING
                        attempt.refusal != null -> "${device.name} refused this device" to Tone.DANGER
                        unreachable -> "Cannot reach ${device.name}" to Tone.DANGER
                        attempt.unanswered -> noAnswerStatus(device.name) to Tone.WARNING
                        attempt.connected -> "Exchanging keys with ${device.name}…" to Tone.NEUTRAL
                        else -> "Connecting to ${device.name} (${device.address})…" to Tone.NEUTRAL
                    }
                StatusLine(status, tone)
                when {
                    attempt?.refusal != null -> ErrorText(knownPeerRefusalText(device.name, attempt.refusal))

                    unreachable -> {
                        ErrorText("Connection error: ${attempt.connectionError}")
                        Hint(knownPeerUnreachableHint(device.name, viaRelay = device.viaRelay))
                    }

                    attempt?.unanswered == true -> Hint(noAnswerText(device.name))
                }
                Hint("${device.name} chooses the roles. This device takes the other one.")
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (device.side == LinkSide.CONNECTOR && (attempt == null || attempt.refusal != null || unreachable || attempt.unanswered)) {
                SecondaryButton(text = if (attempt == null) "Reconnect" else "Retry", onClick = onReconnect)
            }
            SecondaryButton(text = "Forget this device", onClick = onForget)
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
        modifier = Modifier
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

private fun groupDeviceId(fingerprint: String): String = fingerprint.chunked(DEVICE_ID_GROUP).joinToString(" ")

private const val DEVICE_ID_GROUP = 4
