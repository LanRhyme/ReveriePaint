#!/usr/bin/env python3
"""
同步 Krita 官方笔刷译名表到 assets/i18n/brush_names/<locale>.json。

译名来源是 Krita 官方语言包 `po/<locale>/krita.po`。脚本只保留「本应用内置笔刷」
（`app/src/main/assets/paintoppresets/*.kpp` 的文件名）能对上的条目，不会把整份
krita.po 塞进 APK。

用法:
  # 从本机 Krita 源码树生成简体中文译名（默认）
  python3 scripts/sync_brush_names.py \
      --po ~/Projects/krita-source/po/zh_CN/krita.po

  # 指定输出与语言标签
  python3 scripts/sync_brush_names.py \
      --po ~/Projects/krita-source/po/ja/krita.po \
      --locale ja \
      --out app/src/main/assets/i18n/brush_names/ja.json

  # 只检查现有 JSON 是否与 po 一致（CI 可用；不一致退出码 1）
  python3 scripts/sync_brush_names.py --po ... --check

说明:
  - 已有 JSON 里的条目会保留/更新：po 中缺失的旧条目不会被删除（便于手工补译）。
  - 运行期加载逻辑见 ui/painting/brush/BrushPresetTranslations.kt；
    JSON schema: {"locale":"zh-rCN","names":{"<英文预设名>":"<译名>"}}。
  - 用户导入的自定义笔刷不在此表中，运行期自然保留原名。
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_PRESETS_DIR = REPO_ROOT / "app/src/main/assets/paintoppresets"
ASSET_DIR = REPO_ROOT / "app/src/main/assets/i18n/brush_names"

# PO 文件里的语言目录名 -> Android 资源限定符
LOCALE_BY_PO = {
    "zh_CN": "zh-rCN",
    "zh_TW": "zh-rTW",
    "ja": "ja",
    "en_GB": "en",
    "ca": "cat",
}


def parse_po(path: Path) -> dict[str, str]:
    """极简 PO 解析：只取 msgid → msgstr（忽略 msgctxt/复数/注释）。"""
    entries: dict[str, str] = {}
    msgid: list[str] | None = None
    msgstr: list[str] | None = None
    field: list[str] | None = None

    def flush() -> None:
        nonlocal msgid, msgstr
        if msgid is not None and msgstr is not None:
            key = "".join(msgid)
            value = "".join(msgstr).strip()
            if key and value and key not in entries:
                entries[key] = value
        msgid = msgstr = None

    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line:
            flush()
            field = None
            continue
        if line.startswith("#"):
            continue
        m = re.match(r'^(msgid|msgstr|msgctxt)\s+"(.*)"$', line)
        if m:
            name, text = m.group(1), m.group(2)
            if name == "msgctxt":
                field = None
                continue
            if name == "msgid":
                flush()
                msgid = [text]
                msgstr = None
                field = msgid
            else:
                msgstr = [text]
                field = msgstr
            continue
        m = re.match(r'^"(.*)"$', line)
        if m and field is not None:
            field.append(m.group(1))
    flush()
    return entries


def preset_stems(presets_dir: Path) -> list[str]:
    if not presets_dir.is_dir():
        raise SystemExit(f"presets dir not found: {presets_dir}")
    stems = sorted(p.stem for p in presets_dir.glob("*.kpp"))
    if not stems:
        raise SystemExit(f"no .kpp presets under {presets_dir}")
    return stems


def lookup(translations: dict[str, str], stem: str) -> str | None:
    """预设文件名 → po msgid：原名、下划线换空格、大小写不敏感。"""
    candidates = [stem, stem.replace("_", " "), stem.replace("_", " ").replace(")", ") ").replace("  ", " ")]
    for c in candidates:
        if c in translations:
            return translations[c]
    lower = {k.lower(): v for k, v in translations.items()}
    for c in candidates:
        hit = lower.get(c.lower())
        if hit:
            return hit
    return None


def load_existing(out: Path) -> dict[str, str]:
    if not out.is_file():
        return {}
    try:
        data = json.loads(out.read_text(encoding="utf-8"))
        names = data.get("names", {})
        return {k: v for k, v in names.items() if isinstance(v, str) and v.strip()}
    except (json.JSONDecodeError, OSError) as e:
        raise SystemExit(f"cannot read existing {out}: {e}")


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--po", default=str(Path.home() / "Projects/krita-source/po/zh_CN/krita.po"),
                    help="Krita .po file (default: ~/Projects/krita-source/po/zh_CN/krita.po)")
    ap.add_argument("--locale", default=None,
                    help="output locale tag (default: inferred from po parent dir, else zh-rCN)")
    ap.add_argument("--presets-dir", default=str(DEFAULT_PRESETS_DIR))
    ap.add_argument("--out", default=None)
    ap.add_argument("--check", action="store_true", help="only verify existing JSON, do not write")
    args = ap.parse_args()

    po_path = Path(args.po).expanduser()
    if not po_path.is_file():
        raise SystemExit(f"po file not found: {po_path}")

    locale = args.locale or LOCALE_BY_PO.get(po_path.parent.name)
    if not locale:
        raise SystemExit(
            f"cannot infer locale from {po_path.parent.name}; pass --locale (known: {', '.join(LOCALE_BY_PO)})"
        )
    out = Path(args.out) if args.out else ASSET_DIR / f"{locale}.json"

    translations = parse_po(po_path)
    stems = preset_stems(Path(args.presets_dir))
    matched = {stem: tr for stem in stems if (tr := lookup(translations, stem))}

    existing = load_existing(out)
    merged = dict(existing)
    merged.update(matched)
    merged = dict(sorted(merged.items(), key=lambda kv: kv[0].lower()))

    missing = [s for s in stems if s not in matched]
    print(f"po entries: {len(translations)}", file=sys.stderr)
    print(f"built-in presets: {len(stems)}", file=sys.stderr)
    print(f"matched: {len(matched)}, reused existing: {len(existing)}, total in {out.name}: {len(merged)}", file=sys.stderr)
    if missing:
        preview = ", ".join(missing[:8]) + (" ..." if len(missing) > 8 else "")
        print(f"untranslated ({len(missing)}): {preview}", file=sys.stderr)

    if args.check:
        if merged != existing:
            print("brush name translations are out of date; rerun without --check", file=sys.stderr)
            return 1
        print("brush name translations are up to date", file=sys.stderr)
        return 0

    out.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps({"locale": locale, "names": merged}, ensure_ascii=False, indent=1, sort_keys=True)
    out.write_text(payload + "\n", encoding="utf-8")
    try:
        shown = out.relative_to(REPO_ROOT)
    except ValueError:
        shown = out
    print(f"wrote {shown}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
