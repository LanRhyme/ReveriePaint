/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * MyPaintOrderConf.kt - MyPaint 笔刷包 order.conf 解析与 PNG 图标识别 (纯 JVM, 可单测)
 */
package com.reverie.paint.core.brushstore

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * MyPaint 笔刷包 (`*.zip`) 的 `order.conf`:
 *
 * ```text
 * # this file saves brush groups and order
 * Group: Tone
 * tone/Sketch_Pencil_1
 * tone/Black_Pencil
 * Group: Inks
 * inks/Ink_1
 * ```
 *
 * 组名原样保留; 笔刷条目按相对 zip 路径(去 `.myb` 后缀、统一 `/`、忽略大小写)映射到组。
 * 组出现前的条目没有组名, 由调用方回落到包名/指定分组。
 */
object MyPaintOrderConf {
    const val FILE_NAME = "order.conf"

    class Parsed(
        /** 组名 → 归一化笔刷键列表 (保持文件内顺序) */
        val groups: Map<String, List<String>>,
        /** 归一化笔刷键 → 组名 (重复出现时首组生效) */
        val brushToGroup: Map<String, String>,
    ) {
        fun groupFor(rawBrushPath: String): String? {
            val key = normalizeBrushKey(rawBrushPath) ?: return null
            return brushToGroup[key]
        }
    }

    /** 归一化笔刷引用: 去空白、统一分隔符、去 `./` 前缀与 `.myb` 后缀, 再转小写 */
    fun normalizeBrushKey(raw: String): String? {
        var s = raw.trim().replace('\\', '/')
        while (s.startsWith("./")) s = s.substring(2)
        for (ext in BrushImportPipeline.PRESET_EXTS) {
            val suffix = ".$ext"
            if (s.endsWith(suffix, ignoreCase = true)) {
                s = s.dropLast(suffix.length)
                break
            }
        }
        s = s.trimStart('/')
        if (s.isEmpty()) return null
        return s.lowercase(Locale.ROOT)
    }

    fun parse(bytes: ByteArray): Parsed {
        val text = decodeText(bytes).removePrefix("\uFEFF")
        val groups = LinkedHashMap<String, MutableList<String>>()
        val brushToGroup = LinkedHashMap<String, String>()
        var currentGroup: String? = null
        for (rawLine in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("Group:", ignoreCase = true)) {
                val name = line.substring("Group:".length).trim()
                if (name.isNotEmpty()) {
                    currentGroup = name
                    groups.getOrPut(name) { ArrayList() }
                }
                continue
            }
            val key = normalizeBrushKey(line) ?: continue
            val group = currentGroup ?: continue
            val list = groups.getOrPut(group) { ArrayList() }
            if (key !in list) list.add(key)
            if (key !in brushToGroup) brushToGroup[key] = group
        }
        return Parsed(
            groups = groups.mapValues { it.value.toList() },
            brushToGroup = brushToGroup,
        )
    }

    /** PNG 文件头校验, 用于过滤 MyPaint 包内附带的图标 */
    fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()

    private fun decodeText(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1)
        }
    }
}
