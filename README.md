# EspCode

Free and open-source (`SPDX-License-Identifier: GPL-3.0-or-later`) offline Android Arduino C++ IDE and USB OTG flasher for the **ESP32, ESP32-S2, ESP32-S3, ESP32-C3, ESP32-C5, ESP32-C6, ESP32-H2 and ESP32-P4** families.

## Architecture
- `:core-project` — Multi-file Arduino sketch CRUD, starter templates, and board catalog (ESP32, S2, S3, C3, C5, C6, H2, P4).
- `:core-usb-flasher` — Native Kotlin ESP ROM bootloader SLIP flasher (`SYNC`, `READ_REG` chip verification, mandatory `SPI_ATTACH`/`SPI_SET_PARAMS`, zlib `FLASH_DEFL_*`, `SPI_FLASH_MD5`, and USB-Serial-JTAG `0x303A:0x1001` re-enumeration reconnect) implementing `FirmwareUploader`.
- `:core-serial` — USB OTG Serial Monitor with 10,000-line ring buffer, line endings, board reset, and exclusive port-lease handoff.
- `:core-toolchain` — Multi-ABI (`arm64-v8a` + `armeabi-v7a`) on-demand toolchain downloader with SHA-256 verification, Zip-Slip safe extraction, and per-component install tracking (CLI, core, SDK libs, Xtensa/RISC-V GCC).
- `:core-compiler` — Offline `arduino-cli` runner with isolated directories, GCC diagnostic parsing, and flash image collection.
- `:app` — Jetpack Compose Material 3 dark IDE shell (`minSdk 26`, `targetSdk 28` for F-Droid / GitHub Releases).

## Building & Testing
```bash
# Run all pure-JVM core module unit tests (no Android SDK required)
./gradlew :core-project:test :core-usb-flasher:test :core-serial:test :core-toolchain:test :core-compiler:test

# Build debug APK (requires Android SDK 35)
./gradlew :app:assembleDebug
```

## Storage
The toolchain is much larger than the app. To keep it small, the SDK libraries are unpacked only for the
selected board's chip; tap **Install Toolchain** again after switching to another chip. **Storage** in the
menu shows what uses space, clears the build cache and removes chips no sketch uses.

## Toolchain releases
The app downloads prebuilt Android toolchains from a GitHub release and verifies each zip against `manifest.json`.

- The release tag is baked into the app as `BuildConfig.TOOLCHAIN_RELEASE_TAG`, set by `toolchainTag` in `gradle.properties` (or `-PtoolchainTag=...`). It is pinned on purpose: `releases/latest` breaks as soon as the newest release is an app release without a manifest.
- To publish toolchains: push a tag `toolchains-v*` (or run **Build EspCode Android Toolchains** manually with the same tag), then make sure `toolchainTag` matches it.
- `.github/workflows/build-toolchains.yml` builds arduino-cli and ctags with the NDK, cross-compiles the Xtensa and RISC-V GCC for both ABIs (crosstool-NG, patched by `toolchain-builder/patch-crosstool-ng.sh`), repackages the arduino-esp32 core plus its `esp32-arduino-libs` SDK tool, and only publishes when every component exists for every ABI.
- Tool folder names and versions are read from Espressif's package index so they match what the core's `platform.txt` expects.
- `platform.local.txt` is generated on the device by `BuildEngine`; it is not shipped in the zips.

## License
GPL-3.0-or-later, see `LICENSE`.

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

