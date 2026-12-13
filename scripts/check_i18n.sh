#!/usr/bin/env bash
# i18n 门禁: 非 ui/ Kotlin CJK 字面量 / strings.xml 键与占位符一致性 / 新增持久化 key 命名。
# 用法: ./scripts/check_i18n.sh [--cjk] [--strings] [--keys] [--base-ref <ref>]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
exec "${PYTHON:-python3}" scripts/i18n_check.py "$@"
