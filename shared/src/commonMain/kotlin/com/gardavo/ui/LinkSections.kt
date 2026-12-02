package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import com.gardavo.engine.Role
import com.gardavo.protocol.HandshakeFailure
import com.gardavo.session.LinkSide
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint
import kotlinx.coroutines.launch

/** The link to [peer] as the role screens show it, whichever side of the link this device is. */
@Composable
internal fun PeerLinkSection(
    peer: Role,
    link: LinkSetup?,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    securityFailure: HandshakeFailure? = null,
    connectionError: String?,
) {
    when (link?.side) {
        LinkSide.LISTENER -> {
            ListenerLinkSection(
                peer = peer,
                link = link,
                peerConnected = peerConnected,
                peerVerified = peerVerified,
                peerAuthFailed = peerAuthFailed,
                securityFailure = securityFailure,
            )
        }

        LinkSide.CONNECTOR -> {
            ConnectorLinkSection(
                peer = peer,
                link = link,
                peerConnected = peerConnected,
                peerVerified = peerVerified,
                peerAuthFailed = peerAuthFailed,
                securityFailure = securityFailure,
                connectionError = connectionError,
            )
        }

        null -> PeerStatusSection(peer, peerConnected = peerConnected, peerVerified = peerVerified)
    }
}

/** Shows this device's pairing code as a QR code and as text until a device has used it or it expires. */
@Composable
internal fun ListenerLinkSection(
    peer: Role,
    link: LinkSetup,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    securityFailure: HandshakeFailure? = null,
) {
    val details = link.pairingDetails
    val pairedName = link.peerName
    var revealCode by rememberSaveable { mutableStateOf(false) }
    var codeCopied by rememberSaveable(details) { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val viaRelay = details?.relay != null
    val listenerFailed = link.setupError != null && !link.serverReady
    val relayFailure = link.relayError?.takeIf { viaRelay && !link.serverReady }
    val showCode = details != null && link.serverReady && link.pairingCodeOpen

    // With no code on screen, the listener admits only the device it paired with, so a device refused for sending no
    // code is a stranger. With a code on screen, it is any device that did not read it, such as one this one forgot.
    val awaitedPeer = pairedName?.takeIf { !link.pairingCodeOpen }
    val refusedWithoutCode = peerAuthFailed && securityFailure == HandshakeFailure.UNKNOWN_PEER

    val (status, tone) =
        when {
            relayFailure != null -> "Relay unavailable. Retrying…" to Tone.DANGER
            listenerFailed -> "Listener failed to start" to Tone.DANGER
            peerConnected && peerVerified -> verifiedPeerStatus(peer, pairedName) to Tone.SUCCESS
            peerAuthFailed && securityFailure == HandshakeFailure.EXPIRED_TOKEN -> "Rejected a device with an expired code" to Tone.DANGER
            refusedWithoutCode && awaitedPeer != null -> "Refused an unknown device" to Tone.DANGER
            refusedWithoutCode -> "Refused a device that sent no code" to Tone.DANGER
            peerAuthFailed && securityFailure == HandshakeFailure.SAME_ROLE -> "Refused a device that holds the same role" to Tone.DANGER
            peerAuthFailed && securityFailure == HandshakeFailure.NO_ANSWER -> "A device connected but did not answer" to Tone.WARNING
            peerAuthFailed -> "Rejected a device with a wrong or used code" to Tone.DANGER
            peerConnected -> "Verifying the ${peer.deviceName}…" to Tone.NEUTRAL
            viaRelay && !link.serverReady -> "Connecting to the relay…" to Tone.NEUTRAL
            details?.relay != null && link.pairingCodeOpen -> "Waiting for the ${peer.deviceName} via ${details.host}" to Tone.NEUTRAL
            details != null && !link.serverReady -> "Starting the listener…" to Tone.NEUTRAL
            details != null && link.pairingCodeOpen -> "Listening on ${details.host}:${details.port}" to Tone.NEUTRAL
            details != null && link.pairingCodeExpired -> "Pairing code expired" to Tone.WARNING
            details != null -> "Paired. Waiting for the ${peer.deviceName} to reconnect…" to Tone.WARNING
            else -> "No ${peer.deviceName} connected" to Tone.WARNING
        }

    Section(title = peer.deviceTitle) {
        StatusLine(text = status, tone = tone)

        when {
            showCode -> {
                val code = details.toPairingCode()
                Hint(
                    "Scan this code with the ${peer.deviceName}, or enter its text there. It admits only the first " +
                        "device that uses it, and expires after ${pairingLifetimeText(link.pairingCodeTtlMillis)}.",
                )
                QRCodeImage(
                    text = code,
                    contentDescription = PAIRING_QR_DESCRIPTION,
                    modifier = Modifier.widthIn(max = QR_MAX_WIDTH).fillMaxWidth().align(Alignment.CenterHorizontally),
                )
                SelectionContainer {
                    Text(text = if (revealCode) code else details.toMaskedCode(), style = CODE_TEXT_STYLE)
                }
                if (!viaRelay && details.host == PairingDetails.DEFAULT_HOST) {
                    ErrorText("No network address was found, so only a device on this machine can connect.")
                }
            }

            details != null && link.pairingCodeExpired && !peerConnected -> {
                Hint("This pairing code has expired. Press New code to show a fresh one.")
            }

            details != null && !link.pairingCodeOpen && !peerConnected -> {
                val paired = pairedName ?: "The paired ${peer.deviceName}"
                Hint(
                    "$paired reconnects on its own, with no code, including after either app restarts. A new code " +
                        "forgets it and pairs another device.",
                )
            }
        }

        if (refusedWithoutCode && awaitedPeer != null) {
            ErrorText(
                "A device that is not $awaitedPeer tried to connect without a code. If $awaitedPeer was reset or " +
                    "reinstalled, press New code and pair it again.",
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
                            val code = details.toPairingCode()
                            scope.launch { runCatching { clipboard.setClipEntry(plainTextClipEntry(code)) } }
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

        if (link.onChangeNetwork != null && (link.pairingCodeOpen || link.pairingCodeExpired)) {
            RelayNetworkChoice(viaRelay = viaRelay, onChangeNetwork = link.onChangeNetwork)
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
private fun RelayNetworkChoice(viaRelay: Boolean, onChangeNetwork: (RelayEndpoint?) -> Unit) {
    var editing by rememberSaveable(viaRelay) { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    when {
        viaRelay -> SecondaryButton("Use local network", onClick = { onChangeNetwork(null) })

        !editing -> SecondaryButton("Use Internet relay", onClick = { editing = true })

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
            SecondaryButton(
                text = "Connect to relay",
                onClick = {
                    runCatching { RelayEndpoint.parse(address) }
                        .onSuccess(onChangeNetwork)
                        .onFailure { error = it.message }
                },
            )
        }
    }
}

/** Shows the connection this device opened from a code it read, with a way to retry or read another. */
@Composable
internal fun ConnectorLinkSection(
    peer: Role,
    link: LinkSetup,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    securityFailure: HandshakeFailure? = null,
    connectionError: String?,
) {
    val unreachable = connectionError != null && !peerConnected
    val peerName = link.peerName ?: link.pairingDetails?.listenerName
    val address = link.connectAddress
    // Without a code, this device reconnects to the device it paired with before.
    val knownPeer = link.pairingDetails == null && link.pairedDevice != null
    // A listener that stays silent is retried, unlike one that refuses this device.
    val unanswered = peerAuthFailed && securityFailure == HandshakeFailure.NO_ANSWER
    val refused = peerAuthFailed && !unanswered
    val (status, tone) =
        when {
            peerConnected && peerVerified -> verifiedPeerStatus(peer, peerName) to Tone.SUCCESS
            refused && securityFailure == HandshakeFailure.EXPIRED_TOKEN -> "Pairing code expired" to Tone.DANGER
            refused -> "Authentication failed" to Tone.DANGER
            unreachable -> "Cannot reach the ${peer.deviceName}" to Tone.DANGER
            unanswered -> noAnswerStatus(peerName ?: "the ${peer.deviceName}") to Tone.WARNING
            peerConnected -> (if (peerName != null) "Exchanging keys with $peerName…" else "Exchanging keys…") to Tone.NEUTRAL
            address != null -> (if (peerName != null) "Connecting to $peerName ($address)…" else "Connecting to $address…") to Tone.NEUTRAL
            else -> "Not connected" to Tone.WARNING
        }

    Section(title = peer.deviceTitle) {
        StatusLine(text = status, tone = tone)
        when {
            refused && securityFailure != null && (knownPeer || securityFailure == HandshakeFailure.SAME_ROLE) -> {
                ErrorText(knownPeerRefusalText(peerName ?: "The ${peer.deviceName}", securityFailure))
            }

            refused -> ErrorText(authenticationFailedText(peer, peerName, securityFailure))

            unreachable && knownPeer && peerName != null -> {
                ErrorText(connectionError)
                Hint(knownPeerUnreachableHint(peerName, viaRelay = link.viaRelay))
            }

            unreachable -> {
                ErrorText(connectionError)
                Hint(unreachableHint(peer, viaRelay = link.viaRelay))
            }

            unanswered -> Hint(noAnswerText(peerName ?: "The ${peer.deviceName}"))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (peerAuthFailed || unreachable) SecondaryButton(text = "Retry", onClick = link.onRetryConnection)
            SecondaryButton(text = if (knownPeer) "Pair with a code" else "Change code", onClick = link.onChangeCode)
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
    Section(title = peer.deviceTitle) {
        if (peerConnected && peerVerified) {
            StatusLine("${peer.deviceTitle} verified. The link is encrypted.", Tone.SUCCESS)
        } else {
            StatusLine("No ${peer.deviceName} connected", Tone.WARNING)
        }
    }
}

/** Whole minutes read as minutes, anything shorter or uneven as seconds, rounded up. */
internal fun pairingLifetimeText(ttlMillis: Long): String {
    val minutes = ttlMillis / 60_000L
    if (minutes > 0 && ttlMillis % 60_000L == 0L) return if (minutes == 1L) "1 minute" else "$minutes minutes"
    val seconds = (ttlMillis + 999L) / 1_000L
    return if (seconds == 1L) "1 second" else "$seconds seconds"
}

internal fun verifiedPeerStatus(peer: Role, peerName: String?): String = if (peerName != null) {
    "${peer.deviceTitle} verified: $peerName. The link is encrypted."
} else {
    "${peer.deviceTitle} verified. The link is encrypted."
}

internal fun authenticationFailedText(
    peer: Role,
    peerName: String? = null,
    failure: HandshakeFailure? = null,
): String {
    val namedPeer = peerName?.let { "${peer.deviceName} ($it)" } ?: peer.deviceName
    return when (failure) {
        HandshakeFailure.EXPIRED_TOKEN ->
            "Pairing code expired: the $namedPeer refused this code because its time limit passed. " +
                "Show a new code there and read it again."

        HandshakeFailure.NO_ANSWER -> noAnswerText("The $namedPeer")

        else ->
            "Authentication failed: the $namedPeer refused this code, or it is not the device the code " +
                "names. A code works once, so show a new one there and read it again."
    }
}

internal fun noAnswerStatus(peerName: String): String = "No answer from $peerName. Retrying…"

internal fun noAnswerText(peerName: String): String =
    "$peerName accepted the connection but did not finish the key exchange in time. This device keeps retrying."

internal fun knownPeerRefusalText(peerName: String, failure: HandshakeFailure): String = when (failure) {
    HandshakeFailure.UNEXPECTED_PEER ->
        "The device that answered is not $peerName: it presented a different identity key. If $peerName was reset or " +
            "reinstalled, forget it on this device and pair again with a code."

    HandshakeFailure.UNKNOWN_PEER -> "$peerName no longer knows this device. Forget it on this device, then pair again with a code."

    HandshakeFailure.SAME_ROLE ->
        "$peerName now holds this device's role. Once this device is idle, it reconnects and takes the other role."

    else -> "$peerName refused the connection. Try again, or forget it on this device and pair again with a code."
}

internal fun knownPeerUnreachableHint(peerName: String, viaRelay: Boolean): String = if (viaRelay) {
    "Check that both devices can reach the relay and that Gardavo is open on $peerName. This device keeps retrying."
} else {
    "Check that Gardavo is open on $peerName and that both devices share a network. If its address has changed, pair " +
        "again with a code. This device keeps retrying."
}

internal fun unreachableHint(peer: Role, viaRelay: Boolean): String = if (viaRelay) {
    "Check that both devices can reach the relay and the other device still has this session open. This device keeps retrying."
} else {
    "On the same network, keep the code open on the ${peer.deviceName}. On different networks, choose Use Internet relay " +
        "on that device and scan its new code. This device keeps retrying."
}

private val QR_MAX_WIDTH = 280.dp
