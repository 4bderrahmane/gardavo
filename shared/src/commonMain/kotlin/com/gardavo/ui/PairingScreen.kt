package com.gardavo.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.gardavo.engine.Role
import com.gardavo.platform.CodeScanner
import com.gardavo.platform.UnavailableCodeScanner
import com.gardavo.protocol.HandshakeFailure
import kotlinx.coroutines.launch

/**
 * Reads the pairing code another device shows, with the camera where there is one and as text everywhere.
 * Before a code is read the role is open; afterwards [joiningAs] is the role the code gave this device, and
 * the screen shows the connection's progress until the link is up.
 */
@Composable
fun PairingScreen(
    codeScanner: CodeScanner = UnavailableCodeScanner,
    joiningAs: Role? = null,
    initialCode: String = "",
    startScanning: Boolean = false,
    peerConnected: Boolean = false,
    peerVerified: Boolean = false,
    peerAuthFailed: Boolean = false,
    securityFailure: HandshakeFailure? = null,
    peerName: String? = null,
    codeError: String? = null,
    connectionError: String? = null,
    connectingTo: String? = null,
    viaRelay: Boolean = false,
    onConnectCode: (String) -> Boolean = { false },
    onRetryConnection: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    var codeInput by rememberSaveable(initialCode) { mutableStateOf(initialCode) }

    // A code restored from an earlier attempt stays masked until the owner asks to see it.
    var showCode by rememberSaveable(initialCode) { mutableStateOf(initialCode.isEmpty()) }
    var scanning by rememberSaveable { mutableStateOf(startScanning && codeScanner.available) }
    var scannerProblem by rememberSaveable { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val unreachable = connectionError != null && !peerConnected
    val peer = joiningAs?.opposite

    val subtitle =
        when (joiningAs) {
            null -> "Read the code the other device shows. This device takes the other role."
            Role.WATCHER -> "This device will watch the guarded device."
            Role.GUARDED -> "This device will be guarded. The watcher keeps watch over it."
        }

    SystemBackHandler(enabled = onBack != null) { onBack?.invoke() }

    ScreenColumn {
        ScreenHeader(title = "Pair with a code", subtitle = subtitle, onBack = onBack)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                codeError != null -> ErrorText("Code error: $codeError")

                peer != null && peerAuthFailed && securityFailure == HandshakeFailure.NO_ANSWER -> {
                    StatusLine(noAnswerStatus(peerName ?: "the ${peer.deviceName}"), Tone.WARNING)
                    Hint(noAnswerText(peerName ?: "The ${peer.deviceName}"))
                }

                peer != null && peerAuthFailed -> ErrorText(authenticationFailedText(peer, peerName, securityFailure))

                peer != null && unreachable -> {
                    ErrorText("Connection error: $connectionError")
                    Hint(unreachableHint(peer, viaRelay))
                }

                peerConnected && peerVerified -> {
                    StatusLine(if (peerName != null) "Verified: $peerName" else "Verified", Tone.SUCCESS)
                }

                peerConnected -> {
                    StatusLine(
                        if (peerName != null) "Exchanging keys with $peerName…" else "Exchanging keys…",
                        Tone.NEUTRAL,
                    )
                }

                connectingTo != null -> {
                    StatusLine(
                        if (peerName != null) "Connecting to $peerName ($connectingTo)…" else "Connecting to $connectingTo…",
                        Tone.NEUTRAL,
                    )
                }
            }
        }

        if (codeScanner.available) {
            Section(title = "Scan the code") {
                if (scanning) {
                    codeScanner.Viewfinder(
                        onCode = { text -> if (onConnectCode(text)) scanning = false },
                        onUnavailable = { reason ->
                            scanning = false
                            scannerProblem = reason
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(MaterialTheme.shapes.medium)
                            .border(1.dp, GardavoTheme.colors.border, MaterialTheme.shapes.medium),
                    )
                    Hint("Point the camera at the QR code on the other device.")
                    SecondaryButton(text = "Stop scanning", onClick = { scanning = false })
                } else {
                    PrimaryButton(
                        text = if (joiningAs == null) "Scan pairing code" else "Scan another code",
                        onClick = {
                            scannerProblem = null
                            scanning = true
                        },
                    )
                }
                scannerProblem?.let { ErrorText(it) }
            }
        }

        Section(title = if (codeScanner.available) "Or enter it as text" else "Enter the code") {
            OutlinedTextField(
                value = codeInput,
                onValueChange = { codeInput = it },
                label = { Text(CODE_LABEL) },
                placeholder = { Text("GARDAVO:1:…", style = CODE_TEXT_STYLE) },
                singleLine = true,
                textStyle = CODE_TEXT_STYLE,
                isError = codeError != null || unreachable || peerAuthFailed,
                visualTransformation = if (showCode) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConnectCode(codeInput) }),
                trailingIcon = { QuietButton(if (showCode) "Hide" else "Show", onClick = { showCode = !showCode }) },
                colors = gardavoFieldColors(),
                modifier = Modifier.fillMaxWidth().onEnterKey { onConnectCode(codeInput) },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    text = "Paste",
                    onClick = {
                        scope.launch {
                            val pasted = runCatching { clipboard.getClipEntry()?.plainText()?.trim() }.getOrNull()
                            if (!pasted.isNullOrEmpty()) codeInput = pasted
                        }
                    },
                )
                if (codeInput.isNotBlank()) SecondaryButton(text = "Clear", onClick = { codeInput = "" })
                if (onRetryConnection != null && joiningAs != null && (unreachable || peerAuthFailed || peerConnected)) {
                    SecondaryButton(text = "Retry", onClick = onRetryConnection)
                }
            }
            PrimaryButton(text = "Connect", onClick = { onConnectCode(codeInput) })
        }

        Hint("The link opens only after both devices prove who they are, and it is encrypted from then on.")
    }
}

/** Label of the code field, also used by UI tests to find it. */
internal const val CODE_LABEL = "Pairing code"
