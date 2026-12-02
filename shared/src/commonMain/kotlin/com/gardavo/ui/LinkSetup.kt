package com.gardavo.ui

import com.gardavo.engine.Role
import com.gardavo.platform.CodeScanner
import com.gardavo.platform.UnavailableCodeScanner
import com.gardavo.protocol.ListenerTrust
import com.gardavo.session.LinkSide
import com.gardavo.session.PairedDevice
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint

/** How this device pairs with the other one, and the pairing actions the role screens offer. */
class LinkSetup(
    val side: LinkSide,
    /** The code this device shows as listener, or the code it read as connector. */
    val pairingDetails: PairingDetails?,
    /** Listener only: the code on screen can still admit a device. */
    val pairingCodeOpen: Boolean = false,
    /** Listener only: the code passed its time limit before any device used it. */
    val pairingCodeExpired: Boolean = false,
    /** Listener only: how long a new code can admit a device. */
    val pairingCodeTtlMillis: Long = ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS,
    /** Authenticated name of the paired peer, or the name in the code while first connecting. */
    val peerName: String? = null,
    val pairedDevice: PairedDevice? = null,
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
    val preferredRelay: RelayEndpoint = RelayEndpoint.DEFAULT,
) {

    /** Connector only: where this device connects, from the code it read or the paired device it reconnects to. */
    val connectAddress: String?
        get() = pairingDetails?.let { "${it.host}:${it.port}" } ?: pairedDevice?.address?.takeIf { side == LinkSide.CONNECTOR }

    val viaRelay: Boolean
        get() = pairingDetails?.let { it.relay != null } ?: (pairedDevice?.viaRelay == true)
}

/** How the screens name the other device. */
internal val Role.deviceName: String
    get() = when (this) {
        Role.GUARDED -> "guarded device"
        Role.WATCHER -> "watcher"
    }

internal val Role.deviceTitle: String
    get() = deviceName.replaceFirstChar { it.uppercase() }
