#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""ReveriePaint `.revplugin` scaffold, static validator, and ZIP packager."""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import zipfile
from pathlib import Path

VALID_TYPES = {"filter_shader", "script_js", "pixel_wasm", "resource_pack"}
VALID_PERMISSIONS = {
    "document_meta",
    "layer_read",
    "layer_write",
    "selection_read",
    "selection_write",
    "palette_read",
    "palette_write",
    "canvas_write",
    "export",
    "network",
    "collab_read",
    "brush_write",
    "stylus_write",
    "model_infer",
    "file_io",
    "workspace",
    "plugin_bus",
}
PLUGIN_ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{2,127}$")
SEMVER_RE = re.compile(r"^\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?$")
PARAM_KEY_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,63}$")
LOCALE_RE = re.compile(r"^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*$")
BUS_TOPIC_RE = re.compile(r"^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$")

MAX_ENTRIES = 512
MAX_ENTRY_BYTES = 32 * 1024 * 1024
MAX_TOTAL_BYTES = 64 * 1024 * 1024
MAX_JSON_BYTES = 64 * 1024
MAX_README_BYTES = 128 * 1024
MAX_ICON_BYTES = 1 * 1024 * 1024


def is_safe_rel_path(path: str) -> bool:
    if not path or len(path) > 256:
        return False
    if path.startswith("/") or path.startswith("\\") or path.startswith("~"):
        return False
    if len(path) >= 2 and path[0].isalpha() and path[1] == ":":
        return False
    if any(ch == "\\" or ord(ch) < 0x20 or ord(ch) == 0x7F for ch in path):
        return False
    for seg in path.split("/"):
        if not seg or seg in (".", "..") or seg.endswith(".") or seg.endswith(" "):
            return False
    return True


def check_file_ref(root: Path, rel: str, field: str, max_bytes: int | None, errors: list[str]) -> Path | None:
    if not is_safe_rel_path(rel):
        errors.append(f"{field}: unsafe relative path '{rel}'")
        return None
    target = (root / rel).resolve()
    root_resolved = root.resolve()
    try:
        target.relative_to(root_resolved)
    except ValueError:
        errors.append(f"{field}: path escapes package root '{rel}'")
        return None
    if not target.is_file():
        errors.append(f"{field}: missing file '{rel}'")
        return None
    if max_bytes is not None and target.stat().st_size > max_bytes:
        errors.append(f"{field}: '{rel}' exceeds max size {max_bytes} bytes")
    return target


def validate_params_file(path: Path, field: str, errors: list[str]) -> None:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        errors.append(f"{field}: invalid JSON ({exc})")
        return
    params = data.get("params")
    if not isinstance(params, list) or len(params) > 64:
        errors.append(f"{field}: 'params' must be an array with <= 64 entries")
        return
    seen_keys: set[str] = set()
    for idx, item in enumerate(params):
        if not isinstance(item, dict):
            errors.append(f"{field}.params[{idx}]: must be an object")
            continue
        key = item.get("key", "")
        if not isinstance(key, str) or not PARAM_KEY_RE.match(key) or key in seen_keys:
            errors.append(f"{field}.params[{idx}]: invalid or duplicate key '{key}'")
            continue
        seen_keys.add(key)
        ptype = item.get("type")
        if ptype not in {"float", "int", "toggle", "color", "select", "point2d"}:
            errors.append(f"{field}.params[{idx}] ({key}): unsupported type '{ptype}'")


def should_skip_rel(rel: str) -> bool:
    parts = Path(rel).parts
    if any(part.startswith(".") or part in {"dist", "__MACOSX"} for part in parts):
        return True
    if rel in {"pack.sh"} or rel.endswith(".revplugin"):
        return True
    return False


def resolve_plugin_source(target: Path) -> Path:
    """Resolve either a raw plugin directory (manifest.json at root) or a project repo root (plugin/manifest.json)."""
    if (target / "manifest.json").is_file():
        return target
    nested = target / "plugin"
    if (nested / "manifest.json").is_file():
        return nested
    return target


def validate_plugin_dir(root: Path) -> list[str]:
    errors: list[str] = []
    manifest_file = root / "manifest.json"
    if not manifest_file.is_file():
        return ["missing manifest.json at package root"]
    if manifest_file.stat().st_size > MAX_JSON_BYTES:
        return [f"manifest.json exceeds {MAX_JSON_BYTES} bytes"]
    try:
        m = json.loads(manifest_file.read_text(encoding="utf-8"))
    except Exception as exc:
        return [f"manifest.json invalid JSON: {exc}"]

    if m.get("schemaVersion", 1) != 1:
        errors.append("schemaVersion must be 1")
    api_ver = m.get("apiVersion", 1)
    if not isinstance(api_ver, int) or api_ver != 1:
        errors.append("apiVersion must be 1")

    pid = m.get("id", "")
    if not isinstance(pid, str) or not PLUGIN_ID_RE.match(pid) or pid.startswith(".") or pid.endswith(".") or ".." in pid:
        errors.append(f"invalid plugin id '{pid}'")

    name = m.get("name", "")
    if not isinstance(name, str) or not name.strip() or len(name.strip()) > 100:
        errors.append("name must be 1..100 characters")

    for vf in ("version", "minAppVersion"):
        val = m.get(vf, "")
        if not isinstance(val, str) or not SEMVER_RE.match(val):
            errors.append(f"{vf} must be semver (x.y.z[-pre]), got '{val}'")
    if m.get("maxAppVersion") is not None:
        val = m["maxAppVersion"]
        if not isinstance(val, str) or not SEMVER_RE.match(val):
            errors.append(f"maxAppVersion must be semver, got '{val}'")

    ptype = m.get("type")
    if ptype not in VALID_TYPES:
        errors.append(f"invalid type '{ptype}', expected one of {sorted(VALID_TYPES)}")

    perms = m.get("permissions", [])
    if not isinstance(perms, list):
        errors.append("permissions must be an array")
        perms = []
    for p in perms:
        if p not in VALID_PERMISSIONS:
            errors.append(f"unknown permission '{p}'")

    entry_fields = {
        "filter_shader": "shader",
        "script_js": "script",
        "pixel_wasm": "wasm",
    }
    if ptype in entry_fields:
        ef = entry_fields[ptype]
        if not m.get(ef):
            errors.append(f"type '{ptype}' requires '{ef}' field")
    elif ptype == "resource_pack":
        if not any(m.get(k) for k in ("palette", "gradient", "pattern", "brushes")):
            errors.append("resource_pack requires at least one of palette/gradient/pattern/brushes")

    for pf, limit in (
        ("shader", 256 * 1024),
        ("script", 256 * 1024),
        ("wasm", 16 * 1024 * 1024),
        ("params", MAX_JSON_BYTES),
        ("icon", MAX_ICON_BYTES),
        ("palette", MAX_JSON_BYTES),
        ("gradient", MAX_JSON_BYTES),
        ("pattern", MAX_JSON_BYTES),
        ("readme", MAX_README_BYTES),
    ):
        val = m.get(pf)
        if val is not None:
            if not isinstance(val, str):
                errors.append(f"{pf} must be a string path")
                continue
            target = check_file_ref(root, val, pf, limit, errors)
            if pf == "params" and target is not None:
                validate_params_file(target, "params", errors)

    brushes = m.get("brushes")
    if brushes is not None:
        if not isinstance(brushes, list) or len(brushes) > 32:
            errors.append("brushes must be an array of <= 32 paths")
        else:
            seen_b: set[str] = set()
            for idx, bpath in enumerate(brushes):
                if not isinstance(bpath, str) or bpath in seen_b:
                    errors.append(f"brushes[{idx}]: invalid or duplicate path")
                    continue
                seen_b.add(bpath)
                ext = Path(bpath).suffix.lower()
                if ext not in {".kpp", ".abr"}:
                    errors.append(f"brushes[{idx}]: only .kpp / .abr allowed")
                check_file_ref(root, bpath, f"brushes[{idx}]", MAX_ENTRY_BYTES, errors)

    for decl in ("tools", "panels", "dialogs"):
        arr = m.get(decl)
        if arr is None:
            continue
        if ptype != "script_js":
            errors.append(f"{decl} is only allowed for type 'script_js'")
            continue
        if not isinstance(arr, list) or len(arr) > 8:
            errors.append(f"{decl} must be an array with <= 8 items")
            continue
        for idx, item in enumerate(arr):
            if not isinstance(item, dict):
                errors.append(f"{decl}[{idx}] must be an object")
                continue
            if not PARAM_KEY_RE.match(str(item.get("id", ""))):
                errors.append(f"{decl}[{idx}].id must be ASCII identifier")
            for sub_pf, limit in (("icon", MAX_ICON_BYTES), ("params", MAX_JSON_BYTES), ("html", MAX_ENTRY_BYTES)):
                if item.get(sub_pf) is not None:
                    t = check_file_ref(root, str(item[sub_pf]), f"{decl}[{idx}].{sub_pf}", limit, errors)
                    if sub_pf == "params" and t is not None:
                        validate_params_file(t, f"{decl}[{idx}].params", errors)

    bus = m.get("bus")
    if bus is not None:
        if not isinstance(bus, dict):
            errors.append("bus must be an object")
        else:
            unknown_keys = set(bus.keys()) - {"publish", "subscribe"}
            if unknown_keys:
                errors.append(f"bus has unknown keys: {sorted(unknown_keys)}")
            if "plugin_bus" not in perms:
                errors.append("bus declared without 'plugin_bus' permission")
            for key in ("publish", "subscribe"):
                topics = bus.get(key, [])
                if not isinstance(topics, list) or len(topics) > 32:
                    errors.append(f"bus.{key} must be an array of <= 32 topics")
                else:
                    for t in topics:
                        if not isinstance(t, str) or len(t) > 64 or not BUS_TOPIC_RE.match(t):
                            errors.append(f"bus.{key}: invalid topic '{t}'")

    i18n = m.get("i18n")
    if i18n is not None:
        if not isinstance(i18n, dict) or len(i18n) > 16:
            errors.append("i18n must be an object with <= 16 locales")
        else:
            for loc, lpath in i18n.items():
                if not LOCALE_RE.match(str(loc)):
                    errors.append(f"i18n: invalid locale tag '{loc}'")
                check_file_ref(root, str(lpath), f"i18n[{loc}]", MAX_JSON_BYTES, errors)

    file_count = 0
    total_bytes = 0
    for p in root.rglob("*"):
        if p.is_symlink():
            errors.append(f"symlinks are forbidden in plugin packages: {p.relative_to(root)}")
        elif p.is_file():
            rel = p.relative_to(root).as_posix()
            if should_skip_rel(rel):
                continue
            file_count += 1
            sz = p.stat().st_size
            total_bytes += sz
            if sz > MAX_ENTRY_BYTES:
                errors.append(f"{rel} exceeds max entry size ({MAX_ENTRY_BYTES} bytes)")
    if file_count > MAX_ENTRIES:
        errors.append(f"total files {file_count} exceeds limit {MAX_ENTRIES}")
    if total_bytes > MAX_TOTAL_BYTES:
        errors.append(f"total size {total_bytes} exceeds limit {MAX_TOTAL_BYTES}")
    return errors


def pack_plugin_dir(root: Path, out_zip: Path) -> None:
    out_zip.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for p in sorted(root.rglob("*")):
            if not p.is_file() or p.is_symlink():
                continue
            rel = p.relative_to(root).as_posix()
            if should_skip_rel(rel):
                continue
            zf.write(p, rel)


def scaffold_plugin(target: Path, ptype: str, pid: str, name: str, layout: str = "project") -> None:
    target.mkdir(parents=True, exist_ok=True)
    pkg_dir = target / "plugin" if layout == "project" else target
    pkg_dir.mkdir(parents=True, exist_ok=True)
    manifest: dict[str, object] = {
        "schemaVersion": 1,
        "apiVersion": 1,
        "id": pid,
        "name": name,
        "version": "1.0.0",
        "minAppVersion": "1.12.0",
        "type": ptype,
        "author": "Author",
        "description": f"{name} plugin",
        "license": "GPL-3.0",
        "readme": "README.md",
    }
    if ptype == "script_js":
        manifest["permissions"] = ["document_meta", "layer_read"]
        manifest["script"] = "scripts/main.js"
        manifest["params"] = "params.json"
        (pkg_dir / "scripts").mkdir(exist_ok=True)
        (pkg_dir / "scripts/main.js").write_text(
            "function invoke(method, args) {\n"
            "  const res = JSON.parse(host.invoke(method, args || {}));\n"
            "  if (!res.ok) throw new Error(res.error || 'host error');\n"
            "  return res.value;\n"
            "}\n\n"
            "function main(params) {\n"
            "  const info = invoke('document.info');\n"
            "  host.log('doc:', info.width, 'x', info.height, 'strength:', params.strength);\n"
            "  return { width: info.width, height: info.height };\n"
            "}\n",
            encoding="utf-8",
        )
        (pkg_dir / "params.json").write_text(
            json.dumps({"params": [{"key": "strength", "type": "float", "label": "Strength", "default": 0.5, "min": 0.0, "max": 1.0, "step": 0.05}]}, indent=2) + "\n",
            encoding="utf-8",
        )
    elif ptype == "filter_shader":
        manifest["permissions"] = ["layer_read", "layer_write"]
        manifest["shader"] = "shaders/main.frag"
        manifest["params"] = "params.json"
        (pkg_dir / "shaders").mkdir(exist_ok=True)
        (pkg_dir / "shaders/main.frag").write_text(
            "precision mediump float;\n"
            "varying vec2 vTexCoord;\n"
            "uniform sampler2D uInput;\n"
            "uniform float ustrength;\n"
            "void main() {\n"
            "  vec4 src = texture2D(uInput, vTexCoord);\n"
            "  if (src.a <= 0.0001) { gl_FragColor = vec4(0.0); return; }\n"
            "  vec3 straight = src.rgb / src.a;\n"
            "  vec3 outRgb = mix(straight, 1.0 - straight, ustrength);\n"
            "  gl_FragColor = vec4(outRgb * src.a, src.a);\n"
            "}\n",
            encoding="utf-8",
        )
        (pkg_dir / "params.json").write_text(
            json.dumps({"params": [{"key": "strength", "type": "float", "label": "Strength", "default": 0.5, "min": 0.0, "max": 1.0, "step": 0.05}]}, indent=2) + "\n",
            encoding="utf-8",
        )
    elif ptype == "pixel_wasm":
        manifest["permissions"] = ["layer_read", "layer_write"]
        manifest["wasm"] = "wasm/main.wasm"
        (pkg_dir / "wasm").mkdir(exist_ok=True)
        (pkg_dir / "wasm/main.c").write_text(
            "#include <stdint.h>\n"
            "int32_t process(int32_t w, int32_t h, int32_t paramsOffset, int32_t paramsLen) {\n"
            "  volatile uint8_t *px = (volatile uint8_t *)0;\n"
            "  int32_t bytes = w * h * 4;\n"
            "  for (int32_t i = 0; i < bytes; i += 4) {\n"
            "    uint8_t a = px[i + 3];\n"
            "    px[i + 0] = a - px[i + 0];\n"
            "    px[i + 1] = a - px[i + 1];\n"
            "    px[i + 2] = a - px[i + 2];\n"
            "  }\n"
            "  return 0;\n"
            "}\n",
            encoding="utf-8",
        )
    elif ptype == "resource_pack":
        manifest["permissions"] = ["palette_write"]
        manifest["palette"] = "palettes/palette.json"
        (pkg_dir / "palettes").mkdir(exist_ok=True)
        (pkg_dir / "palettes/palette.json").write_text(
            json.dumps({"palettes": [{"name": name, "colors": ["#D8CFC4", "#8F9E9C", "#7C8F9E"]}]}, indent=2) + "\n",
            encoding="utf-8",
        )

    manifest["i18n"] = {"zh-CN": "i18n/zh-CN.json"}
    (pkg_dir / "i18n").mkdir(exist_ok=True)
    i18n_data: dict[str, object] = {"name": name, "description": f"{name} plugin"}
    if "params" in manifest:
        i18n_data["params"] = {"strength": "强度"}
    (pkg_dir / "i18n/zh-CN.json").write_text(json.dumps(i18n_data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (pkg_dir / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (pkg_dir / "README.md").write_text(f"# {name}\n\nPlugin starter for ReveriePaint\n", encoding="utf-8")

    if layout == "project":
        (target / ".gitignore").write_text("dist/\n*.revplugin\n.DS_Store\n", encoding="utf-8")
        (target / "README.md").write_text(
            f"# {name} ({pid})\n\n"
            "ReveriePaint standalone `.revplugin` repository\n\n"
            "## Setup Reference Submodule\n\n"
            "```bash\n"
            "git submodule update --init --depth 1 vendor/reverie-paint\n"
            "git -C vendor/reverie-paint sparse-checkout set --no-cone "
            ".agents/skills docs/plugin plugin-samples app/src/main/java/com/reverie/paint/model/plugin\n"
            "```\n\n"
            "## Build `.revplugin`\n\n"
            "```bash\n"
            "./pack.sh\n"
            "```\n",
            encoding="utf-8",
        )
        pack_sh = target / "pack.sh"
        pack_sh.write_text(
            "#!/usr/bin/env bash\n"
            "set -euo pipefail\n"
            "cd \"$(dirname \"$0\")\"\n"
            "PACKER=\"vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py\"\n"
            "if [ ! -f \"$PACKER\" ]; then\n"
            "  echo \"Missing $PACKER, run: git submodule update --init --depth 1 vendor/reverie-paint\" >&2\n"
            "  exit 1\n"
            "fi\n"
            "python3 \"$PACKER\" --pack .\n",
            encoding="utf-8",
        )
        os.chmod(pack_sh, 0o755)
    else:
        (target / ".gitignore").write_text("dist/\n*.revplugin\n.DS_Store\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Scaffold, validate, and pack .revplugin packages")
    parser.add_argument("--init", type=Path, help="Create a starter plugin repository or directory")
    parser.add_argument("--layout", choices=["project", "raw"], default="project", help="Scaffold layout: project (plugin/ + pack.sh + README) or raw")
    parser.add_argument("--type", choices=sorted(VALID_TYPES), default="script_js")
    parser.add_argument("--id", default="org.example.sample")
    parser.add_argument("--name", default="Sample Plugin")
    parser.add_argument("--check", type=Path, help="Validate a plugin project or source directory")
    parser.add_argument("--pack", type=Path, help="Validate and pack a plugin project or source directory")
    parser.add_argument("--out", type=Path, help="Output .revplugin file path (used with --pack)")
    args = parser.parse_args()

    if args.init:
        scaffold_plugin(args.init, args.type, args.id, args.name, layout=args.layout)
        print(f"Scaffolded {args.type} ({args.layout}) plugin at {args.init}")
        return 0

    raw_target = args.pack or args.check
    if not raw_target:
        parser.print_help()
        return 2

    target = resolve_plugin_source(raw_target)
    errors = validate_plugin_dir(target)
    if errors:
        print("Validation failed:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"Validation passed: {target}")
    if args.pack:
        if args.out is not None:
            out_path = args.out
        elif target != raw_target:
            pid = json.loads((target / "manifest.json").read_text(encoding="utf-8"))["id"]
            out_path = raw_target / "dist" / f"{pid}.revplugin"
        else:
            out_path = target.with_suffix(".revplugin")
        pack_plugin_dir(target, out_path)
        print(f"Packed: {out_path} ({out_path.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
