# Gardavo

Gardavo turns two devices into an anti-theft guard. Leave your laptop or phone **guarded**, and keep the other device with you as the **watcher**. If someone unplugs the charger, plugs in a USB drive, touches the guarded device, or moves the guarded phone, the watcher raises the alarm at once. If the guarded device goes silent, the watcher raises the alarm anyway.

It runs on **Android** and **desktop (Linux)**, built with [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) and [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/). About **83%** of the production Kotlin, including every screen, is common code. Gardavo is an entry for the [Kotlin Multiplatform Contest](https://kotlinconf.com/contest/) (KotlinConf 2027).

**Watch the screencast on [YouTube](https://www.youtube.com/watch?v=tJSHo-xZBWE)** to see the main features before you build anything.

[![Gardavo screencast on YouTube](https://img.youtube.com/vi/tJSHo-xZBWE/maxresdefault.jpg)](https://www.youtube.com/watch?v=tJSHo-xZBWE)

## What makes it different

- **The alarm reaches you, not just the thief.** A siren on a stolen laptop can be ignored. The watcher in your pocket goes off too, and it goes off when the guarded device is switched off or cut from the network, because its heartbeats stop.
- **Tamper detection against a baseline.** When armed, the guarded device records its charger, USB devices, and wired headphones, then reports any change, any input, and on a phone any movement. A Linux computer also locks its screen, so whoever finds it meets the lock screen.
- **A link nobody can fake.** Devices pair by scanning a one-time QR code. Every connection starts with a key exchange signed by both devices, and every message is encrypted with AES-256-GCM. Altered or replayed messages are dropped before they reach the state machines.
- **One codebase.** The state machines, the key exchange, the encryption, the network link, the QR code encoder, the siren's sound, and every screen are common code. The platforms only read sensors and provide small services.

## Contents

- [Quick start](#quick-start)
- [Install a release](#install-a-release)
- [How it works](#how-it-works)
- [Kotlin Multiplatform at a glance](#kotlin-multiplatform-at-a-glance)
- [Requirements](#requirements)
- [Run on desktop](#run-on-desktop)
- [Run on Android](#run-on-android)
- [Try it](#try-it)
- [Current status](#current-status)
- [Tests and checks](#tests-and-checks)
- [Learn more](#learn-more)

## Quick start

Gardavo is two devices watching each other, so try it on a Linux laptop and an Android phone. They can share a Wi-Fi network, or sit on different networks and pair through the Internet relay.

1. On the phone, install `Gardavo-<version>.apk` from the [latest release](https://github.com/4bderrahmane/gardavo/releases/latest), or build it yourself as in [Run on Android](#run-on-android).
2. On the laptop, with **JDK 17 or newer** installed, start the desktop app. It needs no Android SDK. The first run might take some time while Gradle downloads its dependencies.

   ```bash
   git clone https://github.com/4bderrahmane/gardavo.git
   cd gardavo
   ./gradlew desktop
   ```

3. Follow [A laptop and a phone](#1-a-laptop-and-a-phone). On different networks, first press **Use Internet relay** on the device showing the pairing code, as in [Across networks, through a relay](#2-across-networks-through-a-relay).

Without a phone, [Two windows on one computer](#3-two-windows-on-one-computer) pairs two real app windows over the encrypted link. `./gradlew demo` is only a simulation: buttons stand in for the sensors and both roles run in one window, so it shows the screens and the alarm flow but tests no real hardware, network, or second device.

## Install a release

To try Gardavo without building it, download an installer from the [Releases page](https://github.com/4bderrahmane/gardavo/releases). CI builds each one from the tagged commit.

| Device | File | How to install |
| --- | --- | --- |
| Android 8.0 or newer | `Gardavo-<version>.apk` | Open it on the phone and allow your browser or file manager to install apps. It is signed with a debug key that changes with every build, so uninstall any other copy of Gardavo first, which also forgets its pairing. |
| Ubuntu or another Debian-based Linux, x86-64 | `gardavo_<version>_amd64.deb` | Run `sudo apt install ./gardavo_<version>_amd64.deb` in the download folder, then start Gardavo from the app menu. |
| Mac with Apple silicon | `Gardavo-<version>-arm64.dmg` | Never run on a Mac. It is unsigned, so macOS blocks it at first; Apple's guide to [opening an app from an unknown developer](https://support.apple.com/guide/mac-help/mh40616/mac) shows how to allow it. |
| Windows, x64 | `Gardavo-<version>.msi` | Tried only in a virtual machine, without the Linux features (see [Run on desktop](#run-on-desktop)). It is unsigned, so when Windows warns that it protected your PC, choose **More info**, then **Run anyway**. |

Then follow [A laptop and a phone](#1-a-laptop-and-a-phone).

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

The guarded device arms after a countdown. When a trigger fires, it reports the reason to the watcher, which raises the alarm at once, and gives its owner a few seconds to enter the PIN before its own siren starts. Either device can take either role, and the watcher can disarm the guard remotely.

| Trigger | Raised when |
| --- | --- |
| `POWER_CHANGED` | The charger is plugged in or unplugged. |
| `DEVICE_CHANGED` | A USB device is attached or removed. |
| `HEADPHONES_CHANGED` | Wired headphones are plugged in or unplugged (Linux and Android). |
| `INPUT` | Someone touches the armed device. |
| `INPUT_MONITOR_LOST` | The desktop stops being able to watch for input while armed. |
| `MOTION` | The guarded phone is moved. |
| `LINK_LOST` | The watcher misses three heartbeats (6 seconds by default). |

**Pairing and security.** The device on which you pick a role shows a pairing code as a QR code and as text. The other device scans it (Android) or pastes it (desktop) and takes the other role. The code works once and expires after 5 minutes. After that, both devices remember each other and reconnect with no code. Whoever reads the code first pairs in your place, so show it only where you can see who scans it. The key exchange itself is readable, so anyone on the network can see both device names. [docs/PROTOCOL.md](docs/PROTOCOL.md) walks through the handshake step by step.

**Settings.** The gear at the top right sets the arming countdown, the PIN window, the link-loss time, the theme, which triggers to watch, whether the guard sounds its own siren, and the Internet relay.

## Kotlin Multiplatform at a glance

| Source set | Lines of Kotlin | What it holds |
| --- | ---: | --- |
| `shared/src/commonMain` | 8,999 | State machines, protocol and encryption, network link, QR encoder, siren, runtime, session controller, every screen |
| `shared/src/jvmMain` | 1,018 | Desktop sensors and services, and the desktop entry point |
| `shared/src/androidMain` | 720 | Android sensors and services |
| `shared/src/jvmAndAndroidMain` | 39 | The TLS client for the relay, which both targets share |
| `androidApp/src` | 45 | The Android activity, which calls the shared `App()` |

Counted on December 5, 2026, in non-blank lines, without tests or the standalone relay. Although both targets run on the JVM, `commonMain` imports no Java API and depends on no JVM-only library.

Platform code only implements small interfaces declared in common code, such as `Sensors`, `AlarmPlayer`, `IdentityStore`, and `CodeScanner`. The state machines are pure functions: each takes a state, an event, the time, and the settings, and returns the next state and a list of effects, so every transition is tested without devices or mocks.

## Requirements

| Need | Notes |
| --- | --- |
| JDK 17 or newer | Runs Gradle, which downloads the JDK 25 toolchain the build uses. You do not need to install Gradle. |
| Linux | **Desktop only.** Tested on Ubuntu with GNOME. Windows was tried in a VirtualBox VM, without the Linux features (see [Run on desktop](#run-on-desktop)). macOS has never been run. |
| Android SDK Platform 37 | **Android only.** [Android Studio](https://developer.android.com/studio) is the easiest way to get it. |
| Android 8.0 (API 26) or newer | **Android only.** A physical device or an emulator. |
| One Wi-Fi network or LAN | **Pairing two devices directly.** The device showing the code listens on TCP port 8947, or on a free port named in the code. Its firewall must allow it. |

## Run on desktop

```bash
./gradlew desktop
```

A window titled **Gardavo** opens. **Try both roles on this computer** opens the same simulation as `./gradlew demo`, described in [A simulation in one window](#4-a-simulation-in-one-window).

On Linux, the app keeps the computer from suspending while a session runs, and an armed guard locks the screen. To come back without an alarm, disarm from the watcher first, or set **Time to enter the PIN after a trigger** to 30 seconds so you have time to unlock and enter the PIN. Closing a laptop's lid still suspends it, which the watcher reports as a lost connection.

On Windows, tried in a VirtualBox VM, some features work, but not those built on Linux or GNOME. Headphone detection, the screen lock, and blocking idle suspend need Linux. Input in other apps counts only on GNOME; on Windows and other desktops, only input to the Gardavo window does.

To build a `.deb` package, run `./gradlew :shared:packageDistributionForCurrentOS`. It is written under `shared/build/compose/binaries/main/deb/`. Install it, or reinstall it over a copy with the same version number, with:

```bash
sudo apt install --reinstall ./shared/build/compose/binaries/main/deb/gardavo_*_amd64.deb
```

The package puts Gardavo under `/opt/gardavo` and adds it to the app menu with its icon. On GNOME, the dock shows the open window under that icon.

## Run on Android

1. Tell Gradle where the Android SDK is. Android Studio does this for you. Otherwise, create `local.properties` in the project root with `sdk.dir=/path/to/your/Android/Sdk`, or set `ANDROID_HOME`.
2. Connect a device with USB debugging enabled, or start an emulator, and check that `adb devices` lists it. With more than one device, set `ANDROID_SERIAL` to the one you want.
3. Build, install, and start the app:

   ```bash
   ./gradlew android
   ```

In Android Studio, open the `gardavo` folder, wait for the Gradle sync, select the **androidApp** run configuration, and press **Run**. To build the APK only, run `./gradlew :androidApp:assembleDebug`; it is written to `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.

On Android 13 and later, allow notifications when asked. While a role screen is open, a "Gardavo is running" notification keeps the link alive with the screen off.

## Try it

Gardavo is meant for two devices, so start with a laptop and a phone. The last section is a simulation that needs neither.

### 1. A laptop and a phone

Install the app on the phone, from [Run on Android](#run-on-android) or a [release](#install-a-release), and start it on the laptop, on the same Wi-Fi network. On different networks, pair them [through the relay](#2-across-networks-through-a-relay) instead.

- **The phone watches the laptop.** On the laptop, choose **Guard this device**. On the phone, press **Scan a pairing code** and point the camera at the laptop's screen. Arm on the laptop, then unplug its charger.
- **The laptop watches the phone.** On the laptop, choose **Watch the other device** and scan its code with the phone. Arm the phone, then pick it up.
- **Link loss.** While the phone watches the armed laptop, turn off the phone's Wi-Fi. After 6 seconds the watcher reports "Connection lost (missed heartbeats)".

If the connection fails, the screen names the route and the address it tried; check that both devices share a network and that the firewall allows the port. If the camera struggles with glare, press **New code**.

### 2. Across networks, through a relay

When the devices are on different networks, press **Use Internet relay** on the device showing the code, then scan the new code. The app uses the relay at `wss://relay.4bderrahmane.com` unless you set another in **Settings**, so there is nothing to host or configure. [docs/RELAY.md](docs/RELAY.md) explains what the relay can see, how to run your own, and how to read its logs.

### 3. Two windows on one computer

This pairs two real app windows over the encrypted link.

1. Start two windows from two terminals, the second with its own data folder:

   ```bash
   ./gradlew desktop
   ```

   ```bash
   GARDAVO_DATA_DIR=/tmp/gardavo-second ./gradlew desktop
   ```

2. In the first window, choose **Guard this device**, wait for the QR code, and press **Copy code**.
3. In the second window, choose **Enter a pairing code**, press **Paste**, then **Connect**. It becomes the watcher and shows "Connected and verified".
4. In the first window, open the gear, set **Time to enter the PIN after a trigger** to 30 seconds, enter a PIN, and arm.
5. Once armed, the screen locks. On GNOME, move the pointer: the watcher raises the alarm at once. On other desktops, unlock the screen and click in the first window. Then unlock if needed and enter the PIN in the first window within 30 seconds to disarm both.

Close both windows and start them again: they reconnect with no code. **Forget this device** on the home screen unpairs them. The desktop keeps its identity, settings, and paired device in `~/.config/gardavo` (or `$XDG_CONFIG_HOME/gardavo`); `GARDAVO_DATA_DIR` replaces that folder.

### 4. A simulation in one window

This is a quick look at the screens and the alarm flow, not a test of the app. Buttons stand in for the sensors, both roles run in one window instead of across a network, and the timings are short: a 3-second countdown, 8 seconds for the PIN, and 1-second heartbeats. Use the sections above to try real hardware and a real link.

Run `./gradlew demo`. The guarded device is on the left and the watcher on the right, already paired.

1. In **Set up the guard**, enter a PIN of at least four characters and press **Arm in 3s**. Wait for **This device is armed** on the left and **Guard is armed** on the right, where each heartbeat draws on a moving trace.
2. Press **Unplug charger**. The watcher raises the alarm at once and names the reason. Enter the PIN on the left and press **Disarm** within 8 seconds.
3. Arm again, press **Remove USB drive**, and let the PIN window run out. Both panels raise the alarm. Press **Silence and disarm guard** on the watcher.
4. Try **Unplug headphones**, **Send input**, and **Move device** the same way.
5. Arm once more and press **Cut link**. The trace runs flat, turns amber, then red, and only the watcher raises the alarm. Press **Silence and request disarm**: the watcher shows **Disarm not confirmed**, because the guard cannot hear it. Press **Restore link**, then **Disarm guard**.

Without audio output, the red alarm panels still show which role triggered and why.

## Current status

| Area | State |
| --- | --- |
| Shared session & encrypted link | Working. Automated UI tests drive both roles end to end. |
| QR pairing | Working. Camera scan verified on a physical Android phone, pasted text on desktop. |
| Remembered pairing | Working in automated tests. Not yet tried by hand on a phone. |
| Desktop triggers (Ubuntu) | Charger and USB verified on a laptop. Headphone reading works; unplugging while armed not tried. |
| Desktop input | Input in other apps verified on Ubuntu with GNOME; other desktops watch the Gardavo window only. Lock-screen input not tried. |
| Desktop idle suspend | Blocked during a session, checked on Ubuntu with GNOME. Idle timeout and lid close not tried. |
| Desktop screen lock | Checked with stand-in commands, not on a real screen. |
| Guard siren switch | Tested in the desktop app, not on a phone. |
| Android (physical phone) | Charger, motion, and headphone triggers, siren, and locked-screen watching verified. Background service checked on an emulator only. |
| Laptop and phone together | Verified in both roles over Wi-Fi: QR pairing, triggers, alarms, remote disarm, and link loss. |
| Internet relay | Tested on one computer and between a laptop and a phone, including through the default relay. Wi-Fi-to-cellular not yet tried. |
| Installers & other OSes | `.deb` installed and run on Ubuntu (unsigned). Windows tried in a VirtualBox VM, without the Linux and GNOME features. macOS never run. CI builds the `.apk`, `.deb`, `.dmg` and `.msi` for each [release](#install-a-release). |

Bluetooth headphones are not counted, and the key exchange has had no outside review. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#known-limitations) keeps the full list.

## Tests and checks

```bash
./gradlew :shared:jvmTest   # shared and desktop UI tests on the JVM (no Android SDK needed)
./gradlew verify            # ktlint, all tests, Android lint, and the debug APK, as CI runs them
```

`./gradlew lint` runs the linters alone, and `./gradlew format` formats the code with ktlint.

## Learn more

| Document | What it covers |
| --- | --- |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | State machines, runtime, protocol, transport, platform adapters, tests, and known limitations |
| [docs/PROTOCOL.md](docs/PROTOCOL.md) | The handshake and the encrypted link, step by step |
| [docs/RELAY.md](docs/RELAY.md) | Pairing across networks, and running your own relay |

**Built with** Kotlin Multiplatform, Compose Multiplatform, [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines), [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization), [kotlinx-atomicfu](https://github.com/Kotlin/kotlinx-atomicfu), [Ktor](https://ktor.io/), [OkHttp](https://square.github.io/okhttp/), [cryptography-kotlin](https://github.com/whyoleg/cryptography-kotlin), [KotlinCrypto](https://github.com/KotlinCrypto), [OSHI](https://github.com/oshi/oshi), [JNA](https://github.com/java-native-access/jna), [CameraX](https://developer.android.com/media/camera/camerax), [ZXing](https://github.com/zxing/zxing), and the [Lora](https://github.com/cyrealtype/Lora-Cyrillic) typeface by Cyreal. Exact versions are in [gradle/libs.versions.toml](gradle/libs.versions.toml).

**License.** Apache License 2.0, see [LICENSE](LICENSE). The bundled Lora font keeps its own [SIL Open Font License 1.1](shared/src/commonMain/composeResources/files/licenses/lora-ofl.txt).
