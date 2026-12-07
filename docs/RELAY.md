# Gardavo Internet relay

Two devices on one Wi-Fi network or LAN connect to each other directly. When they are on different networks, for example a laptop on hotel Wi-Fi and a phone on mobile data, neither can reach the other. In that case the device showing the pairing code opens a room on a relay, and both devices connect out to it.

The relay only passes frames between the two sockets of a room. The devices run their own key exchange through it, so it never sees a message, the pairing token, or a session key.

| If you want to | Read |
|---|---|
| Pair two devices through a relay | [Pair through a relay](#pair-through-a-relay) |
| Know what the relay can see | [What the relay sees](#what-the-relay-sees) |
| Host your own relay | [Run your own relay](#run-your-own-relay) |
| Find out why a relay pairing fails | [Read the logs](#read-the-logs) and [Troubleshooting](#troubleshooting) |
| See how the relay fits into the transport | [ARCHITECTURE.md](ARCHITECTURE.md#transport) |
| Follow the relay steps of the handshake | [PROTOCOL.md](PROTOCOL.md#pairing-through-the-internet-relay) |

## Pair through a relay

1. On the device that will show the code, choose a role, then press **Use Internet relay**.
2. Wait until the code appears. The relay has accepted the room by then.
3. Scan the code with the other device, or paste it there. The code carries the relay's address, so only the device showing it needs a relay setting.
4. Arm and watch as on a local network.

**Use local network** switches back while the code is still unused. A pairing made through a relay is remembered with its route, so the two devices reconnect through the same relay after a restart, with no code.

The app's default relay is `wss://relay.4bderrahmane.com`. If it does not answer, or you would rather not send handshake metadata through a server you do not run, [run your own](#run-your-own-relay).

## What the relay sees

| The relay can | The relay cannot |
|---|---|
| See both devices' network addresses, as any server can. | Read a message: every frame after the key exchange is encrypted with AES-256-GCM. |
| Read the key exchange, which includes both device names and identity keys. | Alter, replay, or reflect a message: the devices drop such a frame. |
| See when frames are sent and how large they are. | Pair in your place: the pairing token never crosses the network, only a proof derived from it. |
| Drop or delay frames. The watcher then raises the link-loss alarm. | Learn a PIN: the PIN never leaves the guarded device. |

The relay writes no addresses, device names, keys, tickets, or frame contents to its own log. A reverse proxy in front of it may keep an access log of its own.

## Run your own relay

The relay is a small Kotlin/JVM program in [`relay/`](../relay/src/main/kotlin/com/gardavo/relay/RelayServer.kt). It keeps every room in memory and needs no database or account.

### Start it

From the repository root:

```bash
./gradlew runRelay
```

It listens on `127.0.0.1:8080` and logs `Starting Gardavo relay on 127.0.0.1:8080`. Two environment variables change the address:

| Variable | Default | Notes |
|---|---|---|
| `GARDAVO_RELAY_HOST` | `127.0.0.1` | The interface to bind. Keep the default behind a reverse proxy on the same host. |
| `GARDAVO_RELAY_PORT` | `8080` | A whole number from 1 to 65535. Any other value stops the relay with exit status 2 before it opens a socket. |

A blank value counts as unset.

### Run it without the source tree

To copy the relay to a server, build a standalone copy:

```bash
./gradlew :relay:installDist
```

This writes `relay/build/install/relay/`, with a start script in `bin/relay` (`bin/relay.bat` on Windows) and its libraries in `lib/`. Copy that folder to the server and run `bin/relay` with the same variables. The server needs Java 25 or newer, because the relay is compiled for it.

### Put TLS in front of it

Devices on other networks connect only over `wss://`, so the relay needs a DNS name and a TLS reverse proxy. With [Caddy](https://caddyserver.com/docs/quick-starts/reverse-proxy/), which gets a certificate on its own:

```bash
caddy reverse-proxy --from relay.example.org --to 127.0.0.1:8080
```

Any other reverse proxy works if it meets these conditions:

- **A trusted certificate.** The app accepts only certificates the device already trusts, so a self-signed certificate is refused.
- **WebSocket upgrades** on `/relay/listen` and `/relay/join`.
- **The `Authorization` header passed through.** It carries the room's ticket.
- **No redirect.** The app does not follow redirects, so give it the final address.

### Point the app at it

On the device that will show the code, open **Settings → Internet relay**, enter the address, and press **Done**. Clearing the field and pressing **Done** restores the default relay.

| Address | Accepted |
|---|---|
| `wss://relay.example.org` | Yes. A hostname or an IPv4 address, port 443. |
| `wss://relay.example.org:8443` | Yes, with another port. |
| `ws://127.0.0.1:8080` | Yes, but only for two windows on the relay's own computer. |
| `ws://192.168.1.10:8080` | No. A remote relay must use `wss://`. |
| `wss://example.org/relay` | No. The address has no path. |

If a code was already waiting on the previous relay, press **Use new relay address** to replace it. A device that is already paired keeps the route it paired with; to move it to the new relay, pair again with a code.

### Try it on one computer

1. Start the relay with `./gradlew runRelay`.
2. Start two desktop windows, each with its own data folder:

   ```bash
   ./gradlew desktop
   ```

   ```bash
   GARDAVO_DATA_DIR=/tmp/gardavo-second ./gradlew desktop
   ```

3. In the first window, set **Settings → Internet relay** to `ws://127.0.0.1:8080`, choose **Guard this device**, and press **Use Internet relay**.
4. When the code appears, press **Copy code**. In the second window, choose **Enter a pairing code**, press **Paste**, then **Connect**.

The relay logs `room_opened`, then `sockets_connected` with the same room ID.

## Read the logs

The relay writes timestamped events to stderr. Each room gets a random ID of its own, unrelated to its tickets, so the events of one room can be followed without revealing how to join it.

| Event | Meaning |
|---|---|
| `room_opened room=…` | The device showing the code registered its room. |
| `sockets_connected room=…` | The other device joined. The devices now run their key exchange through the room. |
| `guest_wait_expired room=…` | Nobody joined within two minutes. The device showing the code registers the same room again on its own, so its code stays valid. |
| `room_replaced room=… replacement=…` | The device showing the code reconnected, and its new socket took over the room. |
| `room_closed room=…` | The room ended: a device left, the wait expired, or the room was replaced. |
| `socket_refused side=… reason=… room=…` | A socket was refused. The reasons are below. |
| `frame_rejected room=… direction=… reason=invalid_frame` | A frame was not text or exceeded 64 KiB. The room closes. |
| `forward_failed room=… direction=… exception=…` | A socket failed while the relay forwarded a frame. The room closes. |

| Refusal reason | Cause |
|---|---|
| `invalid_ticket` | The socket carried no valid ticket. It is not a Gardavo client, or a proxy dropped the `Authorization` header. |
| `capacity_reached` | The relay already holds 256 rooms. |
| `room_missing` | No room matches the code. The device showing it is not connected to this relay, or the code is older than its current room. |
| `room_occupied` | Another device has already joined that room. |

## Troubleshooting

| What you see | Likely cause | What to do |
|---|---|---|
| "Relay unavailable. Retrying…" on the device showing the code | The relay cannot be reached at the address in Settings: a wrong address, DNS, an untrusted certificate, a redirect, or the relay is down. | Check the address. Check that the relay logs `room_opened` when you press **Use Internet relay**. |
| The reader shows **Direct LAN connection** | It read a local-network code from before the switch to the relay. | Scan or paste the new code. |
| `room_opened` but never `sockets_connected` | The reader did not reach this relay. | Look for a `socket_refused` line and its reason. |
| "Authentication failed" on the reader | The relay worked; the key exchange refused the code. | Press **New code** on the device showing it and read the new code. |
| The watcher reports a lost connection during a session | A device or the relay dropped the link. | Look for `room_closed` or `forward_failed` near that time. |

[ARCHITECTURE.md](ARCHITECTURE.md#setup-failures) lists every setup failure and its way forward.

## Limits

- Up to 256 rooms at once, frames of up to 64 KiB, and two minutes for the second device to join.
- Both ends are pinged every 2 seconds, and a socket silent for 6 seconds is closed, so a dropped device frees its room quickly.
- Registering a room needs no account, so anyone who can reach a relay can fill its 256 rooms and keep new pairings out.
- A live session on the local network cannot move to the relay; the route is chosen before pairing.

Relay pairing has been tried on one computer and between an Ubuntu laptop and a physical Android phone, including through the default relay. A pairing across Wi-Fi and cellular networks still needs a live test.
