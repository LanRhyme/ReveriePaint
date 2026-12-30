#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Build each portable ZIP on a fresh Linux x64 runner. Keep Gradle's host JDK separate.
set -euo pipefail
target="${1:?expected linux or windows}"
temp="$(mktemp -d)"
runtime="$temp/jre"
mkdir "$runtime"
args=()
temurin=https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2

download() {
    curl --fail --location --retry 4 --retry-all-errors --output "$3" "$1"
    echo "$2  $3" | sha256sum --check -
}

case "$target" in
    linux)
        download "$temurin/OpenJDK17U-jre_x64_linux_hotspot_17.0.21.1_2.tar.gz" \
            5a092a0bc21de4c3d855480edd7945be9cfe157b38cdb84dac280511893bb009 "$temp/jre.tar.gz"
        tar -xzf "$temp/jre.tar.gz" -C "$runtime" --strip-components=1
        ;;
    windows)
        download "$temurin/OpenJDK17U-jre_x64_windows_hotspot_17.0.21.1_2.zip" \
            739d8f2fd286dc2736d55cc8c9260980baefd275ad48cda242335bb0f08e0795 "$temp/jre.zip"
        unzip -q "$temp/jre.zip" -d "$runtime"
        runtime="$runtime/jdk-17.0.21.1+2-jre"
        download https://github.com/mstorsjo/llvm-mingw/releases/download/20261215/llvm-mingw-20261215-ucrt-ubuntu-22.04-x86_64.tar.xz \
            7f4e94c4c3a22644d55d161c15c3c0cb4aae2373a83af87e460bb8c0af7058be "$temp/llvm.tar.xz"
        mkdir "$temp/llvm"
        tar -xJf "$temp/llvm.tar.xz" -C "$temp/llvm" --strip-components=1
        args+=("-PmingwHome=$temp/llvm")
        ;;
    *) echo "Unsupported target $target" >&2; exit 2 ;;
esac

./gradlew --no-configuration-cache "${args[@]}" "-PdesktopRuntime=$runtime" :desktop:portableZip
bash scripts/check_desktop_native.sh --classes desktop/build/classes/kotlin/main "$target"
zip="desktop/build/distributions/ReveriePaint-$target-x64-portable.zip"
unzip -tq "$zip"
mkdir -p ci-artifacts
cp "$zip" "ci-artifacts/ReveriePaint-${GITHUB_REF_NAME}-$target-x64-portable.zip"
