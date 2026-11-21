package com.gardavo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.gardavo.engine.GuardConfig
import com.gardavo.transport.PairingDetails

@Composable
fun GuardedSetupScreen(
    config: GuardConfig,
    pairingDetails: PairingDetails?,
    serverReady: Boolean,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    setupError: String?,
    onArmWithPin: (String) -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onRegenerateTicket: (() -> Unit)? = null,
    onRetryListener: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    var pinInput by rememberSaveable { mutableStateOf("") }
    var pinError by rememberSaveable { mutableStateOf<String?>(null) }

    fun submitArmRequest() {
        val trimmed = pinInput.trim()
        if (trimmed.length < MIN_PIN_LENGTH) {
            pinError = "Use at least $MIN_PIN_LENGTH characters."
        } else {
            pinError = null
            // Clear the input so returning to setup cannot reveal the previous PIN.
            pinInput = ""
            onArmWithPin(trimmed)
        }
    }

    ScreenColumn {
        ScreenHeader(title = "Set up the guard", subtitle = "This device stays here and is watched.") {
            if (onOpenSettings != null) SecondaryButton("Settings", onClick = onOpenSettings, icon = GearIcon)
            if (onBack != null) SecondaryButton("Back", onClick = onBack)
        }

        WatcherLinkSection(
            pairingDetails = pairingDetails,
            serverReady = serverReady,
            peerConnected = peerConnected,
            peerVerified = peerVerified,
            peerAuthFailed = peerAuthFailed,
            setupError = setupError,
            onRegenerateTicket = onRegenerateTicket,
            onRetryListener = onRetryListener,
        )

        Section(title = "PIN") {
            Hint(
                "You will need it to disarm within ${config.graceMillis / 1000}s of a trigger. " +
                    "It cannot change until this session ends.",
            )
            PinField(
                value = pinInput,
                onValueChange = {
                    pinInput = it
                    pinError = null
                },
                label = "Session PIN",
                onDone = ::submitArmRequest,
                isError = pinError != null,
            )
            pinError?.let { ErrorText(it) }
            PrimaryButton(text = "Arm in ${config.countdownMillis / 1000}s", onClick = ::submitArmRequest)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatcherLinkSection(
    pairingDetails: PairingDetails?,
    serverReady: Boolean,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    setupError: String?,
    onRegenerateTicket: (() -> Unit)?,
    onRetryListener: (() -> Unit)?,
) {
    var revealTicket by rememberSaveable { mutableStateOf(false) }
    var ticketCopied by rememberSaveable(pairingDetails) { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val listenerFailed = setupError != null && !serverReady

    val (status, tone) =
        when {
            listenerFailed -> "Listener failed to start" to Tone.DANGER
            peerConnected && peerVerified -> "Watcher verified. The link is encrypted." to Tone.SUCCESS
            peerAuthFailed -> "Rejected a device with the wrong ticket" to Tone.DANGER
            peerConnected -> "Verifying the watcher…" to Tone.NEUTRAL
            pairingDetails != null && !serverReady -> "Starting the listener…" to Tone.NEUTRAL
            pairingDetails != null -> "Listening on ${pairingDetails.host}:${pairingDetails.port}" to Tone.NEUTRAL
            else -> "No watcher connected" to Tone.WARNING
        }

    Section(title = "Watcher") {
        StatusLine(text = status, tone = tone)

        if (pairingDetails != null) {
            val fullTicket = pairingDetails.toPairingTicket()
            Hint("Enter this ticket on the watcher. Reveal it only where nobody else can see the screen.")
            SelectionContainer {
                Text(
                    text = if (revealTicket) fullTicket else pairingDetails.toMaskedTicket(),
                    style = CodeTextStyle,
                )
            }
            if (pairingDetails.host == PairingDetails.DEFAULT_HOST) {
                ErrorText("No network address was found, so only a watcher on this machine can connect.")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    text = if (revealTicket) "Hide ticket" else "Show ticket",
                    onClick = { revealTicket = !revealTicket },
                )
                SecondaryButton(
                    text = if (ticketCopied) "Copied" else "Copy ticket",
                    onClick = {
                        runCatching { clipboardManager.setText(AnnotatedString(fullTicket)) }
                        ticketCopied = true
                    },
                )
                if (onRegenerateTicket != null) {
                    SecondaryButton(
                        text = "New ticket",
                        onClick = {
                            ticketCopied = false
                            onRegenerateTicket()
                        },
                    )
                }
            }
        }

        if (setupError != null) {
            ErrorText(setupError)
            if (onRetryListener != null) SecondaryButton(text = "Restart listener", onClick = onRetryListener)
        }
    }
}

private const val MIN_PIN_LENGTH = 4
