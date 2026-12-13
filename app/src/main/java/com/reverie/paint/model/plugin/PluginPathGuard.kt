/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPathGuard.kt - 插件包路径安全校验与解压预算 (纯 Kotlin, 可 JVM 单测)
 *
 * 防 Zip Slip: 所有包内相对路径必须通过 isSafeRelativePath, 解压落盘前
 * 还须用 isWithinBase 做规范化前缀校验, 双保险杜绝路径穿越
 */
package com.reverie.paint.model.plugin

/**
 * 插件包解压预算上限 (防压缩炸弹)
 */
object PluginPackageLimits {
    /** 包内条目总数上限 */
    const val MAX_ENTRIES = 512

    /** 单条目解压后大小上限 (32 MiB) */
    const val MAX_ENTRY_BYTES = 32L * 1024 * 1024

    /** 整包解压后总大小上限 (64 MiB) */
    const val MAX_TOTAL_BYTES = 64L * 1024 * 1024

    /** 单条目压缩比上限 (解压后/压缩前), 超过视为压缩炸弹 */
    const val MAX_COMPRESSION_RATIO = 100

    /** 相对路径最大长度 */
    const val MAX_PATH_LENGTH = 256

    /** manifest.json / params.json 文本大小上限 (64 KiB) */
    const val MAX_JSON_BYTES = 64L * 1024

    /** 插件说明文档 (README.md) 大小上限 (128 KiB) */
    const val MAX_README_BYTES = 128L * 1024

    /** 图标文件大小上限 (1 MiB) */
    const val MAX_ICON_BYTES = 1L * 1024 * 1024
}

object PluginPathGuard {

    /**
     * 校验包内相对路径是否安全:
     * - 非空、长度受限
     * - 禁止绝对路径 (以 / 或 \ 开头、Windows 盘符)
     * - 禁止任何 ".." / "." 路径段 (Zip Slip 核心防线)
     * - 禁止反斜杠、控制字符、NUL
     * - 禁止以 ~ 开头
     */
    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.length > PluginPackageLimits.MAX_PATH_LENGTH) return false
        if (path.startsWith("/") || path.startsWith("\\") || path.startsWith("~")) return false
        // Windows 盘符 (C: 等) 一律拒绝
        if (path.length >= 2 && path[0].isLetter() && path[1] == ':') return false
        if (path.any { it == '\\' || it.code < 0x20 || it.code == 0x7f }) return false
        val segments = path.split('/')
        for (seg in segments) {
            if (seg.isEmpty() || seg == "." || seg == "..") return false
            // 段尾点/空格在部分文件系统上会被规范化掉, 直接拒绝
            if (seg.endsWith(".") || seg.endsWith(" ")) return false
        }
        return true
    }

    /**
     * 规范化相对路径 (折叠冗余分隔符); 不安全路径返回 null
     */
    fun normalize(path: String): String? {
        if (!isSafeRelativePath(path)) return null
        return path.split('/').filter { it.isNotEmpty() }.joinToString("/")
    }

    /**
     * 纯字符串版落盘前缀校验: base 与拼接结果都按 '/' 规范化后,
     * 要求 resolved 严格位于 base 目录之内 (base 本身或 base + '/' 前缀)
     *
     * 调用方 (Android 侧) 还应额外用 File.canonicalPath 复核真实文件系统路径
     */
    fun isWithinBase(base: String, resolved: String): Boolean {
        val normBase = base.trimEnd('/')
        val normResolved = resolved.trimEnd('/')
        if (normBase.isEmpty() || normResolved.isEmpty()) return false
        if (normResolved == normBase) return false // 不允许指向目录本身
        if (!normResolved.startsWith("$normBase/")) return false
        // 前缀匹配后剩余部分仍须是安全相对路径
        val remainder = normResolved.substring(normBase.length + 1)
        return isSafeRelativePath(remainder)
    }

    /**
     * 校验插件 id 格式: 仅小写字母/数字/点/短横线/下划线, 3~128 字符,
     * 首字符必须为字母或数字, 禁止连续点与首尾点 (避免路径歧义)
     */
    fun isValidPluginId(id: String): Boolean {
        if (id.length < 3 || id.length > 128) return false
        if (!id[0].isLetterOrDigit() || id[0].isUpperCase()) return false
        if (id.startsWith(".") || id.endsWith(".") || id.contains("..")) return false
        return id.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' || it == '_' }
    }

    /**
     * 校验参数 key / uniform 名: ASCII 字母或下划线开头, 后接 ASCII 字母数字下划线, ≤64 字符
     * (Shader uniform 与 JS 宿主桥均要求 ASCII 标识符)
     */
    fun isValidParamKey(key: String): Boolean {
        if (key.isEmpty() || key.length > 64) return false
        val first = key[0]
        if (!(first in 'a'..'z' || first in 'A'..'Z' || first == '_')) return false
        return key.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }
    }
}