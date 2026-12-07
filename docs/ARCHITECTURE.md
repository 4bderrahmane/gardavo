# Gardavo architecture and technical reference

This document explains how Gardavo works inside: the state machines, the runtime that drives them, the message protocol, pairing, the network link, and the platform adapters. It is for contest judges who want to see how the code is shared, and for anyone changing the code.

It describes the code as it is. It does not repeat what other files already cover:

| If you want to | Read |
|---|---|
| Build, launch, and try the app | [README.md](../README.md) |
| See what is finished and what was verified where | The README's [Current status](../README.md#current-status) |
| Follow the handshake step by step | [PROTOCOL.md](PROTOCOL.md) |
| Pair across networks, or host and diagnose a relay | [RELAY.md](RELAY.md) |

## Contents

- [Design goals](#design-goals)
- [System overview](#system-overview)
- [Packages](#packages)
- [State machines](#state-machines)
- [Runtime](#runtime)
- [Protocol](#protocol)
- [Pairing](#pairing)
- [Transport](#transport)
- [A session on the wire](#a-session-on-the-wire)
- [App layer and screens](#app-layer-and-screens)
- [Platform adapters](#platform-adapters)
- [Testing](#testing)
- [Key decisions and trade-offs](#key-decisions-and-trade-offs)
- [Known limitations](#known-limitations)
- [Extending Gardavo](#extending-gardavo)

## Design goals

1. **Share as much code as possible.** Everything that decides anything lives in `commonMain`: state machines, protocol, key exchange, encryption, transport, runtime, and every screen. Platform source sets only implement interfaces.
2. **Make behaviour testable without devices.** The state machines are pure functions, time is an argument, and side effects are data. A whole two-device session runs in a test with virtual time.
3. **Never trust the network.** Every connection starts with a key exchange in which both devices prove their identities, and every message after it is encrypted, authenticated, and protected against replay and reflection. Nothing reaches a reducer from a peer that has not proven who it is.
4. **Fail visibly.** A lost link, a failed sensor read, a rejected peer, or an unconfirmed remote disarm is shown to the owner instead of being hidden.

## System overview

```mermaid
flowchart TB
    subgraph host["Platform host: Android activity or desktop main"]
        adapters["Platform adapters: sensors, siren, keep-alive, screen lock, LAN address, camera scanner"]
    end
    subgraph common["shared/src/commonMain"]
        ui["ui: App and screens"]
        controller["session: AppSessionController"]
        runtime["runtime: GuardRuntime, PeerChannel, PinVault"]
        engine["engine: reduceGuarded and reduceWatcher"]
        protocol["protocol: Message, key exchange, SessionCipher"]
        transport["transport: WebSocket and in-memory links"]
        ports["sensors and platform: interfaces"]
    end
    peer["Peer device"]

    adapters -->|implement| ports
    ui -->|user commands| controller
    controller -->|creates and disposes| runtime
    ui -->|observes state flows| runtime
    runtime -->|state, event, now, config| engine
    engine -->|new state and effects| runtime
    runtime -->|messages| transport
    transport -->|key exchange and encryption| protocol
    runtime -->|snapshots, siren, clock| ports
    transport <-->|Direct WebSocket or Internet relay| peer
```

One `GuardRuntime` exists per device and per session role. The UI never calls a reducer. It sends user commands to the runtime and renders the state the runtime publishes.

### Where the code lives

Counted on December 5, 2026, in non-blank lines of Kotlin, tests and the standalone relay excluded:

| Source set | Lines | Contents |
|---|---|---|
| `shared/src/commonMain` | 8,999 | Engine, protocol, transport, QR encoder, runtime, session controller, all screens |
| `shared/src/jvmAndAndroidMain` | 39 | The OkHttp client that reaches a relay over TLS, which both targets run and no other platform could |
| `shared/src/androidMain` | 720 | Android implementations of common interfaces |
| `shared/src/jvmMain` | 1,018 | Desktop implementations and the desktop entry point |
| `androidApp/src` | 45 | The host activity |

About 83% of the app's production Kotlin is in `commonMain`. Although both targets run on the JVM, `commonMain` imports no Java API and depends on no JVM-only library: the one piece that needs such a library lives in `jvmAndAndroidMain`, a source set the two targets share. The standalone `:relay` module adds 190 lines, and the tests add 4,947 lines in `commonTest` (run on both targets) and 3,195 lines in `jvmTest`.

## Packages

All under `shared/src/commonMain/kotlin/com/gardavo`.

| Package | Key types | Role |
|---|---|---|
| `engine` | `GuardedState`, `GuardedEvent`, `WatcherState`, `WatcherEvent`, `Effect`, `Transition`, `GuardConfig`, `TriggerReason`, `DeviceSnapshot`, `reduceGuarded`, `reduceWatcher` | Pure state machines. No I/O, no coroutines, no clock. |
| `protocol` | `Message`, `DeviceIdentity`, `DevicePublicKey`, `IdentityStore`, `HandshakeMessage`, `ListenerHandshake`, `ConnectorHandshake`, `ListenerTrust`, `PairingToken`, `SessionCipher`, `SealedFrame`, `SecureConnection`, `SessionKey`, `encodeMessage`, `decodeMessage` | What the two devices say to each other, who they are, and how a connection is secured. |
| `transport` | `Transport`, `AuthenticatedPeer`, `WebSocketServerTransport`, `WebSocketClientTransport`, `TlsClientFactory`, `secureInMemoryTransportPair`, `PairingDetails`, `LanAddressProvider` | The link that secures each connection and then carries messages, and the pairing code. |
| `qr` | `QRCode`, `QRErrorCorrection` | A QR code encoder for the pairing code: alphanumeric and byte modes, Reed–Solomon error correction, all 40 versions, and mask selection. Pure functions, no platform code. |
| `sensors` | `Sensors`, `SensorEvent`, `InputActivityMonitor`, `InputCoverage`, `SimulatedSensors`, `MotionDetector` | Power and peripheral snapshots, input and motion events, and the optional monitor that watches input beyond the app's own screen. |
| `platform` | `AlarmPlayer`, `TimeProvider`, `SessionKeepAlive`, `ScreenLocker`, `SystemBars`, `SystemThemeSource`, `CodeScanner`, `DeviceNameProvider`, `NotificationSink`, `SirenSynthesizer` | Small platform services and the synthesized siren. |
| `runtime` | `GuardRuntime`, `PeerChannel`, `PinVault` | Connects the reducers to everything else. |
| `session` | `AppSessionController`, `AppSessionStore`, `LinkSide`, `SettingsStore`, `InMemorySettingsStore`, `Appearance`, `PeerStore`, `InMemoryPeerStore`, `RememberedPeer`, `PairedDevice` | Session lifecycle: navigation, the settings page, pairing, the saved paired device, saved settings, and the transport and runtime of the active role. |
| `ui` | `App`, the screens, `GardavoTheme` | Shared Compose UI. Nothing but composables and their display helpers. |
| `demo` | `DemoScreen` | One guarded runtime and one watcher runtime in the same window. |

The engine describes state transitions and effects. The runtime converts those effects to protocol messages, which the transport encrypts.

## State machines

The reducers in `engine/GuardedReducer.kt` and `engine/WatcherReducer.kt` take the same inputs for their respective roles.

```kotlin
fun reduceGuarded(state: GuardedState, event: GuardedEvent, now: Long, config: GuardConfig): Transition<GuardedState>
fun reduceWatcher(state: WatcherState, event: WatcherEvent, now: Long, config: GuardConfig): Transition<WatcherState>
```

A `Transition` is the next state plus an ordered list of `Effect`s. `now` is epoch milliseconds. Each reducer is an exhaustive `when` over sealed interfaces with no `else` branch, so adding a state or an event is a compile error until every case is handled. A pair that is not listed below leaves the state unchanged and produces no effects.

The README's [How it works](../README.md#how-it-works) section has an overview diagram. The tables below list every transition with its condition and effects.

### Configuration

`GuardConfig` holds the timings and the triggers the guard reacts to. The owner changes every field except `heartbeatMillis` on the settings page; see [Settings](#settings).

| Field | Default | Meaning |
|---|---|---|
| `countdownMillis` | 10,000 | Time to step away after arming is requested. |
| `graceMillis` | 5,000 | Time to enter the PIN after a trigger before the siren starts. |
| `heartbeatMillis` | 2,000 | Interval between heartbeats while armed. Fixed, so both devices agree on it. |
| `missedHeartbeatThreshold` | 3 | Missed heartbeats before the watcher raises a link-lost alarm. `linkLossMillis` is `heartbeatMillis × missedHeartbeatThreshold`. |
| `triggers` | `GUARD_TRIGGERS`: `POWER_CHANGED`, `DEVICE_CHANGED`, `HEADPHONES_CHANGED`, `INPUT`, `MOTION` | Settings that open the grace window while armed. The input setting also covers loss of an installed monitor. |
| `sirenEnabled` | `true` | Whether the guard sounds its own siren when the grace window ends. The watcher raises its alarm either way. |

### Guarded device

| State | Event and condition | Next state | Effects |
|---|---|---|---|
| `Idle` | `ArmRequested` | `Arming(endsAt = now + countdown)` | `PublishGuardedState` |
| `Arming` | `Tick`, `now >= endsAt`, baseline not yet requested | `Arming(snapshotRequested = true)` | `RequestSnapshot` |
| `Arming` | `SnapshotTaken`, baseline was requested | `Armed(snapshot, lastHeartbeatAt = now)` | `ShowArmedScreen`, `PublishGuardedState`, `LockScreen` |
| `Arming` | `SnapshotFailed` | `Arming(snapshotRequested = false)` | none; the next tick asks again |
| `Armed` | `Tick`, a heartbeat interval has passed | `Armed(lastHeartbeatAt = now)` | `SendHeartbeat` |
| `Armed` | `SnapshotTaken`, power differs from the baseline, both are known, and `POWER_CHANGED` is in `triggers` | `Suspicious(POWER_CHANGED, now + grace)` | `PublishGuardedState` |
| `Armed` | `SnapshotTaken`, plugged headphones differ from the baseline, both are known, no power trigger applies, and `HEADPHONES_CHANGED` is in `triggers` | `Suspicious(HEADPHONES_CHANGED, now + grace)` | `PublishGuardedState` |
| `Armed` | `SnapshotTaken`, attached devices differ from the baseline, no power or headphone trigger applies, and `DEVICE_CHANGED` is in `triggers` | `Suspicious(DEVICE_CHANGED, now + grace)` | `PublishGuardedState` |
| `Armed` | `SnapshotTaken`, no trigger applies, and the baseline's power or headphones are unknown and now known | `Armed` with the known reading adopted | none |
| `Armed` | `TriggerDetected(reason)`, `reason` is in `triggers` | `Suspicious(reason, now + grace)` | `PublishGuardedState` |
| `Armed` | `TriggerDetected(INPUT_MONITOR_LOST)` while `INPUT` is enabled | `Suspicious(INPUT_MONITOR_LOST, now + grace)` | `PublishGuardedState` |
| `Suspicious` | `Tick`, `now >= deadline` | `Alarm(reason)` | `StartSiren` if `sirenEnabled`, otherwise none |
| `Arming`, `Armed`, `Suspicious`, `Alarm` | `PinEntered(correct = true)` or `DisarmReceived` | `Idle` | `StopSiren`, `HideArmedScreen`, `PublishGuardedState` |

A wrong PIN never changes the state, so it cannot extend the grace deadline. An unknown power reading (`null`) is never treated as a change, so a failed read cannot look like an unplugged charger. A change whose setting is disabled leaves the guard armed with no effects. A guard with its siren switched off still enters `Alarm` and reports it to the watcher, which sounds its own alarm; only the guard stays silent.

### Watcher device

| State | Event and condition | Next state | Effects |
|---|---|---|---|
| `NotWatching` | `ArmReceived` | `Watching(lastHeartbeatAt = now)` | none |
| `Watching` | `ArmReceived` or `HeartbeatReceived` | `Watching(lastHeartbeatAt = now)` | none |
| `Watching` | `Tick`, `now - lastHeartbeatAt >= linkLossMillis` | `Alarm(LINK_LOST)` | `StartSiren` |
| `Watching` | `TriggerReceived(reason)` | `Alarm(reason)` | `StartSiren` |
| `Watching`, `Alarm` | `DisarmRequested` | `NotWatching` | `RequestRemoteDisarm`, `StopSiren` |
| `Watching`, `Alarm` | `DisarmReceived` | `NotWatching` | `StopSiren` |

The heartbeat deadline starts when the guarded device announces that it is armed, not when the watcher connects. A watcher that is waiting through the guarded device's countdown therefore cannot raise a false link-lost alarm. An alarm survives reconnecting to the same active session. An announcement for a later session establishes that the previous session ended.

### Effects

| Effect | What the runtime does |
|---|---|
| `RequestSnapshot` | Reads `Sensors.snapshot()` and queues `SnapshotTaken`, or `SnapshotFailed` if the read throws. |
| `PublishGuardedState` | Sends the current guarded state with its session ID. |
| `SendHeartbeat` | Sends a heartbeat. |
| `RequestRemoteDisarm` | Sends a disarm request when the watcher knows the peer's session ID. |
| `StartSiren`, `StopSiren` | Calls `AlarmPlayer.start()` or `stop()`. |
| `ShowArmedScreen`, `HideArmedScreen` | Sets the `armedScreenVisible` flow. |
| `LockScreen` | Calls `ScreenLocker.lockScreen()`. Effects run under the event mutex, so an implementation must return at once and do slow work elsewhere. |
| `Notify(text)` | Publishes the text and forwards it to the `NotificationSink`. |

No reducer emits `Notify` today. The runtime raises the "Alarm triggered: …" notification itself when either role enters `Alarm`, and clears it when the session ends.

## Runtime

The `runtime` package is the only place where reducers meet the outside world. `GuardRuntime` owns the event loop and executes effects, and hands two concerns to internal classes:

| Class | File | Owns |
|---|---|---|
| `GuardRuntime` | `runtime/GuardRuntime.kt` | The event loop, effects, session jobs, commands, and the published state. |
| `PeerChannel` | `runtime/PeerChannel.kt` | The `Transport`, the state sync on each secured connection, failed sends, and the readiness flags. |
| `PinVault` | `runtime/PinVault.kt` | The PIN salt and digests. |

### Event loop

- Every event is processed under one mutex, so transitions never interleave.
- For each event the runtime reads the clock once through `TimeProvider`, calls the reducer for its role, publishes the new state, and then executes the effects in order.
- An effect that produces a follow-up event (a snapshot result) queues it, and the queue is drained before the mutex is released.
- A send that fails does not stop the remaining effects: `PeerChannel.send` drops the failure. A socket that closes during a send reports this as a cancellation; the channel treats it as a failed send unless the calling coroutine was itself cancelled.

### Session lifetime

A session is active while the guarded state is not `Idle`, or the watcher state is not `NotWatching`. When a session starts the runtime acquires the `SessionKeepAlive` and starts its session jobs. When it ends it cancels them and releases the keep-alive. The session controller holds the keep-alive's link for longer, from the moment a role screen creates its runtime until the owner leaves that screen; see [Session controller](#session-controller).

| Job | Role | What it does |
|---|---|---|
| Ticker | Both | Dispatches `Tick` at a fixed interval: the smallest of 200 ms and the configured timings, and never less than 10 ms. |
| Snapshot poll | Guarded | After each tick while `Armed`, reads a snapshot and dispatches `SnapshotTaken`. A failed periodic read is skipped and the ticker keeps running. |
| Sensor events | Guarded | Maps `InputDetected` to `TriggerDetected(INPUT)` and `MotionDetected` to `TriggerDetected(MOTION)`. |
| Input monitor | Guarded desktop | Installs a fresh watch after a successful baseline and before publishing `Armed`. Reports the first interaction or loss of the monitor, then closes it. Leaving `Armed` or closing the runtime cancels a pending watch. |

`GuardRuntime.startInputMonitor` waits for readiness under the event mutex. An immediate result waits for the same mutex, so it reaches the armed reducer even if it arrives before the watcher receives `Arm`. The runtime checks cancellation under the mutex to discard results from a previous arming. The armed screen reads the local `inputCoverage`. The watcher receives the trigger reason, without a coverage field.

### Commands and published state

The UI uses commands. It cannot inject raw reducer events; `dispatchGuarded` and `dispatchWatcher` are internal and exist for tests.

| Command | Role | Behaviour |
|---|---|---|
| `requestArm(pin)` | Guarded | Stores the PIN digest and starts the countdown. Ignored unless idle. `setPin(pin)` followed by `requestArm()` is the two-step form. |
| `cancelArming()` | Guarded | Returns to idle only if the countdown has not yet reached the baseline read. |
| `submitPin(candidate)` | Guarded | Compares against the session's PIN digest and feeds the verdict to the reducer. |
| `updateConfig(config)` | Both | Replaces the config in place. Refused unless idle: a guard with no session or arm request pending, or a watcher that is not watching. Keeps the pairing, counters, and verified peer. |
| `requestDisarm()` | Watcher | Silences the watcher and requests disarm for the session shown on screen. A retry targets that same session. |
| `close()` | Both | Cancels all jobs, stops audio, releases the keep-alive, and clears the PIN vault. |

The runtime publishes these `StateFlow`s: `guardedState`, `watcherState`, `config`, `currentTimeMillis`, `peerVerified`, `peerAuthFailed`, `watchedSession`, `remoteDisarmPending`, `audioAvailable`, `armedScreenVisible`, `inputCoverage`, `lastNotification`, and `sessionActive`.

### PIN handling

`PinVault` holds the PIN. It is never stored as text: the vault keeps HMAC-SHA256 digests keyed with a random salt that exists only in that vault's memory.

| Digest | Meaning |
|---|---|
| Configured | The owner's latest PIN, from `setPin(pin)` or an accepted `requestArm(pin)`. |
| Active | The PIN of the running session. Fixed when the countdown starts and dropped when the session returns to idle. |
| Staged | The PIN offered with a `requestArm(pin)` that the event loop has not processed yet. |

- `requestArm(pin)` stages the offered digest. If no PIN is configured yet, it becomes the configured PIN at once. When the serialized request finds the device still idle, the staged digest becomes both the configured and the active PIN; otherwise it is discarded. `requestArm()` activates the configured PIN instead.
- When a session starts without an activated PIN, the configured one is copied in. A second arm request or a late `setPin` therefore cannot replace the PIN during a session.
- `submitPin(candidate)` compares in constant time against the active digest, or the configured one outside a session.
- `GuardRuntime` keeps one lock, `idleCommandLock`, that makes "the guarded state is `Idle` and no arm request is in flight" atomic with `setPin`, `updateConfig` and `requestArm`. Each vault operation is atomic under the vault's own lock. The order is always the runtime lock, then the vault.
- `close()` zeroes every digest and the salt.
- The setup screen clears its PIN field as soon as arming starts.

### Peer channel

`PeerChannel` is the runtime's only path to the network. The transport has already secured the connection, so every message that reaches the channel came from the authenticated peer.

- **Inbound.** Each message goes to the runtime's callback, which takes the event mutex before mapping it to a reducer event.
- **Link up.** Each time `Transport.secured` becomes true, the channel calls the runtime's link-up callback, which sends the state sync below. An open socket that has not finished the key exchange does not count.
- **Outbound.** `send` passes the message to the transport. A failed send is dropped so the caller's remaining effects still run; only the caller's own cancellation propagates.

The two readiness flags come from the transport:

| Flag | Source | Meaning |
|---|---|---|
| `peerVerified` | `Transport.secured` | The key exchange has completed on the open connection. Cleared when the link drops. |
| `peerAuthFailed` | `Transport.securityFailure != null` | The latest connection was refused, or the peer did not finish the key exchange within 5 seconds. Cleared when a connection is secured, and on the watcher by "Retry". |

### Inbound messages

Only messages opened on a secured connection arrive here; anything else was dropped by the transport.

| Receiver | Message | Result |
|---|---|---|
| Guarded | `Disarm(sessionId)` matching the active session | Dispatches `DisarmReceived` and confirms the same ID. |
| Guarded | `Disarm(sessionId)` while idle or for another session | Reports its current state to the watcher. |
| Guarded | `Heartbeat` | Reports its current state. |
| Guarded | `Arming`, `Arm`, `Trigger` | Ignored. |
| Watcher | `Arming(sessionId)` | Records the countdown ID. Automatic monitoring starts on `Arm`. |
| Watcher | `Arm(sessionId)` | Records the armed session and dispatches `ArmReceived`. |
| Watcher | `Heartbeat` | Dispatches `HeartbeatReceived`. |
| Watcher | `Trigger(sessionId, reason)` | Records the session and raises its alarm, including when this is the first message after reconnecting. |
| Watcher | `Disarm(sessionId)` | Settles the specified session. A confirmation for an earlier ID leaves the current session alone. |

### State sync on connect

When a connection becomes secured, each side sends one message from the channel's link-up callback. For the guarded device it reports the current state, so a reconnecting watcher is never left with a stale view.

| Sender | Its state | Message sent |
|---|---|---|
| Watcher | any | `Heartbeat` |
| Guarded | `Idle`, no session finished yet | `Heartbeat` |
| Guarded | `Idle`, after a finished session | `Disarm(sessionId)` |
| Guarded | `Arming` | `Arming(sessionId)` |
| Guarded | `Armed` | `Arm(sessionId)` |
| Guarded | `Suspicious` or `Alarm` | `Trigger(sessionId, reason)` |

## Protocol

### Messages

`Message` is a sealed interface with five members.

| Message | Sent by | Meaning |
|---|---|---|
| `Heartbeat` | Guarded while armed; both on connect | "I am reachable." |
| `Arming(sessionId)` | Guarded | Identifies the countdown to the watcher. |
| `Arm(sessionId)` | Guarded | Starts heartbeat monitoring for this session. |
| `Trigger(sessionId, reason)` | Guarded | Reports the cause of this session's alarm. Both peers must understand `INPUT_MONITOR_LOST` to report monitor loss. |
| `Disarm(sessionId)` | Either | The watcher asks to end this session. The guarded device confirms which session ended. |

The guard allocates the session ID when its state leaves `Idle`: the current time in epoch milliseconds, or the previous ID plus one if that is larger. IDs therefore keep increasing across reconnects, which restart the message counters, and across countdowns that start in the same millisecond. A reconnect sends the current state with the original ID.

### Encrypted frames

After the key exchange every message travels as a `SealedFrame`: a counter and an AES-256-GCM box. Frames are JSON text frames, encoded with kotlinx.serialization.

```json
{"counter":3,"box":"9c41…e07a"}
```

The JSON field `box` maps to the Kotlin property `SealedFrame.ciphertextAndTag`. It contains the encrypted message followed by its 16-byte tag, shown here as shortened hexadecimal.

`SessionCipher` seals and opens them:

| Item | Value |
|---|---|
| Keys | One 32-byte key per direction, from the key exchange. The cipher takes ownership of both `SessionKey`s and clears their bytes. |
| Counter | Starts at 1 in each direction of each connection and increases by one per frame. |
| Nonce | 12 bytes: four zero bytes, then the counter as eight bytes, big-endian. |
| Plaintext | The message's JSON, the same form `encodeMessage` produces. |

Four properties follow:

- **Secrecy.** The message type, session ID, and trigger reason are inside the box. `WireCaptureTest` records the bytes on a real socket and finds none of them.
- **Authenticity.** Only the holder of the direction key can produce a box that opens.
- **Replay protection.** A frame opens only if its counter is above every counter opened before on that connection. The check and the update happen under one lock, so two simultaneous opens of one frame accept it once. A frame that fails does not move the counter.
- **No reflection.** Each direction has its own key, so a frame sent back to its sender does not open.

A nonce never repeats under one key, because every key belongs to one direction of one connection and its counter only increases. That is why the cipher may supply its own nonces, an API the library marks as delicate.

Before the key exchange completes, nothing is sealed or opened: `seal` returns nothing and the transport drops the message. A frame that does not open after the exchange is dropped silently.

## Pairing

### Pairing code

The owner picks a role on one device. That device becomes the listener: it opens a socket and shows a pairing code, as a QR code and as text. The other device reads the code, with its camera where there is one or by pasting the text, connects, and takes the other role. Either role can show the code, so a phone can scan a laptop whether the laptop guards or watches.

```
GARDAVO:1:role:host:port:name:key:token   GARDAVO:1:G:192.168.1.25:8947:5468696E6B506164:03A1…9F:000102030405060708090A0B0C0D0E0F
```

The value above is a made-up example with the key shortened; it is not a code in use.

| Part | Source |
|---|---|
| `GARDAVO`, `1` | A fixed prefix and the format version, so a stray QR code is recognised as foreign and a future format as newer. |
| `role` | `G` when the device showing the code is guarded, `W` when it is the watcher. The reader takes the other role (`PairingDetails.connectorRole`). |
| `host` | The listener's LAN IPv4 address, from `LanAddressProvider`. Falls back to `127.0.0.1`, with a warning on screen, when none is found. |
| `port` | The port the listener actually bound. The default is 8947. |
| `name` | The listener's device name (`DeviceNameProvider`), 1 to 48 UTF-8 bytes encoded as hexadecimal so every character stays in the QR alphanumeric set while preserving case and punctuation. |
| `key` | The listener's identity public key: 33 bytes as 66 hexadecimal characters. |
| `token` | A `PairingToken`: 16 bytes from a cryptographically secure random source, as 32 hexadecimal characters. It admits one device within 5 minutes (`ListenerTrust.DEFAULT_PAIRING_TTL_MILLIS`). |

`PairingDetails.toPairingCode()` prints the code in upper case, so every character is in the QR alphanumeric set and the encoder selects a version that fits the address and fields. `PairingDetails.parseCode` accepts any letter case and checks every part; the role must agree with the one the listener signs in the key exchange, or the exchange fails with `SAME_ROLE`. `PairingDetails.toString()` and `toMaskedCode()` show the key's fingerprint and never the token, and `PairingToken.toString()` never prints it.

The QR code shows the token in the clear, unlike the text form, which stays masked until the owner reveals it. It is drawn only while the listener's token is open (`ListenerTrust.pairingOpen`), so it disappears as soon as a device has paired or the 5-minute deadline has passed, and "New code" draws a fresh one.

When the listener selects **Use Internet relay**, it opens a room on the server in its settings and replaces the LAN invitation with `GARDAVO:2:role:scheme:host:port:joinTicket:name:key:token`. The scanner uses the host and port in that invitation. The join ticket identifies the room, and the separate one-time token authenticates the first peer. Masked text hides both.

#### QR encoding

`qr/QRCode.kt` and its neighbours encode the code in common code, following the QR code standard:

1. `QRSegment` picks alphanumeric mode when every character allows it and byte mode (UTF-8) otherwise, and writes the mode, the character count, the data, the terminator and the padding. Byte-mode text with characters beyond ASCII starts with an ECI header naming UTF-8 (assignment 26); without it a reader may follow the standard's default, ISO-8859-1, and show `é` as `Ã©`.
2. `QRTemplate` draws the finder, timing and alignment patterns and the version bits for one version, and counts the modules left for data. `QRCode.encode` takes the smallest version whose capacity holds the text.
3. `addErrorCorrection` splits the data into the version's blocks, appends Reed–Solomon codewords computed over GF(256) by `reedSolomonRemainder`, and interleaves the blocks.
4. `QRTemplate.placeCodewords` lays the bits out in the standard's zigzag, and `applyMask` applies each of the eight masks and writes the format bits. `QRCode.encode` keeps the mask that is easiest to find: the fewest finder decoys of a finder's size, then the fewest in line with a real finder, then the fewest decoys of any kind, and last the lowest `maskPenalty`, the standard's four penalty rules.

A finder decoy (`FinderDecoy.kt`) is a spot in the data that a reader takes for a finder pattern: runs near 1:1:3:1:1 along a line, confirmed across it and again along it. Readers scan the rows of an image, and a phone held sideways sees the symbol's columns as rows, so the search runs along both. Readers accept each run within half a unit, so far looser shapes pass than the exact pattern the standard's penalty counts. With the standard's mask choice alone, ZXing failed to find 51 of 7,000 random pairing codes in rendered images at one or more of six sizes, because it stopped at a decoy above the real bottom-left corner. ZXing's own encoder misses at the same rate. Choosing a mask without decoys, which exists for almost every code, brought that to none of the same 7,000.

About 12 pairing codes in 1,000 leave a decoy under every mask, and for those the kind of decoy decides. `finderDecoys` marks two kinds:

- `matchesFinderSize`: a row or column that finds the decoy reads exactly 1:1:3:1:1 modules. ZXing takes a candidate's module size from the line that found it and stops searching once three confirmed candidates agree in size, so such a decoy stands in for a finder the scan has not reached yet. The line need not cross the decoy's centre; one beside it is enough.
- `linesUpWithFinder`: the decoy's centre lies in the seven rows or columns that a real finder spans. ZXing takes the first two finders it confirms as the top pair and skips rows to look for the third, so a decoy level with the top finders can make it skip the real one.

`QRCode.encode` ranks masks by the number of each kind, then by all decoys, then by the penalty. Two seeded runs of 40,000 random pairing codes compared this with the earlier rule, which counted only the decoys a search along rows finds. Wherever either rule's choice had a decoy, ZXing read the chosen symbol at five image sizes and four quarter turns. The earlier rule left 20 codes unreadable at one or more of those, and the current one left none. A further 10,000 random pairing codes were then read whatever their choice, at six sizes and four quarter turns: ZXing found every one, including a code whose earlier symbol it had missed when turned a quarter. The codes in `commonTest/qr/DecoyedPairingCodes.kt`, for which the earlier rule chose a symbol ZXing could not find, are kept as fixtures.

`QRCodeImage` draws the result on a `Canvas`, black on white in both themes, with a four-module quiet zone and modules snapped to whole pixels.

#### Scanning

`CodeScanner` in `platform` is the only platform part of pairing. Its `Viewfinder` composable shows the camera and reports each code it reads once. `AndroidCodeScanner` asks for the camera permission when the owner starts a scan, previews with CameraX, and decodes the brightness plane of each analysis frame with ZXing. The desktop uses `UnavailableCodeScanner`, so its screens offer only the text field. A text that does not parse as a pairing code leaves the scanner running and shows why under the screen's title.

### Who is remembered

The listener keeps a `ListenerTrust`. For a new pairing it starts with an open token and no peer. When a connector completes the key exchange with that token, the token is used up and the connector becomes the remembered peer. The connector's client transport likewise switches from the code to the listener's proven identity, and keeps the role it took. Every later connection, such as after a dropped link, is accepted on identity alone.

Each device also saves the other in a `PeerStore`, so the pair survives a restart. After every secured connection the transport publishes `authenticatedPeer`: the peer's identity key and name and the role this device took. The controller saves them with the route back to the peer as a `RememberedPeer`. Each device keeps the side of the link it had when the two paired:

| Route | Saved by | What it holds |
|---|---|---|
| `Listen` | The device that showed a LAN code | The port it bound. |
| `ListenViaRelay` | The device that showed a relay code | The relay address and the room's owner ticket. |
| `Connect` | The device that read a LAN code | The listener's address and port. |
| `ConnectViaRelay` | The device that read a relay code | The relay address and the room's join ticket. |

`encodePeer` writes the record as versioned JSON; `decodePeer` reads anything malformed, from another version, or with an invalid key, name, port, address, or ticket as no record. Only one device is remembered: pairing with another replaces it.

When the app starts, `App()` calls `restoreRememberedPeer()` once. A device that listened listens again with its last role and a `ListenerTrust` that knows the peer and has no open token, so it shows no code and admits no other device. A device that connected connects to the saved address with no role and takes the one opposite to the listener's. Until that first exchange it stays on the home screen, which shows the attempt; then the controller starts the runtime for its role. The listener's owner therefore picks the roles for both devices: from the home screen, **Guard this device** or **Watch the other device** listens for the paired device in that role. A connector that kept the old role is refused with `SAME_ROLE`, and reconnects with no role as soon as its runtime is idle.

"Forget this device" on the home screen deletes the record on that side and ends the link; the other side is then refused with `UNKNOWN_PEER`. "New code" forgets the remembered peer, deletes the record when it is the same device, disconnects every socket, and opens a new token. It is refused while the listener's runtime is not idle, so it cannot cut a running guard session. A device whose identity could not be saved runs on a temporary one, so it neither saves nor restores a peer.

### Session keys

Each connection derives its own keys in the key exchange; see [Key exchange](#key-exchange). They live in memory for that connection only. No key, token, or PIN is stored in the repository.

### Readiness

The screens show a peer as paired only when `peerVerified` is true, which means the key exchange has completed on the open connection. A peer that is connected but has not finished the exchange is shown as "exchanging keys" or "verifying". A refused connection, or one where the peer said nothing for 5 seconds, sets `peerAuthFailed`. The rules are in [Peer channel](#peer-channel).

### Setup failures

| Failure | What the owner sees | Way forward |
|---|---|---|
| A text or QR code that is not a pairing code | "Code error" on the pairing screen; a scanner keeps looking | Read the right code, or correct the text and connect again |
| Unreachable address or port | "Direct LAN connection" with the host and port, or "Internet relay connection" with the relay URL, followed by the failure | The reader keeps retrying the same route. To move from LAN to relay, switch on the device showing the code and scan the new code. |
| Wrong or used token, or a code naming another device | "Authentication failed" on the reader, "Rejected a device with a wrong or used code" on the listener | "New code" on the listener, then read the new code |
| Expired pairing code | "Pairing code expired" on the reader, "Rejected a device with an expired code" or "Pairing code expired" on the listener | "New code" on the listener, then read the new code |
| Camera refused or missing | The reason under the scanner | Enter the code as text |
| Listener cannot start | "Listener failed to start" | "Restart listener" |
| The listener accepts the connection but does not finish the key exchange within 5 seconds | "No answer from <name>. Retrying…" on the reader, on its pairing, setup, or home screen; "A device connected but did not answer" on the listener | The reader keeps retrying; check that the app on the listener is running and nothing else uses its port |
| The paired listener presents another identity key | "<name> refused this device" and "The device that answered is not <name>" on the reader | Keep it refused, or forget it and pair again with a code if that device was reset |
| The other side forgot this device | "<name> no longer knows this device" on the reader; on the listener, "Refused a device that sent no code" while it shows a code | Read the listener's new code, or forget it and pair again with a code |
| A device other than the paired one connects without a code | "Refused an unknown device" on a listener that waits for its paired device, naming that device | "New code" on the listener if the paired device was reset |
| The listener now holds the reader's role | "<name> now holds this device's role" on the reader, on its home or watching screen; "Refused a device that holds the same role" on the listener | None: the reader reconnects in the other role once its runtime is idle |
| The paired listener's address changed | "Cannot reach <name>" with a hint | The reader keeps retrying; pair again with a code |
| Relay unreachable, or it refuses the room | "Relay unavailable. Retrying…" with the reason | The listener keeps retrying and keeps its pairing; "Use local network" switches back while the code is unused |

A refused connector stops reconnecting until the owner presses "Retry"; a connector that got no answer keeps retrying. A watcher that reads a code stays on the pairing screen until the link is verified. A guarded device that reads one goes straight to its setup screen and shows the link's progress in its "Watcher" section, so the owner can set the PIN meanwhile.

### Device identity

Every device has a long-term identity that signs its side of each key exchange. The home screen shows its fingerprint as "Device ID".

`DeviceIdentity` is a long-term ECDSA key pair on the P-256 curve, generated on the device through cryptography-kotlin in common code. `DevicePublicKey` is its public half.

| Item | Form |
|---|---|
| Public key on the wire | 33 bytes: the compressed curve point. `decode` rejects a wrong length or sign byte. |
| Fingerprint | The first 8 bytes of the SHA-256 of the wire form, as 16 hexadecimal characters. |
| Signature | ECDSA with SHA-256, as 64 raw bytes. |
| Storage encoding | 65 bytes: the public key followed by the 32-byte private scalar. |

`DeviceIdentity.loadOrCreate(store)` returns the identity saved in an `IdentityStore`, or generates one and saves it. A saved identity is accepted only if its length is right and a signature made with the private half verifies under the public half. Anything else is replaced by a new identity. Before it generates one, `loadOrCreate` takes the store's creation lock (`IdentityStore.withCreationLock`) and reads the store again, so an identity that another copy of the app saved in the meantime is used rather than replaced. Only `DesktopIdentityStore` takes a real lock; the other stores just run the action.

`toString()` on an identity prints the fingerprint and never the private key.

`AppSessionController` loads or creates the identity when it is constructed, off the main thread, and publishes `deviceFingerprint`. If the store cannot save, it publishes `identityError` instead. The home screen shows the fingerprint as "Device ID" in groups of four characters, or the error.

| Store | Where | Protection |
|---|---|---|
| `AndroidIdentityStore` | `identity.bin` in the app's no-backup directory | AES-256-GCM with a key in the Android Keystore. The file holds a 12-byte nonce, then the ciphertext and tag. A file that no longer decrypts reads as missing. |
| `DesktopIdentityStore` | `identity.key` in the per-user directory chosen by `desktopConfigDirectory` (`$XDG_CONFIG_HOME` or `~/.config/gardavo`, `~/Library/Application Support/Gardavo`, `%APPDATA%\Gardavo`) | Not encrypted. On POSIX systems the directory is created as `rwx------` and the file as `rw-------`. Its creation lock is an exclusive operating-system lock on the empty `identity.key.lock` beside it, which stays in place, because deleting it could let two processes lock different files. Threads of one process take turns before locking, since a JVM holds one lock on a file at a time. |
| `InMemoryIdentityStore` | Memory | The default for tests and for `App()` without a store. |

Both platform stores write to a temporary file and move it over the saved one. On the desktop each write creates a temporary file with a name of its own (`identity.key.<number>.tmp`), so two copies of the app saving at once never delete or reuse each other's; a copy killed between the write and the move can leave one behind. `clear()` deletes the file, and on Android also the Keystore key.

The library decodes a compressed point without checking that it lies on the curve. On the desktop JVM such a key is accepted and then verifies no signature. This is harmless for identity keys, whose only use is signature verification. Key-exchange keys are covered in the next section.

### Key exchange

[PROTOCOL.md](PROTOCOL.md) walks through this exchange step by step and names the file and method behind each check.

Every connection runs the key exchange before any message flows. `ListenerHandshake` and `ConnectorHandshake`, each in its own file under `protocol/`, take one message and return the next `HandshakeStep` (declared with `HandshakeResult` in `protocol/Handshake.kt`), so they need no socket and are tested by passing messages between two objects. `SecureConnection` wraps one of them and, once it completes, a `SessionCipher`.

The **listener** is the device that shows the pairing code and accepts the connection. The **connector** is the device that read the code, or remembers the listener, and opened the connection. Either one can hold either role.

`protocol/PairingTrust.kt` defines the one-time `PairingToken`, the listener's admission rules in `ListenerTrust`, and the identity the connector expects in `PeerExpectation`.

| # | Direction | Message | Carries |
|---|---|---|---|
| 1 | connector to listener | `Hello` | The version and the connector's fresh key-exchange key. |
| 2 | listener to connector | `Response` | The listener's fresh key, its identity key, its role, its device name, and its signature over all of these and the connector's fresh key. |
| 3 | connector to listener | `Finish` | The connector's identity key, its role, its device name, its signature over everything so far, a confirmation code, and on first pairing a proof of the one-time token. |
| 4 | listener to connector | `Accepted` | The listener's confirmation code. |

A side that refuses sends `Rejected` with a reason and drops the connection. `Rejected` is not authenticated, so it never decides trust. Its reason picks the message on screen, and a connector that receives one stops reconnecting until "Retry", or after `SAME_ROLE` reconnects with no role once it is idle. Messages are JSON, like the encrypted frames, with keys and codes as hexadecimal.

Each connection uses new ECDH key pairs on P-256, so no two connections share keys and an old recording cannot be decrypted with a key stolen later. The identity keys only sign.

```
transcript  = SHA-256( "gardavo-handshake-v1" || stage || version
                       || connectorFreshKey || listenerFreshKey
                       || listenerIdentity || listenerRole || SHA-256(listenerName)
                       [ || connectorIdentity || connectorRole || SHA-256(connectorName) ] )
sharedSecret = ECDH( ownFreshPrivateKey, peerFreshKey )
key(label)   = HKDF-SHA256( salt = "gardavo-handshake-v1", input = sharedSecret,
                            info = label || transcript ), 32 bytes
```

Every field has a fixed size, so the concatenation is unambiguous. The listener signs the transcript without the bracketed part; the connector signs the full one, and all keys are derived from the full one. Three keys come out: `connector-to-listener`, `listener-to-connector`, and `confirmation`. Each device sends with one of the first two and receives with the other. `HandshakeTranscript` in `protocol/HandshakeTranscript.kt` builds both transcripts. `ExchangeKeys` in `protocol/KeyExchange.kt` derives the keys and both confirmation codes, then clears the shared secret and the confirmation key.

| Code | Value | What it proves |
|---|---|---|
| Confirmation | HMAC-SHA256 under the confirmation key of `"connector"` or `"listener"` and the transcript | The sender derived the session keys. A device that only signs someone else's exchange cannot compute it. |
| Pairing proof | HMAC-SHA256 under the one-time token of `"gardavo-pairing-v1"` and the transcript | The connector read the pairing code. It is bound to this exchange and this connector identity. |

Who is accepted:

| Side | Rule |
|---|---|
| Connector | The listener's identity must equal the key from the pairing code (`PeerExpectation.FirstPairing`) or the saved one (`PeerExpectation.KnownPeer`), and its signature must verify. |
| Listener, no pairing proof | The connector's identity must equal the remembered peer in `ListenerTrust`. |
| Listener, with a pairing proof | The proof must match the open token. The token is then used up and the connector becomes the remembered peer, in one step under a lock. |
| Both | The two roles must differ. A connector that was given no role takes the one opposite to the listener's. |

Admission is the listener's last check, so a failed exchange never uses up the token or replaces the remembered peer. `ListenerTrust.openPairing()` creates a token and withdraws the previous one; `closePairing()` withdraws it.

| Failure | Raised when |
|---|---|
| `UNSUPPORTED_VERSION`, `MALFORMED`, `UNEXPECTED_MESSAGE` | The version is unknown, a field has the wrong size or encoding, or a message arrives out of order or after the exchange ended. |
| `UNEXPECTED_PEER` | The listener shows an identity the connector did not expect. |
| `BAD_SIGNATURE` | A signature does not verify. This also catches a fresh key swapped in transit, because both fresh keys are signed. |
| `UNKNOWN_PEER` | The connector is not the remembered peer and sent no pairing proof. |
| `BAD_TOKEN` | The pairing proof is wrong, or the token was used or withdrawn. |
| `EXPIRED_TOKEN` | The pairing proof matched a token whose 5-minute time limit had passed. |
| `SAME_ROLE` | Both devices claim one role. |
| `BAD_CONFIRMATION` | A confirmation code is wrong. |
| `NO_ANSWER` | The exchange did not finish within 5 seconds. Raised by the transport, not by a handshake class. |

Limits that remain:

- **Off-curve fresh keys are refused by the platform, checked on the desktop JVM only.** `KeyExchangeCurveTest` shows that key agreement accepts exactly the points on the curve there. The same check on Android's own provider has not been run. A swapped fresh key is caught by the signatures in any case, so only an already authenticated peer could present one.

## Transport

`Transport` is the runtime's whole view of the link:

| Member | Meaning |
|---|---|
| `incoming` | Messages opened on a secured connection, in order. |
| `connected` | Whether a socket is open, secured or not. |
| `secured` | Whether the key exchange has completed on the open connection. |
| `authenticatedPeer` | The identity key and name the latest secured connection proved, and the role this device took in it. It stays set after that connection drops. Defaults to always `null`. |
| `peerName` | The device name the latest secured connection authenticated, or the name in the code while first connecting. Defaults to always `null`. |
| `securityFailure` | Why the latest connection was refused, or `NO_ANSWER` for a silent peer. `null` once a connection is secured. Defaults to always `null`. |
| `lastError` | The last connection failure as text, for example `Direct LAN connection to 192.168.1.25:8947 timed out.` Relay errors name the configured URL. Only the client reports a value. |
| `send(message)` | Seals and sends the message, or drops it while no secured connection is open. |

| Implementation | Used for |
|---|---|
| `WebSocketServerTransport` | The device that shows a LAN pairing code, guarded or watcher. Hosts a Ktor CIO server on `0.0.0.0` and runs the listener side of the key exchange on every socket. |
| `WebSocketClientTransport` | The device that read the code runs the connector side. In relay mode the device showing the code also uses an outbound client and runs the listener side. |
| `secureInMemoryTransportPair()` | The one-machine demo. Runs the real key exchange and encryption over in-memory channels, and exchanges new keys each time a cut link is restored. |
| `inMemoryTransportPair()` | Test double in [PlainInMemoryTransport.kt](../shared/src/commonTest/kotlin/com/gardavo/transport/PlainInMemoryTransport.kt). It passes messages directly between endpoints and reports an open link as secured. |

The WebSocket transports and the secure in-memory pair share the connection loop in `transport/SecureLink.kt`. `SecureConnection.serve` sends the first message on the connector, answers frames until the exchange completes or reaches its 5-second limit, then opens each subsequent frame and delivers its message. A failed exchange sends the peer a `Rejected` notice when there is one and ends the connection.

Direct LAN WebSocket details:

| Aspect | Behaviour |
|---|---|
| Endpoint | `ws://host:port/gardavo`. The key exchange runs inside it; the WebSocket itself is not TLS. |
| Port | 8947 by default. If it is busy the server binds a free port and the pairing code shows the real one. A device that listens for its paired device asks for the port it saved. |
| Keep-alive | Both ends ping every 2 seconds and close a socket that does not answer within 6 seconds, so `connected` does not stay true over a dead link. |
| Reconnection | The client, on whichever role read the code, retries every 300 ms after a dropped link or a silent listener. After a refusal it stops until `retry()`. After a reconnect, the state sync restores both views. After a restart, `WebSocketClientTransport.toKnownListener` reconnects to the saved address without a code. |
| Sending while disconnected | The message is dropped. This is why remote disarm needs a confirmation. |
| More than one socket | Each socket runs its own key exchange. An unauthenticated socket can neither read nor inject a message, and its failure is reported only while no socket is secured. When a second socket is secured, as when the connector reconnects before the old socket times out, the older one is closed. |

The standalone `:relay` process (`com.gardavo.relay`) accepts an outbound listener at `/relay/listen` and one guest at `/relay/join`. The listener supplies a random 16-byte bearer ticket. Its SHA-256 digest is the guest ticket in the QR code. After the relay acknowledges the waiting room, the listener displays the code. Both sockets receive `READY` before the devices start their normal key exchange. A relay connection alone never marks a peer as verified or advances the heartbeat timer.

The relay holds up to 256 rooms in memory, limits frames to 64 KiB, bounds both frame queues, and pings every 2 seconds with a 6-second timeout so a silently dropped socket closes promptly. A waiting socket expires after two minutes, set by the `waitForGuestMillis` argument of `gardavoRelay`. The listener then registers the room again with the same ticket and keeps its code on screen, because only a registration that fails reports the relay as unavailable. Reconnecting on `/relay/listen` with the same owner ticket replaces any existing room for that digest and closes its sockets, so a listener recovering from a half-open drop does not wait for keep-alive expiry. When either end of a paired link drops, the relay ends both sockets and discards the room. The original listener can recreate it with its owner ticket, even after a relay restart. Each reconnect runs a fresh handshake. A new code rotates both the room and the pairing token.

The relay's `main` reads its bind address from `GARDAVO_RELAY_HOST` and `GARDAVO_RELAY_PORT` through `relayBindAddress`. A blank value counts as unset, so the defaults `127.0.0.1` and `8080` apply. A port that is not a whole number from 1 to 65535 makes `main` print a message naming the value and exit with status 2 before any socket opens.

The relay writes timestamped connection events to stderr through SLF4J Simple. Each registered room gets a random diagnostic UUID independent of its tickets. The logs record opening, replacement, both sockets reaching `READY`, expiry while waiting for a guest, and closure. Refusals record the side and reason, with the room ID when known. Forwarding failures record the direction and exception class. An invalid frame records the direction. These events omit peer addresses, device identities, authorization headers, and frame contents. The client still receives the same generic refusal for every admission failure.

The Ktor server and the CIO client are multiplatform and live in `commonMain`. Cleartext `ws://` connections (LAN and loopback) use Ktor's CIO engine. CIO stops at TLS 1.2, so for a `wss://` relay `WebSocketClientTransport` asks a `TlsClientFactory` for its client. The only implementation, `OkHttpTlsClientFactory` in `jvmAndAndroidMain`, uses Ktor's OkHttp engine, so the platform TLS stack negotiates TLS 1.3 and TLS 1.2 against modern reverse proxies. Common code gets it from the `expect` function `platformTlsClientFactory()`, and the relay tests pass one with their own trust manager. OkHttp ties its pong deadline to its ping period, so `wss://` clients ping every 6 seconds: a stall under 6 seconds keeps the socket open, while a silent local drop can take up to 12 seconds for the client to notice.

## A session on the wire

```mermaid
sequenceDiagram
    participant O as Owner
    participant G as Guarded device
    participant W as Watcher device

    Note over G: Listener started, QR code shown
    O->>W: Scans the code with the watcher
    W->>G: Opens WebSocket
    W->>G: Hello
    G->>W: Response
    W->>G: Finish, with the token proof
    G->>W: Accepted
    Note over G,W: Identities proven, messages encrypted from here
    W->>G: Heartbeat
    G->>W: Heartbeat

    O->>G: Sets a PIN and arms
    G->>W: Arming(sessionId)
    Note over G: Countdown, then baseline snapshot
    G->>W: Arm(sessionId)
    loop Every 2 seconds while armed
        G->>W: Heartbeat
    end

    Note over G: Charger unplugged
    G->>W: Trigger(sessionId, POWER_CHANGED)
    Note over W: Alarm starts at once
    Note over G: Grace window, then alarm without the PIN

    W->>G: Disarm(sessionId)
    G->>W: Disarm(sessionId)
    Note over G,W: Both idle, remote disarm confirmed
```

The diagram shows the guarded device showing the code. When the watcher shows it instead, the guarded device opens the WebSocket and sends `Hello` and `Finish`; every message after the key exchange is the same.

Three cases are worth spelling out.

**Link loss.** If heartbeats stop for three intervals, the watcher raises `LINK_LOST`. Heartbeat loss measures reachability. It cannot tell that the devices moved apart, because two devices can be far apart and still reach each other over the network.

**Unconfirmed remote disarm.** When the owner presses disarm for an identified session on the watcher, the watcher is silenced immediately and `remoteDisarmPending` becomes true. It becomes false only when the guarded device answers. If the request or the answer is lost, the watcher shows "Disarm not confirmed" and offers to resend. On reconnect the guarded device reports its real state, which settles the question either way.

**Delayed requests and retries.** The guard compares the session ID in the request with its current ID under the same lock that processes arming and disarming. If the IDs differ, it reports its current state and keeps guarding. The watcher's button also captures the ID shown on screen, so a queued click cannot target a later session.

## App layer and screens

### Session controller

`AppSessionController` (`session/AppSessionController.kt`) owns navigation and the lifetime of the transport and runtime.

| Call | Effect |
|---|---|
| `startGuardedSession()`, `startWatcherSession()` | Make this device the listener in that role: create the server transport and a runtime for the role, then start the listener. With a paired device it listened for, only that device is admitted and no code is shown; otherwise a fresh pairing code is. |
| `restoreRememberedPeer()` | Suspends until the identity and device name are loaded, then, once per controller and only from the home screen, calls `reconnectToPairedDevice()`. `App()` calls it at startup. |
| `reconnectToPairedDevice()` | Listens again with the last role, or connects to the saved listener with no role. Does nothing without a paired device or with a temporary identity. |
| `forgetPairedDevice()` | Ends the link, deletes the paired device from the store, and returns home. Returns false while a session runs. |
| `changeListenerNetwork(relay)` | Switch the idle, unpaired listener to the supplied relay, or back to LAN with `null`, and create a new invitation. |
| `restartListener()` | Starts the listener again for the current role, after it failed to start. |
| `regeneratePairingCode()` | Listener only, idle runtime only. Forgets the paired device, in the store too when it is the saved one, opens a new token with the current code's device name, and drops every socket. |
| `openCodeEntry()` | Opens the pairing screen with no role chosen. |
| `connectWithCode(code)` | Parses the code, creates the client transport and a runtime for the role opposite to the code's, and connects. A code that does not parse only sets `setupError`. |
| `retryConnection()`, `changeCode()` | Restart the connection, or drop it and return to the pairing screen. |
| `openSettings()`, `closeSettings()` | Show or hide the settings page over the current screen. Opening is ignored while the runtime's session is active. The controller closes the page when a session starts, so a watch that begins while it is open never hides its alarm; a relay address not yet saved is dropped. |
| `updateSettings(config)` | Applies the settings to an idle runtime in place, then saves them. Returns false and changes nothing while a session runs. Rejects settings that `isUsableSettings` refuses. |
| `updateRelayEndpoint(endpoint)` | Saves the relay for future invitations and reports whether the preference was persisted. Existing links and remembered peers keep their own route. |
| `leaveSession()`, `close()` | Dispose the runtime, transport, and audio. The paired device stays saved. |

Besides the runtime and transport, it publishes `selectedRole`, `codeEntryOpen`, `linkSide` (`LISTENER` or `CONNECTOR`), `pairingDetails` (the code shown or the code read; for a listener waiting for its paired device, the address and name with a token the trust never accepts, and `null` for a connector reconnecting without a code), `pairingCodeOpen`, `pairingCodeExpired`, `peerName`, `serverReady`, `setupError`, `pairedDevice`, and `peerStoreError`. `App()` gathers the link-related ones and their actions into a `LinkSetup` for the role screens. For a listener on the relay it adds the transport's `lastError` as `relayError`, which the screen reports without the "Restart listener" action that `setupError` offers.

Background jobs that publish a session's results (a bound port, a relay registration, an authenticated peer, the role a reconnect was given) check under one lock that their session is still the active one, so a job from a session that has ended changes nothing.

Each time it creates a runtime, the controller calls `SessionKeepAlive.holdLink()`, and it calls `releaseLink()` when it disposes of one, so the keep-alive covers the whole time a role screen is open. On Android that hold runs the foreground service. It starts with the role screen rather than with the session because Android 12 and later let an app start a foreground service only while it is on screen, and a watch begins with a message that may arrive with the screen off.

The controller loads the device identity when it is created and uses it for every listener and client. It reads the device name from `DeviceNameProvider` once in the background at the same time, because a desktop hostname lookup can block for seconds, and again only when `updateAdapters` brings a different provider. While a code is shown, the controller re-reads the clock every second and marks the code expired once its deadline passes; a single delay of the whole lifetime would stop while the device sleeps and leave a dead code on screen. It also publishes `deviceFingerprint` and `identityError`, described in [Device identity](#device-identity). Settings are loaded at the same time; see [Settings](#settings).

`AppSessionStore` (`session/AppSessionStore.kt`) keeps one controller for the process, so a recomposition or an Android configuration change does not restart the session. Screen input goes to the sensor adapter owned by the retained runtime. The next session uses the adapters from the most recent attachment. The Android manifest also handles orientation and size changes without recreating the activity.

### Settings

The controller's `config` flow holds the owner's guard settings and its `appearance` flow the theme: `SYSTEM`, `LIGHT`, or `DARK`. Both are read from a `SettingsStore` when the controller is created. `config` is passed to every runtime the controller starts; `appearance` picks the palette in `App()`. `updateAppearance` applies at any time, even during a session, and saves at once. `SettingsScreen` offers presets of 3, 5, 10, or 20 s for the countdown, 5, 10, 15, or 30 s for the PIN window, and 6, 10, 20, or 30 s for link loss, plus toggles for charger, USB, headphone, and movement triggers, and a **Siren on this device** switch in its Alarm section that sets `sirenEnabled`.

- **Internet relay.** The `relayEndpoint` flow starts at `wss://relay.4bderrahmane.com` unless the settings contain a valid override. Settings validates the address with `RelayEndpoint.parse`: **Done** keeps the page open on an invalid one and says why, and back drops it and closes the page. Clearing the field or restoring defaults selects the built-in address. An unpaired listener already on another relay offers **Use new relay address** to replace its invitation, even while that relay is unreachable. A new pairing starts on the LAN, and a remembered peer reconnects over its saved route.
- **Format.** `encodeSettings` writes a `StoredSettings` as JSON: `countdownMillis`, `graceMillis`, `missedHeartbeatThreshold`, `triggers`, `appearance`, `knownTriggers` (the `GUARD_TRIGGERS` of the saving version), and `sirenEnabled`. A custom relay adds the optional `relayAddress` field. `heartbeatMillis` is not saved. A file written before the siren switch existed has no `sirenEnabled`, so the siren stays on. `decodeSettings` applies the saved fields to the defaults and ignores unknown keys. Missing or malformed text gives the defaults. Unusable guard settings give the default config but keep the saved appearance. A missing or unknown appearance reads as `SYSTEM`, so files written before the theme choice still load. A default trigger missing from `knownTriggers` was added after the file was saved, so it is switched on; a file without `knownTriggers` counts as knowing every trigger except `HEADPHONES_CHANGED`.
- **Validation.** `isUsableSettings` requires positive timings, triggers drawn from `GUARD_TRIGGERS`, and `INPUT` among them. Input stays on because the armed screen reaches the PIN prompt by reporting input; without it, the owner would have no local way to disarm.
- **Saving.** `updateSettings` writes after every accepted change. If the store throws, the settings still apply for this run and `settingsError` says they were not saved.
- **Scope.** Settings belong to one device. The guard uses the countdown, grace time, triggers, and siren switch; the watcher uses the link-loss time, and always sounds its alarm. The desktop demo builds its own `GuardConfig` and ignores them.

| Store | Where | Notes |
|---|---|---|
| `DesktopSettingsStore` | `settings.json` in the directory chosen by `desktopConfigDirectory`, next to `identity.key` | Written to a temporary file with a name of its own and moved into place. Not secret, but on POSIX systems the file ends up `rw-------`, because Java creates temporary files that way. |
| `AndroidSettingsStore` | The app's private shared preferences, `gardavo_settings` | Saved with `apply()`, off the main thread. Exercised on an emulator (including theme persistence across restart) and on a physical Android phone. |
| `InMemorySettingsStore` | Memory | The default for tests and for `App()` without a store. |

### Paired device storage

| Store | Where | Protection |
|---|---|---|
| `DesktopPeerStore` | `peer.json` in the directory chosen by `desktopConfigDirectory`, next to `identity.key` | Not encrypted. Written through the same owner-only file as the identity (`OwnerOnlyFile`): `rwx------` directory and `rw-------` file on POSIX systems. |
| `AndroidPeerStore` | `peer.bin` in the app's no-backup directory | AES-256-GCM with its own Android Keystore key, through the same `KeystoreSealedFile` as the identity. `clear()` deletes the file and the key. |
| `InMemoryPeerStore` | Memory | The default for tests and for `App()` without a store. |

The record holds the peer's public key, its name, a role, an address or port, and for a relay pairing a ticket that lets this device rejoin its room, so the platform stores keep it private. `RelayRoomKeys` and `RelayRoute` print `REDACTED` in place of their tickets. If the store cannot save or delete, the pairing still applies for this run and `peerStoreError` says so on the home screen.

The desktop reads `GARDAVO_DATA_DIR` first in `desktopConfigDirectory`, so a second window on one machine can run with its own identity, settings, and paired device. Two windows on one folder share all three.

### Desktop demo

`--demo` (or **Try both roles on this computer** on the desktop home screen) creates a window-scoped `DemoSession` instead of the LAN session controller. It gives each runtime one end of a `secureInMemoryTransportPair()`, so the demo runs the same key exchange and encryption as the network link, with two identities created for the window and already known to each other. Restoring a cut link runs a new key exchange. Removing the demo screen closes both runtimes and releases their siren requests. Opening the demo from the home screen first calls `leaveSession()`, so a reconnect to the paired device that was running stops; back on the home screen, **Reconnect** starts it again.

`DemoScreen` renders `GuardedRoleContent` and `WatcherRoleContent` side by side. Its controls change the guard's simulated power, USB, and headphone readings or emit input and motion events. Cutting the transport drops messages; only the watcher's normal heartbeat deadline produces `LINK_LOST`. The demo config uses a 3 s countdown, 8 s grace period and three missed 1 s heartbeats. Each role has its own alarm screen and playback request. The desktop player starts on the first request and stops when neither role is alarming.

### State to screen

`App()` is the single entry point on both platforms. It picks a screen from the selected role and the runtime's state.

| Role | State | Screen | File |
|---|---|---|---|
| any | Settings open | `SettingsScreen` | `SettingsScreen.kt` |
| none | | `HomeScreen`; with a paired device it adds a "Paired device" section with **Forget this device**, and a device that connects to it shows the reconnect attempt there instead of the role options | `HomeScreen.kt` |
| none | Code entry open | `PairingScreen`, with the scanner where available | `PairingScreen.kt` |
| Guarded | `Idle` | `GuardedSetupScreen`, whose "Watcher" section shows the QR code (listener) or the link's progress (connector) | `GuardedSetupScreen.kt`, `LinkSections.kt` |
| Guarded | `Arming` | `CountdownScreen` | `CountdownScreen.kt` |
| Guarded | `Armed` | `ArmedScreen` | `ArmedScreen.kt` |
| Guarded | `Suspicious` | `GracePinScreen` | `GracePinScreen.kt` |
| Guarded | `Alarm` | `AlarmScreen` with PIN entry | `AlarmScreen.kt` |
| Watcher, listener | `NotWatching`, not paired | `WatcherCodeScreen` with the QR code | `WatcherCodeScreen.kt` |
| Watcher, connector from a code | `NotWatching`, not paired and an error or no connection | `PairingScreen` with the connection's progress | `PairingScreen.kt` |
| Watcher | `NotWatching` or `Watching`, paired, or reconnecting to its paired device | `WatchingScreen`, which names a refusal from the paired device | `WatchingScreen.kt` |
| Watcher | `Alarm` | `AlarmScreen` with a disarm button | `AlarmScreen.kt` |

`RoleSessionContent.kt` holds the two mapping functions. `GardavoTheme` keeps content clear of the status bar, display cutout, and keyboard, which matters because Android draws edge to edge. It also supplies the look:

- **Typeface.** Every screen uses Lora, bundled in `shared/src/commonMain/composeResources/font` and loaded through Compose Multiplatform resources, so Android and desktop render the same font whatever is installed. Pairing codes, addresses, and the device ID use the platform monospace font.
- **Palette.** A light and a dark palette. The owner's `Appearance` picks one, and `SYSTEM` follows the device setting: `isDark` takes it from the `SystemThemeSource` passed to `App()` and, when that reports nothing, from Compose's `isSystemInDarkTheme`. Compose reads Android, macOS, and Windows itself, but always answers light on Linux, which is why the desktop passes its own source. Each is neutral ink on paper; green, amber, and red appear only to mark state. `AlarmSurface` re-themes the alarm screen in white on red on both roles. `App()` passes the resolved choice to `SystemBars`, so Android's status and navigation bar icons stay readable when the app's theme differs from the phone's.
- **Components.** A small set of building blocks serves every screen, grouped by topic: `ScreenLayout.kt` holds the scrolling column of readable width, the header, and the hairline-bordered section; `Buttons.kt` the primary, secondary, and square icon buttons; `StatusText.kt` the hint, status line, and error text; `Tone.kt` the state colours they share, and the ink for words and lines, plain unless the tone warns; `FormControls.kt` the segmented choices, the switch row, and the PIN field; and `CountdownDial.kt` the dial that the arming countdown and the PIN prompt share. Every action outside a text field is a bordered or filled button, so nothing needs a hover to be found. Only Back and Settings show an icon alone, the arrow and the gear, and each carries its name as a content description for screen readers and tests. The only text-only buttons are the Show and Hide toggles inside the PIN and pairing code fields.
- **Narrow screens.** Phones and large font sizes leave little width, so two components choose their layout from what fits. `TitleRow`, which `ScreenHeader` and the home screen use, puts a screen's back arrow in a bar above the title, at its start, so the title and the subtitle share one left edge at every width. The other buttons sit beside the title only while the title fits there on one line; otherwise they join that bar, at its end, and the title keeps the full width. `ChoiceRow` gives its choices equal columns sized by the widest label and moves to even rows, two and two, when they do not fit on one line, so a label such as "20s" never breaks. It draws the choices itself because Material buttons have a 64 dp minimum width, which would push a row of four onto two lines on a 360 dp phone.
- **Heartbeat trace.** `HeartbeatTrace.kt` draws the watcher's heartbeats like a chart recorder. The pen stays at the right while the paper runs left, and each verified heartbeat writes one beat, a small bump, a sharp spike and a wider bump, at the moment it arrived. The paper spans the link-loss time, so a trace that runs flat from edge to edge is a lost link: the alarm sounds as the last beat leaves at the left. The pen's dot takes the state colour, green while heartbeats are on time, amber once one is late and red once more than two intervals have passed without one, and a late heartbeat also colours the silence after the last beat. Each arrival sends one faint ring out from the pen. The screen shows no count of seconds, since heartbeats come every 2 s; screen readers hear instead whether heartbeats are arriving on time, late or missing. The beats are the real arrival times, remembered while the screen is open, so a reopened screen starts from the latest one. Beats narrow to fit a longer link-loss time, and one that would start inside the one before it is left out. The paper moves on the smoothed time described below; the colours and the spoken state follow `currentTimeMillis`.
- **Countdown dial.** `CountdownDial.kt` shows both countdowns, the one before arming and the PIN window after a trigger, as a dial: one tick per second around a hairline ring, and a hand that sweeps clockwise from the top. The ink arc ahead of the hand is the time left, the ticks it has passed fade, and the whole seconds left sit in the centre, rounded up so the dial reads 1 until the deadline itself. The PIN window draws it in red. Where the prompt is under 620 dp tall, as above a phone's keyboard, a 96 dp dial sits beside the trigger instead of below it, so the PIN field, the error line, and **Disarm** stay in view. The PIN field takes focus when the prompt opens. When the time runs out, one ring pulses out from the dial; on the arming screen it shows while the baseline is recorded, until the armed screen replaces it. Screen readers hear the seconds left in words.
- **QR code.** `QRCodeImage.kt` draws the pairing code from the common encoder, black on white in both themes because many readers expect dark modules on a light ground, at most 280 dp wide.
- **Icons.** `GardavoIcons.kt` draws the gear on the Settings button from its geometry: eight teeth around a hub, stroked like a hairline and tinted with the text colour. The back arrow is a shaft and an open head in the same stroke. Both are original and need no icon library.
- **Going back.** `SystemBackHandler` (`SystemBack.kt`) takes the platform's back action, Android's back button or gesture and Esc on the desktop, through the multiplatform `NavigationBackHandler` from `androidx.navigationevent`. Each screen declares what back does there, and it never does more than a control on that screen: Settings saves and closes like **Done**, except that it drops a relay address that does not parse; the setup and pairing screens return home like their back arrow; the countdown cancels like **Cancel** until the baseline is being recorded; the armed screen counts it as a touch, so back opens the PIN prompt instead of leaving an armed guard; the PIN prompt and both alarms ignore it. The watcher returns home before the guard arms, and while it watches it leaves back to the platform, which puts the app in the background with the watch still running. The home screen leaves back to the platform too. A host without a back dispatcher, such as an offscreen render, skips the handler.

Countdowns on screen are computed from the runtime's deadline and its `currentTimeMillis` flow, so the UI and the state machine agree on how much time is left. That flow ticks up to 200 ms apart, which would make a moving drawing stutter, so the dial's hand and the heartbeat paper follow `rememberSmoothTime` (`SmoothTime.kt`). Its `SmoothClock` runs on the frame clock between ticks, never steps back by less than half a second, and resets on a larger jump, such as a change of the system time. Where frames do not run, as in UI tests, the drawings follow the ticks themselves.

## Platform adapters

Each adapter implements an interface declared in `commonMain`. The hosts construct them and pass them to `App()`. Two smaller pieces are `expect` functions instead, because no host needs to choose them: `platformTlsClientFactory()` (see [Transport](#transport)), and the clipboard conversions `plainTextClipEntry` and `ClipEntry.plainText()`, which turn a pairing code into the platform's entry for Compose's `LocalClipboard`: a `ClipData` on Android and an AWT `StringSelection` on desktop.

| Interface | Desktop (`jvmMain`) | Android (`androidMain`) |
|---|---|---|
| `Sensors` | `DesktopSensors`: the charger and USB devices through OSHI, where a battery discharging with no charger outweighs any other that looks plugged in; wired headphones from the sound cards' ALSA jack controls on Linux (`AlsaHeadphones.jvm.kt`, through JNA), skipping phantom, HDMI and microphone jacks, and unknown elsewhere or without such a jack; GNOME session activity or in-window AWT input as described below. An unreadable charger, USB list, or headphone reading returns the last known reading. | `AndroidSensors`: the battery broadcast's plugged flag, USB devices, wired, headset and USB headset outputs from `AudioManager`, and accelerometer motion measured against a slowly drifting baseline. |
| `AlarmPlayer` | `DesktopAlarmPlayer`: loops the siren on a Java Sound line and reports when no line is available. | `AndroidAlarmPlayer`: loops the siren on an `AudioTrack` with alarm usage, so it follows the alarm volume. |
| `SessionKeepAlive` | `DesktopSessionKeepAlive`: on Linux, while a session runs, holds a suspend inhibitor so the idle timer cannot suspend the computer and cut the link: `gnome-session-inhibit --inhibit=suspend` on GNOME, whose power daemon does not read logind's locks, and `systemd-inhibit --what=sleep` elsewhere or when that tool is missing. Each wraps `cat` and lasts until Gardavo closes its pipe, which the kernel also does if the JVM dies. Idle is not inhibited, so the screen still blanks and locks. Holding the link does nothing. On macOS and Windows, or without either tool, it does nothing. | `AndroidSessionKeepAlive`: runs `GuardSessionService`, a connected-device foreground service with an ongoing notification, while a role screen holds the link or a session runs, and during a session adds a wake lock, a Wi-Fi lock, and the screen kept on. Changes are posted to the main thread in order, and a service started for the foreground always enters it before it may stop. The first role screen of each run asks for notification permission on Android 13 and later. |
| `ScreenLocker` | `DesktopScreenLocker`: on Linux, asks GNOME Shell to lock (`org.gnome.ScreenSaver.Lock` through `gdbus`) on GNOME, then `loginctl lock-session`, which most other desktops honour, and stops at the first command that succeeds. It runs on a background thread and gives each command 5 seconds. On macOS and Windows it does nothing. | none; the no-op default |
| `LanAddressProvider` | `DesktopLanAddressProvider`: scans network interfaces. | `AndroidLanAddressProvider`: reads the active network's addresses. |
| `DeviceNameProvider` | `DesktopDeviceNameProvider`: cleans the local hostname or environment variables and falls back to the OS name. | `AndroidDeviceNameProvider`: reads `Settings.Global.DEVICE_NAME`, falling back to manufacturer and model. |
| `TimeProvider` | `SystemTimeProvider`, in common code | same |
| Key exchange and encryption | `SecureConnection`, in common code | same |
| `IdentityStore` | `DesktopIdentityStore`: a file only the current user can read. | `AndroidIdentityStore`: a file encrypted with an Android Keystore key. |
| `PeerStore` | `DesktopPeerStore`: `peer.json`, a file only the current user can read. | `AndroidPeerStore`: a file encrypted with its own Android Keystore key. |
| `SettingsStore` | `DesktopSettingsStore`: `settings.json` in the configuration directory. | `AndroidSettingsStore`: the app's private shared preferences. |
| `SystemBars` | none; the no-op default | `AndroidSystemBars`: light or dark status and navigation bar icons through `WindowCompat`. |
| `SystemThemeSource` | `DesktopSystemThemeSource`: on Linux, reads `color-scheme` from the XDG desktop portal with `gdbus call`, then follows changes through `gdbus monitor`, which `close()` stops. Elsewhere, or without `gdbus` or the portal, it reports nothing and Compose's reading applies. | none; `ComposeSystemThemeSource`, because Compose reads the phone's setting itself |
| `CodeScanner` | `UnavailableCodeScanner`, in common code: the owner enters the code as text | `AndroidCodeScanner`: CameraX preview and image analysis, ZXing decoding of each frame's brightness plane, and the camera permission asked when a scan starts. |

The screen locker and the suspend inhibitor tell GNOME from other desktops by `XDG_CURRENT_DESKTOP`, through `isGnomeDesktop` in `LinuxDesktop.jvm.kt`. Both start their commands with `ProcessBuilder` and report no failure: a lock command or inhibitor that does not run leaves the session going without it.

On Linux, `DesktopInputActivityMonitor` tries Mutter on each arming. `GnomeInputWatch.jvm.kt` uses JNA and the system sd-bus library to open a private session bus connection. It subscribes before calling `AddUserActiveWatch` on the core idle monitor. It drains queued signals every 100 ms and accepts the matching watch ID from the service that registered it. Closing the connection releases the watch. No raw device access, input contents or administrator privileges are needed.

If registration fails or the OS is different, an AWT listener watches key presses, mouse presses and scrolling in Gardavo. The Input row identifies this narrower coverage. If even that listener fails, the row reports armed screen controls only. Once installed, a failed watch, a lost bus connection or a change of Mutter owner raises `INPUT_MONITOR_LOST` through the usual PIN and watcher path. This reason follows the input setting and adds no saved setting.

Both sensor adapters use the shared `SensorSignals` for input from the armed screen. Each Android accelerometer listener owns a fresh `MotionDetector`. It follows gradual drift and reports motion after two consecutive valid samples at least 2.2 m/s² from its baseline. An invalid sample breaks the sequence.

Address selection itself (`selectPreferredLanAddress`) is common code: it prefers Wi-Fi and Ethernet interfaces and private ranges, skips loopback and link-local addresses, and ranks container and tunnel interfaces last.

The siren is not an audio file. `SirenSynthesizer` generates a two-tone waveform (880 Hz and 1,320 Hz, 250 ms each, 16-bit mono at 22,050 Hz) in common code, and both players loop it.

Entry points:

| Platform | File | What it does |
|---|---|---|
| Desktop | `shared/src/jvmMain/kotlin/com/gardavo/Main.jvm.kt` | Opens the window and calls `App()` with the desktop adapters, or `DemoScreen(alarmPlayer)` with `--demo`. Closing the window stops the siren and releases the keep-alive's inhibitor. The demo reads the saved theme from the same `DesktopSettingsStore` each time it opens. Both share one `DesktopSystemThemeSource`, closed with the window. The window's icon is `jvmMain/composeResources/drawable/gardavo_icon.png`, which the Linux installer also uses. Java names the window's X11 class after the main class (`com-gardavo-Main_jvmKt`), and jpackage leaves `StartupWMClass` out of the menu entry it writes, so GNOME could not match the window to the entry. After jpackage builds the `.deb`, `shared/build.gradle.kts` unpacks it, adds `StartupWMClass` (derived from `mainClass`) and `Keywords` to the entry, and repacks it with `dpkg-deb`. |
| Android | `androidApp/src/main/kotlin/com/gardavo/MainActivity.kt` | Calls `App()` with the Android adapters. It is the only code in `androidApp`, which otherwise holds the manifest and the launcher icon. |

## Testing

Run everything with `./gradlew check`. On December 5, 2026 the JVM target ran 299 tests and the Android host target ran 189.

CI runs [`.github/workflows/check.yml`](../.github/workflows/check.yml) on every push to `main` and every pull request, and on demand. The Ubuntu job runs `./gradlew verify` under a virtual display, so the Compose UI tests have a screen, and then builds the `.deb` installer. Only a run started by hand adds the macOS and Windows jobs, which run the desktop tests (`:shared:jvmTest`) and the relay's checks and then build the `.dmg` or the `.msi`. Only such a run uploads the installers, which are kept for 7 days. Every job stops after 30 minutes, and a newer push to the same branch or pull request cancels the older run. Android lint, the Android host tests and the APK build run on Ubuntu only.

Pushing a tag `v<version>` runs [`.github/workflows/release.yml`](../.github/workflows/release.yml). Its first job stops the run unless the tag matches the `gardavo` version in `gradle/libs.versions.toml`. The next jobs build the debug APK on Ubuntu and the desktop installer on Ubuntu, macOS (Apple silicon) and Windows, without running the checks again, so tag a commit whose checks passed. A last job, the only one allowed to write to the repository, creates a draft GitHub release with the four files, adding `-arm64` to the `.dmg`'s name. Running the workflow again for the same tag replaces the files. The owner publishes the draft by hand.

| Level | Where | What it proves |
|---|---|---|
| Reducers | `commonTest/engine` | Every transition and every ignored pair, with plain function calls and no mocks, including the screen lock on arming, triggers switched off, a guard with its siren off, and a longer link-loss time. |
| Protocol | `commonTest/protocol` | `HandshakeTest` runs the key exchange between two objects: first pairing in both role directions, reconnecting, distinct keys per connection, and each refusal (substituted identity or fresh key, wrong, used or withdrawn token, unknown peer, same role, tampered proofs, a device signing another's exchange, malformed and out-of-order messages). `SessionCipherTest` checks secrecy, tampering, wrong keys, replay, reflection, simultaneous opens, and a whole `SecureConnection`. `DeviceIdentityTest` checks identity generation, restoring from a store, using an identity that another copy saved while this one waited for the creation lock, signatures, malformed keys and redaction. JSON round trips for every message. |
| Runtime | `commonTest/runtime` | Two runtimes joined by the in-memory link, under virtual time: full sessions, link loss, a dropped disarm request, a dropped confirmation, a delayed disarm and retry across re-arming, reconnect, failed sensor reads, PIN rules, config changes while idle and their refusal during a session, a switched-off trigger, a guard with its siren off staying quiet while the watcher sounds the alarm, one screen lock when the countdown ends, the handshake timeout. `InputActivityMonitorTest` checks that arming waits for the monitor to be ready and keeps activity that arrives at once, that losing an installed monitor alerts both devices, that remote disarm, re-arming and closing release each watch without an alarm, and that a failed setup reports only the controls that still work. `PeerChannelTest` checks message order, the readiness flags, the link-up callback, failed sends and cancellation on their own; `PinVaultTest` checks staging, session pinning, comparison and clearing. |
| Transport | `commonTest/transport` | Real WebSocket server and client on localhost: the key exchange and encrypted messages, a reconnect without the token, intruding sockets with a guessed token, an unknown identity or a plain message, a wrong listener, a same-role peer, a silent socket, busy-port fallback, a full session. `SecureLinkTest` checks the per-connection loop and its time limit; the in-memory tests cover both pairs. |
| Relay | `jvmTest/transport/RelayTransportTest.kt` | The real relay on localhost: two paired devices exchange messages through it and reconnect after it restarts, an unused room that expires is registered again without an error, a returning owner replaces a stale room, a silently dropped guest frees the room, the log events carry an independent room ID, `wss://` works over TLS 1.3 and refuses untrusted certificates and redirects, and the bind address is read from its variables. |
| Session controller | `commonTest/session` | Navigation, pairing with a code over the encrypted link in both directions (the guard showing the code and the watcher showing it), a malformed and a used code, a new code refused during a session, cleanup and input on an armed session after adapter reattachment. The device fingerprint is the same after a relaunch with the same store, differs between stores, and gives way to an error when the store cannot save. Settings survive a relaunch with the same store, apply in place to a paired idle guard, are refused during a session, whose start closes a watcher's open settings page, and report a store that cannot save. `SavedSettingsTest` checks the format, unknown keys, the fallback to defaults, and that a file saved before the siren switch keeps the siren on. `PairedDeviceSessionTest` relaunches two controllers with their stores: they reconnect without a code, the connector follows a listener that switches roles (immediately while idle, or once a running session returns to idle), a forgotten device is refused and not restored, a saved listener with a new key is refused and stays saved, a new code forgets the saved device, and a store that cannot save is reported. `RememberedPeerTest` checks the record's round trip for every route, invalid records, and that no ticket appears in a description. A role screen holds the keep-alive's link from the moment it opens until it is left, on the device that shows the code and on the one that reads it. |
| Screens | `jvmTest/ui/RoleScreensUITest.kt`, `jvmTest/ui/SystemThemeUITest.kt`, `jvmTest/ui/NarrowLayoutUITest.kt`, `jvmTest/ui/SystemBackUITest.kt`, `jvmTest/ui/WatchingScreenUITest.kt`, `jvmTest/ui/CountdownDialUITest.kt`, `jvmTest/ui/GracePinScreenUITest.kt`, `jvmTest/ui/SettingsScreenUITest.kt` | Compose UI tests that click through the guarded and watcher screens side by side over a localhost socket: pairing with the code's text in both directions, the QR code shown until a device pairs, a full session, each setup failure, link loss, the settings page from both roles, including restoring the defaults, and two restarted apps reconnecting without a code, swapping roles from the listener's home screen, the demo button ending a reconnect, and forgetting the paired device; a listener that forgot its paired device refusing it as a device that sent no code until it reads the new code; and a watcher that is watching when the listener takes its role naming that refusal, then taking the other role once it stops; and a guard that pairs, arms, and triggers while the watcher's settings page holds an invalid relay address, which closes the page and shows the alarm; and an armed screen whose Input row shows the coverage its monitor reported on each arming. `SettingsScreenUITest` checks that the siren switch turns the guard's siren off and that **Restore defaults** turns it back on. `SystemThemeUITest` checks that the System theme follows a changing system setting until the owner picks Light, and `commonTest/ui/AppearanceTest.kt` that Light and Dark override the system. `commonTest/ui/PeerFailureTextTest.kt` checks that a peer that did not answer is described as retried, never as a refusal, and `RoleScreensUITest` drives the same case against a listener that accepts the socket and stays silent. `commonTest/ui/HeartbeatTraceTest.kt` checks that a heartbeat starts at the pen when it arrives and reaches the left edge as the link-loss time runs out, that a beat starting inside the one before it is left out, that the pen rides the beat it is writing, and that the log drops heartbeats the paper has run past and starts over when the clock moves back; `WatchingScreenUITest` checks that the trace tells screen readers whether heartbeats are on time, late or missing. `commonTest/ui/CountdownDialTest.kt` checks that the dial is full at the start and empty at the deadline, that the hand sweeps clockwise from the top, one tick per second, when a tick fades, and the whole seconds rounded up; `CountdownDialUITest` reads the seconds left in words from the arming dial as the clock moves and from the PIN prompt's dial; and `commonTest/ui/SmoothClockTest.kt` checks that the smoothed time follows frames between ticks, does not step back, and resets on a jump of the system time. `GracePinScreenUITest` checks that the PIN field takes focus when the prompt opens, that the whole prompt fits in 360 by 360 dp with the error line and any trigger reason, and that shrinking the screen as a keyboard does swaps the dial for the small one while the typed PIN and its focus stay. `NarrowLayoutUITest` lays screens out 360 dp wide and checks that a long title moves below its buttons and keeps to one line while a short one stays beside them, that the buttons stay beside the title on a wide screen, that the back arrow sits above the title at every width, and that no choice label breaks at font scales up to 2. `SystemBackUITest` presses back through its own dispatcher and checks each screen's answer: home and a running watch leave it to the platform, Settings, code entry and guard setup return home through the real controller, Settings saves a relay address that parses and drops one that does not, the countdown cancels unless the baseline is being recorded, the armed screen counts a touch, and the PIN prompt and both alarms stay put. |
| QR encoder | `commonTest/qr`, `jvmTest/qr` | `QRCodeTest` checks the standard's worked example codewords, format and version bits, alignment positions, capacities, version choice and the finder corners. `QRCodeReadBackTest` compares every level, mask and mode module for module with ZXing's own encoder, compares 100 random pairing codes, reads 250 seeded pairing codes back from rendered images at six sizes with ZXing's detector, shows a mask with a decoy hiding a symbol that the chosen mask shows, and reads non-ASCII text back on a reader told to assume ISO-8859-1. For codes that leave a decoy under every mask, it reads the three fixtures at four image widths laid out as `QRCodeImage` lays them out, and 40 seeded codes at six sizes, each in all four quarter turns. `QRCodeTest` also checks the UTF-8 header bits, planted decoys and how each is marked, and the mask chosen for the fixtures. |
| Pairing code | `commonTest/transport/PairingDetailsTest.kt` | Round trips for both roles, the reader's role, the QR alphanumeric character set, redaction, hosts with colons, and each malformed form. |
| Desktop demo | `jvmTest/demo/DemoScreenUITest.kt` | The six triggers available through the demo controls, local and remote disarm, link restoration and shared siren lifetime. |
| Sensors | `commonTest/sensors` | Simulated input and snapshots, stationary drift, interrupted acceleration spikes and sustained pickup. |
| Desktop adapters | `jvmTest` | Siren lifecycle, sensor snapshot and input, headphone jack selection, charger flags, device name, LAN address. `DesktopIdentityStoreTest` reopens a real key file and checks its permissions and its lock file's, replacement, deletion, that eight launches started together on one folder save and use one identity, and the directory chosen per operating system. `DesktopSettingsStoreTest` reopens a real settings file. `DesktopPeerStoreTest` reopens a real `peer.json`, deletes it, and checks its permissions; `DesktopIdentityStoreTest` also checks that `GARDAVO_DATA_DIR` overrides the directory on every operating system. `DesktopSystemThemeSourceTest` parses the portal's replies and change signals. `DesktopScreenLockerTest` checks the lock commands chosen on GNOME, other Linux desktops, macOS and Windows, the fallback after a failed or missing tool, and that locking runs in the background; `DesktopSessionKeepAliveTest` checks the inhibitor commands for the same systems, that none of them inhibits idle, that each lasts until Gardavo closes its pipe, that a session holds one inhibitor until it is released, the fallback when a tool is missing, and a session that finds no tool at all. Both run stand-in commands, never a real lock or inhibitor. `DesktopInputActivityMonitorTest` checks that the desktop watch closes after activity, that the window watch takes over when no desktop watch opens, that it keeps a press delivered before it starts waiting, and that losing desktop coverage is reported instead of quietly falling back to the window. `KeyExchangeCurveTest` checks that key agreement accepts exactly the points on the curve. `WireCaptureTest` records the bytes a real socket carries and finds no message type or trigger reason. `DesktopIconTest` loads the window icon as `Main.jvm.kt` does and checks that it is square, at least 256 px, and transparent outside its rounded tile. `PlainTextClipTest` carries a pairing code through the desktop clipboard entry and reads an entry without text as none. |

Test doubles are `SimulatedSensors` and `inMemoryTransportPair()`. The runtime tests that concern the network use `secureInMemoryTransportPair()` or a relay between two secured in-memory endpoints, so a replayed, altered or reflected frame is tested against the real cipher. Tests in `commonTest` run on both targets, so the Ktor transport, the key exchange and the cipher are exercised on the Android host as well.

Beyond automated tests, both role combinations were walked through on an emulator and between an Ubuntu laptop and a physical Android phone: QR camera pairing over Wi-Fi, pairing through a relay, desktop charger and USB triggers, Android charger, motion, and headphone triggers, the audible siren, remote disarm, link-loss alarms, and locked-screen watching on the phone. On December 1, 2026 the foreground service was checked on an API 37 emulator: opening a role screen started it with its notification, it still ran at foreground-service priority 80 seconds after the app left the screen, forced deep Doze left the app's network allowed (`effective=NONE`) where the build before it was cached and blocked, and leaving the role screen stopped it. In the desktop app on an Ubuntu laptop with GNOME, input in other apps raised the input trigger, `gnome-session-inhibit --list` showed Gardavo's inhibitor from arming until disarm or the window closed, and a guard with its siren switched off reached the alarm without sounding it and kept the setting. The screen lock was checked in the app with logging stand-ins for its commands, not on a real screen. The README's "Current status" table records what has been tried and what remains untested.

## Key decisions and trade-offs

| Decision | Why | Cost |
|---|---|---|
| Pure reducers with time as an argument | Every transition is a one-line test. Virtual time makes timing tests exact and fast. | The runtime needs a ticker, and timing resolution is the tick interval. |
| Effects as data | The order of side effects is visible and testable. | One more layer between a decision and its result. |
| Ktor in `commonMain`, OkHttp in `jvmAndAndroidMain` | Ktor's server and CIO client are multiplatform, so one transport serves both targets as shared code. Only the TLS client needs OkHttp, which runs on the JVM alone, so it sits in a source set the two targets share and common code stays free of JVM-only libraries. | A browser target could not listen, and a non-JVM target would need its own `TlsClientFactory`. |
| The device that shows the code hosts the server | Whichever role the owner picks on the device with the bigger screen, the phone only has to scan. The reader reconnects as a client. | The reader must be able to reach the listener, so both must be on one network. |
| A QR code with a pasted text form | No discovery broadcast ever announces the device. A phone pairs by pointing its camera; two desktops, or an emulator, paste the same code. | The QR code shows the token, so whoever scans it first pairs. The code disappears once used, and the refused device's owner sees it. |
| Own QR encoder in common code | Drawing the code needs no platform library, so both platforms render the same symbol from shared code. The encoder is small and checked module for module against ZXing. Choosing masks without finder decoys, or failing that with the least finder-like ones, makes its codes easier to find than the standard's choice. | More code to maintain than a dependency. |
| ZXing to decode on Android | Decoding from a camera needs a mature detector. ZXing is Apache 2.0 and pure Java, so it also serves as the test oracle on the JVM. | Decoding lives in `androidMain`, behind `CodeScanner`. |
| Own key exchange instead of TLS | No certificate authority vouches for a device on a LAN, so TLS would still need the pairing code to carry a key. The exchange is small, lives in common code, and works over any transport, including the Internet relay. | It is custom protocol code that has had no outside review. |
| Fresh ECDH keys per connection, P-256 | A key stolen later does not decrypt an old recording. P-256 is available on every supported Android version. | Four messages before the first heartbeat. |
| Input cannot be switched off | The armed screen reaches the PIN prompt by reporting input, so the owner always has a local way to disarm. | An owner who wants touches ignored cannot have that. |
| Lock the guarding computer's screen, and block only its suspend | Whoever touches the computer meets the system's lock screen instead of the owner's open session, which a siren alone would leave open until the owner arrives. A suspended computer would stop its heartbeats, so suspend is blocked, but idle is not, and the screen still locks. | The owner unlocks before entering the PIN, so the PIN window may need to be longer, or the owner disarms from the watcher. Linux only. |
| The guard's own siren is optional | The watcher's alarm is what reaches the owner, and it always sounds. | Someone near a silenced guard hears nothing. |
| One paired device, saved on both sides, each keeping its side of the link | A restarted pair reconnects with no code and no discovery broadcast, and the listener's owner swaps the roles without pairing again. The handshake is unchanged: the connector simply offers no role. | Only the listener's owner picks the roles. A listener whose address changes needs a new code until LAN discovery exists, and the listening device opens its port at launch, though it admits only the saved key. |
| Polling snapshots on the tick | One code path for every platform, and a failed read is naturally retried. | A power, USB, or headphone change is noticed up to one tick late. |
| ALSA jack controls for desktop headphones | The kernel's jack detection is the only signal that sees an analog plug. `libasound` is present on any Linux desktop with sound, JNA already comes with OSHI, and a read of every card takes about 0.35 ms, so it runs on every poll. | Linux only. macOS and Windows report headphones as unknown. |
| Wired headphones only | A plug pulled from the guarded device is a deliberate act. Bluetooth headphones also drop when switched off, out of range or out of battery. | Bluetooth headphones are not counted on either platform. |
| A foreground service from the role screen on Android | Android stops a plain background service soon after the app leaves the screen, and Doze can cut the network of apps without a foreground service. Android 12 and later let an app start one only while it is on screen, and a watch starts with a message that can arrive with the screen off, so the role screen starts it. | An ongoing notification, and a process kept running while a role screen is open, before any session starts. |

## Known limitations

- **The desktop app is tested on Linux only.** It is meant for Linux and tested on Ubuntu with GNOME. Windows has been tried only in a VirtualBox VM, where some features work. There, the headphone reader, the screen lock, and the suspend inhibitor do nothing, because they need Linux, and only input to the Gardavo window counts, because watching input in other apps needs GNOME. Nobody has launched the app on macOS. A CI run started by hand also runs the desktop tests and builds an installer on macOS and Windows, but the tests do not check what the adapters read there. The desktop adapters keep fallbacks for macOS and Windows: the identity key's folder, the device name, OSHI's power flags, and Compose's own theme reading.
- **The desktop installers are unsigned.** The `.deb` has been installed and run on Ubuntu, where GNOME's dock matches the open window to its menu entry. The `.dmg` and `.msi` are built only by CI, and the `.dmg` has not been opened. None is signed, so macOS and Windows warn before opening them. The release `.dmg` is built on an Apple silicon runner and does not run on Intel Macs. The release APK is signed with the CI runner's debug key, which changes with every build, so it cannot update a copy built elsewhere. The macOS and Windows icons (`shared/packaging/gardavo.icns` and `gardavo.ico`) have not been seen on either system.
- **The installers bundle a reduced Java runtime.** It holds only the JDK modules listed in `nativeDistributions`, which Compose's `suggestRuntimeModules` found the app to use; the full set cannot be bundled, because Temurin 24 and later ship without jmods and their `jlink` refuses `jdk.jlink`. On Linux the packaged app has started on that runtime, created an identity, and paired the demo's two roles over the encrypted link. LAN and relay connections and the real sensors have not been tried from a packaged build, so a library that loads another JDK module only there would fail first.
- **Headphones are wired only, and a computer reads them on Linux only.** Bluetooth headphones are not counted. macOS and Windows, and a Linux machine whose sound card has no headphone jack sensing, show "Not reported" and never raise `HEADPHONES_CHANGED`. The Android headphone trigger was verified on a physical phone; on a Linux laptop the reading matched the combo jack's state shown by `amixer`, though unplugging while armed has not been tried by hand.
- **The demo simulates hardware and the link.** A demo run does not verify physical sensors, LAN reachability or audible playback on a particular machine.
- **The key exchange has had no outside review.** It follows a common pattern (signed ephemeral ECDH with key confirmation), but it is written for this project and only its own tests check it.
- **Traffic is visible as traffic.** An observer cannot read a message, but sees that two devices are connected, their identity keys and device names from the handshake, and when and how often frames are sent. A phone's device name often includes its owner's name.
- **Device names are self-chosen.** Each side signs its own name, which proves only that the holder of that key sent it. A device that scans a code first can use any name, including that of the device the owner meant to pair.
- **One paired device, reached at its saved address.** A restarted pair reconnects without a code only while the listener keeps its LAN address and port. If its address changes, or its saved port is taken so it falls back to another, the connector cannot find it and the owner pairs again with a code. Pairing with a third device replaces the saved one. Only the device that listened can pick the roles; the other follows it.
- **The listener opens its port at launch.** A device that listened for its paired device starts listening again as soon as the app starts. With no token open it admits only the saved identity key, but anyone on the network can see that the port is open and read the signed `Response` with its device name.
- **The desktop peer file is not encrypted.** Like the identity key, `peer.json` is protected only by file permissions; for a relay pairing it holds the relay ticket. `AndroidPeerStore` has no automated test, because the Android Keystore is not available on the host, and restoring a pair across restarts has not been tried on a physical phone.
- **QR detection benchmarks cover rendered images with one decoder.** ZXing found all of 10,000 random pairing codes in rendered images at six sizes and four quarter turns, and a physical Android phone read the laptop's code with its camera. However, camera conditions such as blur, glare, and perspective were not systematically measured, and the mask choice is tuned to how ZXing searches rather than other readers. If a phone does not pick up a code, "New code" draws a different symbol.
- **Relay reachability.** Across networks, the configured relay needs a reachable hostname and a trusted TLS endpoint. Route selection happens before pairing; a live LAN session cannot migrate to the relay. Pairing through a relay, the default one included, worked between an Ubuntu laptop and a physical Android phone, but separate Wi-Fi and cellular networks have not been tried. The relay can observe handshake metadata, including both device names, and disrupt traffic. Registering a room needs no account, so anyone who can reach the relay can hold all 256 rooms and keep new listeners out.
- **Desktop input coverage depends on the session.** GNOME reports aggregate activity, including pointer movement and possible idle resets unrelated to physical input. It cannot identify the cause. Input in other apps was verified by hand on Ubuntu with GNOME; input on the lock screen, which the guard's setup hint says counts, has not been tried. Other desktops fall back to the Gardavo window. Check the local Input row after arming. Older watchers cannot decode the new monitor-loss reason.
- **The screen lock has not locked a real screen.** `DesktopScreenLocker` was checked in the app with logging stand-ins for GNOME Shell and `loginctl`, not on a real screen, and desktops other than GNOME are untested. If neither command succeeds, the guard stays armed with the screen unlocked, and nothing on screen says so. Gardavo does not lock the screen on macOS, Windows, or Android. A locked screen hides the PIN prompt, so the owner unlocks first or disarms from the watcher.
- **Suspend is blocked on Linux only, and not on lid close.** On Ubuntu with GNOME, `gnome-session-inhibit --list` showed Gardavo's inhibitor for the whole session, but an idle timeout itself and other desktops have not been tried. Closing a laptop's lid still suspends it, which the watcher reports as a lost link. If neither inhibitor tool starts, the session runs without one, and nothing on screen says so. Gardavo does not keep macOS or Windows awake.
- **Charger detection is verified on Linux and Android only.** Both adapters first inferred the charger from the battery's charge status, which missed an unplug on a laptop with a full battery. Both now read the charger itself: the plugged flag on Android, and OSHI's power flags on the desktop, which report the charger on Linux since OSHI 7.8.0. Both were verified on physical hardware (an Ubuntu laptop with a full battery and an Android phone). Unplugging the laptop while its battery is held at a charge limit has not been tried, and macOS and Windows are untested.
- **Desktop power comes from OSHI's list of batteries.** On Linux, an unplug counts once the battery's own status reads as discharging, because OSHI still calls a battery online while its status is "Charging" or "Not charging" and an unknown reading is no change. On the tested laptop that took 0.3 and 0.6 seconds. A computer whose battery is removed, and one with a full battery and no charger entry of its own, report power as unknown. OSHI does not tell a laptop's battery from a peripheral's, so a desktop computer with a wireless mouse that reports its charge shows that mouse's state as its own power, and starting to charge the mouse while armed raises `POWER_CHANGED`.
- **The desktop identity key is not encrypted.** Only file permissions protect it, and they were checked on Linux alone. `AndroidIdentityStore` has no automated test, because the Android Keystore is not available on the host; it was exercised on an emulator and a physical phone.
- **The Linux system theme needs the desktop portal.** Without `gdbus` or an XDG desktop portal that offers `org.freedesktop.appearance`, System stays light. Reading the dark setting was checked on Ubuntu with GNOME; a live switch has not been tried by hand, and other desktops are untested.
- **Android settings storage has no automated test.** `AndroidSettingsStore` and `AndroidSystemBars` were exercised by hand on an emulator and a physical phone. The siren switch has been tried in the desktop app only, not on a phone.
- **Settings are per device and cannot change during a session.** The watcher's link-loss time is set on the watcher, the triggers, timings, and siren switch on the guard. Neither device sees the other's choice.
- **Desktop windows of one user share an identity.** Two instances started by the same user read the same key file, settings, and paired device unless `GARDAVO_DATA_DIR` gives one a folder of its own. Nothing stops a second window on one folder. If both start for the first time at once, the creation lock makes them save and use one identity; this was checked with eight threads in one JVM and with two app processes on Linux, not on macOS or Windows.
- **Android background behaviour was measured on an emulator only.** While a role screen is open or a session runs, `GuardSessionService` runs as a connected-device foreground service. On an API 37 emulator it stayed in the foreground after the app left the screen, and forced deep Doze left its network allowed. Watching with a physical phone locked worked before the service existed and has not been repeated with it; long idle periods on a phone, and phone makers' own battery savers, have not been tried. If Android refuses to start the service because the app is in the background, for example when a reconnect assigns a role with the screen off, that session runs without it.
- **The Android wake lock lasts at most one hour per session.** `AndroidSessionKeepAlive` acquires it with a one-hour timeout when a session starts and does not renew it. After that, a longer session with the screen off relies on the foreground service and the Wi-Fi lock alone.
- **Not every secret is wiped from memory.** The shared secret, the confirmation key, and the `SessionKey`s are zeroed once used. The connection's fresh private key is only released to the garbage collector, and so are the derived traffic key arrays that `SessionKey` copies.
- **Back is tested through a stand-in dispatcher only.** `SystemBackUITest` presses back the way the platforms do, but Android's back button and gesture and the desktop's Esc key have not been pressed on a device. Back cannot leave an armed guard, but Android's Home and Recents still can, and the app cannot stop them.

## Extending Gardavo

Each change below adds or updates a test in the same change, and updates the README if a user would notice it.

**Add a trigger reason**

1. Add the value and its description to `TriggerReason`. If it has its own guard setting, add it to `GuardConfig.GUARD_TRIGGERS` and to `TRIGGER_OPTIONS` in `SettingsScreen.kt` if the owner may switch it off.
2. If a sensor reports it, add a `SensorEvent` and map it in `GuardRuntime`'s sensor collector.
3. Emit it from the platform `Sensors` implementations.
4. Add a case to the reducer test that lists one case per reason.

**Add a message**

1. Add a member to `Message`. The compiler then points at every `when` that must handle it, including the inbound mapping in `GuardRuntime`.
2. Decide which reducer event it becomes, and add that event and its transitions.
3. Add it to the JSON round-trip test.

**Add a state or an event**

1. Add it to the sealed interface. Both the reducer and the screen mapping stop compiling until it is handled.
2. Add its transitions and a test for each, plus the pairs that must be ignored.

**Add a platform service**

1. Declare an interface in `commonMain`, with a no-op or simulated default if tests need one.
2. Implement it in `androidMain` and `jvmMain`, and pass it through `App()` and `AppSessionController`. If both implementations would be the same JVM code, write it once in `jvmAndAndroidMain` instead.
3. Keep logic out of the implementation. If two implementations share a rule, move the rule to `commonMain`, as `selectPreferredLanAddress` does.

**Add a screen**

1. Write it in `commonMain/ui` as a composable that takes state and callbacks, not a runtime.
2. Map a state to it in `RoleSessionContent.kt`.
3. Extend `RoleScreensUITest` to reach it.
