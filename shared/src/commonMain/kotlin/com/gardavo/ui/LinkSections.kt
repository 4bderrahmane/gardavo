package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.gardavo.engine.Role
import com.gardavo.session.LinkSide
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint

/** The link to [peer] as the role screens show it, whichever side of the link this device is. */
@Composable
internal fun PeerLinkSection(
    peer: Role,
    link: LinkSetup?,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    connectionError: String?,
) {
    when (link?.side) {
        LinkSide.LISTENER -> ListenerLinkSection(peer, link, peerConnected, peerVerified, peerAuthFailed)
        LinkSide.CONNECTOR -> ConnectorLinkSection(peer, link, peerConnected, peerVerified, peerAuthFailed, connectionError)
        null -> PeerStatusSection(peer, peerConnected, peerVerified)
    }
}

/** Shows this device's pairing code as a QR code and as text until a device has used it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListenerLinkSection(
    peer: Role,
    link: LinkSetup,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
) {
    val details = link.pairingDetails
    var revealCode by rememberSaveable { mutableStateOf(false) }
    var codeCopied by rememberSaveable(details) { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val viaRelay = details?.relay != null
    val listenerFailed = link.setupError != null && !link.serverReady
    val relayFailure = link.relayError?.takeIf { viaRelay && !link.serverReady }
    val showCode = details != null && link.serverReady && link.pairingCodeOpen

    val (status, tone) =
        when {
            relayFailure != null -> "Relay unavailable. Retrying…" to Tone.DANGER
            listenerFailed -> "Listener failed to start" to Tone.DANGER
            peerConnected && peerVerified -> "${peer.deviceTitle()} verified. The link is encrypted." to Tone.SUCCESS
            peerAuthFailed -> "Rejected a device with a wrong or used code" to Tone.DANGER
            peerConnected -> "Verifying the ${peer.deviceName()}…" to Tone.NEUTRAL
            viaRelay && !link.serverReady -> "Connecting to the relay…" to Tone.NEUTRAL
            details?.relay != null && link.pairingCodeOpen -> "Waiting for the ${peer.deviceName()} via ${details.host}" to Tone.NEUTRAL
            details != null && !link.serverReady -> "Starting the listener…" to Tone.NEUTRAL
            details != null && link.pairingCodeOpen -> "Listening on ${details.host}:${details.port}" to Tone.NEUTRAL
            details != null -> "Paired. Waiting for the ${peer.deviceName()} to reconnect…" to Tone.WARNING
            else -> "No ${peer.deviceName()} connected" to Tone.WARNING
        }

    Section(title = peer.deviceTitle()) {
        StatusLine(text = status, tone = tone)

        if (showCode) {
            val code = details.toPairingCode()
            Hint(
                "Scan this code with the ${peer.deviceName()}, or enter its text there. It admits only the first " +
                    "device that uses it.",
            )
            QrCodeImage(
                text = code,
                contentDescription = PAIRING_QR_DESCRIPTION,
                modifier = Modifier.widthIn(max = QR_MAX_WIDTH).fillMaxWidth().align(Alignment.CenterHorizontally),
            )
            SelectionContainer {
                Text(text = if (revealCode) code else details.toMaskedCode(), style = CodeTextStyle)
            }
            if (!viaRelay && details.host == PairingDetails.DEFAULT_HOST) {
                ErrorText("No network address was found, so only a device on this machine can connect.")
            }
        } else if (details != null && !link.pairingCodeOpen && !peerConnected) {
            Hint(
                "The code has been used. The paired ${peer.deviceName()} reconnects on its own. A new code " +
                    "forgets it and pairs another device.",
            )
        }

        if (details != null && link.serverReady) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showCode) {
                    SecondaryButton(
                        text = if (revealCode) "Hide code" else "Show code",
                        onClick = { revealCode = !revealCode },
                    )
                    SecondaryButton(
                        text = if (codeCopied) "Copied" else "Copy code",
                        onClick = {
                            runCatching { clipboardManager.setText(AnnotatedString(details.toPairingCode())) }
                            codeCopied = true
                        },
                    )
                }
                SecondaryButton(
                    text = "New code",
                    onClick = {
                        codeCopied = false
                        link.onNewCode()
                    },
                )
            }
        }

        if (link.onChangeNetwork != null && link.pairingCodeOpen) {
            RelayNetworkChoice(viaRelay, link.onChangeNetwork)
        }
        // A restart would replace the room and the pairing token, so a relay failure only reports and keeps retrying.
        if (relayFailure != null) {
            ErrorText(relayFailure)
        }
        if (link.setupError != null) {
            ErrorText(link.setupError)
            SecondaryButton(text = "Restart listener", onClick = link.onRestartListener)
        }
    }
}

@Composable
private fun RelayNetworkChoice(
    viaRelay: Boolean,
    onChangeNetwork: (RelayEndpoint?) -> Unit,
) {
    var editing by rememberSaveable(viaRelay) { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    when {
        viaRelay -> {
            SecondaryButton("Use local network", onClick = { onChangeNetwork(null) })
        }

        !editing -> {
            SecondaryButton("Use Internet relay", onClick = { editing = true })
        }

        else -> {
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    error = null
                },
                label = { Text("Relay address") },
                placeholder = { Text("wss://relay.example.org") },
                singleLine = true,
                isError = error != null,
                colors = gardavoFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let { ErrorText(it) }
            SecondaryButton("Connect to relay", onClick = {
                runCatching { RelayEndpoint.parse(address) }
                    .onSuccess(onChangeNetwork)
                    .onFailure { error = it.message }
            })
        }
    }
}

/** Shows the connection this device opened from a code it read, with a way to retry or read another. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConnectorLinkSection(
    peer: Role,
    link: LinkSetup,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    connectionError: String?,
) {
    val unreachable = connectionError != null && !peerConnected
    val address = link.pairingDetails?.let { "${it.host}:${it.port}" }
    val (status, tone) =
        when {
            peerConnected && peerVerified -> "${peer.deviceTitle()} verified. The link is encrypted." to Tone.SUCCESS
            peerAuthFailed -> "Authentication failed" to Tone.DANGER
            unreachable -> "Cannot reach the ${peer.deviceName()}" to Tone.DANGER
            peerConnected -> "Exchanging keys…" to Tone.NEUTRAL
            address != null -> "Connecting to $address…" to Tone.NEUTRAL
            else -> "Not connected" to Tone.WARNING
        }

    Section(title = peer.deviceTitle()) {
        StatusLine(text = status, tone = tone)
        if (peerAuthFailed) {
            ErrorText(authenticationFailedText(peer))
        } else if (unreachable) {
            ErrorText("Connection error: $connectionError")
            Hint(unreachableHint(peer, link.pairingDetails?.relay != null))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (peerAuthFailed || unreachable) SecondaryButton(text = "Retry", onClick = link.onRetryConnection)
            SecondaryButton(text = "Change code", onClick = link.onChangeCode)
        }
    }
}

/** The link state alone, for the demo, where the two roles start paired. */
@Composable
private fun PeerStatusSection(
    peer: Role,
    peerConnected: Boolean,
    peerVerified: Boolean,
) {
    Section(title = peer.deviceTitle()) {
        if (peerConnected && peerVerified) {
            StatusLine("${peer.deviceTitle()} verified. The link is encrypted.", Tone.SUCCESS)
        } else {
            StatusLine("No ${peer.deviceName()} connected", Tone.WARNING)
        }
    }
}

internal fun authenticationFailedText(peer: Role): String =
    "Authentication failed: the ${peer.deviceName()} refused this code, or it is not the device the code " +
        "names. A code works once, so show a new one there and read it again."

internal fun unreachableHint(
    peer: Role,
    viaRelay: Boolean,
): String =
    if (viaRelay) {
        "Check that both devices can reach the relay and the other device still has this session open. This device keeps retrying."
    } else {
        "Check that the ${peer.deviceName()} still shows its code and that both devices share a network. This " +
            "device keeps retrying."
    }

private val QR_MAX_WIDTH = 280.dp
