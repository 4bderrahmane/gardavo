package com.gardavo.session

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.transport.RelayEndpoint
import com.gardavo.transport.RelayRoomKeys
import com.gardavo.transport.RelayRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RememberedPeerTest {
    private val key = DeviceIdentity.generate().publicKey
    private val relay = RelayEndpoint("relay.example.org", 443, tls = true)

    @Test
    fun everyRouteReadsBackAsItWasSaved() {
        val keys = RelayRoomKeys()
        val routes =
            listOf(
                PeerRoute.Listen(port = 8947),
                PeerRoute.ListenViaRelay(relay, keys),
                PeerRoute.Connect(host = "192.168.1.20", port = 8947),
                PeerRoute.ConnectViaRelay(relay, RelayRoute(tls = true, joinTicket = keys.joinTicket)),
            )
        for (route in routes) {
            val peer = RememberedPeer(key = key, name = "Pixel 8", role = Role.WATCHER, route = route)
            assertEquals(peer, decodePeer(encodePeer(peer)))
        }
    }

    @Test
    fun aRestoredRelayRoomHasTheSameJoinTicket() {
        val keys = RelayRoomKeys()
        val restored = RelayRoomKeys.fromOwnerTicket(keys.ownerTicket)

        assertEquals(keys.joinTicket, restored.joinTicket)
    }

    @Test
    fun missingUnreadableOrInvalidSavedPeersReadAsNone() {
        val saved = encodePeer(RememberedPeer(key, "ThinkPad", Role.GUARDED, PeerRoute.Connect("192.168.1.20", 8947)))

        assertNull(decodePeer(null))
        assertNull(decodePeer("not json"))
        assertNull(decodePeer(saved.replace("\"version\":1", "\"version\":2")))
        assertNull(decodePeer(saved.replace("\"port\":8947", "\"port\":70000")))
        assertNull(decodePeer(saved.replace(key.encodeToHex(), "00")))
        assertNull(decodePeer(saved.replace("\"host\":\"192.168.1.20\",", "")))
    }

    @Test
    fun descriptionsAndThePairedDeviceDoNotRevealRelayTickets() {
        val keys = RelayRoomKeys()
        val listener = RememberedPeer(key, "ThinkPad", Role.GUARDED, PeerRoute.ListenViaRelay(relay, keys))
        val connector =
            RememberedPeer(
                key,
                "Pixel 8",
                Role.WATCHER,
                PeerRoute.ConnectViaRelay(relay, RelayRoute(tls = true, joinTicket = keys.joinTicket)),
            )

        for (text in listOf(listener.toString(), connector.toString(), listener.device.toString(), connector.device.toString())) {
            assertFalse(keys.ownerTicket in text)
            assertFalse(keys.joinTicket in text)
        }
        assertTrue(connector.device.viaRelay)
        assertEquals("relay.example.org:443", connector.device.address)
        assertEquals(LinkSide.LISTENER, listener.device.side)
        assertNull(listener.device.address)
    }
}
