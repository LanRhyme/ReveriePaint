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
VALID_WASM_LANGS = {"c", "rust", "zig"}
SKIP_ANY_DIRS = {"dist", "__MACOSX", "target", "zig-cache", "zig-out"}
SKIP_TOP_DIRS = {"rust", "zig", "build"}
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
MAX_NAME_LEN = 100
MAX_ITEM_DESC_LEN = 200
MAX_SHORTCUT_LEN = 64
PANEL_WIDTH_RANGE = (160, 420)
PANEL_HEIGHT_RANGE = (120, 480)
DIALOG_WIDTH_RANGE = (220, 460)
DIALOG_HEIGHT_RANGE = (140, 480)
HOME_WIDGET_HEIGHT_RANGE = (96, 480)
STROKE_KEYS = {"enabled", "onStart", "onMove", "onEnd", "intervalMs"}
STROKE_INTERVAL_RANGE = (1, 32)
PANEL_HOLD_ANCHORS = {"cursor", "center", "last"}
LISTENER_KEYS = {"event", "entry", "throttleMs"}
LISTENER_THROTTLE_RANGE = (50, 5000)
SUPPORTED_LISTENER_EVENTS = {
    "document.opened",
    "document.saved",
    "document.closed",
    "layers.changed",
    "layer.activeChanged",
    "selection.changed",
    "brush.changed",
    "brush.sizeChanged",
    "brush.opacityChanged",
    "brush.flowChanged",
    "color.changed",
    "tool.changed",
    "tool.options.changed",
    "guide.changed",
    "gamepad.axes.changed",
    "viewport.changed",
    "history.changed",
    "filter.committed",
    "stylus.changed",
    "stylus.button",
    "animation.frameChanged",
    "canvas.resized",
    "panel.opened",
    "panel.closed",
    "panel.collapsed",
    "panel.boundsChanged",
    "shortcut.down",
    "shortcut.up",
}


def check_opt_int_range(obj: dict, field: str, lo: int, hi: int, ctx: str, errors: list[str]) -> None:
    if field not in obj or obj[field] is None:
        return
    val = obj[field]
    if isinstance(val, bool) or not isinstance(val, int) or not (lo <= val <= hi):
        errors.append(f"{ctx}.{field} must be an integer in {lo}..{hi}, got {val!r}")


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
    if any(part.startswith(".") or part in SKIP_ANY_DIRS for part in parts):
        return True
    if parts and parts[0] in SKIP_TOP_DIRS:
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

    decl_specs = {
        "tools": (False, None, None),
        "panels": (True, PANEL_WIDTH_RANGE, PANEL_HEIGHT_RANGE),
        "dialogs": (True, DIALOG_WIDTH_RANGE, DIALOG_HEIGHT_RANGE),
        "homeWidgets": (True, None, HOME_WIDGET_HEIGHT_RANGE),
    }
    for decl, (allow_html, w_range, h_range) in decl_specs.items():
        arr = m.get(decl)
        if arr is None:
            continue
        if ptype != "script_js":
            errors.append(f"{decl} is only allowed for type 'script_js'")
            continue
        if not isinstance(arr, list) or len(arr) > 8:
            errors.append(f"{decl} must be an array with <= 8 items")
            continue
        seen_ids: set[str] = set()
        for idx, item in enumerate(arr):
            ctx = f"{decl}[{idx}]"
            if not isinstance(item, dict):
                errors.append(f"{ctx} must be an object")
                continue
            item_id = item.get("id")
            item_id_s = item_id.strip() if isinstance(item_id, str) else ""
            if not isinstance(item_id, str) or not PARAM_KEY_RE.match(item_id_s):
                errors.append(f"{ctx}.id must be ASCII identifier")
            elif item_id_s in seen_ids:
                errors.append(f"{ctx}.id '{item_id_s}' is duplicated in {decl}")
            else:
                seen_ids.add(item_id_s)

            item_name = item.get("name")
            if not isinstance(item_name, str) or not item_name.strip() or len(item_name.strip()) > MAX_NAME_LEN:
                errors.append(f"{ctx}.name must be 1..{MAX_NAME_LEN} characters")

            item_desc = item.get("description")
            if item_desc is not None:
                if not isinstance(item_desc, str) or len(item_desc.strip()) > MAX_ITEM_DESC_LEN:
                    errors.append(f"{ctx}.description must be a string <= {MAX_ITEM_DESC_LEN} characters")

            shortcut = item.get("shortcut")
            if shortcut is not None:
                if (
                    not isinstance(shortcut, str)
                    or not shortcut.strip()
                    or len(shortcut.strip()) > MAX_SHORTCUT_LEN
                    or any(not (0x20 <= ord(ch) <= 0x7E) for ch in shortcut)
                ):
                    errors.append(f"{ctx}.shortcut must be non-empty printable ASCII <= {MAX_SHORTCUT_LEN} chars")

            html_val = item.get("html")
            has_html = False
            if html_val is not None:
                if not allow_html:
                    errors.append(f"{ctx}.html is not allowed for {decl}")
                elif not isinstance(html_val, str):
                    errors.append(f"{ctx}.html must be a string path")
                else:
                    has_html = True
                    check_file_ref(root, html_val, f"{ctx}.html", MAX_ENTRY_BYTES, errors)

            raw_entry = item.get("entry")
            if raw_entry is not None and not isinstance(raw_entry, str):
                errors.append(f"{ctx}.entry must be a string")
            else:
                entry_s = raw_entry.strip() if isinstance(raw_entry, str) else ""
                if has_html:
                    if entry_s and not PARAM_KEY_RE.match(entry_s):
                        errors.append(f"{ctx}.entry must be ASCII identifier")
                else:
                    if not entry_s or not PARAM_KEY_RE.match(entry_s):
                        errors.append(f"{ctx}.entry is required (when html is absent) and must be ASCII identifier")

            if "stylus" in item and item["stylus"] is not None and not isinstance(item["stylus"], bool):
                errors.append(f"{ctx}.stylus must be a boolean")

            if decl == "tools":
                if "holdTemporary" in item and item["holdTemporary"] is not None and not isinstance(item["holdTemporary"], bool):
                    errors.append(f"{ctx}.holdTemporary must be a boolean")
                if item.get("width") is not None or item.get("height") is not None:
                    errors.append(f"{ctx}: width/height are not supported for tools")
                stroke = item.get("stroke")
                if stroke is not None:
                    if not isinstance(stroke, dict):
                        errors.append(f"{ctx}.stroke must be an object")
                    else:
                        unknown_s = set(stroke.keys()) - STROKE_KEYS
                        if unknown_s:
                            errors.append(f"{ctx}.stroke has unknown keys: {sorted(unknown_s)}")
                        enabled_v = stroke.get("enabled", False)
                        if not isinstance(enabled_v, bool):
                            errors.append(f"{ctx}.stroke.enabled must be a boolean")
                        elif enabled_v:
                            for cb in ("onStart", "onMove", "onEnd"):
                                cb_val = stroke.get(cb)
                                if not isinstance(cb_val, str) or not PARAM_KEY_RE.match(cb_val.strip()):
                                    errors.append(f"{ctx}.stroke.{cb} must be an ASCII identifier")
                            check_opt_int_range(
                                stroke, "intervalMs", STROKE_INTERVAL_RANGE[0], STROKE_INTERVAL_RANGE[1],
                                f"{ctx}.stroke", errors,
                            )
            else:
                if w_range is not None:
                    check_opt_int_range(item, "width", w_range[0], w_range[1], ctx, errors)
                if h_range is not None:
                    check_opt_int_range(item, "height", h_range[0], h_range[1], ctx, errors)
                if decl == "panels":
                    hold_mode = item.get("holdMode", False)
                    if "holdMode" in item and item["holdMode"] is not None and not isinstance(item["holdMode"], bool):
                        errors.append(f"{ctx}.holdMode must be a boolean")
                        hold_mode = False
                    hold_anchor = item.get("holdAnchor")
                    if hold_anchor is not None:
                        if not hold_mode:
                            errors.append(f"{ctx}.holdAnchor requires holdMode: true")
                        elif not isinstance(hold_anchor, str) or hold_anchor.strip().lower() not in PANEL_HOLD_ANCHORS:
                            errors.append(f"{ctx}.holdAnchor must be one of {sorted(PANEL_HOLD_ANCHORS)}")

            for sub_pf, limit in (("icon", MAX_ICON_BYTES), ("params", MAX_JSON_BYTES)):
                if item.get(sub_pf) is not None:
                    if not isinstance(item[sub_pf], str):
                        errors.append(f"{ctx}.{sub_pf} must be a string path")
                        continue
                    t = check_file_ref(root, item[sub_pf], f"{ctx}.{sub_pf}", limit, errors)
                    if sub_pf == "params" and t is not None:
                        validate_params_file(t, f"{ctx}.params", errors)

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

    settings = m.get("settings")
    if settings is not None:
        if not isinstance(settings, dict):
            errors.append("settings must be an object")
        else:
            unknown_keys = set(settings.keys()) - {"params", "entry", "html", "height"}
            if unknown_keys:
                errors.append(f"settings has unknown keys: {sorted(unknown_keys)}")
            sp = settings.get("params")
            se = settings.get("entry")
            sh = settings.get("html")
            if sp is None and se is None and sh is None:
                errors.append("settings must declare at least one of params, entry, or html")
            if sp is not None:
                t = check_file_ref(root, sp, "settings.params", MAX_JSON_BYTES, errors)
                if t is not None:
                    validate_params_file(t, "settings.params", errors)
            if sh is not None:
                if ptype != "script_js":
                    errors.append("settings.html requires type == 'script_js'")
                check_file_ref(root, sh, "settings.html", MAX_HTML_BYTES, errors)
            if se is not None:
                if ptype != "script_js":
                    errors.append("settings.entry requires type == 'script_js'")
                if not isinstance(se, str) or not KEY_RE.match(se.strip()):
                    errors.append("settings.entry must be an ASCII identifier")
            sh_val = settings.get("height")
            if sh_val is not None:
                if not is_int_in_range(sh_val, DIALOG_HEIGHT_RANGE):
                    errors.append(f"settings.height must be within {DIALOG_HEIGHT_RANGE[0]}..{DIALOG_HEIGHT_RANGE[1]}")

    actions = m.get("actions")
    if actions is not None:
        if not isinstance(actions, list) or len(actions) > 8:
            errors.append("actions must be an array of <= 8 items")
        else:
            for idx, act in enumerate(actions):
                if not isinstance(act, dict):
                    errors.append(f"actions[{idx}] must be an object")
                    continue
                mode = act.get("mode", "tap")
                if mode is not None and (not isinstance(mode, str) or mode.strip().lower() not in {"tap", "hold"}):
                    errors.append(f"actions[{idx}].mode must be 'tap' or 'hold'")
                on_rel = act.get("onRelease")
                if on_rel is not None:
                    if not isinstance(mode, str) or mode.strip().lower() != "hold":
                        errors.append(f"actions[{idx}].onRelease requires mode: 'hold'")
                    elif not isinstance(on_rel, str) or not PARAM_KEY_RE.match(on_rel.strip()):
                        errors.append(f"actions[{idx}].onRelease must be an ASCII identifier")
                if "stylus" in act and act["stylus"] is not None and not isinstance(act["stylus"], bool):
                    errors.append(f"actions[{idx}].stylus must be a boolean")

    listeners = m.get("listeners")
    if listeners is not None:
        if ptype != "script_js":
            errors.append("listeners is only allowed for type 'script_js'")
        elif "document_meta" not in perms:
            errors.append("listeners requires 'document_meta' permission")
        elif not isinstance(listeners, list) or len(listeners) > 16:
            errors.append("listeners must be an array of <= 16 objects")
        else:
            seen_l: set[tuple[str, str]] = set()
            for idx, item in enumerate(listeners):
                if not isinstance(item, dict):
                    errors.append(f"listeners[{idx}] must be an object")
                    continue
                unknown_l = set(item.keys()) - LISTENER_KEYS
                if unknown_l:
                    errors.append(f"listeners[{idx}] has unknown keys: {sorted(unknown_l)}")
                ev = item.get("event")
                en = item.get("entry")
                if not isinstance(ev, str) or ev.strip() not in SUPPORTED_LISTENER_EVENTS:
                    errors.append(f"listeners[{idx}].event '{ev}' is not supported")
                if not isinstance(en, str) or not PARAM_KEY_RE.match(en.strip()):
                    errors.append(f"listeners[{idx}].entry must be an ASCII identifier")
                check_opt_int_range(
                    item, "throttleMs", LISTENER_THROTTLE_RANGE[0], LISTENER_THROTTLE_RANGE[1],
                    f"listeners[{idx}]", errors,
                )
                if isinstance(ev, str) and isinstance(en, str):
                    pair = (ev.strip(), en.strip())
                    if pair in seen_l:
                        errors.append(f"listeners[{idx}] duplicate ({pair[0]}, {pair[1]})")
                    seen_l.add(pair)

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


def _sanitize_rust_crate_name(pid: str) -> str:
    crate = re.sub(r"[^a-z0-9_]+", "_", pid.lower()).strip("_")
    if not crate or crate[0].isdigit():
        crate = f"rv_{crate}" if crate else "reverie_wasm_plugin"
    return crate


def _scaffold_pixel_wasm(target: Path, pkg_dir: Path, pid: str, lang: str) -> None:
    (pkg_dir / "wasm").mkdir(exist_ok=True)
    if lang == "c":
        (pkg_dir / "wasm/main.c").write_text(
            "#include <stdint.h>\n\n"
            "int32_t process(int32_t w, int32_t h, int32_t paramsOffset, int32_t paramsLen) {\n"
            "  (void)paramsOffset;\n"
            "  (void)paramsLen;\n"
            "  if (w <= 0 || h <= 0) return 1;\n"
            "  volatile uint8_t *px = (volatile uint8_t *)0;\n"
            "  int32_t bytes = w * h * 4;\n"
            "  for (int32_t i = 0; i < bytes; i += 4) {\n"
            "    uint8_t a = px[i + 3];\n"
            "    uint8_t r = px[i + 0];\n"
            "    uint8_t g = px[i + 1];\n"
            "    uint8_t b = px[i + 2];\n"
            "    px[i + 0] = (r < a) ? (uint8_t)(a - r) : 0;\n"
            "    px[i + 1] = (g < a) ? (uint8_t)(a - g) : 0;\n"
            "    px[i + 2] = (b < a) ? (uint8_t)(a - b) : 0;\n"
            "  }\n"
            "  return 0;\n"
            "}\n",
            encoding="utf-8",
        )
    elif lang == "rust":
        crate_name = _sanitize_rust_crate_name(pid)
        rust_dir = target / "rust"
        (rust_dir / "src").mkdir(parents=True, exist_ok=True)
        (rust_dir / "Cargo.toml").write_text(
            "[package]\n"
            f'name = "{crate_name}"\n'
            'version = "0.1.0"\n'
            'edition = "2021"\n\n'
            "[lib]\n"
            'crate-type = ["cdylib"]\n\n'
            "[profile.release]\n"
            'opt-level = "s"\n'
            "lto = true\n"
            'panic = "abort"\n',
            encoding="utf-8",
        )
        (rust_dir / "src/lib.rs").write_text(
            "#![no_std]\n\n"
            "use core::panic::PanicInfo;\n"
            "use core::ptr::{read_volatile, write_volatile};\n\n"
            "#[panic_handler]\n"
            "fn panic(_info: &PanicInfo) -> ! {\n"
            "    loop {}\n"
            "}\n\n"
            '#[no_mangle]\n'
            'pub extern "C" fn process(w: i32, h: i32, _params_offset: i32, _params_len: i32) -> i32 {\n'
            "    if w <= 0 || h <= 0 {\n"
            "        return 1;\n"
            "    }\n"
            "    let bytes = match w.checked_mul(h).and_then(|px| px.checked_mul(4)) {\n"
            "        Some(b) => b as usize,\n"
            "        None => return 1,\n"
            "    };\n"
            "    let mut i = 0usize;\n"
            "    while i < bytes {\n"
            "        unsafe {\n"
            "            let a = read_volatile((i + 3) as *const u8);\n"
            "            let r = read_volatile(i as *const u8);\n"
            "            let g = read_volatile((i + 1) as *const u8);\n"
            "            let b = read_volatile((i + 2) as *const u8);\n"
            "            write_volatile(i as *mut u8, a.saturating_sub(r));\n"
            "            write_volatile((i + 1) as *mut u8, a.saturating_sub(g));\n"
            "            write_volatile((i + 2) as *mut u8, a.saturating_sub(b));\n"
            "        }\n"
            "        i += 4;\n"
            "    }\n"
            "    0\n"
            "}\n",
            encoding="utf-8",
        )
    elif lang == "zig":
        zig_dir = target / "zig"
        (zig_dir / "src").mkdir(parents=True, exist_ok=True)
        (zig_dir / "build.zig").write_text(
            'const std = @import("std");\n\n'
            "pub fn build(b: *std.Build) void {\n"
            "    const target = b.resolveTargetQuery(.{\n"
            "        .cpu_arch = .wasm32,\n"
            "        .os_tag = .freestanding,\n"
            "    });\n"
            "    const optimize = b.standardOptimizeOption(.{\n"
            "        .preferred_optimize_mode = .ReleaseFast,\n"
            "    });\n"
            "    const exe = b.addExecutable(.{\n"
            '        .name = "main",\n'
            '        .root_source_file = b.path("src/main.zig"),\n'
            "        .target = target,\n"
            "        .optimize = optimize,\n"
            "    });\n"
            "    exe.entry = .disabled;\n"
            "    exe.rdynamic = true;\n"
            "    b.installArtifact(exe);\n"
            "}\n",
            encoding="utf-8",
        )
        (zig_dir / "src/main.zig").write_text(
            'const std = @import("std");\n\n'
            "export fn process(w: i32, h: i32, params_offset: i32, params_len: i32) i32 {\n"
            "    _ = params_offset;\n"
            "    _ = params_len;\n"
            "    if (w <= 0 or h <= 0) return 1;\n"
            "    const total_pixels = std.math.mul(usize, @intCast(w), @intCast(h)) catch return 1;\n"
            "    const bytes = std.math.mul(usize, total_pixels, 4) catch return 1;\n"
            "    const px: [*]allowzero volatile u8 = @ptrFromInt(0);\n"
            "    var i: usize = 0;\n"
            "    while (i < bytes) : (i += 4) {\n"
            "        const a = px[i + 3];\n"
            "        const r = px[i + 0];\n"
            "        const g = px[i + 1];\n"
            "        const b = px[i + 2];\n"
            "        px[i + 0] = if (a > r) a - r else 0;\n"
            "        px[i + 1] = if (a > g) a - g else 0;\n"
            "        px[i + 2] = if (a > b) a - b else 0;\n"
            "    }\n"
            "    return 0;\n"
            "}\n",
            encoding="utf-8",
        )


def _build_pack_sh(ptype: str, pid: str, lang: str) -> str:
    header = (
        "#!/usr/bin/env bash\n"
        "set -euo pipefail\n"
        'cd "$(dirname "$0")"\n'
        'PACKER="vendor/reverie-paint/.agents/skills/reverie-plugin-dev/scripts/pack_plugin.py"\n'
        'if [ ! -f "$PACKER" ]; then\n'
        '  echo "Missing $PACKER, run: git submodule update --init --depth 1 vendor/reverie-paint" >&2\n'
        "  exit 1\n"
        "fi\n"
    )
    if ptype == "pixel_wasm" and lang == "c":
        build_step = (
            'if [ -f "plugin/wasm/main.c" ]; then\n'
            "  if command -v clang >/dev/null 2>&1; then\n"
            '    echo "Compiling plugin/wasm/main.c -> plugin/wasm/main.wasm"\n'
            "    if ! clang --target=wasm32 -O2 -nostdlib -Wl,--no-entry -Wl,--export=process -Wl,--export-memory \\\n"
            "      -o plugin/wasm/main.wasm plugin/wasm/main.c; then\n"
            '      if [ -f "plugin/wasm/main.wasm" ]; then\n'
            '        echo "Warning: clang wasm32 build failed, falling back to existing plugin/wasm/main.wasm" >&2\n'
            "      else\n"
            '        echo "Error: clang failed to compile plugin/wasm/main.c and no prebuilt plugin/wasm/main.wasm exists" >&2\n'
            "        exit 1\n"
            "      fi\n"
            "    fi\n"
            '  elif [ -f "plugin/wasm/main.wasm" ]; then\n'
            '    echo "clang not found, using prebuilt plugin/wasm/main.wasm"\n'
            "  else\n"
            '    echo "Error: clang not found and no prebuilt plugin/wasm/main.wasm exists" >&2\n'
            "    exit 1\n"
            "  fi\n"
            "fi\n"
        )
    elif ptype == "pixel_wasm" and lang == "rust":
        crate_name = _sanitize_rust_crate_name(pid)
        build_step = (
            'if [ -f "rust/Cargo.toml" ]; then\n'
            "  if command -v cargo >/dev/null 2>&1; then\n"
            '    echo "Building Rust crate for wasm32-unknown-unknown (--release)"\n'
            "    cargo build --manifest-path rust/Cargo.toml --target wasm32-unknown-unknown --release\n"
            "    mkdir -p plugin/wasm\n"
            f'    WASM_OUT="rust/target/wasm32-unknown-unknown/release/{crate_name}.wasm"\n'
            '    if [ ! -f "$WASM_OUT" ]; then\n'
            '      WASM_OUT="$(find rust/target/wasm32-unknown-unknown/release -maxdepth 1 -name \'*.wasm\' | head -n 1)"\n'
            "    fi\n"
            '    if [ -z "$WASM_OUT" ] || [ ! -f "$WASM_OUT" ]; then\n'
            '      echo "Error: compiled .wasm artifact not found in rust/target/wasm32-unknown-unknown/release" >&2\n'
            "      exit 1\n"
            "    fi\n"
            '    cp "$WASM_OUT" plugin/wasm/main.wasm\n'
            '  elif [ -f "plugin/wasm/main.wasm" ]; then\n'
            '    echo "cargo not found, using prebuilt plugin/wasm/main.wasm"\n'
            "  else\n"
            '    echo "Error: cargo not found and no prebuilt plugin/wasm/main.wasm exists" >&2\n'
            "    exit 1\n"
            "  fi\n"
            "fi\n"
        )
    elif ptype == "pixel_wasm" and lang == "zig":
        build_step = (
            'if [ -f "zig/src/main.zig" ]; then\n'
            "  if command -v zig >/dev/null 2>&1; then\n"
            '    echo "Building Zig module for wasm32-freestanding (-O ReleaseFast)"\n'
            "    mkdir -p plugin/wasm\n"
            "    zig build-exe zig/src/main.zig -target wasm32-freestanding -O ReleaseFast -fno-entry -rdynamic -femit-bin=plugin/wasm/main.wasm\n"
            '  elif [ -f "plugin/wasm/main.wasm" ]; then\n'
            '    echo "zig not found, using prebuilt plugin/wasm/main.wasm"\n'
            "  else\n"
            '    echo "Error: zig not found and no prebuilt plugin/wasm/main.wasm exists" >&2\n'
            "    exit 1\n"
            "  fi\n"
            "fi\n"
        )
    else:
        build_step = ""
    return header + build_step + 'python3 "$PACKER" --pack .\n'


def scaffold_plugin(target: Path, ptype: str, pid: str, name: str, layout: str = "project", lang: str = "c") -> None:
    if lang not in VALID_WASM_LANGS:
        raise ValueError(f"unsupported wasm lang '{lang}'")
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
        _scaffold_pixel_wasm(target, pkg_dir, pid, lang)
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

    gitignore_lines = ["dist/", "*.revplugin", ".DS_Store"]
    if ptype == "pixel_wasm" and lang == "rust":
        gitignore_lines.append("rust/target/")
    elif ptype == "pixel_wasm" and lang == "zig":
        gitignore_lines.extend([".zig-cache/", "zig-cache/", "zig-out/"])
    (target / ".gitignore").write_text("\n".join(gitignore_lines) + "\n", encoding="utf-8")

    if layout == "project":
        extra_note = ""
        if ptype == "pixel_wasm":
            req_tool = {"c": "`clang` (wasm32 target)", "rust": "`cargo` (`wasm32-unknown-unknown` target)", "zig": "`zig` (wasm32-freestanding)"}[lang]
            extra_note = f"\nWASM toolchain ({lang}): requires {req_tool}, or place prebuilt `plugin/wasm/main.wasm`\n"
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
            f"{extra_note}"
            "```bash\n"
            "./pack.sh\n"
            "```\n",
            encoding="utf-8",
        )
        pack_sh = target / "pack.sh"
        pack_sh.write_text(_build_pack_sh(ptype, pid, lang), encoding="utf-8")
        os.chmod(pack_sh, 0o755)


def main() -> int:
    parser = argparse.ArgumentParser(description="Scaffold, validate, and pack .revplugin packages")
    parser.add_argument("--init", type=Path, help="Create a starter plugin repository or directory")
    parser.add_argument("--layout", choices=["project", "raw"], default="project", help="Scaffold layout: project (plugin/ + pack.sh + README) or raw")
    parser.add_argument("--type", choices=sorted(VALID_TYPES), default="script_js")
    parser.add_argument("--lang", choices=sorted(VALID_WASM_LANGS), default="c", help="Language template for pixel_wasm (c, rust, zig; ignored for other types)")
    parser.add_argument("--id", default="org.example.sample")
    parser.add_argument("--name", default="Sample Plugin")
    parser.add_argument("--check", type=Path, help="Validate a plugin project or source directory")
    parser.add_argument("--pack", type=Path, help="Validate and pack a plugin project or source directory")
    parser.add_argument("--out", type=Path, help="Output .revplugin file path (used with --pack)")
    args = parser.parse_args()

    if args.init:
        scaffold_plugin(args.init, args.type, args.id, args.name, layout=args.layout, lang=args.lang)
        lang_suffix = f", lang={args.lang}" if args.type == "pixel_wasm" else ""
        print(f"Scaffolded {args.type} ({args.layout}{lang_suffix}) plugin at {args.init}")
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
