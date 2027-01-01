#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Standalone input probe. Sign with a disposable key, never with app credentials.
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
platform="$sdk/platforms/android-36/android.jar"
tools="$sdk/build-tools/36.0.0"
output=../../../build/diagnostics/pen-buttons.apk
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/classes" "$work/dex" "$(dirname "$output")"
"$tools/aapt2" compile --dir res -o "$work/res.zip"
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml --java "$work" \
    -o "$work/base.apk" "$work/res.zip"
javac --release 17 -cp "$platform" -d "$work/classes" PenActivity.java "$work/com/reverie/penprobe/R.java"
"$tools/d8" --lib "$platform" --min-api 23 --output "$work/dex" "$work"/classes/com/reverie/penprobe/*.class
zip -qj "$work/base.apk" "$work/dex/classes.dex"
"$tools/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
export PROBE_PASS="probe-$RANDOM-$RANDOM-$RANDOM"
keytool -genkeypair -alias probe -keystore "$work/probe.p12" -storepass:env PROBE_PASS \
    -keyalg RSA -keysize 2048 -validity 365 -dname "CN=Pen Button Test"
"$tools/apksigner" sign --ks "$work/probe.p12" --ks-pass env:PROBE_PASS --v4-signing-enabled false \
    --out "$output" "$work/aligned.apk"
"$tools/apksigner" verify "$output"
echo "build/diagnostics/pen-buttons.apk"
