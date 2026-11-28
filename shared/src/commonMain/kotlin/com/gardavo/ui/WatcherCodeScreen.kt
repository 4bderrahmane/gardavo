package com.gardavo.ui

import androidx.compose.runtime.Composable
import com.gardavo.engine.Role
import com.gardavo.protocol.HandshakeFailure

/** The watcher's pairing code, shown until the device to be guarded has read it and the link is up. */
@Composable
fun WatcherCodeScreen(
    link: LinkSetup,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    securityFailure: HandshakeFailure? = null,
    onOpenSettings: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    SystemBackHandler(enabled = onBack != null) { onBack?.invoke() }

    ScreenColumn {
        ScreenHeader(
            title = "Watch the other device",
            subtitle = "Keep this device with you. The device that reads this code becomes the guarded one.",
            onBack = onBack,
        ) {
            if (onOpenSettings != null) SettingsButton(onClick = onOpenSettings)
        }

        ListenerLinkSection(
            peer = Role.GUARDED,
            link = link,
            peerConnected = peerConnected,
            peerVerified = peerVerified,
            peerAuthFailed = peerAuthFailed,
            securityFailure = securityFailure,
        )

        Hint("Set the PIN and arm on the guarded device. This screen keeps watch once it has paired.")
    }
}
