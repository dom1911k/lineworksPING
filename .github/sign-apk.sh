#!/usr/bin/env bash
# Usage: sign-apk.sh <built apk> <output apk>
# Signs with the private key from $SIGNING_KEY ("<key>.<certificate>", both base64 DER).
# Phones only accept updates signed with this same key, so stop if it is missing.
set -euo pipefail
apk=$1 out=$2
: "${SIGNING_KEY:?The SIGNING_KEY repository secret is missing}"

apksigner="$ANDROID_HOME/build-tools/34.0.0/apksigner"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
base64 -di <<< "${SIGNING_KEY%%.*}" > "$tmp/key.pk8"
base64 -di <<< "${SIGNING_KEY#*.}" > "$tmp/cert.der"

"$apksigner" sign --key "$tmp/key.pk8" --cert "$tmp/cert.der" --out "$out" "$apk"
"$apksigner" verify --print-certs "$out" | grep "certificate SHA-256"
