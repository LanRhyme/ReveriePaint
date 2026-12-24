#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Run after :app:assembleDebug. No installation or device density change needed.
set -euo pipefail
cd "$(dirname "$0")/.."
device=(adb -s "${1:?Usage: test_tile_density_android.sh DEVICE_SERIAL}")
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
platform="$sdk/platforms/android-36/android.jar"
apk=app/build/outputs/apk/debug/app-debug.apk
classes=app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes
work=$(mktemp -d)
remote=""
cleanup() {
    if [[ "$remote" =~ ^/data/local/tmp/rp-density-[A-Za-z0-9]+$ ]]; then
        "${device[@]}" shell "rm '$remote/app.apk' '$remote/test.jar'; rmdir '$remote'" || true
    fi
    rm -r -- "$work"
}
trap cleanup EXIT

javac --release 17 -cp "$platform:$classes" -d "$work" tests/android/DisplayTileDensityTest.java
"$sdk/build-tools/36.0.0/d8" --lib "$platform" --min-api 23 \
    --output "$work/test.jar" "$work/DisplayTileDensityTest.class"
remote=$("${device[@]}" shell 'mktemp -d /data/local/tmp/rp-density-XXXXXXXX' | tr -d '\r')
[[ "$remote" =~ ^/data/local/tmp/rp-density-[A-Za-z0-9]+$ ]]
"${device[@]}" push "$apk" "$remote/app.apk"
"${device[@]}" push "$work/test.jar" "$remote/test.jar"
"${device[@]}" shell "cd '$remote' && chmod 444 app.apk test.jar &&
    CLASSPATH='$remote/test.jar:$remote/app.apk' app_process / DisplayTileDensityTest"
