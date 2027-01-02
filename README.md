<p align="center">
  <img src="docs/images/banner.png" alt="EspCode: energized development" width="100%">
</p>

<p align="center">
  Write, compile and flash Arduino sketches for ESP32 boards, entirely on your Android phone.
</p>

<p align="center">
  <img src="docs/images/editor.png" alt="Code editor with syntax highlighting" width="31%">
  <img src="docs/images/console.png" alt="Build and flash log" width="31%">
  <img src="docs/images/serial.png" alt="Serial Monitor showing an ESP32-S3 booting" width="31%">
</p>

## Features

- **Offline builds.** `arduino-cli` and GCC run on the phone. Internet is only needed to download the toolchain and libraries.
- **USB OTG flashing** with MD5 verification.
- **Wi-Fi OTA** upload to boards running ArduinoOTA.
- **Serial Monitor** with selectable baud rate and line ending, and board reset.
- **Editor** with syntax highlighting, multiple files, multiple sketches and a symbol bar.
- **Library manager** for Arduino libraries.
- **Board options** for PSRAM, flash size, partition scheme, CPU frequency and USB CDC.
- **Themes:** System, Dark, OLED Black and Light.

## Requirements

- Android 8.0 or newer, ARM64 or ARMv7.
- A USB OTG cable or adapter, and a USB data cable for your board.
- Free storage for the toolchain: about 1.4 GB once installed for one chip (measured on v0.7.0 with an
  ESP32-S3 selected), plus temporary space while it downloads.

## Install

1. Download the APK from [Releases](../../releases).
2. Open it and allow installation from your browser or file manager. EspCode targets an older Android API level
   so that it can run the downloaded compilers, so Android may warn you about this.

## Quick start

1. Pick your board from the top bar.
2. Open **⋮ → Install Toolchain** and wait for the download to finish.
3. Write your sketch, then tap the wrench to compile.
4. Connect the board with OTG and tap the USB icon to flash. Allow USB access when asked.
5. Open **Serial** and connect to see the output.

If flashing cannot connect, hold **BOOT** on the board, tap **RESET**, release **BOOT** and try again.

## Supported boards

ESP32, ESP32-S2, ESP32-S3, ESP32-C3, ESP32-C6, ESP32-H2 and ESP32-P4. ESP32-C5 is in the board list but has
not been verified with the bundled 3.2.0 core.

Found a problem? Use **⋮ → Save Debug Log** and attach the file to an [issue](../../issues). Read it first and
remove anything private, such as text you sent over serial.

## Storage

SDK libraries are unpacked only for the selected board's chip. Tap **Install Toolchain** again after switching
to another chip. **⋮ → Storage** shows what uses space, clears the build cache and removes chips no sketch uses.

## Building from source

Needs JDK 17 and Android SDK 35.

```bash
# Unit tests for the core modules
./gradlew :core-project:test :core-usb-flasher:test :core-serial:test :core-toolchain:test :core-compiler:test

# Debug APK
./gradlew :app:assembleDebug
```

| Module | Contents |
| --- | --- |
| `:app` | Jetpack Compose UI and Android USB access |
| `:core-project` | Sketches and board catalog |
| `:core-compiler` | `arduino-cli` runner, diagnostics and firmware images |
| `:core-usb-flasher` | ESP ROM bootloader flasher and OTA upload |
| `:core-serial` | Serial Monitor |
| `:core-toolchain` | Toolchain download, verification and storage |

## Toolchain releases
The app downloads prebuilt Android toolchains from a GitHub release and verifies each zip against `manifest.json`.

- The release tag is baked into the app as `BuildConfig.TOOLCHAIN_RELEASE_TAG`, set by `toolchainTag` in `gradle.properties` (or `-PtoolchainTag=...`). It is pinned on purpose: `releases/latest` breaks as soon as the newest release is an app release without a manifest.
- To publish toolchains: push a tag `toolchains-v*` (or run **Build EspCode Android Toolchains** manually with the same tag), then make sure `toolchainTag` matches it.
- `.github/workflows/build-toolchains.yml` builds arduino-cli and ctags with the NDK, cross-compiles the Xtensa and RISC-V GCC for both ABIs (crosstool-NG, patched by `toolchain-builder/patch-crosstool-ng.sh`), repackages the arduino-esp32 core plus its `esp32-arduino-libs` SDK tool, and only publishes when every component exists for every ABI.
- Tool folder names and versions are read from Espressif's package index so they match what the core's `platform.txt` expects.
- `platform.local.txt` is generated on the device by `BuildEngine`; it is not shipped in the zips.

## Releasing the app
Android only installs an update over an existing app when both APKs are signed with the **same key**, so release
builds use a permanent keystore kept in GitHub secrets (a CI runner's debug key changes every run).

1. Create a keystore once and keep a backup of it somewhere safe (losing it means users must uninstall to update):
   `keytool -genkeypair -v -keystore espcode-release.jks -alias espcode -keyalg RSA -keysize 4096 -validity 10000`
2. Add four repository secrets: `ESPCODE_KEYSTORE_BASE64` (`base64 -w0 espcode-release.jks`),
   `ESPCODE_KEYSTORE_PASSWORD`, `ESPCODE_KEY_ALIAS`, `ESPCODE_KEY_PASSWORD`.
3. Set `versionName`/`versionCode` in `app/build.gradle.kts`, then push a tag that matches it, e.g. `v0.7.1`.
   The workflow runs the tests, builds the minified release APK, verifies its signature and publishes it.
4. Publish the toolchains first (tag `toolchains-v*`, see above) and make sure `toolchainTag` in `gradle.properties`
   matches that tag, otherwise the app cannot find its compilers.

Pull requests and branch pushes build the same release variant with the debug key, only to catch R8/shrinker problems.

## License

EspCode is GPL-3.0-or-later, see [`LICENSE`](LICENSE).

It builds on these projects, each under its own license:
[arduino-cli](https://github.com/arduino/arduino-cli),
[arduino-esp32](https://github.com/espressif/arduino-esp32),
[Espressif's GCC toolchain](https://github.com/espressif/crosstool-NG),
[Universal Ctags](https://github.com/universal-ctags/ctags) and
[usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android).
The scripts that build the toolchain binaries are in `.github/workflows/build-toolchains.yml` and `toolchain-builder/`.
