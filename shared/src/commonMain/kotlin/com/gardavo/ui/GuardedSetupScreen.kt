package com.gardavo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.gardavo.engine.GuardConfig
import com.gardavo.engine.Role
import com.gardavo.protocol.HandshakeFailure

@Composable
fun GuardedSetupScreen(
    config: GuardConfig,
    link: LinkSetup?,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    securityFailure: HandshakeFailure? = null,
    connectionError: String?,
    onArmWithPin: (String) -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    hasInputMonitor: Boolean = false,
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

    SystemBackHandler(enabled = onBack != null) { onBack?.invoke() }

    ScreenColumn {
        ScreenHeader(title = "Set up the guard", subtitle = "This device stays here and is watched.", onBack = onBack) {
            if (onOpenSettings != null) SettingsButton(onClick = onOpenSettings)
        }

        PeerLinkSection(
            peer = Role.WATCHER,
            link = link,
            peerConnected = peerConnected,
            peerVerified = peerVerified,
            peerAuthFailed = peerAuthFailed,
            securityFailure = securityFailure,
            connectionError = connectionError,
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
            if (hasInputMonitor) {
                Hint(
                    "On Linux, the screen locks once armed. On GNOME, any key press or pointer movement then alerts the watcher, " +
                        "even on the lock screen. Elsewhere, only input inside Gardavo counts.",
                )
            }
            PrimaryButton(text = "Arm in ${config.countdownMillis / 1000}s", onClick = ::submitArmRequest)
        }
    }
}

private const val MIN_PIN_LENGTH = 4
