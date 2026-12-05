# Gardavo

Gardavo is a two-device anti-theft guard. You leave one device guarded and keep the other with you as the watcher. If someone unplugs the guarded laptop's charger, plugs in a USB device, touches it, or moves the guarded phone, the watcher raises the alarm at once. The guarded device gives its owner a few seconds to enter a PIN before it sounds its own siren, which Settings can switch off. If the guarded device goes silent, the watcher raises the alarm anyway.

It is built with [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) and [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) for **Android** and **desktop**. The desktop app targets Linux and is tested on Ubuntu (macOS and Windows have never been run), and the Android app is tested on a physical phone. All the logic and every screen are common code: about 85% of the production Kotlin is in `commonMain`.

Gardavo is an entry for the [Kotlin Multiplatform Contest](https://kotlinconf.com/contest/) (KotlinConf 2027).

## Contents

- [Quick start](#quick-start)
- [How it works](#how-it-works)
- [Requirements](#requirements)
- [Run on desktop](#run-on-desktop)
- [Run on Android](#run-on-android)
- [Try it](#try-it)
- [Current status](#current-status)
- [Tests and checks](#tests-and-checks)
- [How the code is shared](#how-the-code-is-shared)
- [Technology](#technology)
- [License](#license)

## Quick start

With **JDK 17 or newer** installed, this opens both roles side by side in one window. It needs no Android SDK and no second device.

```bash
git clone https://github.com/4bderrahmane/gardavo.git
cd gardavo
./gradlew demo
```

The first run takes a few minutes while Gradle downloads its dependencies. Then follow [Both roles in one window](#1-both-roles-in-one-window).

## How it works

```mermaid
flowchart LR
    subgraph G["Guarded device (left behind)"]
        A[Countdown] --> B[Armed] --> C[PIN window] --> D[Siren]
    end
    subgraph W["Watcher (kept with you)"]
        E[Watching] --> F[Alarm]
    end
    B -- "heartbeat every 2 s" --> E
    C -- "trigger and its reason" --> F
```


| Role        | What it does                                                                                                                                                         |
| ----------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Guarded** | The device you leave behind. After a countdown it records a baseline of its charger, USB devices, and wired headphones, then watches for changes, input, and motion. |
| **Watcher** | The device you keep with you. It receives a heartbeat every 2 seconds and raises the alarm when a trigger arrives or the heartbeats stop.                            |

Either device can take either role. On the guarded device, **Cancel** stops the countdown and the PIN disarms an active guard, grace window, or alarm; once the guard is armed, the watcher can also disarm it remotely.


| Trigger              | Raised when                                                                                            |
| -------------------- | ------------------------------------------------------------------------------------------------------ |
| `POWER_CHANGED`      | The charger is plugged in or unplugged.                                                                |
| `DEVICE_CHANGED`     | A USB device is attached or removed.                                                                   |
| `HEADPHONES_CHANGED` | Wired headphones, or a USB headset on Android, are plugged in or unplugged. Read on Linux and Android. |
| `INPUT`              | Someone interacts with the armed screen, or the desktop detects activity within the scope shown under **Input**. |
| `INPUT_MONITOR_LOST` | The desktop loses its input monitor after arming. Update both peers so the watcher recognizes this reason. |
| `MOTION`             | The guarded phone is moved.                                                                            |
| `LINK_LOST`          | The watcher misses three heartbeats (6 seconds by default).                                            |

### Pairing and security

- **One code, one device.** The device on which you pick a role shows a pairing code as a QR code and as text. The other device scans it (Android) or pastes it (desktop) and takes the other role. The code works once and expires after 5 minutes.
- **Remembered.** After pairing, both devices remember each other. Restart either app and they reconnect with no code. The device that showed the code picks the roles from its home screen, and the other one follows. **Forget this device** on a home screen unpairs that side; the two then need a new code to pair again.
- **Authenticated and encrypted.** Each device has its own identity key. Every connection starts with a key exchange signed by both devices, and every message after it is encrypted with AES-256-GCM. Altered or replayed messages are dropped before they reach the state machines.
- **What it does not hide.** The key exchange itself is readable, so anyone on the network, or the relay, can see both device names. Whoever reads the code first pairs in your place, so show it only where you can see who scans it. A paired device whose network address has changed needs a new code.

[docs/PROTOCOL.md](docs/PROTOCOL.md) walks through the handshake step by step.

### Settings

The gear at the top right opens per-device settings for the arming countdown, PIN window, the guard's own siren, watcher link-loss timeout, theme (System, Light, or Dark), and which hardware triggers to watch (input always stays on so the owner can reach the PIN prompt). With **Siren on this device** off, a guard that is not disarmed in time stays silent and only the watcher raises the alarm. Settings cannot change while a session runs, the page closes when one starts, and the desktop demo uses its own short timings.

Under **Internet relay**, you can set the server this device uses for new relay codes. Press **Done** to save the address, or clear the field and press **Done** to restore the Gardavo relay. If a new pairing was already waiting on another relay, press **Use new relay address** to replace its code.

## Requirements


| Need                          | Notes                                                                                                                                                                     |
| ----------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Linux                         | **Desktop only.** Tested on Ubuntu. macOS and Windows are untested.                                                                                                       |
| JDK 17 or newer               | Runs Gradle. Gradle downloads the JDK 25 toolchain the build uses. You do not need to install Gradle.                                                                     |
| Android SDK Platform 37       | **Android only.** [Android Studio](https://developer.android.com/studio) is the easiest way to get it.                                                                    |
| Android 8.0 (API 26) or newer | **Android only.** A physical device or an emulator.                                                                                                                       |
| Same Wi-Fi or LAN             | **Pairing two devices directly.** The device that shows the code listens on TCP port 8947, or on a free port it puts in the code. Its firewall must allow the connection. |

## Run on desktop

From the project directory:

```bash
./gradlew desktop
```

A window titled **Gardavo** opens on the home screen. **Try both roles on this computer** opens the two-panel demo, which `./gradlew demo` also opens directly.

While a guard or watch session runs, the app keeps Linux from suspending the idle computer, so the power settings cannot cut the link. Once a guard is armed, the app also locks the screen, so whoever touches the computer meets the lock screen. On GNOME, that touch already counts as input: the watcher raises the alarm and the PIN window starts. Disarm from the watcher before you come back, or set **Time to enter the PIN after a trigger** to 30 seconds in Settings to leave time to unlock the screen and enter the PIN. On other desktops, unlock as usual, then press **Enter PIN**. A watching computer still locks after the desktop's idle delay, and closing a laptop's lid can still suspend it, which the watcher reports as a lost connection.

To build a `.deb` package, run `./gradlew :shared:packageDistributionForCurrentOS`. It is written under `shared/build/compose/binaries/main/`.

## Run on Android

1. Tell Gradle where the Android SDK is. Android Studio does this for you. Otherwise, create `local.properties` in the project root with `sdk.dir=/path/to/your/Android/Sdk`, or set `ANDROID_HOME`.
2. Connect a device with USB debugging enabled, or start an emulator, and check that it is listed:

   ```bash
   adb devices
   ```
3. Build, install, and start the app:

   ```bash
   ./gradlew android
   ```

   With more than one device attached, set `ANDROID_SERIAL` to the one you want first.

In Android Studio, choose **File → Open**, select the `gardavo` folder, wait for the Gradle sync, select the **androidApp** run configuration, and press **Run**.

To build the APK only, run `./gradlew :androidApp:assembleDebug`. It is written to `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

## Try it

### 1. Both roles in one window

This needs no second device. Run `./gradlew demo`. The guarded device is on the left, the watcher on the right, and they start paired. The buttons above the panels simulate the hardware. The demo uses a 3-second countdown, 8 seconds for the PIN, and 1-second heartbeats.

1. In **Set up the guard**, enter a PIN of at least four characters and press **Arm in 3s**. The guard counts down on a dial. Wait for **This device is armed** on the left and **Guard is armed** on the right. The watcher draws each heartbeat on a moving trace as it arrives.
2. Press **Unplug charger**. The watcher raises the alarm at once and names the reason. Enter the PIN on the left and press **Disarm** within 8 seconds.
3. Arm again, press **Remove USB drive**, and let the PIN window run out. Both panels raise the alarm. Press **Silence and disarm guard** on the watcher.
4. Try **Unplug headphones**, **Send input**, and **Move device** the same way. **Plug in charger**, **Attach USB drive**, and **Plug in headphones** restore the readings.
5. Arm once more and press **Cut link**. The watcher's trace runs flat and turns amber, then red, and three seconds after the last heartbeat only the watcher raises the alarm. Press **Silence and request disarm**: the watcher shows **Disarm not confirmed**, because the guard cannot hear it. Press **Restore link**, then **Disarm guard**.

Without audio output, the red alarm panels still show which role triggered and why.

### 2. Two windows on one machine

This pairs two real app windows over the encrypted link.

1. Run the first window in one terminal, and the second in another with its own data folder, so that each window has its own identity and paired device:

   ```bash
   ./gradlew desktop
   ```

   ```bash
   GARDAVO_DATA_DIR=/tmp/gardavo-second ./gradlew desktop
   ```
2. In the first window, choose **Guard this device**. When it reads "Listening on …", a QR code appears. Press **Copy code**.
3. In the second window, choose **Enter a pairing code**, press **Paste**, then **Connect**. It becomes the watcher and shows "Connected and verified". The first window's QR code disappears, because the code works once.
4. In the first window, open the gear, shorten the countdown, and set **Time to enter the PIN after a trigger** to 30 seconds, which leaves time to unlock the screen. Enter a PIN of at least four characters and press **Arm in …**.
5. On Linux, the screen locks once armed. On GNOME, move the pointer or press a key: the watcher raises the alarm at once, though only the lock screen shows. Unlock the screen and enter the PIN in the first window to disarm both.
6. Elsewhere, only input inside Gardavo counts. Unlock the screen if it locked, then click anywhere in the first window: the PIN window opens and the watcher raises the alarm. The armed screen's **Input** row names what counts:
   - **Desktop, including pointer movement**: GNOME reports activity anywhere in the desktop session, the lock screen included.
   - **Gardavo window only**: key presses, clicks and scrolling inside Gardavo. This is the fallback on other desktops and when the GNOME service is unavailable.
   - **Armed screen controls only**: even the window listener was unavailable. Use **Enter PIN** to open the prompt.

On Linux, Gardavo uses GNOME Mutter's one-shot activity notification over the session bus through `libsystemd.so.0`. It receives no key contents or pointer coordinates from GNOME and needs no administrator privileges. The watch ends on the first trigger or disarm. If the service disappears while armed, the guard opens the PIN prompt and reports the loss to the watcher.

Either window can hold either role, and the two windows now remember each other:

1. Close both windows and run the same two commands again. With no code, each window returns to the role it last held: when the first window guarded, it opens **Set up the guard** and shows "Watcher verified", and the second shows "Connected and verified".
2. In the first window, press the back arrow. The home screen names the paired device. Choose **Watch the other device**: the second window becomes the guarded device on its own, with no code.
3. In the first window, go back, press **Forget this device**, and choose a role. A new code appears. The second window still remembers the first and reports that it "no longer knows this device". Read the new code there to pair again; it takes the other role.

The desktop keeps its identity, settings, and paired device in `~/.config/gardavo` (or `$XDG_CONFIG_HOME/gardavo`); `GARDAVO_DATA_DIR` replaces that folder.

On an Ubuntu laptop, unplugging the charger or a USB device while armed raises the same alarm.

### 3. A laptop and a phone on one network

Install the app on the phone and start the desktop app on the laptop, both on the same Wi-Fi or LAN. Both directions below have been tried between an Ubuntu laptop and a physical Android phone.

- **The phone watches the laptop.** On the laptop, choose **Guard this device**. On the phone, press **Scan a pairing code**, allow the camera, and point it at the laptop's screen. Arm on the laptop.
- **The laptop watches the phone.** On the laptop, choose **Watch the other device** and scan its code with the phone. The phone opens **Set up the guard**; arm it there, and moving the phone becomes a trigger.
- **Without using the camera**, open **Scan a pairing code** (or **Enter a pairing code** if there is no camera) and type the code in the text field below.

To test link loss, let the phone watch the armed laptop and disconnect the phone from Wi-Fi. After 6 seconds the watcher should report "Connection lost (missed heartbeats)". Using the laptop to close its window can trigger input first.

On Android 13 and later, allow notifications when the phone asks. While a role screen is open, the phone shows "Gardavo is running" and keeps the link open with the screen off or another app in front; tap the notification to return.

If the connection fails, the screen names the route and destination. For **Direct LAN connection**, check that both devices share a network and that the firewall allows the port in the code. If one device is on mobile data, select **Use Internet relay** on the device showing the code and scan its new QR code. **Retry** uses the same destination. If the camera struggles with glare, press **New code** to draw a different symbol.

### 4. Across networks, through a relay

On the device showing the code, choose a role and press **Use Internet relay**. When the relay accepts the room, scan or paste the code on the other device and arm as above. The code includes the server address, so only the device showing it needs the relay setting.

Gardavo's default address is `wss://relay.4bderrahmane.com`. If it is unavailable or you prefer to host your own relay, configure one before pairing.

1. On the relay host, run `./gradlew runRelay`. It listens on `127.0.0.1:8080`; set `GARDAVO_RELAY_HOST` and `GARDAVO_RELAY_PORT` to change that.
2. For devices on different networks, give the host a DNS name and put a TLS reverse proxy in front of it, for example with [Caddy](https://caddyserver.com/docs/quick-starts/reverse-proxy/):

   ```bash
   caddy reverse-proxy --from relay.example.org --to 127.0.0.1:8080
   ```
3. On the device showing the code, open **Settings → Internet relay**, enter `wss://relay.example.org` with your hostname, and press **Done**. For two windows on the relay host, use `ws://127.0.0.1:8080`. Choose **Use Internet relay** to pair.

On a self-hosted relay, follow the process's stderr in the terminal or service log. Look for `room_opened` when the device showing the code reaches the relay, then `sockets_connected` with the same room ID when both sockets are ready. The apps authenticate each other next. If only the first event appears, look for `socket_refused` or `guest_wait_expired`. If the reader shows **Direct LAN connection**, its attempt bypassed the relay. The relay generates a fresh diagnostic ID for each room and keeps tickets, device names, and frame contents out of its connection logs.

## Current status


| Area                            | State                                                                                                                                                                                                                        |
| ------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Shared session & encrypted link | Working, tested. Signed key exchange on every connection, AES-256-GCM, replay protection, and automated UI tests driving both roles end to end.                                                                              |
| QR pairing                      | Working. Common-code QR encoder, verified by camera scan on a physical Android phone and by pasted text on desktop.                                                                                                          |
| Remembered pairing              | Working in automated tests: restarted apps reconnect without a code, swap roles, and forget each other. Not yet tried by hand on a phone. A changed address needs a new code.                                                |
| Desktop (Ubuntu)                | Charger and USB triggers verified on an Ubuntu laptop; headphone jack reading works on Linux (unplugging while armed has not been tried).                                                                                    |
| Desktop input                   | Input in other apps verified by hand on Ubuntu with GNOME. Losing the monitor and the window-only fallback are covered by automated tests with simulated monitors. Input on the lock screen has not been tried.              |
| Desktop idle suspend            | Blocked during a session: on Ubuntu with GNOME, `gnome-session-inhibit --list` shows Gardavo from arming to disarm or window close. No idle timeout or lid close was tried. Other desktops are untested.                     |
| Desktop screen lock             | Locks when the guard arms, through GNOME Shell or `loginctl lock-session`. Checked in the app with logging stand-ins for those commands, not on a real screen. Other desktops are untested.                                  |
| Guard siren switch              | Tested in the desktop app: with the siren off, the guard reached the alarm without starting its siren, and the setting was saved. Not tried on a phone.                                                                      |
| Android (physical phone)        | Charger, motion, and headphone triggers, two-tone siren, and locked-screen watching verified on a physical phone. The foreground service that keeps a role screen running in the background was checked on an emulator only. |
| Laptop and phone together       | Verified in both roles between an Ubuntu laptop and a physical Android phone: QR pairing over Wi-Fi, triggers, alarms, remote disarm, and link loss.                                                                         |
| Internet relay                  | Relay pairing was tested locally and between an Ubuntu laptop and a physical Android phone. The built-in hostname and pairing across Wi-Fi and cellular networks still need a live test.                                     |
| Installers & other OSes         | `.deb` builds on Ubuntu (unsigned, installation untried). macOS and Windows have never been run by hand; a manual CI run runs desktop tests and builds their installers.                                                     |

Bluetooth headphones are not counted, and the key exchange has had no outside review. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#known-limitations) keeps the full list.

## Tests and checks

```bash
./gradlew :shared:jvmTest   # shared and desktop UI tests on the JVM (no Android SDK needed)
./gradlew tests             # shared tests on the JVM and Android host (needs the Android SDK)
./gradlew verify            # ktlint, all tests, Android lint, and the Android debug APK (needs the Android SDK)
```

`./gradlew verify` runs all checks from [CI](.github/workflows/check.yml) (CI also packages the desktop installer). `./gradlew lint` runs the linters alone, and `./gradlew format` formats the code with ktlint. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#testing) for what each suite covers.

## How the code is shared

About **83%** of the app's production Kotlin lives in `commonMain` (excluding tests, build scripts, and the standalone relay). Although both targets run on the JVM, `commonMain` imports no Java API and depends on no JVM-only library.

- **`:shared`** — the Kotlin Multiplatform module: `commonMain` holds the state machines, protocol and encryption, QR encoder, synthesized siren, runtime, session controller, and all Compose screens; `androidMain` and `jvmMain` supply small platform interfaces (`Sensors`, `AlarmPlayer`, `IdentityStore`, `CodeScanner`, etc.) and the desktop entry point. `jvmAndAndroidMain` holds the one piece both targets use that only runs on the JVM: the OkHttp client that reaches a relay over TLS.
- **`:androidApp`** — thin Android host containing only `MainActivity` and the manifest, calling the shared `App()` composable.
- **`:relay`** — standalone Kotlin/JVM WebSocket relay for pairing across networks.

The state machines are pure functions: each reducer takes a state, an event, the current time, and the configuration, and returns the next state and a list of effects, so every transition is tested without mocks or devices.

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) is the full technical reference.

## Technology

- [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) and [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/) for the shared code and UI
- [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines), [kotlinx-atomicfu](https://github.com/Kotlin/kotlinx-atomicfu), and [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) for concurrency and the message protocol
- [cryptography-kotlin](https://github.com/whyoleg/cryptography-kotlin) and [KotlinCrypto](https://github.com/KotlinCrypto) for the keys, the key exchange, encryption, and HMAC
- [Ktor](https://ktor.io/) and [OkHttp](https://square.github.io/okhttp/) for the WebSocket link and the relay
- [OSHI](https://github.com/oshi/oshi) and [JNA](https://github.com/java-native-access/jna) for desktop power, USB, and headphone readings
- [CameraX](https://developer.android.com/media/camera/camerax) and [ZXing](https://github.com/zxing/zxing) for scanning the pairing code on Android
- [Lora](https://github.com/cyrealtype/Lora-Cyrillic) by Cyreal, the typeface of every screen

Exact versions are in [gradle/libs.versions.toml](gradle/libs.versions.toml).

## License

Gardavo is licensed under the [Apache License 2.0](LICENSE). The bundled Lora font keeps its own [SIL Open Font License 1.1](shared/src/commonMain/composeResources/files/licenses/lora-ofl.txt).
