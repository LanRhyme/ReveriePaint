#!/usr/bin/env python3
"""
ReveriePaint i18n guardrail.

1) 非 ui/ 的 Kotlin 源码字符串字面量禁止出现 CJK（显式白名单见
   scripts/i18n_cjk_whitelist.txt）。
2) values/strings.xml 与 values-zh-rCN/strings.xml 的 key 集合与格式占位符必须一致。
3) 新增持久化 key 必须 snake_case（基于 git diff；CI 通过 I18N_BASE_REF 提供基线）。

由 scripts/check_i18n.sh 调用；也可单独运行:
  python3 scripts/i18n_check.py --cjk
  python3 scripts/i18n_check.py --strings
  python3 scripts/i18n_check.py --keys --base-ref origin/main
"""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import dataclass
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
JAVA_ROOT = REPO_ROOT / "app/src/main/java/com/reverie/paint"
UI_DIR = "ui/"
COMPOSE_RESOURCES = REPO_ROOT / "studio-ui/src/commonMain/composeResources"
SHARED_SOURCES = [
    REPO_ROOT / module / "src" / source / "kotlin"
    for module in ("workspace-core", "document-core")
    for source in ("commonMain", "jvmSharedMain")
] + [REPO_ROOT / "studio-ui/src/commonMain/kotlin", REPO_ROOT / "desktop/src/main/kotlin"]
WHITELIST = REPO_ROOT / "scripts/i18n_cjk_whitelist.txt"
STRINGS_EN = REPO_ROOT / "app/src/main/res/values/strings.xml"
STRINGS_ZH = REPO_ROOT / "app/src/main/res/values-zh-rCN/strings.xml"

CJK_RE = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")
LOG_CALL_RE = re.compile(
    r"\b(?:Log\.[deiwv]|android\.util\.Log\.[deiwv]|BrushDiagnostics\.log|println|printStackTrace|PerfTrace\.)"
)
NON_UI_TEXT_OK_RE = re.compile(r"@Deprecated\s*\(")

PLACEHOLDER_RE = re.compile(r"%(?:(\d+)\$)?([-+#0,(]*)(\d+)?(?:\.(\d+))?([sdfoxXeEgGcba%])")
PERSISTED_WRITE_RE = re.compile(
    r"\b(?:putString|putInt|putLong|putBoolean|putFloat|putStringSet)\(\s*\"([^\"]+)\""
)
DESKTOP_PROPERTY_RE = re.compile(r'\bsetProperty\(\s*"([^"$]+)"')
PERSISTED_CONST_RE = re.compile(r"\bconst\s+val\s+(\w*KEY\w*)\s*(?::\s*String)?\s*=\s*\"([^\"]+)\"")
KEY_RE = re.compile(r"^[a-z][a-z0-9_]*$")


@dataclass
class Finding:
    file: str
    line: int
    detail: str


# --------------------------------------------------------------------------- lexer


def kotlin_string_literals(src: str):
    """Yield (line, literal, line_text) for string literals outside comments."""
    i, n = 0, len(src)
    line = 1
    lines = src.split("\n")
    state = "code"
    start_line = 1
    buf: list[str] = []
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "\n":
            if state == "line_comment":
                state = "code"
            line += 1
            i += 1
            continue
        if state == "code":
            if c == "/" and nxt == "/":
                state = "line_comment"
                i += 2
                continue
            if c == "/" and nxt == "*":
                state = "block_comment"
                i += 2
                continue
            if c == '"':
                if src.startswith('"""', i):
                    state = "triple"
                    start_line = line
                    buf = []
                    i += 3
                    continue
                state = "string"
                start_line = line
                buf = []
                i += 1
                continue
            if c == "'":
                state = "char"
                i += 1
                continue
            i += 1
            continue
        if state == "line_comment":
            i += 1
            continue
        if state == "block_comment":
            if c == "*" and nxt == "/":
                state = "code"
                i += 2
                continue
            i += 1
            continue
        if state == "triple":
            if c == '"':
                run = 0
                while i + run < n and src[i + run] == '"':
                    run += 1
                if run >= 3:
                    # Kotlin 原文串：最后三个引号才是结束符，前面多出来的引号是内容
                    buf.append('"' * (run - 3))
                    text = "".join(buf)
                    if CJK_RE.search(text):
                        yield start_line, text, lines[start_line - 1] if start_line - 1 < len(lines) else ""
                    state = "code"
                    i += run
                    continue
            buf.append(c)
            i += 1
            continue
        if state == "string":
            if c == "\\":
                buf.append(nxt)
                i += 2
                continue
            if c == '"':
                text = "".join(buf)
                if CJK_RE.search(text):
                    yield start_line, text, lines[start_line - 1] if start_line - 1 < len(lines) else ""
                state = "code"
                i += 1
                continue
            buf.append(c)
            i += 1
            continue
        if state == "char":
            if c == "\\":
                i += 2
                continue
            if c == "'":
                state = "code"
            i += 1
            continue
        i += 1


# --------------------------------------------------------------------------- checks


def load_whitelist() -> dict[str, str]:
    out: dict[str, str] = {}
    if not WHITELIST.is_file():
        return out
    for raw in WHITELIST.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        path, _, reason = line.partition("|")
        path = path.strip()
        if path:
            out[path] = reason.strip() or "whitelisted"
    return out


def check_cjk() -> list[Finding]:
    whitelist = load_whitelist()
    findings: list[Finding] = []
    for path in sorted(p for root in [JAVA_ROOT, *SHARED_SOURCES] for p in root.rglob("*.kt")):
        android = path.is_relative_to(JAVA_ROOT)
        rel = path.relative_to(JAVA_ROOT if android else REPO_ROOT).as_posix()
        if android and rel.startswith(UI_DIR):
            continue
        if rel in whitelist:
            continue
        src = path.read_text(encoding="utf-8")
        for line, _literal, line_text in kotlin_string_literals(src):
            if LOG_CALL_RE.search(line_text) or NON_UI_TEXT_OK_RE.search(line_text):
                continue
            findings.append(Finding(rel, line, line_text.strip()[:120]))
    return findings


def placeholders(text: str) -> list[str]:
    out: list[str] = []
    for m in PLACEHOLDER_RE.finditer(text):
        conv = m.group(5)
        if conv == "%":
            continue
        # 归一化：位置参数 + 标志 + 宽度 + 精度 + 类型
        out.append(f"{m.group(1) or ''}${m.group(2) or ''}{m.group(3) or ''}.{m.group(4) or ''}{conv}")
    return out


def load_strings(path: Path) -> tuple[dict[str, str], list[str]]:
    root = ET.parse(path).getroot()
    values: dict[str, str] = {}
    dupes: list[str] = []
    for el in root.findall("string"):
        key = el.get("name", "")
        if key in values:
            dupes.append(key)
        values[key] = "".join(el.itertext())
    for el in root.findall("plurals"):
        key = el.get("name", "")
        if key in values:
            dupes.append(key)
            continue
        items = {it.get("quantity"): "".join(it.itertext()) for it in el.findall("item")}
        if "other" not in items:
            dupes.append(key)
            continue
        values[key] = items["other"]
    return values, dupes


def load_nontranslatable(path: Path) -> set[str]:
    root = ET.parse(path).getroot()
    return {el.get("name", "") for el in root.findall("string") if el.get("translatable") == "false"}


def check_strings() -> list[Finding]:
    findings: list[Finding] = []
    findings.extend(check_string_set(STRINGS_EN, STRINGS_ZH))
    findings.extend(check_string_set(COMPOSE_RESOURCES / "values", COMPOSE_RESOURCES / "values-zh-rCN"))
    return findings


def check_string_set(english: Path, chinese: Path) -> list[Finding]:
    """Check Android's strings.xml or an entire Compose Multiplatform resource directory."""
    findings: list[Finding] = []

    def read(location: Path) -> tuple[dict[str, str], set[str]]:
        merged: dict[str, str] = {}
        fixed: set[str] = set()
        files = [location] if location.is_file() else sorted(location.glob("*.xml"))
        if not files:
            findings.append(Finding(str(location.relative_to(REPO_ROOT)), 0, "missing XML resources"))
        for path in files:
            values, duplicates = load_strings(path)
            for key in duplicates + sorted(values.keys() & merged.keys()):
                findings.append(Finding(str(path.relative_to(REPO_ROOT)), 0, f"duplicate string key: {key}"))
            merged.update(values)
            fixed.update(load_nontranslatable(path))
        return merged, fixed

    en, nontrans = read(english)
    zh, _ = read(chinese)
    translatable_en = set(en) - nontrans
    for key in sorted(translatable_en - set(zh)):
        findings.append(Finding(str(chinese.relative_to(REPO_ROOT)), 0, f"missing zh-rCN key: {key}"))
    for key in sorted(set(zh) - translatable_en):
        findings.append(Finding(str(english.relative_to(REPO_ROOT)), 0, f"extra zh-rCN key: {key}"))
    for key in sorted(translatable_en & set(zh)):
        a, b = sorted(placeholders(en[key])), sorted(placeholders(zh[key]))
        if a != b:
            findings.append(
                Finding(
                    str(chinese.relative_to(REPO_ROOT)),
                    0,
                    f"placeholder mismatch for '{key}': en={a} zh={b}",
                )
            )
    return findings


def resolve_base(explicit: str | None) -> str | None:
    candidates = [explicit, os.environ.get("I18N_BASE_REF"), "origin/main", "main"]
    for cand in candidates:
        if not cand:
            continue
        if subprocess.run(
            ["git", "-C", str(REPO_ROOT), "rev-parse", "--verify", "--quiet", cand],
            capture_output=True,
            text=True,
        ).returncode == 0:
            return cand
    return None


def check_persisted_keys(explicit_base: str | None) -> tuple[list[Finding], bool]:
    base = resolve_base(explicit_base)
    if not base:
        return [], False
    diff = subprocess.run(
        [
            "git", "-C", str(REPO_ROOT), "diff", "--no-color", "--unified=0", base,
            "--", "app/src/main/java", "desktop/src/main/kotlin",
        ],
        capture_output=True,
        text=True,
    )
    if diff.returncode != 0:
        return [Finding("git", 0, diff.stderr.strip())], True

    return persisted_key_findings(diff.stdout), True


def persisted_key_findings(diff: str) -> list[Finding]:
    """Compare keys, not their surrounding expressions. Count repeated uses per file."""
    changes: Counter[tuple[str, str, bool]] = Counter()
    current = ""
    for raw in diff.splitlines():
        if raw.startswith("diff --git "):
            current = ""
            continue
        if raw.startswith("+++ "):
            current = raw[4:].removeprefix("b/")
            continue
        if not current.endswith(".kt") or not raw.startswith(("+", "-")):
            continue
        delta = 1 if raw.startswith("+") else -1
        line = raw[1:]
        for key in PERSISTED_WRITE_RE.findall(line):
            changes[current, key, False] += delta
        if current.endswith("/DesktopPreferences.kt"):
            for key in DESKTOP_PROPERTY_RE.findall(line):
                changes[current, key, False] += delta
        for name, key in PERSISTED_CONST_RE.findall(line):
            changes[current, key, name.endswith("_PREFIX")] += delta

    findings: list[Finding] = []
    for (file, key, is_prefix), count in changes.items():
        if count <= 0:
            continue
        normalized = key.removesuffix("_") if is_prefix else key
        if not KEY_RE.fullmatch(normalized) or normalized.endswith("_") or "__" in key or len(key) > 64:
            findings.append(Finding(file, 0, f"new persisted key is not snake_case: '{key}'"))
    return findings


# --------------------------------------------------------------------------- main


def report(title: str, findings: list[Finding]) -> bool:
    if not findings:
        print(f"[ok] {title}")
        return True
    print(f"[fail] {title}: {len(findings)} issue(s)")
    for f in findings[:200]:
        loc = f"{f.file}:{f.line}" if f.line else f.file
        print(f"  {loc}: {f.detail}")
    if len(findings) > 200:
        print(f"  ... {len(findings) - 200} more")
    return False


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--cjk", action="store_true", help="check non-ui Kotlin CJK literals")
    ap.add_argument("--strings", action="store_true", help="check values vs values-zh-rCN")
    ap.add_argument("--keys", action="store_true", help="check new persisted key naming")
    ap.add_argument("--base-ref", default=None, help="git ref for new-key diff (default: I18N_BASE_REF/origin/main)")
    args = ap.parse_args()
    run_all = not (args.cjk or args.strings or args.keys)

    ok = True
    if run_all or args.cjk:
        ok &= report("Android non-ui and multiplatform Kotlin CJK literal scan", check_cjk())
    if run_all or args.strings:
        ok &= report("Android and Compose Multiplatform string key/placeholder parity", check_strings())
    if run_all or args.keys:
        findings, checked = check_persisted_keys(args.base_ref)
        if checked:
            ok &= report("new persisted key naming", findings)
        else:
            print("[skip] new persisted key naming (no git base ref; set I18N_BASE_REF)")
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
