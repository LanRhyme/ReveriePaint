#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Run after scripts/build_native.sh. No APK, online room or account is needed.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?Usage: test_infinite_collab_android.sh DEVICE_SERIAL}
device=(adb -s "$serial")
[[ "$("${device[@]}" shell getprop ro.product.cpu.abi | tr -d '\r')" == arm64-v8a ]]
work=$(mktemp -d)
remote=""
cleanup() {
    if [[ "$remote" =~ ^/data/local/tmp/rp-infinite-[A-Za-z0-9]+$ ]]; then
        "${device[@]}" shell "rm -rf '$remote'" || true
    fi
    rm -rf "$work"
}
trap cleanup EXIT

python3 - "$work" <<'PY'
import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys

base = Path.cwd()
work = Path(sys.argv[1]).resolve()
if os.getenv("RV_CXX_DIR"):
    directory = Path(os.environ["RV_CXX_DIR"]).resolve()
else:
    configs = list(base.glob("app/.cxx/Release/*/arm64-v8a/compile_commands.json"))
    if not configs:
        sys.exit("Build arm64-v8a first with scripts/build_native.sh")
    directory = max(configs, key=lambda p: p.stat().st_mtime).parent
cache = {}
for line in (directory / "CMakeCache.txt").read_text().splitlines():
    if "=" in line and not line.startswith(("#", "//")):
        name, value = line.split("=", 1)
        cache[name.split(":")[0]] = value
entry = next(e for e in json.loads((directory / "compile_commands.json").read_text())
             if e["file"].endswith("/ReverieCoreCollab.cpp"))
flags = shlex.split(entry["command"])
flags = flags[:flags.index("-o")]
obj = Path(cache["CMAKE_LIBRARY_OUTPUT_DIRECTORY"])
archive = Path(cache["KRITA_BIN_DIR"]) / "lib/libkritadefaultpaintops_static.a"
libs = base / "third_party/android-native-libs"
for name in ("infinite_canvas_android", "infinite_collab_android"):
    cmd = flags + ["-UNDEBUG", "-O1", "-rdynamic", "-I" + str(base / "app/src/main/cpp")]
    if name == "infinite_collab_android":
        # Expose socket internals only in this native harness.
        cmd += ["-fno-access-control", "-include", entry["file"]]
    cmd += [base / "tests/native" / (name + ".cpp"), "-o", work / name, "-L" + str(obj), "-L" + str(libs),
            "-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-lreverie_core", archive, "-lKF6I18n",
            "-lQt6Core_arm64-v8a", "-lQt6Gui_arm64-v8a", "-lkritaimage", "-lkritapigment", "-lkritaglobal",
            "-lkritaresources", "-lkritaflake", "-lkritalibpaintop", "-lkritalibbrush", "-ldl", "-llog", "-lc++_shared"]
    subprocess.run(cmd, cwd=entry["directory"], check=True)
for lib in libs.glob("*.so"):
    if lib.name not in ("libreverie_core.so", "libreverie_jni.so"):
        shutil.copyfile(lib, work / lib.name)
subprocess.run([cache["CMAKE_STRIP"], "--strip-unneeded", "-o", work / "libreverie_core.so",
                obj / "libreverie_core.so"], check=True)
PY

cp app/src/main/assets/paintoppresets/Basic_circle.kpp "$work/"
remote=$("${device[@]}" shell 'mktemp -d /data/local/tmp/rp-infinite-XXXXXXXX' | tr -d '\r')
[[ "$remote" =~ ^/data/local/tmp/rp-infinite-[A-Za-z0-9]+$ ]]
"${device[@]}" push "$work/." "$remote/"
"${device[@]}" shell "set -e
cd '$remote'
chmod 700 infinite_canvas_android infinite_collab_android
export HOME='$remote' TMPDIR='$remote' XDG_CACHE_HOME='$remote' XDG_CONFIG_HOME='$remote'
export LD_LIBRARY_PATH='$remote' LD_PRELOAD=libbz2.so
timeout 45 ./infinite_canvas_android
timeout 45 ./infinite_collab_android"
