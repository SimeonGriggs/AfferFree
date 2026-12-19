#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
apk=${1:?Supply a service APK}
aapt="${ANDROID_HOME:?Missing ANDROID_HOME}/build-tools/36.0.0/aapt"
manifest=$("$aapt" dump xmltree "$apk" AndroidManifest.xml)

# Clients may call the legacy interfaces on AfferFree. The service must never
# look up the Affernet package or read platform settings to choose a transport.
if grep -Eq '"com\.onepeloton\.affernetservice"|\.AffernetService"' <<<"$manifest"; then
    echo 'Unexpected Affernet package or component in the manifest' >&2
    exit 1
fi
if ! grep -Fq '"org.afferfree.client.USB"' <<<"$manifest"; then
    echo 'Missing USB-only binding action' >&2
    exit 1
fi
if ! grep -Fq '"org.afferfree.client.EQUIPMENT"' <<<"$manifest" ||
   ! grep -Fq '"com.peloton.service.SensorData"' <<<"$manifest"; then
    echo 'Missing equipment binding action or SensorData package query' >&2
    exit 1
fi

# DEX strings have a length prefix, sometimes a printable byte. Allow just
# the six fully qualified Binder descriptors used by incoming clients.
unexpected=$(unzip -p "$apk" 'classes*.dex' | tr -cs '[:print:]' '\n' |
    awk 'tolower($0) ~ /affernet|peloton_platform|stocklink/ &&
         !/^.?com\.onepeloton\.affernetservice\.I(Bike|V1|Tread)(Interface|Callback)$/')
if [[ -n "$unexpected" ]]; then
    printf 'Unexpected Affernet reference in service code\n%s\n' "$unexpected" >&2
    exit 1
fi
echo 'USB-only and equipment bindings verified. No outgoing Affernet references.'

# The public release must never contain the debug log sink, even if its UI is closed.
actual=release
if unzip -p "$apk" 'classes*.dex' | grep -aF 'AfferFreeUsb' >/dev/null; then
    actual=debug
fi
expected=${2:-release}
if [[ $actual != "$expected" ]]; then
    echo "USB logging mismatch, expected $expected but found $actual" >&2
    exit 1
fi
echo "USB logging verified for $expected"
