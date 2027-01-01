# EspCode

Free and open-source (`SPDX-License-Identifier: GPL-3.0-or-later`) offline Android Arduino C++ IDE and USB OTG flasher for **ESP32, ESP32-S3, and ESP32-C5**.

## Architecture
- `:core-project` — Multi-file Arduino sketch CRUD, starter templates, and v1 board catalog (`ESP32`, `ESP32-S3`, `ESP32-C5`).
- `:core-usb-flasher` — Native Kotlin ESP ROM bootloader SLIP flasher (`SYNC`, `READ_REG` chip verification, mandatory `SPI_ATTACH`/`SPI_SET_PARAMS`, zlib `FLASH_DEFL_*`, `SPI_FLASH_MD5`, and USB-Serial-JTAG `0x303A:0x1001` re-enumeration reconnect) implementing `FirmwareUploader`.
- `:core-serial` — USB OTG Serial Monitor with 10,000-line ring buffer, line endings, board reset, and exclusive port-lease handoff.
- `:core-toolchain` — Multi-ABI (`arm64-v8a` + `armeabi-v7a`) on-demand toolchain downloader with SHA-256 verification and Zip-Slip safe extraction.
- `:core-compiler` — Offline `arduino-cli` runner with isolated directories, GCC diagnostic parsing, and flash image collection.
- `:app` — Jetpack Compose Material 3 dark IDE shell (`minSdk 26`, `targetSdk 28` for F-Droid / GitHub Releases).

## Building & Testing
```bash
# Run all pure-JVM core module unit tests (no Android SDK required)
./gradlew :core-project:test :core-usb-flasher:test :core-serial:test :core-toolchain:test :core-compiler:test

# Build debug APK (requires Android SDK 35)
./gradlew :app:assembleDebug
```
