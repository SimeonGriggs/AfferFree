#!/usr/bin/env bash
set -euo pipefail

# Assemble only the distributable files, never local captures, test packages or reference APKs.
version=$(sed -n 's/^afferfreeVersion=//p' gradle.properties | tr -d '\r')
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Invalid project version" >&2; exit 1; }
base="AfferFree-$version"
out=${OUT_DIR:-build/release}
mkdir -p "$out"
if [[ -n $(ls -A "$out") ]]; then
    echo 'build/release must be empty before packaging' >&2
    exit 1
fi
tmp=$(mktemp -d)
trap 'rm -f "$tmp/signing.p12"; rmdir "$tmp"' EXIT
umask 077
signer="${ANDROID_HOME:?Missing ANDROID_HOME}/build-tools/36.0.0/apksigner"
[[ -x $signer ]] || signer="$signer.bat"
apk="$base.apk"
if [[ -n ${AFFERFREE_KEYSTORE_BASE64:-} ]]; then
    : "${AFFERFREE_KEY_ALIAS:?Missing signing alias}"
    : "${AFFERFREE_STORE_PASSWORD:?Missing keystore password}"
    export AFFERFREE_KEY_PASSWORD="${AFFERFREE_KEY_PASSWORD:-$AFFERFREE_STORE_PASSWORD}"
    printf '%s' "$AFFERFREE_KEYSTORE_BASE64" | base64 -d > "$tmp/signing.p12"
elif [[ -n ${AFFERFREE_KEY_ALIAS:-}${AFFERFREE_STORE_PASSWORD:-}${AFFERFREE_KEY_PASSWORD:-} ]]; then
    echo 'Incomplete signing configuration' >&2
    exit 1
else
    # A single-use test certificate never grants access to the project signing key.
    apk="$base-test-key.apk"
    AFFERFREE_STORE_PASSWORD=$(openssl rand -hex 32)
    export AFFERFREE_STORE_PASSWORD
    export AFFERFREE_KEY_PASSWORD="$AFFERFREE_STORE_PASSWORD"
    AFFERFREE_KEY_ALIAS=preview
    keytool -genkeypair -alias preview -keystore "$tmp/signing.p12" -storetype PKCS12 \
        -storepass:env AFFERFREE_STORE_PASSWORD -keyalg RSA -keysize 3072 -validity 3650 \
        -dname "CN=AfferFree test build" -noprompt
fi
"$signer" sign --ks "$tmp/signing.p12" --ks-key-alias "$AFFERFREE_KEY_ALIAS" \
    --ks-pass env:AFFERFREE_STORE_PASSWORD --key-pass env:AFFERFREE_KEY_PASSWORD \
    --v4-signing-enabled false --out "$out/$apk" app/build/outputs/apk/release/app-release-unsigned.apk
"$signer" verify --verbose --print-certs "$out/$apk"
bash scripts/ci/verify-usb.sh "$out/$apk"
cp client/build/outputs/aar/client-release.aar "$out/$base-client.aar"
cp cli/build/distributions/afferfree.zip "$out/$base-cli.zip"
cp build/distributions/AfferFree-source.zip "$out/$base-source.zip"
for file in "$out"/*.zip "$out"/*.aar; do
    unzip -tq "$file"
    entries=$(unzip -Z1 "$file")
    if grep -Eiq '(^|/)(apks|captures|local\.properties)(/|$)|\.(apk|p12|jks|keystore)$' <<<"$entries"; then
        echo "Unexpected private file in $file" >&2
        exit 1
    fi
done
(
    cd "$out"
    sha256sum ./*.apk ./*.aar ./*.zip > SHA256SUMS.txt
    sha256sum -c SHA256SUMS.txt
)
