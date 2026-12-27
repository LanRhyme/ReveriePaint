#!/usr/bin/env python3
"""生成设置搜索用的内置拼音表。

用法: uv run --with pypinyin python3 scripts/gen_pinyin_table.py

数据源是 values-zh-rCN 与 values-zh-rTW 的全部汉字, 覆盖设置搜索索引里可能出现的所有中文字符。
新增中文文案后如果出现了表里没有的字, 重新跑一遍本脚本即可 (不影响旧条目)。
"""

import pathlib
import re
from pypinyin import pinyin, Style

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCES = [
    ROOT / "app/src/main/res/values-zh-rCN/strings.xml",
    ROOT / "app/src/main/res/values-zh-rTW/strings.xml",
]
OUT = ROOT / "studio-ui/src/commonMain/kotlin/com/reverie/paint/studio/home/SettingsPinyinTable.kt"
HAN = re.compile(r"[\u4e00-\u9fff]")


def main() -> None:
    chars = set()
    for src in SOURCES:
        chars.update(HAN.findall(src.read_text(encoding="utf-8")))

    entries = []
    for ch in sorted(chars):
        readings = pinyin(ch, style=Style.NORMAL, heteronym=True)[0]
        # 去重并保持常用读音在前
        seen = []
        for r in readings:
            if r not in seen:
                seen.append(r)
        entries.append(f"{ord(ch):x}={'|'.join(seen)}")

    chunks = []
    line = ""
    for entry in entries:
        if len(line) + len(entry) > 112:
            chunks.append(line)
            line = ""
        line += ("," if line else "") + entry
    if line:
        chunks.append(line)
    data = "\n".join(chunks)
    body = f'''/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio.home

/**
 * 设置搜索用的内置拼音表 (多音字用 | 分隔)。
 *
 * 由 scripts/gen_pinyin_table.py 从 values-zh-rCN / values-zh-rTW 的全部汉字生成,
 * 不要手改; 新增文案出现表外的字时重新生成。
 */
internal object PinyinTable {{
    private const val DATA = """
{data}
"""

    private val readings: Map<Char, List<String>> by lazy {{
        val map = HashMap<Char, List<String>>(1024)
        for (entry in DATA.split(',', '\\n')) {{
            val sep = entry.indexOf('=')
            if (sep <= 0) continue
            map[entry.substring(0, sep).toInt(16).toChar()] = entry.substring(sep + 1).split('|')
        }}
        map
    }}

    fun readingsOf(char: Char): List<String>? = readings[char]
}}
'''
    OUT.write_text(body, encoding="utf-8")
    print(f"{len(entries)} 个汉字 -> {OUT.relative_to(ROOT)} ({len(data)} 字符)")


if __name__ == "__main__":
    main()
