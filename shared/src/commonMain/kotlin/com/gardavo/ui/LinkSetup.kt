package com.gardavo.ui

import com.gardavo.engine.Role
import com.gardavo.platform.CodeScanner
import com.gardavo.platform.UnavailableCodeScanner
import com.gardavo.session.LinkSide
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint

/** How this device pairs with the other one, and the pairing actions the role screens offer. */
class LinkSetup(
    val side: LinkSide,
    /** The code this device shows as listener, or the code it read as connector. */
    val pairingDetails: PairingDetails?,
    /** Listener only: the code on screen can still admit a device. */
    val pairingCodeOpen: Boolean = false,
    val serverReady: Boolean = false,
    val setupError: String? = null,
    /** Relay listener only: why the relay is not holding this device's room. The transport keeps retrying. */
    val relayError: String? = null,
    val codeScanner: CodeScanner = UnavailableCodeScanner,
    /** Returns false when the code does not parse, so a scanner can keep looking. */
    val onConnectCode: (String) -> Boolean = { false },
    val onRetryConnection: () -> Unit = {},
    val onChangeCode: () -> Unit = {},
    val onNewCode: () -> Unit = {},
    val onChangeNetwork: ((RelayEndpoint?) -> Unit)? = null,
    val onRestartListener: () -> Unit = {},
)

/** How the screens name the other device. */
internal fun Role.deviceName(): String =
    when (this) {
        Role.GUARDED -> "guarded device"
        Role.WATCHER -> "watcher"
    }

internal fun Role.deviceTitle(): String = deviceName().replaceFirstChar { it.uppercase() }
