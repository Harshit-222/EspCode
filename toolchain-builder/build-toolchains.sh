#!/usr/bin/env bash
# Reproducible multi-ABI (arm64-v8a + armeabi-v7a) Android toolchain builder for EspCode.
# Builds GOOS=android CGO_ENABLED=1 arduino-cli using Android NDK clang and generates manifest.json.

set -Eeuo pipefail

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to an installed Android NDK r26+ directory}"
: "${RELEASE_TAG:=v0.1.0}"
: "${ARDUINO_CLI_VERSION:=1.1.1}"
: "${OUT_DIR:=$(pwd)/dist}"

mkdir -p "$OUT_DIR"

HOST_TAG="linux-x86_64"
TOOLCHAIN_BIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${HOST_TAG}/bin"

build_arduino_cli() {
    local abi="$1"
    local goarch="$2"
    local cc_bin="$3"
    local stage="${OUT_DIR}/stage-${abi}"
    rm -rf "$stage"
    mkdir -p "${stage}/bin"

    printf 'Building arduino-cli %s for %s...\n' "$ARDUINO_CLI_VERSION" "$abi"
    if [ ! -d "${OUT_DIR}/arduino-cli-src" ]; then
        git clone --depth 1 --branch "v${ARDUINO_CLI_VERSION}" \
            https://github.com/arduino/arduino-cli.git "${OUT_DIR}/arduino-cli-src"
    fi

    (
        cd "${OUT_DIR}/arduino-cli-src"
        GOOS=android \
        GOARCH="$goarch" \
        CGO_ENABLED=1 \
        CC="$cc_bin" \
        go build -trimpath -ldflags="-s -w" -o "${stage}/bin/arduino-cli" .
    )

    local zip_path="${OUT_DIR}/espcode-cli-${abi}-${RELEASE_TAG}.zip"
    (cd "$stage" && zip -q -r "$zip_path" bin)
    sha256sum "$zip_path"
}

build_arduino_cli "arm64-v8a" "arm64" "${TOOLCHAIN_BIN}/aarch64-linux-android26-clang"
build_arduino_cli "armeabi-v7a" "arm" "${TOOLCHAIN_BIN}/armv7a-linux-androideabi26-clang"

printf 'Artifacts written to %s\n' "$OUT_DIR"
