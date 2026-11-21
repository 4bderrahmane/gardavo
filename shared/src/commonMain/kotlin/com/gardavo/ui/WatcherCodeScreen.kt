package com.gardavo.ui

import androidx.compose.runtime.Composable
import com.gardavo.engine.Role

/** The watcher's pairing code, shown until the device to be guarded has read it and the link is up. */
@Composable
fun WatcherCodeScreen(
    link: LinkSetup,
    peerConnected: Boolean,
    peerVerified: Boolean,
    peerAuthFailed: Boolean,
    onOpenSettings: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    ScreenColumn {
        ScreenHeader(
            title = "Watch the other device",
            subtitle = "Keep this device with you. The device that reads this code becomes the guarded one.",
        ) {
            if (onOpenSettings != null) SecondaryButton("Settings", onClick = onOpenSettings, icon = GearIcon)
            if (onBack != null) SecondaryButton("Back", onClick = onBack)
        }

        ListenerLinkSection(
            peer = Role.GUARDED,
            link = link,
            peerConnected = peerConnected,
            peerVerified = peerVerified,
            peerAuthFailed = peerAuthFailed,
        )

        Hint("Set the PIN and arm on the guarded device. This screen keeps watch once it has paired.")
    }
}
