# The Gardavo handshake

This document explains how two Gardavo devices identify each other, agree on keys, and start an encrypted link. It follows one connection from the pairing code to the first encrypted frame. Every step names the file and the method that performs it.

[docs/ARCHITECTURE.md](ARCHITECTURE.md) is the shorter technical reference. This document is the detailed walkthrough of its "Key exchange" section.

## Contents

- [How to read this document](#how-to-read-this-document)
- [Vocabulary](#vocabulary)
- [Files at a glance](#files-at-a-glance)
- [Before the handshake](#before-the-handshake)
- [Wire format](#wire-format)
- [The exchange at a glance](#the-exchange-at-a-glance)
- [The exchange step by step](#the-exchange-step-by-step)
- [The two transcripts](#the-two-transcripts)
- [Key derivation](#key-derivation)
- [Pairing proof and admission](#pairing-proof-and-admission)
- [Failures](#failures)
- [Running the exchange over a socket](#running-the-exchange-over-a-socket)
- [After the handshake](#after-the-handshake)
- [Reconnecting and issuing a new code](#reconnecting-and-issuing-a-new-code)
- [Handling of secrets](#handling-of-secrets)
- [What the protocol does not do](#what-the-protocol-does-not-do)
- [Tests](#tests)

## How to read this document

Each step lists statements with one of three tags.

| Tag | Meaning |
|---|---|
| **Fact** | A statement that is true at that point. |
| **Do** | An action that the device takes. |
| **Check** | A test. If a check inside the exchange fails, the handshake stops and the device sends `Rejected` (see [Failures](#failures)). Elsewhere the line, or the one after it, says what a failed check does. |

Paths are relative to the repository root. Most files live under `shared/src/commonMain/kotlin/com/gardavo/`. This document shortens that prefix to `common/`. For example, `common/protocol/Handshake.kt` means `shared/src/commonMain/kotlin/com/gardavo/protocol/Handshake.kt`. The links themselves use full paths.

## Vocabulary

| Term | Meaning |
|---|---|
| Listener | The device that shows the pairing code and answers the handshake. In the app it may be the guarded device or the watcher, whichever role the owner picked on it. |
| Connector | The device that reads the pairing code and opens the connection. In the app it takes the role opposite to the one the code names. |
| Role | `GUARDED` or `WATCHER`, declared in `common/engine/Role.kt`. The protocol only requires that the two roles differ. Either side of the exchange could hold either role. |
| Identity key | A long-term P-256 ECDSA key pair that belongs to one device. It only signs. It never encrypts. `DeviceIdentity` holds the private half, and `DevicePublicKey` holds the public half. |
| Listener ID, connector ID | The public identity key of the listener and of the connector. Each is a 33-byte compressed point. |
| Fresh key | A P-256 ECDH key pair made for one connection and then discarded. The connector's fresh public key is called **eC**. The listener's fresh public key is called **eL**. The code calls them ephemeral keys (`EphemeralKey`). |
| Pairing code | A LAN (version 1) or relay (version 2) invitation that the listener shows as a QR code and as text, and that the connector scans or reads. |
| Token | A 16-byte random secret inside the pairing code. It admits one connector, once, within 5 minutes. |
| Transcript | A SHA-256 hash of everything that has been agreed so far. **T1** covers the first half of the exchange. **T2** covers all of it. |
| Domain | The fixed string `gardavo-handshake-v1`. It starts every transcript and is the salt of every derived key. |

## Files at a glance

| File | Responsibility | Main declarations |
|---|---|---|
| [`common/protocol/DeviceIdentity.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/DeviceIdentity.kt) | It holds the identity key pair, signs, verifies, and computes the fingerprint. | `DeviceIdentity.generate`, `DeviceIdentity.loadOrCreate`, `DeviceIdentity.sign`, `DevicePublicKey.verify`, `DevicePublicKey.fromHex`, `DevicePublicKey.fingerprint` |
| [`common/protocol/IdentityStore.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/IdentityStore.kt) | It declares where an identity is saved and the lock taken while one is created. | `IdentityStore.read`, `IdentityStore.write`, `IdentityStore.clear`, `IdentityStore.withCreationLock` |
| [`androidMain/.../AndroidIdentityStore.android.kt`](../shared/src/androidMain/kotlin/com/gardavo/protocol/AndroidIdentityStore.android.kt), [`jvmMain/.../DesktopIdentityStore.jvm.kt`](../shared/src/jvmMain/kotlin/com/gardavo/protocol/DesktopIdentityStore.jvm.kt) | They save the identity on each platform. | `AndroidIdentityStore`, `DesktopIdentityStore`, `DesktopIdentityStore.withCreationLock` |
| [`common/protocol/PairingTrust.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/PairingTrust.kt) | It defines the token, its expiry, the listener's admission rule, and what the connector expects. | `PairingToken`, `PairingToken.proofFor`, `ListenerTrust.openPairing`, `ListenerTrust.expireIfDue`, `ListenerTrust.admit`, `PeerExpectation.FirstPairing`, `PeerExpectation.KnownPeer` |
| [`common/protocol/DeviceName.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/DeviceName.kt), [`common/platform/DeviceNameProvider.kt`](../shared/src/commonMain/kotlin/com/gardavo/platform/DeviceNameProvider.kt) | They normalize, validate, and encode device names for the pairing code and handshake. | `normalizeDeviceName`, `isValidDeviceName`, `encodeDeviceNameHex`, `decodeDeviceNameHexOrNull`, `DeviceNameProvider` |
| [`common/transport/PairingDetails.kt`](../shared/src/commonMain/kotlin/com/gardavo/transport/PairingDetails.kt) | It builds, prints, and parses the pairing code. | `PairingDetails.createForLan`, `PairingDetails.toPairingCode`, `PairingDetails.parseCode`, `PairingDetails.connectorRole`, `PairingDetails.toExpectation` |
| [`common/qr/QRCode.kt`](../shared/src/commonMain/kotlin/com/gardavo/qr/QRCode.kt) | It turns the pairing code's text into a QR code symbol. | `QRCode.encode`, `QRCode.isDark` |
| [`common/platform/CodeScanner.kt`](../shared/src/commonMain/kotlin/com/gardavo/platform/CodeScanner.kt), [`androidMain/.../AndroidCodeScanner.android.kt`](../shared/src/androidMain/kotlin/com/gardavo/platform/AndroidCodeScanner.android.kt) | They read a pairing code with the camera. | `CodeScanner.Viewfinder`, `AndroidCodeScanner` |
| [`common/protocol/HandshakeMessage.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/HandshakeMessage.kt) | It defines the five handshake messages and the failure reasons. | `Hello`, `Response`, `Finish`, `Accepted`, `Rejected`, `HandshakeFailure` |
| [`common/protocol/Handshake.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/Handshake.kt) | It defines the version, the domain, and the result of each step. | `HANDSHAKE_VERSION`, `HANDSHAKE_DOMAIN`, `HandshakeStep`, `HandshakeResult` |
| [`common/protocol/ConnectorHandshake.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/ConnectorHandshake.kt) | It runs the connector's side of one exchange. | `start`, `receive`, `onResponse`, `prepareFinish`, `onAccepted`, `fail` |
| [`common/protocol/ListenerHandshake.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/ListenerHandshake.kt) | It runs the listener's side of one exchange. | `receive`, `onHello`, `onFinish`, `fail` |
| [`common/protocol/HandshakeTranscript.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/HandshakeTranscript.kt) | It builds T1 and T2. | `HandshakeTranscript.response`, `HandshakeTranscript.finish` |
| [`common/protocol/KeyExchange.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/KeyExchange.kt) | It makes fresh keys, computes the shared secret, and derives every key and code. | `EphemeralKey.generate`, `EphemeralKey.agree`, `ExchangeKeys.derive`, `confirmationCode` |
| [`common/protocol/CompressedPoint.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/CompressedPoint.kt), [`common/protocol/Hex.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/Hex.kt) | They check the size and form of keys and hexadecimal fields. | `isCompressedPoint`, `hexOrNull` |
| [`common/protocol/SessionKey.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/SessionKey.kt) | It wraps a key that can be erased, and compares secrets in constant time. | `SessionKey`, `SessionKey.clear`, `constantTimeEquals` |
| [`common/protocol/SecureConnection.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/SecureConnection.kt) | It joins one handshake to one cipher for one connection. | `SecureConnection.listener`, `SecureConnection.connector`, `open`, `receive`, `seal` |
| [`common/protocol/SessionCipher.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/SessionCipher.kt) | It encrypts and decrypts the frames that follow the handshake. | `SessionCipher.seal`, `SessionCipher.open`, `SealedFrame` |
| [`common/protocol/WireFormat.kt`](../shared/src/commonMain/kotlin/com/gardavo/protocol/WireFormat.kt) | It turns messages and frames into JSON and back. | `encodeHandshakeMessage`, `decodeHandshakeMessage`, `encodeSealedFrame`, `decodeSealedFrame`, `encodeMessage`, `decodeMessage` |
| [`common/transport/SecureLink.kt`](../shared/src/commonMain/kotlin/com/gardavo/transport/SecureLink.kt) | It runs the exchange under a time limit, and then delivers messages. | `SecureConnection.serve`, `exchangeKeys`, `DEFAULT_HANDSHAKE_TIMEOUT_MILLIS` |
| [`common/transport/WebSocketServerTransport.kt`](../shared/src/commonMain/kotlin/com/gardavo/transport/WebSocketServerTransport.kt) | It is the listener's socket server. | `start`, `secureEachSocket`, `promote`, `send`, `disconnectPeer` |
| [`common/transport/WebSocketClientTransport.kt`](../shared/src/commonMain/kotlin/com/gardavo/transport/WebSocketClientTransport.kt) | It is the connector's socket client. | `connect`, `runOneConnection`, `retry`, `send`, `fromCode`, `toKnownListener` |
| [`jvmAndAndroidMain/.../OkHttpTlsClientFactory.jvmAndAndroid.kt`](../shared/src/jvmAndAndroidMain/kotlin/com/gardavo/transport/OkHttpTlsClientFactory.jvmAndAndroid.kt) | It builds the client that reaches a relay over TLS, on both targets. | `OkHttpTlsClientFactory.create`, `platformTlsClientFactory` |
| [`common/transport/Transport.kt`](../shared/src/commonMain/kotlin/com/gardavo/transport/Transport.kt) | It declares what every link reports, including the device the latest exchange authenticated. | `Transport.authenticatedPeer`, `AuthenticatedPeer` |
| [`common/transport/InMemoryTransport.kt`](../shared/src/commonMain/kotlin/com/gardavo/transport/InMemoryTransport.kt) | It runs the same exchange without a socket, for tests and the desktop demo. | `secureInMemoryTransportPair`, `SecureInMemoryTransport` |
| [`common/session/AppSessionController.kt`](../shared/src/commonMain/kotlin/com/gardavo/session/AppSessionController.kt) | It starts a listener for either role, makes the pairing code, connects with a code it read, and saves and restores the paired device. | `startGuardedSession`, `startWatcherSession`, `startSession`, `startListening`, `connectWithCode`, `regeneratePairingCode`, `retryConnection`, `loadDeviceName`, `schedulePairingExpiry`, `restoreRememberedPeer`, `reconnectToPairedDevice`, `connectToKnownListener`, `rememberAuthenticatedPeers`, `followRoleSwitches`, `reconnectOnceIdle`, `forgetPairedDevice` |
| [`common/session/RememberedPeer.kt`](../shared/src/commonMain/kotlin/com/gardavo/session/RememberedPeer.kt), [`common/session/PeerStore.kt`](../shared/src/commonMain/kotlin/com/gardavo/session/PeerStore.kt) | They describe the paired device and how to reach it again, and declare where it is saved. | `RememberedPeer`, `PeerRoute`, `encodePeer`, `decodePeer`, `PeerStore` |
| [`androidMain/.../AndroidPeerStore.android.kt`](../shared/src/androidMain/kotlin/com/gardavo/session/AndroidPeerStore.android.kt), [`jvmMain/.../DesktopPeerStore.jvm.kt`](../shared/src/jvmMain/kotlin/com/gardavo/session/DesktopPeerStore.jvm.kt) | They save the paired device on each platform. | `AndroidPeerStore`, `DesktopPeerStore` |
| [`common/runtime/PeerChannel.kt`](../shared/src/commonMain/kotlin/com/gardavo/runtime/PeerChannel.kt) | It tells the runtime and the screens whether the peer is verified. | `peerVerified`, `peerAuthFailed` |

## Before the handshake

### Each device has an identity

- **Fact:** each device has one identity key pair. It lasts across restarts.
- **Do:** `AppSessionController` calls `DeviceIdentity.loadOrCreate(identityStore)` once, in the background.
- **Do:** `loadOrCreate` reads the saved bytes with `IdentityStore.read`. The layout is the 33-byte public key followed by the 32-byte private scalar.
- **Check:** `DeviceIdentity.decodeOrNull` signs a probe string and verifies it with the stored public key. This proves the two halves belong together.
- **Do:** if nothing is saved, or the saved bytes fail that check, `loadOrCreate` takes `IdentityStore.withCreationLock` and reads the store again.
- **Do:** if the store still holds no valid identity, `loadOrCreate` calls `DeviceIdentity.generate` and saves the new pair with `IdentityStore.write` before it releases the lock.
- **Fact:** `DesktopIdentityStore.withCreationLock` holds an exclusive file lock on `identity.key.lock`, so two copies of the desktop app started together save and use one identity.
- **Fact:** the other stores take no lock, because only one process can reach each of them.
- **Fact:** `AndroidIdentityStore` saves the identity on Android, and `DesktopIdentityStore` saves it on the desktop. `InMemoryIdentityStore` keeps it in memory for tests.
- **Fact:** `DevicePublicKey.fingerprint` is the first 8 bytes of the SHA-256 hash of the public key, as 16 hexadecimal characters. The screens show it as the device ID.

### The listener shows a pairing code

`AppSessionController.startGuardedSession` and `AppSessionController.startWatcherSession` both reach `AppSessionController.startListening` with their role, through `startSession`. When this device has no paired device it listens for, that method performs these steps; [Reconnecting after a restart](#reconnecting-after-a-restart) covers the other case.

- **Do:** it creates an empty `ListenerTrust`.
- **Fact:** the trust has no remembered peer and no open token.
- **Fact:** the controller reads the local device name once, in the background, through `loadDeviceName` and `DeviceNameProvider`, because a desktop hostname lookup can block for seconds.
- **Do:** `ListenerTrust.openPairing` takes the current time and calls `PairingToken.generate`, which fills 16 bytes from `CryptoRand`. The trust stores it as the open token with a deadline 5 minutes later (`DEFAULT_PAIRING_TTL_MILLIS`) and sets `ListenerTrust.pairingOpen` to true.
- **Do:** `PairingDetails.createForLan` combines the LAN address, the port, the listener's device name, the listener ID, the token, and the listener's role.
- **Do:** it creates a `WebSocketServerTransport` with the identity, the chosen role, the trust, the local device name, and the time provider.
- **Do:** `WebSocketServerTransport.start` binds the port. The default port is 8947. If that port is busy, the server takes any free port, and the controller updates the code.
- **Do:** once the port is bound, the screen draws `PairingDetails.toPairingCode()` as a QR code with `QRCode.encode`, and shows the text form with the token hidden until the owner reveals it.
- **Do:** `AppSessionController.schedulePairingExpiry` reads the time every second while the token is open and calls `ListenerTrust.expireIfDue`, which turns `pairingOpen` false and `pairingExpired` true once the deadline has passed.
- **Fact:** the check re-reads the wall clock instead of waiting out one 5-minute delay, because a coroutine delay stops while the device sleeps.
- **Fact:** the screen hides the code as soon as `ListenerTrust.pairingOpen` turns false, whether because a device paired or because the 5-minute deadline passed.

The LAN pairing code has this form. The key is shortened here.

```
GARDAVO:1:G:192.168.1.25:8947:5468696E6B506164:03A1…9F:000102030405060708090A0B0C0D0E0F
```

| Part | Size | Content |
|---|---|---|
| `GARDAVO` | 7 characters | A fixed prefix that marks a Gardavo pairing code. |
| `1` | 1 character | The format version of the code. |
| `role` | 1 character | `G` when the listener is the guarded device, `W` when it is the watcher. |
| `host` | Any length | The listener's LAN IPv4 address, from `LanAddressProvider`, or `127.0.0.1` when none is found. |
| `port` | 1 to 5 digits | The port the server actually bound. |
| `name` | 2 to 96 hexadecimal characters | The listener's device name as UTF-8 bytes, 1 to 48 bytes long. |
| `key` | 66 hexadecimal characters | The listener ID, which is a 33-byte compressed P-256 point. |
| `token` | 32 hexadecimal characters | The 16-byte `PairingToken`. |

- **Fact:** the code is printed in upper case, so every character belongs to the QR alphanumeric set and the encoder chooses the size for the actual invitation.

### The connector reads the code

`AppSessionController.connectWithCode` performs these steps, whether the code came from the camera or from the text field.

- **Check:** `PairingDetails.parseCode` checks the prefix, the format version, and the role letter. It splits the rest of a LAN code from the right, so that the host may contain colons, requires exactly ten fields in a relay code, and validates the port, the UTF-8 device name, the key, and the token, in upper or lower case.
- **Fact:** a code that does not parse only sets the error on screen, and a camera that reads it keeps scanning.
- **Do:** `PairingDetails.connectorRole` gives the role opposite to the listener's.
- **Do:** `PairingDetails.toExpectation` returns `PeerExpectation.FirstPairing(listenerKey, token)`.
- **Do:** the controller creates a `WebSocketClientTransport` with that expectation and the connector role, and a runtime for that role.
- **Do:** for a LAN code, `WebSocketClientTransport.connect` opens the direct socket at `ws://host:port/gardavo`.

### Pairing through the Internet relay

- **Do:** selecting **Use Internet relay** or **Use new relay address** calls `AppSessionController.changeListenerNetwork` to start a listener session at the relay address from this device's settings.
- **Do:** `RelayRoomKeys` generates a random 16-byte owner ticket and hashes it with SHA-256 to obtain the 32-byte join ticket.
- **Do:** a listener that reconnects to its paired device through the relay rebuilds the same keys from the saved owner ticket with `RelayRoomKeys.fromOwnerTicket`.
- **Do:** `WebSocketClientTransport.relayListener` opens an outbound socket at `/relay/listen` with the owner ticket in its bearer header.
- **Check:** `hostRoom` in [RelayServer.kt](../relay/src/main/kotlin/com/gardavo/relay/RelayServer.kt), which `gardavoRelay` routes `/relay/listen` to, reserves a room for that digest and sends `WAITING` when registration succeeds.
- **Do:** the listener shows `GARDAVO:2:role:scheme:host:port:joinTicket:name:key:token`, and the connector uses only the join ticket in the bearer header of its outbound socket at `/relay/join`.
- **Check:** `RelayEndpoint` requires WSS except for a cleartext socket to `127.0.0.1` during a same-machine run.
- **Check:** the relay admits one connector to a registered room and sends `READY` to both sockets before forwarding text frames.
- **Fact:** the relay logs `sockets_connected` after sending both `READY` signals and correlates room events with a random diagnostic ID generated independently of the tickets.
- **Do:** `WebSocketClientTransport.runOneConnection` starts the timed `SecureConnection` exchange on receipt of `READY`, with the code-showing device answering as listener.
- **Fact:** the relay receives handshake frames and subsequently carries encrypted application frames, while the pairing token and traffic keys stay on the devices.
- **Fact:** disconnecting either socket discards the room, and the two clients retry with their original room tickets and perform a fresh handshake.
- **Fact:** reconnecting on `/relay/listen` with the same owner ticket replaces any stale room for that digest and closes its sockets, and the relay pings every two seconds with a six-second timeout so a silently dropped peer frees its room promptly.
- **Fact:** when a room waits two minutes without a connector, the relay closes the listener's socket and `WebSocketClientTransport.awaitRelayPeer` returns false, so the listener registers the room again without reporting an error.

## Wire format

- **Fact:** every handshake message is one WebSocket text frame that holds one JSON object.
- **Fact:** `WireFormat.kt` names the class discriminator `type` and encodes default values. An absent `pairingProof` is therefore sent as `null`.
- **Fact:** keys, signatures, codes, and proofs are lowercase hexadecimal.
- **Check:** `hexOrNull` rejects a field whose length is not exactly twice the expected byte count. `isCompressedPoint` rejects a key that is not 33 bytes or does not start with `02` or `03`.

| Field | Bytes | Hexadecimal characters |
|---|---|---|
| Fresh key (`ephemeralKey`) | 33 | 66 |
| Identity key (`identityKey`) | 33 | 66 |
| Signature (`signature`) | 64, raw `r` then `s` | 128 |
| Confirmation code (`confirmation`) | 32 | 64 |
| Pairing proof (`pairingProof`) | 32 | 64 |

These are the shapes of the five messages. The values are shortened.

```json
{"type": "hello",    "version": 1, "ephemeralKey": "02…"}
{"type": "response", "ephemeralKey": "03…", "identityKey": "02…", "role": "GUARDED", "deviceName": "ThinkPad", "signature": "…"}
{"type": "finish",   "identityKey": "03…", "role": "WATCHER", "deviceName": "Pixel 8", "signature": "…", "confirmation": "…", "pairingProof": "…"}
{"type": "accepted", "confirmation": "…"}
{"type": "rejected", "reason": "BAD_TOKEN"}
```

## The exchange at a glance

```mermaid
sequenceDiagram
    participant C as Connector (read the code)
    participant L as Listener (showed the code)
    Note over C: Make fresh key pair eC.
    C->>L: 1. Hello: version 1, eC
    Note over L: Check the version and eC.<br/>Make fresh key pair eL.<br/>Compute T1. Sign T1.
    L->>C: 2. Response: eL, listener ID, role and name, sigL
    Note over C: Check the listener ID and sigL.<br/>Compute the secret and T2.<br/>Derive keys. Sign T2.
    C->>L: 3. Finish: connector ID, role and name, sigC, confC, proof
    Note over L: Check sigC and confC.<br/>Admit the connector. Burn the token.
    L->>C: 4. Accepted: confL
    Note over C: Check confL.
    Note over C,L: Both sides now encrypt with AES-256-GCM.
```

## The exchange step by step

### Step 0. The connector opens

`SecureConnection.serve` calls `SecureConnection.open`, which calls `ConnectorHandshake.start`.

- **Fact:** the constructor of `ConnectorHandshake` has already called `EphemeralKey.generate`.
- **Fact:** `EphemeralKey.generate` makes a P-256 ECDH key pair, and eC is its compressed public half.
- **Check:** `start` throws if it is called twice. This is a programming error, not a peer error.
- **Do:** `start` returns `Hello(version = 1, ephemeralKey = eC)`.
- **Do:** the connector moves to the stage `AWAITING_RESPONSE`.
- **Fact:** on the listener, `open` returns null, because the listener waits.

### Step 1. The listener handles Hello

`ListenerHandshake.receive` passes the message to `ListenerHandshake.onHello`.

- **Check:** the stage is `AWAITING_HELLO`. Otherwise the reason is `UNEXPECTED_MESSAGE`.
- **Check:** the version equals `HANDSHAKE_VERSION`, which is 1. Otherwise the reason is `UNSUPPORTED_VERSION`.
- **Check:** eC is 33 bytes of hexadecimal and starts with `02` or `03`. Otherwise the reason is `MALFORMED`.
- **Do:** it makes its own fresh key pair with `EphemeralKey.generate`, and eL is the public half.
- **Do:** it stores eC for the next step.
- **Do:** it computes T1 with `HandshakeTranscript.response(eC, eL, listener ID, listener role, listener name)`.
- **Do:** it signs T1 with `DeviceIdentity.sign`. The result is sigL.
- **Do:** it returns `Response(eL, listener ID, listener role, listener name, sigL)` and moves to `AWAITING_FINISH`.
- **Fact:** the listener cannot derive keys yet, because it does not yet know who the connector is.

### Step 2. The connector handles Response

`ConnectorHandshake.receive` passes the message to `ConnectorHandshake.onResponse`.

- **Check:** the stage is `AWAITING_RESPONSE`. Otherwise the reason is `UNEXPECTED_MESSAGE`.
- **Check:** the listener ID, eL, listener name, and sigL have the right sizes and forms. Otherwise the reason is `MALFORMED`.
- **Check:** the listener ID equals `expectation.listenerKey`. On first pairing that key comes from the pairing code. On a reconnect it is the key saved after the first success. Otherwise the reason is `UNEXPECTED_PEER`.
- **Do:** it rebuilds T1 from its own eC and the received values.
- **Check:** `DevicePublicKey.verify` accepts sigL for T1. Otherwise the reason is `BAD_SIGNATURE`.
- **Fact:** this check also catches a fresh key or device name that someone swapped in transit, because eC, eL, and the listener name are inside T1.
- **Do:** it picks its role. The app passes the role opposite to the one in the pairing code. A connector built without a role takes the opposite of the listener's role.
- **Check:** its role differs from the listener's role. Otherwise the reason is `SAME_ROLE`.
- **Do:** `EphemeralKey.agree(eL)` computes the shared secret. If the provider rejects eL, the reason is `MALFORMED`.
- **Do:** it computes T2 with `HandshakeTranscript.finish(eC, eL, listener ID, listener role, listener name, connector ID, connector role, connector name)`.
- **Do:** `ExchangeKeys.derive(secret, T2)` returns two traffic keys and two confirmation codes, and then erases the secret.
- **Do:** `ConnectorHandshake.prepareFinish` stores the expected confL and the prepared `HandshakeResult` in `Pending`.
- **Do:** it sets its fresh key to null and moves to `AWAITING_ACCEPTED`.
- **Do:** it signs T2 with its own identity. The result is sigC.
- **Fact:** confC is `ExchangeKeys.connectorConfirmation`.
- **Do:** on first pairing, `PairingToken.proofFor(T2)` computes the pairing proof. On a reconnect, the proof is null.
- **Do:** it returns `Finish(connector ID, connector role, connector name, sigC, confC, proof)`.

### Step 3. The listener handles Finish

`ListenerHandshake.receive` passes the message and the current time to `ListenerHandshake.onFinish`.

- **Check:** the stage is `AWAITING_FINISH`. Otherwise the reason is `UNEXPECTED_MESSAGE`.
- **Check:** the connector ID, connector name, sigC, confC, and any proof have the right sizes and forms. Otherwise the reason is `MALFORMED`.
- **Check:** the connector's role differs from its own role. Otherwise the reason is `SAME_ROLE`.
- **Do:** it computes T2 from the stored eC, its own eL, its own identity, role, and name, and the received identity, role, and name.
- **Check:** `DevicePublicKey.verify` accepts sigC for T2. Otherwise the reason is `BAD_SIGNATURE`.
- **Do:** `EphemeralKey.agree(eC)` computes the same shared secret. If the provider rejects eC, the reason is `MALFORMED`.
- **Do:** `ExchangeKeys.derive(secret, T2)` derives the same keys and codes as the connector did.
- **Check:** `constantTimeEquals` finds that the received confC equals its own `connectorConfirmation`. Otherwise the reason is `BAD_CONFIRMATION`.
- **Do:** it calls `ListenerTrust.admit(connector ID, connector name, proof, T2, nowMillis)`. See [Pairing proof and admission](#pairing-proof-and-admission). A refusal gives `UNKNOWN_PEER`, `BAD_TOKEN`, or `EXPIRED_TOKEN`.
- **Fact:** admission is the last check. A failure in any earlier check therefore never uses up the token or replaces the remembered peer.
- **Do:** it builds `HandshakeResult` with the peer's identity and name, the l→c key for sending, and the c→l key for receiving.
- **Do:** it moves to `DONE`, drops its fresh key, and returns `Complete` with the reply `Accepted(confL)`.

### Step 4. The connector handles Accepted

`ConnectorHandshake.receive` passes the message to `ConnectorHandshake.onAccepted`.

- **Check:** the stage is `AWAITING_ACCEPTED`. Otherwise the reason is `UNEXPECTED_MESSAGE`.
- **Check:** confL is 32 bytes of hexadecimal. Otherwise the reason is `MALFORMED`.
- **Check:** `constantTimeEquals` finds that confL equals the expected `listenerConfirmation`. Otherwise the reason is `BAD_CONFIRMATION`.
- **Fact:** this proves that the listener derived the same keys, and therefore that it holds the private half of eL.
- **Do:** it moves to `DONE` and returns `Complete` with the prepared result and no reply.

### Step 5. Both sides switch to the cipher

`SecureConnection.receive` handles the `Complete` step on both devices.

- **Do:** it creates `SessionCipher(sendKey, receiveKey)` from the result.
- **Do:** it stores the result in `SecureConnection.result`.
- **Do:** it returns `Inbound.Exchange` with `secured` set. On the listener, that value also carries the `Accepted` reply.
- **Fact:** from this moment, every incoming frame is read as a `SealedFrame`, never as a handshake message.

## The two transcripts

`HandshakeTranscript` hashes a plain concatenation of bytes. Every field has a fixed length, so no two different inputs can produce the same byte string.

| Order | Field | Bytes | In T1 | In T2 |
|---|---|---|---|---|
| 1 | Domain `gardavo-handshake-v1` | 20 | Yes | Yes |
| 2 | Stage | 1 | `2` | `3` |
| 3 | Version | 1 | `1` | `1` |
| 4 | eC | 33 | Yes | Yes |
| 5 | eL | 33 | Yes | Yes |
| 6 | Listener ID | 33 | Yes | Yes |
| 7 | Listener role tag | 1 | Yes | Yes |
| 8 | SHA-256 of listener name | 32 | Yes | Yes |
| 9 | Connector ID | 33 | No | Yes |
| 10 | Connector role tag | 1 | No | Yes |
| 11 | SHA-256 of connector name | 32 | No | Yes |

- **Fact:** the role tag is `1` for `GUARDED` and `2` for `WATCHER`. It is defined by `HandshakeTranscript.wireTag`.
- **Fact:** T1 is the SHA-256 hash of 154 bytes, and T2 is the SHA-256 hash of 220 bytes. Each hash is 32 bytes long.
- **Fact:** the stage byte keeps T1 and T2 apart. A signature made for one can never be accepted as a signature for the other.
- **Fact:** the listener signs T1. The connector signs T2. Every derived key and code is bound to T2.

## Key derivation

`ExchangeKeys.derive` in `common/protocol/KeyExchange.kt` turns the shared secret and T2 into four values.

```
sharedSecret = ECDH(own fresh private key, peer fresh public key)    32 bytes

key(label)   = HKDF-SHA256(
                 input = sharedSecret,
                 salt  = "gardavo-handshake-v1",
                 info  = label bytes followed by T2,
               )                                                     32 bytes

code(label)  = HMAC-SHA256(key("confirmation"), label bytes followed by T2)   32 bytes
```

| Output | Method | Label | Use |
|---|---|---|---|
| c→l key | `deriveKey` | `connector-to-listener` | The connector encrypts with it, and the listener decrypts with it. |
| l→c key | `deriveKey` | `listener-to-connector` | The listener encrypts with it, and the connector decrypts with it. |
| Confirmation key | `deriveKey` | `confirmation` | It only computes the two codes below. It is erased right after. |
| confC | `confirmationCode` | `connector` | The connector sends it in `Finish`. |
| confL | `confirmationCode` | `listener` | The listener sends it in `Accepted`. |

- **Fact:** both devices compute the same shared secret, because ECDH gives the same value from either side.
- **Fact:** no key is ever sent over the network. Each side computes the keys on its own.
- **Fact:** the two sides get identical keys only if they saw the same eC, eL, identities, roles, and names. Any difference changes T2, and the confirmation codes then disagree.
- **Do:** `derive` erases the shared secret and the confirmation key with `fill(0)` before it returns.
- **Fact:** a device that merely forwards another device's signature cannot compute a valid confirmation code, because it does not hold the private half of the fresh key.

## Pairing proof and admission

### The proof

- **Do:** `PairingToken.proofFor(T2)` computes `HMAC-SHA256(token, "gardavo-pairing-v1" followed by T2)`.
- **Fact:** the token itself never crosses the network. Only the proof does.
- **Fact:** the proof is bound to T2. A proof recorded from one exchange is therefore useless in any other exchange, and it is useless for any other connector identity.

### Who is admitted

`ListenerTrust.admit` runs inside one lock. It decides with these rules.

| Case | Check | Result |
|---|---|---|
| No proof was sent. | The connector ID equals the remembered peer. | Admitted. The remembered peer's name is updated. |
| No proof was sent. | The connector ID differs from the remembered peer, or there is none. | Refused with `UNKNOWN_PEER`. |
| A proof was sent. | An open token passed its 5-minute deadline and the proof matches that expired token. | Refused with `EXPIRED_TOKEN`. `pairingOpen` is false and `pairingExpired` is true. |
| A proof was sent. | No token is open, because it was used or withdrawn, or the proof does not match the expired token. | Refused with `BAD_TOKEN`. |
| A proof was sent. | The open token is still within its deadline and the proof differs from `proofFor(T2)`. | Refused with `BAD_TOKEN`. The token stays open. |
| A proof was sent. | The open token is within its deadline and the proof matches. | Admitted. The token is burned, `pairingOpen` turns false, and the connector and its name become the remembered peer. `newlyPaired` is true. |

- **Fact:** the last row clears the token and records the peer in the same locked step. Two connectors that race with the same code can therefore never both be admitted.
- **Fact:** the connector checks the listener with `PeerExpectation`. `FirstPairing` carries the pairing code's key and token. `KnownPeer` carries only the saved key.

## Failures

### What happens on a failure

- **Do:** `fail` in each handshake class sets the stage to `DONE` and drops the fresh key.
- **Do:** `ConnectorHandshake.fail` also erases any pending traffic keys with `SessionKey.clear`.
- **Do:** `fail` returns `HandshakeStep.Failed` with a `Rejected(reason)` reply.
- **Fact:** a side that receives `Rejected` fails with that reason and does not answer. This avoids an endless exchange of rejections.
- **Do:** `SecureConnection.fail` marks the connection as failed. Every later frame on it is dropped as `Inbound.Dropped`.
- **Do:** `exchangeKeys` in `SecureLink.kt` tries to send the reply, and then ends the exchange with `Refused(reason)`.
- **Fact:** `Rejected` is not authenticated, so anyone who can answer in the peer's place could forge one, and the app never uses it to decide trust.
- **Fact:** its reason chooses the message on screen, stops a connector's automatic retries until the owner presses "Retry", and, when it is `SAME_ROLE`, makes a remembered connector reconnect with no role once it is idle.
- **Check:** `SecureConnection.receive` turns a frame that is not valid handshake JSON into `MALFORMED`.

### Failure reasons

| Reason | Raised by | Raised when |
|---|---|---|
| `UNSUPPORTED_VERSION` | `ListenerHandshake.onHello` | The `Hello` version is not 1. |
| `MALFORMED` | Both handshakes and `SecureConnection.receive` | A field has the wrong size or encoding, a key is not on the curve, or the frame is not valid JSON. |
| `UNEXPECTED_MESSAGE` | Both `receive` methods | A message arrives in the wrong stage, or arrives twice. |
| `UNEXPECTED_PEER` | `ConnectorHandshake.onResponse` | The listener ID differs from the pairing code's key or the saved key. |
| `BAD_SIGNATURE` | `onResponse`, `onFinish` | sigL does not verify for T1, or sigC does not verify for T2. |
| `SAME_ROLE` | `onResponse`, `onFinish` | Both devices claim the same role. |
| `BAD_CONFIRMATION` | `onFinish`, `onAccepted` | confC or confL does not match. |
| `UNKNOWN_PEER` | `ListenerTrust.admit` | The connector sent no proof and is not the remembered peer. |
| `BAD_TOKEN` | `ListenerTrust.admit` | The proof is wrong, or the token was used or withdrawn. |
| `EXPIRED_TOKEN` | `ListenerTrust.admit` | The proof matched an unused token whose 5-minute deadline had passed. |
| `NO_ANSWER` | `SecureConnection.serve` | The whole exchange did not finish within 5 seconds. |

## Running the exchange over a socket

### The shared loop

`SecureConnection.serve` in `common/transport/SecureLink.kt` drives one connection for every transport.

- **Do:** it starts a timer of `DEFAULT_HANDSHAKE_TIMEOUT_MILLIS`, which is 5,000 milliseconds.
- **Do:** inside the timer, it sends the connector's `Hello` and then calls `exchangeKeys`.
- **Do:** `exchangeKeys` reads each frame, passes it to `SecureConnection.receive` with the transport's current time, and sends any reply.
- **Fact:** the time is a required parameter of `SecureConnection.receive`, `ListenerHandshake.receive`, and `ListenerTrust.admit`, so no caller can skip the deadline check by leaving it out.
- **Fact:** the exchange ends as `Secured`, `Closed`, or `Refused(reason)`. A timeout counts as `Refused(NO_ANSWER)`.
- **Do:** on `Secured`, `serve` calls `onSecured(result)` and then delivers each opened message to `onMessage`.
- **Fact:** a frame that fails to open after the handshake is dropped silently. It does not close the link.

### The LAN listener's server

`WebSocketServerTransport.secureEachSocket` handles every socket that reaches `/gardavo`.

- **Do:** it creates a new `SecureConnection.listener(identity, role, trust, deviceName)` for each socket.
- **Fact:** every socket shares the same `ListenerTrust`, so the token and the remembered peer are the same for all of them.
- **Do:** on success, `promote` makes that socket the only secured one, and closes any older secured socket. A reconnecting watcher therefore replaces its own stale link.
- **Do:** `promote` also publishes the connector ID, its name, and the listener's role as `Transport.authenticatedPeer`, and `disconnectPeer` clears it.
- **Do:** on a refusal, the server sets `securityFailure` only while no socket is secured. A stranger's failed attempt therefore does not flag a working pairing as failed.
- **Fact:** WebSocket pings run every 2 seconds, and a socket that is silent for 6 seconds is closed. The constants are in `common/transport/WebSocketSession.kt`.

### The connector's client

`WebSocketClientTransport.runOneConnection` handles one socket.

- **Do:** it creates `SecureConnection.connector(identity, expectation, role, deviceName)` with the current expectation and role.
- **Do:** in `onSecured`, it replaces the expectation with `PeerExpectation.KnownPeer(result.peerIdentity)`. The token is used up, so later connections must not send a proof.
- **Do:** in `onSecured`, it also keeps the role it took for every later connection, and publishes the listener ID, its name, and that role as `Transport.authenticatedPeer`.
- **Do:** `connect` loops over `runOneConnection`. After a dropped link, an unreachable host, or `NO_ANSWER`, it waits 300 milliseconds and tries again.
- **Fact:** `ws://` clients ping every 2 seconds with a 6-second timeout, while `wss://` clients, which `OkHttpTlsClientFactory.create` builds on OkHttp, ping every 6 seconds so the pong deadline is 6 seconds there as well.
- **Fact:** after any other refusal, `connect` stops trying. It waits for the owner to press "Retry", which calls `retry`.
- **Fact:** a relay listener uses the same client and keeps retrying after a refusal too, so after a failed attempt it registers its room again with the same ticket.

### The in-memory pair

- **Fact:** `secureInMemoryTransportPair` runs the same `SecureConnection` over two channels instead of a socket.
- **Fact:** it builds `ListenerTrust(knownPeer = connector ID)` and `PeerExpectation.KnownPeer(listener ID)`, so both sides already trust each other and no token is used.
- **Fact:** each `restoreLink` call on a cut link starts a new generation, so every restored link runs a new handshake with new fresh keys.

## After the handshake

### Sealing and opening frames

`SessionCipher` in `common/protocol/SessionCipher.kt` protects every application message.

- **Fact:** the cipher holds one AES-256-GCM key for sending and another for receiving.
- **Do:** `seal` increases the send counter by one, and builds a 12-byte nonce from four zero bytes followed by the 8-byte counter.
- **Do:** `seal` encrypts the JSON of the `Message` and returns `SealedFrame(counter, box)`. The `box` is the hexadecimal ciphertext followed by the 16-byte GCM tag.
- **Check:** `open` drops a frame whose counter is not greater than the last opened counter. This rejects replayed and reordered frames.
- **Check:** `open` drops a frame whose tag does not verify. This rejects tampered frames and frames sealed with another key.
- **Fact:** only a successfully opened frame advances the receive counter.
- **Fact:** the two directions use different keys. A frame reflected back to its sender therefore fails to open.
- **Fact:** `SecureConnection.seal` returns null until the handshake completes. Nothing can be sent unencrypted.

### What the rest of the app sees

- **Fact:** `Transport.secured` becomes true when a connection completes the handshake.
- **Fact:** `PeerChannel.peerVerified` is `transport.secured`. The screens show a peer as paired only when it is true.
- **Fact:** `PeerChannel.peerAuthFailed` is true while `transport.securityFailure` holds a reason.
- **Do:** `PeerChannel` calls `onLinkUp` each time `secured` turns true. `GuardRuntime.sendConnectionSyncLocked` then runs.
- **Do:** on the watcher, it sends a `Heartbeat`, which asks the guard for its current state.
- **Do:** on the guard, it sends the current session state, or a `Heartbeat` when no session exists.
- **Fact:** a guard that loses an installed desktop input monitor sends `Trigger` with reason `INPUT_MONITOR_LOST`, which requires a watcher that recognizes that enum value.
- **Fact:** in the app, every `Message` (`Heartbeat`, `Arming`, `Arm`, `Disarm`, `Trigger`) travels only inside a `SealedFrame`.

## Reconnecting and issuing a new code

- **Fact:** a reconnect in the same session runs all four messages again, with new fresh keys.
- **Fact:** on a reconnect the connector expects `KnownPeer(listener ID)` and sends no proof.
- **Fact:** on a reconnect the listener admits the connector only because the connector ID equals the remembered peer.
- **Do:** "New code" calls `AppSessionController.regeneratePairingCode`. On the LAN, that method calls `ListenerTrust.forgetPeer`, then `ListenerTrust.openPairing`, then `WebSocketServerTransport.disconnectPeer`.
- **Do:** on a relay, it calls `startListening` again, which makes a new trust, a new token, and a new room.
- **Fact:** a new LAN code keeps the current code's device name, because the running server signs that name in every `Response`.
- **Fact:** after a new code, the old connector is refused with `UNKNOWN_PEER` until it reads the new code.
- **Fact:** `regeneratePairingCode` does nothing while the listener's runtime is not idle, that is while a guard is not `Idle` or a watcher is not `NotWatching`.
- **Do:** when the trust's remembered peer is the saved paired device, `regeneratePairingCode` also deletes it from the `PeerStore`.

### Reconnecting after a restart

- **Do:** whenever a transport publishes `Transport.authenticatedPeer`, `AppSessionController.rememberAuthenticatedPeers` passes it to `rememberPeerLocked`.
- **Do:** `rememberPeerLocked` writes the peer ID, its name, this device's role, and the route back to it with `encodePeer` and `PeerStore.write`, unless the same record is already saved.
- **Fact:** the route keeps the side of the link this device had when the two devices paired: a listener saves the port it bound or its relay owner ticket, and a connector saves the listener's address and port or the relay join ticket.
- **Fact:** a device that runs on a temporary identity, because its identity store could not save, saves nothing, since the peer would not know that identity after a restart.
- **Do:** when the app starts, `App()` calls `AppSessionController.restoreRememberedPeer`, which runs `reconnectToPairedDevice` once on the record that `decodePeer` read.
- **Check:** `decodePeer` treats a record with another format version, an invalid key, name, port, or ticket, or a missing address as no record.
- **Do:** a saved listener calls `startListening` with the saved peer, which builds `ListenerTrust(knownPeer = peer ID, knownPeerName = name)`, opens no token, and listens on the saved port.
- **Fact:** with no open token, the listener admits only the saved peer, and any other connector is refused with `UNKNOWN_PEER`.
- **Do:** a saved connector calls `connectToKnownListener`, which creates `WebSocketClientTransport.toKnownListener` with `PeerExpectation.KnownPeer(saved listener ID)` and no role.
- **Fact:** a connector with no role takes the role opposite the listener's, and the controller starts the runtime for that role once `Transport.authenticatedPeer` reports it.
- **Check:** a saved listener that presents another identity key fails the `expectation.listenerKey` check with `UNEXPECTED_PEER`, and the saved peer is kept.
- **Check:** after a listener switches roles, the role its connector kept equals the listener's, so `ConnectorHandshake.onResponse` refuses with `SAME_ROLE`.
- **Do:** on `SAME_ROLE`, `AppSessionController.followRoleSwitches` calls `reconnectOnceIdle`, which waits until the runtime is idle, checks again under the session lock in case it became busy meanwhile, and then calls `reconnectToPairedDevice`, so the connector connects again with no role and takes the other one.
- **Do:** "Forget this device" calls `AppSessionController.forgetPairedDevice`, which ends the link, clears the trust's memory with the session, and calls `PeerStore.clear`.
- **Fact:** a device that the other side has forgotten is refused with `UNKNOWN_PEER` until it reads a new code.

## Handling of secrets

- **Fact:** `DeviceIdentity`, `EphemeralKey`, `PairingToken`, `SessionKey`, and `SessionCipher` print `REDACTED` in place of their secrets in `toString`.
- **Fact:** `PairingDetails.toString` and `PairingDetails.toMaskedCode` show only the key's fingerprint, never the token.
- **Fact:** the QR code carries the token in the clear, like the text form once revealed, so anyone who scans it before the intended device can pair in its place; the intended device is then refused with `BAD_TOKEN`.
- **Do:** the code erases shared secrets, confirmation keys, decoded private scalars, and imported `SessionKey`s with `fill(0)` or `SessionKey.clear` once it no longer needs them.
- **Fact:** a fresh private key and the traffic key arrays in `ExchangeKeys`, which `SessionKey` copies, are not zeroed; they are released to the garbage collector.
- **Fact:** `SessionCipher` takes ownership of both `SessionKey` objects and clears them after it imports them.
- **Do:** confirmation codes, pairing proofs, and tokens are compared with `constantTimeEquals`. The comparison takes the same time wherever the first difference is.
- **Fact:** no key, token, or PIN is stored in the repository.
- **Fact:** the saved paired device holds the peer's public identity key and, for a relay pairing, a relay ticket that lets this device rejoin its room. `AndroidPeerStore` seals it with an Android Keystore key, `DesktopPeerStore` keeps it in a file only the owner can read, and `RelayRoomKeys` and `RelayRoute` print `REDACTED` in place of their tickets.

## What the protocol does not do

- **Fact:** `Rejected` is not authenticated. An attacker who can answer in a peer's place could make a handshake fail and stop a connector's retries, but could not make a handshake succeed.
- **Fact:** the identity keys, the roles, the fresh keys, and both device names cross the network in the clear during the handshake. An observer or a relay can therefore tell which two devices are pairing, what they are called, and which role each one holds. The messages after the handshake are encrypted.
- **Fact:** each device chooses its own name, and the signature proves only that the holder of that identity key sent it. A name does not prove which device scanned a code.
- **Fact:** the listener answers any `Hello` with a signed `Response`. Anyone who can reach its port therefore learns its identity key, device name, and role, even while it shows no code and waits for its paired device.
- **Fact:** there is no version negotiation. A listener refuses any version other than 1.
- **Fact:** this protocol has had no outside security review. [ARCHITECTURE.md](ARCHITECTURE.md#key-decisions-and-trade-offs) explains why it is used instead of TLS.

## Tests

| Test | What it covers |
|---|---|
| [`HandshakeTest`](../shared/src/commonTest/kotlin/com/gardavo/protocol/HandshakeTest.kt) | It covers first pairing in both role directions, reconnecting, distinct keys per connection, every refusal reason except `NO_ANSWER`, tampered fields, a device that signs another device's exchange, malformed and out-of-order messages, and JSON round trips. |
| [`SessionCipherTest`](../shared/src/commonTest/kotlin/com/gardavo/protocol/SessionCipherTest.kt) | It covers secrecy, tampering, wrong keys, replay, reflection, simultaneous opens of one frame, key clearing, and a whole `SecureConnection`. |
| [`DeviceIdentityTest`](../shared/src/commonTest/kotlin/com/gardavo/protocol/DeviceIdentityTest.kt) | It covers generation, restoring from a store, using an identity that another copy saved while this one waited for the creation lock, signatures, malformed keys, and redaction. |
| [`WireFormatTest`](../shared/src/commonTest/kotlin/com/gardavo/protocol/WireFormatTest.kt) | It covers the JSON form of every application message and of a sealed frame. |
| [`KeyExchangeCurveTest`](../shared/src/jvmTest/kotlin/com/gardavo/protocol/KeyExchangeCurveTest.kt) | It checks that key agreement accepts exactly the points on the curve. |
| [`SecureLinkTest`](../shared/src/commonTest/kotlin/com/gardavo/transport/SecureLinkTest.kt) | It covers the per-connection loop, its time limit, and `NO_ANSWER`. |
| [`PairingDetailsTest`](../shared/src/commonTest/kotlin/com/gardavo/transport/PairingDetailsTest.kt) | It covers the code's round trip for both roles, the connector's role, the alphanumeric character set, redaction, and each malformed form. |
| [`WebSocketTransportTest`](../shared/src/commonTest/kotlin/com/gardavo/transport/WebSocketTransportTest.kt) | It runs the exchange over a real localhost socket. It covers a reconnect without the token, intruders with a guessed token, an unknown identity, a plain message, a wrong listener, a same-role peer, and a silent socket. |
| [`RelayTransportTest`](../shared/src/jvmTest/kotlin/com/gardavo/transport/RelayTransportTest.kt) | It runs the exchange through a real relay on localhost. It covers reconnecting after the relay restarts, an expired and a stale room, a dropped guest, TLS, and the relay's logs. |
| [`PairedDeviceSessionTest`](../shared/src/commonTest/kotlin/com/gardavo/session/PairedDeviceSessionTest.kt) | It restarts two session controllers with their stores and covers reconnecting without a code, a listener that switches roles, a forgotten device refused with `UNKNOWN_PEER`, and a saved listener with a new key refused with `UNEXPECTED_PEER`. |
| [`RememberedPeerTest`](../shared/src/commonTest/kotlin/com/gardavo/session/RememberedPeerTest.kt) | It covers the saved record's round trip for every route, the relay keys rebuilt from an owner ticket, invalid records, and redaction of relay tickets. |
| [`WireCaptureTest`](../shared/src/jvmTest/kotlin/com/gardavo/transport/WireCaptureTest.kt) | It records the bytes a real socket carries, and finds no message type or trigger reason in them. |

Run them with this command.

```bash
./gradlew tests
```
