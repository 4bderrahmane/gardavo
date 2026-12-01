package com.gardavo.session

import com.gardavo.engine.Role
import com.gardavo.protocol.DevicePublicKey
import com.gardavo.protocol.isValidDeviceName
import com.gardavo.transport.PairingDetails
import com.gardavo.transport.RelayEndpoint
import com.gardavo.transport.RelayRoomKeys
import com.gardavo.transport.RelayRoute
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class PairedDevice(
    val name: String,
    val fingerprint: String,
    /** [LinkSide.LISTENER] when this device waits for the paired one, [LinkSide.CONNECTOR] when it connects to it. */
    val side: LinkSide,
    /** Where a connector reaches the paired device, or the relay it meets it through. Null for a listener. */
    val address: String?,
    val viaRelay: Boolean,
)

/**
 * The paired device's identity key and name, the role this device held in the latest session, and how the two
 * devices reach each other again. Each device keeps the side of the link it had when they paired.
 */
internal data class RememberedPeer(
    val key: DevicePublicKey,
    val name: String,
    val role: Role,
    val route: PeerRoute,
) {
    val device: PairedDevice
        get() = PairedDevice(
            name = name,
            fingerprint = key.fingerprint,
            side = route.side,
            address = route.address,
            viaRelay = route is PeerRoute.ListenViaRelay || route is PeerRoute.ConnectViaRelay,
        )
}

/** How this device reaches the paired device again: by listening or connecting, directly or through a relay room. */
internal sealed interface PeerRoute {
    val side: LinkSide

    val address: String?

    data class Listen(
        val port: Int,
    ) : PeerRoute {
        override val side: LinkSide get() = LinkSide.LISTENER

        override val address: String? get() = null
    }

    data class ListenViaRelay(
        val relay: RelayEndpoint,
        val keys: RelayRoomKeys,
    ) : PeerRoute {
        override val side: LinkSide get() = LinkSide.LISTENER

        override val address: String? get() = null
    }

    data class Connect(
        val host: String,
        val port: Int,
    ) : PeerRoute {
        override val side: LinkSide get() = LinkSide.CONNECTOR

        override val address: String get() = "$host:$port"
    }

    data class ConnectViaRelay(
        val relay: RelayEndpoint,
        val room: RelayRoute,
    ) : PeerRoute {
        init {
            require(room.tls == relay.tls) { "The relay room and endpoint disagree on TLS." }
        }

        override val side: LinkSide get() = LinkSide.CONNECTOR

        override val address: String get() = "${relay.host}:${relay.port}"
    }

    companion object {
        fun toListenerOf(details: PairingDetails): PeerRoute {
            val relay = details.relayEndpoint
            val room = details.relay
            return if (relay != null && room != null) ConnectViaRelay(relay, room) else Connect(details.host, details.port)
        }
    }
}

/** The relay ticket is the owner ticket on a listener and the join ticket on a connector. */
@Serializable
private data class SavedPeer(
    val version: Int,
    val key: String,
    val name: String,
    val role: Role,
    val side: LinkSide,
    val host: String? = null,
    val port: Int,
    val relayTls: Boolean? = null,
    val relayTicket: String? = null,
)

private const val SAVED_PEER_VERSION = 1

private val peerJson = Json { ignoreUnknownKeys = true }

internal fun encodePeer(peer: RememberedPeer): String {
    val base =
        SavedPeer(
            version = SAVED_PEER_VERSION,
            key = peer.key.encodeToHex(),
            name = peer.name,
            role = peer.role,
            side = peer.route.side,
            port = 0,
        )
    val saved =
        when (val route = peer.route) {
            is PeerRoute.Listen -> base.copy(port = route.port)

            is PeerRoute.ListenViaRelay -> base.copy(
                host = route.relay.host,
                port = route.relay.port,
                relayTls = route.relay.tls,
                relayTicket = route.keys.ownerTicket,
            )

            is PeerRoute.Connect -> base.copy(host = route.host, port = route.port)

            is PeerRoute.ConnectViaRelay -> base.copy(
                host = route.relay.host,
                port = route.relay.port,
                relayTls = route.relay.tls,
                relayTicket = route.room.joinTicket,
            )
        }
    return peerJson.encodeToString(SavedPeer.serializer(), saved)
}

/** Returns null for missing text, another format version, or any field that does not check out. */
internal fun decodePeer(encoded: String?): RememberedPeer? {
    val text = encoded ?: return null
    return runCatching {
        val saved = peerJson.decodeFromString(SavedPeer.serializer(), text)
        require(saved.version == SAVED_PEER_VERSION) { "Unknown saved peer version." }
        require(isValidDeviceName(saved.name)) { "The saved device name is not valid." }
        require(saved.port in 1..PairingDetails.MAX_PORT) { "The saved port is out of range." }
        val relay = saved.relayTls?.let { tls -> RelayEndpoint(requireNotNull(saved.host), saved.port, tls) }
        val route =
            when (saved.side) {
                LinkSide.LISTENER -> if (relay == null) {
                    PeerRoute.Listen(saved.port)
                } else {
                    PeerRoute.ListenViaRelay(relay, RelayRoomKeys.fromOwnerTicket(requireNotNull(saved.relayTicket)))
                }

                LinkSide.CONNECTOR -> if (relay == null) {
                    PeerRoute.Connect(requireNotNull(saved.host?.takeIf { it.isNotBlank() }), saved.port)
                } else {
                    PeerRoute.ConnectViaRelay(relay, RelayRoute(relay.tls, requireNotNull(saved.relayTicket)))
                }
            }
        RememberedPeer(key = DevicePublicKey.fromHex(saved.key), name = saved.name, role = saved.role, route = route)
    }.getOrNull()
}
