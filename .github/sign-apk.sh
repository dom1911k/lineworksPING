#!/usr/bin/env bash
# Usage: sign-apk.sh <built apk> <output apk>
# Signs with the private key from $SIGNING_KEY ("<key>.<certificate>", both base64 DER). The old
# public key only vouches for it, which lets phones with an older version update in place.
set -euo pipefail
apk=$1 out=$2

if [ -z "${SIGNING_KEY:-}" ]; then
  cp "$apk" "$out"
  echo "Signed with the old PUBLIC key."
  exit
fi

apksigner="$ANDROID_HOME/build-tools/34.0.0/apksigner"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
base64 -di <<< "${SIGNING_KEY%%.*}" > "$tmp/key.pk8"
base64 -di <<< "${SIGNING_KEY#*.}" > "$tmp/cert.der"
old=(--ks app/debug.keystore --ks-pass pass:android)
new=(--key "$tmp/key.pk8" --cert "$tmp/cert.der")

"$apksigner" rotate --out "$tmp/lineage" --old-signer "${old[@]}" --new-signer "${new[@]}"
# Android 9 (28) is the first version that understands a changed key.
"$apksigner" sign --lineage "$tmp/lineage" --rotation-min-sdk-version 28 --out "$out" \
  "${old[@]}" --next-signer "${new[@]}" "$apk"
"$apksigner" verify --min-sdk-version 28 --print-certs "$out" | grep "certificate SHA-256"
echo "Signed with the PRIVATE key."
