/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginPathGuardTest.kt - 插件包路径安全校验单元测试 (Zip Slip 防护)
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPathGuardTest {

    @Test
    fun `accepts normal relative paths`() {
        assertTrue(PluginPathGuard.isSafeRelativePath("manifest.json"))
        assertTrue(PluginPathGuard.isSafeRelativePath("shaders/main.frag"))
        assertTrue(PluginPathGuard.isSafeRelativePath("scripts/lib/util.js"))
        assertTrue(PluginPathGuard.isSafeRelativePath("i18n/zh-CN.json"))
        assertTrue(PluginPathGuard.isSafeRelativePath("a_b-c.1"))
    }

    @Test
    fun `rejects zip slip traversal variants`() {
        assertFalse(PluginPathGuard.isSafeRelativePath("../evil.so"))
        assertFalse(PluginPathGuard.isSafeRelativePath("shaders/../../evil.so"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a/.."))
        assertFalse(PluginPathGuard.isSafeRelativePath(".."))
        assertFalse(PluginPathGuard.isSafeRelativePath("a/../b"))
        assertFalse(PluginPathGuard.isSafeRelativePath("./manifest.json"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a/./b"))
    }

    @Test
    fun `rejects absolute and windows style paths`() {
        assertFalse(PluginPathGuard.isSafeRelativePath("/data/evil"))
        assertFalse(PluginPathGuard.isSafeRelativePath("\\\\server\\share"))
        assertFalse(PluginPathGuard.isSafeRelativePath("C:\\evil"))
        assertFalse(PluginPathGuard.isSafeRelativePath("c:evil"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a\\b"))
        assertFalse(PluginPathGuard.isSafeRelativePath("~/.ssh"))
    }

    @Test
    fun `rejects empty and malformed paths`() {
        assertFalse(PluginPathGuard.isSafeRelativePath(""))
        assertFalse(PluginPathGuard.isSafeRelativePath("a//b"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a/"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a/."))
        assertFalse(PluginPathGuard.isSafeRelativePath("evil."))
        assertFalse(PluginPathGuard.isSafeRelativePath("evil "))
        assertFalse(PluginPathGuard.isSafeRelativePath("a/b "))
    }

    @Test
    fun `rejects control characters and overlong paths`() {
        assertFalse(PluginPathGuard.isSafeRelativePath("a\u0000b"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a\nb"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a\u007fb"))
        assertFalse(PluginPathGuard.isSafeRelativePath("a".repeat(PluginPackageLimits.MAX_PATH_LENGTH + 1)))
        assertTrue(PluginPathGuard.isSafeRelativePath("a".repeat(PluginPackageLimits.MAX_PATH_LENGTH)))
    }

    @Test
    fun `normalize folds separators and rejects unsafe input`() {
        assertEquals("shaders/main.frag", PluginPathGuard.normalize("shaders/main.frag"))
        assertNull(PluginPathGuard.normalize("../evil"))
        assertNull(PluginPathGuard.normalize(""))
    }

    @Test
    fun `isWithinBase requires strict directory prefix`() {
        val base = "/data/user/0/com.reverie.paint/files/plugins/com.example.blur"
        assertTrue(PluginPathGuard.isWithinBase(base, "$base/shaders/main.frag"))
        assertTrue(PluginPathGuard.isWithinBase("$base/", "$base/manifest.json"))
        // 前缀相似但不同目录 (经典 canonical path 前缀攻击)
        assertFalse(PluginPathGuard.isWithinBase(base, "${base}-evil/manifest.json"))
        assertFalse(PluginPathGuard.isWithinBase(base, "${base}2/manifest.json"))
        // 穿越出目录
        assertFalse(PluginPathGuard.isWithinBase(base, "$base/../other/manifest.json"))
        // 目录本身不允许
        assertFalse(PluginPathGuard.isWithinBase(base, base))
        assertFalse(PluginPathGuard.isWithinBase("", "$base/a"))
    }

    @Test
    fun `plugin id format is enforced`() {
        assertTrue(PluginPathGuard.isValidPluginId("com.example.blur"))
        assertTrue(PluginPathGuard.isValidPluginId("my-plugin_2"))
        assertTrue(PluginPathGuard.isValidPluginId("abc"))
        assertFalse(PluginPathGuard.isValidPluginId("ab"))
        assertFalse(PluginPathGuard.isValidPluginId("Com.Example"))
        assertFalse(PluginPathGuard.isValidPluginId(".hidden"))
        assertFalse(PluginPathGuard.isValidPluginId("trailing."))
        assertFalse(PluginPathGuard.isValidPluginId("double..dot"))
        assertFalse(PluginPathGuard.isValidPluginId("has space"))
        assertFalse(PluginPathGuard.isValidPluginId("斜杠/路径"))
        assertFalse(PluginPathGuard.isValidPluginId("a".repeat(129)))
        assertFalse(PluginPathGuard.isValidPluginId("-leading"))
    }

    @Test
    fun `param key must be ascii identifier`() {
        assertTrue(PluginPathGuard.isValidParamKey("amount"))
        assertTrue(PluginPathGuard.isValidParamKey("_private2"))
        assertTrue(PluginPathGuard.isValidParamKey("CenterX"))
        assertFalse(PluginPathGuard.isValidParamKey(""))
        assertFalse(PluginPathGuard.isValidParamKey("2fast"))
        assertFalse(PluginPathGuard.isValidParamKey("has-dash"))
        assertFalse(PluginPathGuard.isValidParamKey("has.dot"))
        assertFalse(PluginPathGuard.isValidParamKey("空格 key"))
        assertFalse(PluginPathGuard.isValidParamKey("a".repeat(65)))
    }

    @Test
    fun `console sandbox sentinel can never be a plugin id`() {
        // 控制台「不绑定」用的沙盒标识必须是 isValidPluginId 拒绝的形态:
        // 否则装一个同名插件就能让未绑定控制台继承它的全部 host.invoke 权限
        assertFalse(PluginPathGuard.isValidPluginId("__console_sandbox__"))
        assertFalse(PluginPathGuard.isValidPluginId("__console_unbound__"))
        // 反例: 朴素的 "console" 是合法 id, 不能用作哨兵
        assertTrue(PluginPathGuard.isValidPluginId("console"))
    }
}
