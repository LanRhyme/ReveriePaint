#!/usr/bin/env bash
# 生成示例 .revplugin 扩展包与安全测试用恶意包
# 用法: ./scripts/make_plugin_samples.sh [输出目录]
#   合法示例包 → <输出目录>/samples/*.revplugin (默认 plugin-samples/dist)
#   恶意测试包 → <输出目录>/malicious/*.revplugin (仅本地安全回归用, 不提交)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$ROOT/plugin-samples/dist}"
mkdir -p "$OUT/samples" "$OUT/malicious"

python3 - "$ROOT" "$OUT" <<'PY'
import json, os, sys, zipfile, zlib

root, out = sys.argv[1], sys.argv[2]
samples = os.path.join(root, "plugin-samples")

# ---- 合法示例包 ----
for name in ("sample-tint-filter", "sample-palette", "sample-layer-macro", "sample-pixel-macro", "sample-wasm-invert", "sample-ui-studio"):
    src = os.path.join(samples, name)
    if not os.path.isdir(src):
        continue
    dst = os.path.join(out, "samples", name + ".revplugin")
    with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as z:
        for dirpath, _, files in os.walk(src):
            for f in sorted(files):
                full = os.path.join(dirpath, f)
                rel = os.path.relpath(full, src)
                z.write(full, rel)
    print("sample:", dst)

mal = os.path.join(out, "malicious")

def write_zip(path, entries):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in entries:
            z.writestr(name, data)
    print("malicious:", path)

valid_manifest = json.dumps({
    "schemaVersion": 1, "id": "org.evil.test", "name": "Evil", "version": "1.0.0",
    "minAppVersion": "1.0.0", "type": "script_js", "script": "main.js",
})

# Zip Slip: 路径穿越条目
write_zip(os.path.join(mal, "zipslip.revplugin"), [
    ("manifest.json", valid_manifest),
    ("main.js", "// evil"),
    ("../../evil.txt", "pwned"),
])

# 绝对路径条目
write_zip(os.path.join(mal, "abspath.revplugin"), [
    ("manifest.json", valid_manifest),
    ("main.js", "// evil"),
    ("/data/evil.txt", "pwned"),
])

# 压缩炸弹: 高压缩比大条目
bomb = b"\0" * (8 * 1024 * 1024)
write_zip(os.path.join(mal, "bomb.revplugin"), [
    ("manifest.json", valid_manifest),
    ("main.js", "// evil"),
    ("payload.bin", bomb),
])

# 损坏 manifest
write_zip(os.path.join(mal, "badmanifest.revplugin"), [
    ("manifest.json", "{ not json"),
])

# 未知权限 (fail-closed)
write_zip(os.path.join(mal, "badperm.revplugin"), [
    ("manifest.json", json.dumps({
        "schemaVersion": 1, "id": "org.evil.perm", "name": "Evil", "version": "1.0.0",
        "minAppVersion": "1.0.0", "type": "script_js", "script": "main.js",
        "permissions": ["arbitrary_code"],
    })),
    ("main.js", "// evil"),
])

# 缺少 manifest
write_zip(os.path.join(mal, "nomanifest.revplugin"), [
    ("main.js", "// no manifest"),
])

# 版本不兼容
write_zip(os.path.join(mal, "future.revplugin"), [
    ("manifest.json", json.dumps({
        "schemaVersion": 1, "id": "org.evil.future", "name": "Future", "version": "1.0.0",
        "minAppVersion": "99.0.0", "type": "script_js", "script": "main.js",
    })),
    ("main.js", "// future"),
])
PY

echo "done → $OUT"