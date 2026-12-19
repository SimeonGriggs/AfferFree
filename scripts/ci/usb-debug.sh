#!/usr/bin/env bash
set -euo pipefail

# Copy only the debug APK exercised by device-tests.sh. Never use release signing secrets here.
version=$(sed -n 's/^afferfreeVersion=//p' gradle.properties | tr -d '\r')
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 1
src=app/build/outputs/apk/debug/app-debug.apk
tools="${ANDROID_HOME:?Missing ANDROID_HOME}/build-tools/36.0.0"
signer="$tools/apksigner"
[[ -x $signer ]] || signer="$signer.bat"
"$signer" verify "$src"
badging=$("$tools/aapt" dump badging "$src")
grep -Fq "versionName='$version-usb-debug'" <<<"$badging"
grep -Fq 'application-debuggable' <<<"$badging"
bash scripts/ci/verify-usb.sh "$src" debug

out=${USB_DEBUG_DIR:-build/usb-debug}
mkdir -p "$out"
apk="AfferFree-$version-usb-debug.apk"
cp "$src" "$out/$apk"
cp docs/BIKE_PLUS_USB.md "$out/"
(
    cd "$out"
    sha256sum "$apk" BIKE_PLUS_USB.md > SHA256SUMS.txt
    sha256sum -c SHA256SUMS.txt
)
