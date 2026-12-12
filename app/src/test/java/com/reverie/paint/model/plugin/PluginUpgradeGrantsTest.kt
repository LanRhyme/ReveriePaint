/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginUpgradeGrantsTest.kt - 覆盖升级/首次安装授权三分支 (fail-closed) 的纯函数单测
 *
 * 被测对象是 model/plugin/PluginUpgradeAuth.kt 的 resolvePluginUpgradeAuth,
 * 它由 PluginRepository.install 的注册表落盘逻辑抽出, 行为必须与原内联实现逐位等价:
 * - 权限集不变 → 继承旧授权与旧启停 (含"用户已停用"的情形)
 * - 权限集变化且含高危权限 → 强制停用 + 清空授权, 等用户重新确认
 * - 权限集变化但无高危权限 → 直接按新权限授权并启用
 */
package com.reverie.paint.model.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginUpgradeGrantsTest {

    private val lowRisk = setOf(PluginPermission.DOCUMENT_META, PluginPermission.LAYER_READ)
    private val highRisk = setOf(PluginPermission.LAYER_WRITE, PluginPermission.NETWORK)

    private fun old(
        declared: Set<PluginPermission>,
        granted: Set<PluginPermission> = declared,
        enabled: Boolean = true,
    ) = PluginAuthSnapshot(declared = declared, granted = granted, enabled = enabled)

    // ---------------------------------------------------------------- 首次安装 (old == null)

    @Test
    fun `first install with high risk permissions is disabled with empty grants`() {
        val auth = resolvePluginUpgradeAuth(oldEntry = null, newPermissions = highRisk)
        assertEquals("声明集必须镜像新 manifest", highRisk, auth.declared)
        assertTrue("含高危权限的首次安装必须空授权", auth.granted.isEmpty())
        assertFalse("含高危权限的首次安装必须停用", auth.enabled)
    }

    @Test
    fun `first install with mixed permissions is disabled with empty grants`() {
        val perms = lowRisk + highRisk
        val auth = resolvePluginUpgradeAuth(oldEntry = null, newPermissions = perms)
        assertEquals(perms, auth.declared)
        assertTrue("只要含任一高危权限就不得预授权", auth.granted.isEmpty())
        assertFalse(auth.enabled)
    }

    @Test
    fun `first install without high risk permissions is granted and enabled`() {
        val auth = resolvePluginUpgradeAuth(oldEntry = null, newPermissions = lowRisk)
        assertEquals(lowRisk, auth.declared)
        assertEquals("无高危权限时直接按声明集授权", lowRisk, auth.granted)
        assertTrue(auth.enabled)
    }

    @Test
    fun `first install with no permissions at all is enabled with empty grants`() {
        val auth = resolvePluginUpgradeAuth(oldEntry = null, newPermissions = emptySet())
        assertTrue(auth.declared.isEmpty())
        assertTrue(auth.granted.isEmpty())
        assertTrue("空权限集没有高危项, 应直接启用", auth.enabled)
    }

    // ---------------------------------------------------------------- 权限集不变

    @Test
    fun `unchanged permissions keep previous grants and enabled state`() {
        val prev = old(declared = highRisk, granted = highRisk, enabled = true)
        val auth = resolvePluginUpgradeAuth(prev, highRisk)
        assertEquals(highRisk, auth.declared)
        assertEquals("权限未变必须原样继承授权", highRisk, auth.granted)
        assertTrue("权限未变必须原样继承启停", auth.enabled)
    }

    @Test
    fun `unchanged permissions keep a user-disabled plugin disabled`() {
        val prev = old(declared = lowRisk, granted = lowRisk, enabled = false)
        val auth = resolvePluginUpgradeAuth(prev, lowRisk)
        assertFalse("用户手动停用不得被覆盖升级悄悄打开", auth.enabled)
        assertEquals(lowRisk, auth.granted)
    }

    @Test
    fun `unchanged permissions keep an unconfirmed grant set as-is`() {
        // 用户从未确认过高危权限: 旧授权为空, 覆盖升级不得替用户补授权
        val prev = old(declared = highRisk, granted = emptySet(), enabled = false)
        val auth = resolvePluginUpgradeAuth(prev, highRisk)
        assertTrue("旧授权为空时必须继续为空", auth.granted.isEmpty())
        assertFalse(auth.enabled)
    }

    @Test
    fun `unchanged permissions preserve the persisted grant order`() {
        // granted 会按原顺序写回 JSON 数组, 顺序漂移会制造无谓的注册表 diff
        val grantedOrder = linkedSetOf(
            PluginPermission.NETWORK,
            PluginPermission.DOCUMENT_META,
            PluginPermission.LAYER_WRITE,
        )
        val declared = linkedSetOf(
            PluginPermission.DOCUMENT_META,
            PluginPermission.LAYER_WRITE,
            PluginPermission.NETWORK,
        )
        val auth = resolvePluginUpgradeAuth(old(declared, grantedOrder, true), declared)
        assertEquals(grantedOrder.toList(), auth.granted.toList())
        assertEquals(declared.toList(), auth.declared.toList())
    }

    // ---------------------------------------------------------------- 权限集变化 + 高危

    @Test
    fun `changed permissions with high risk force disable and drop grants`() {
        val prev = old(declared = lowRisk, granted = lowRisk, enabled = true)
        val next = lowRisk + PluginPermission.LAYER_WRITE
        val auth = resolvePluginUpgradeAuth(prev, next)
        assertEquals(next, auth.declared)
        assertTrue("权限变化且含高危 → 必须清空授权", auth.granted.isEmpty())
        assertFalse("权限变化且含高危 → 必须停用待确认", auth.enabled)
    }

    @Test
    fun `adding a high risk permission to a fully granted set forces re-confirmation`() {
        val prev = old(declared = highRisk, granted = highRisk, enabled = true)
        val next = highRisk + PluginPermission.STYLUS_WRITE
        val auth = resolvePluginUpgradeAuth(prev, next)
        assertTrue("新增高危权限必须重新确认", auth.granted.isEmpty())
        assertFalse(auth.enabled)
    }

    @Test
    fun `removing a low risk permission still forces re-confirmation when high risk remains`() {
        val prev = old(
            declared = setOf(PluginPermission.DOCUMENT_META, PluginPermission.LAYER_WRITE),
            enabled = true,
        )
        val next = setOf(PluginPermission.LAYER_WRITE)
        val auth = resolvePluginUpgradeAuth(prev, next)
        assertEquals(next, auth.declared)
        assertTrue("只要新声明里还有高危权限就必须清空授权", auth.granted.isEmpty())
        assertFalse(auth.enabled)
    }

    // ---------------------------------------------------------------- 权限集变化 + 无高危

    @Test
    fun `changed permissions without high risk are granted and enabled`() {
        val prev = old(declared = setOf(PluginPermission.DOCUMENT_META), enabled = true)
        val next = setOf(PluginPermission.DOCUMENT_META, PluginPermission.LAYER_READ)
        val auth = resolvePluginUpgradeAuth(prev, next)
        assertEquals(next, auth.declared)
        assertEquals("无高危权限时按新声明集直接授权", next, auth.granted)
        assertTrue(auth.enabled)
    }

    @Test
    fun `dropping every high risk permission re-enables with the new declaration`() {
        val prev = old(declared = highRisk, granted = highRisk, enabled = false)
        val next = setOf(PluginPermission.DOCUMENT_META)
        val auth = resolvePluginUpgradeAuth(prev, next)
        assertEquals(next, auth.granted)
        assertTrue("新声明已无高危权限, 应直接启用", auth.enabled)
    }

    @Test
    fun `granting a previously disabled low risk upgrade keeps the new declaration`() {
        val prev = old(declared = lowRisk, granted = emptySet(), enabled = false)
        val next = lowRisk + PluginPermission.SELECTION_READ
        val auth = resolvePluginUpgradeAuth(prev, next)
        assertEquals(next, auth.granted)
        assertTrue("权限变化且无高危 → 启用", auth.enabled)
    }

    // ---------------------------------------------------------------- 口径与不变式

    @Test
    fun `high risk judgement follows PluginPermission isHighRisk`() {
        // 逐个权限验证: 单独声明任一权限时的判定必须与 isHighRisk 一致
        for (perm in PluginPermission.entries) {
            val auth = resolvePluginUpgradeAuth(oldEntry = null, newPermissions = setOf(perm))
            if (perm.isHighRisk) {
                assertTrue("$perm 是高危权限, 首次安装必须空授权", auth.granted.isEmpty())
                assertFalse("$perm 是高危权限, 首次安装必须停用", auth.enabled)
            } else {
                assertEquals("$perm 非高危权限, 首次安装应直接授权", setOf(perm), auth.granted)
                assertTrue("$perm 非高危权限, 首次安装应直接启用", auth.enabled)
            }
        }
    }

    @Test
    fun `declared always mirrors the new manifest permissions`() {
        val cases: List<Pair<PluginAuthSnapshot?, Set<PluginPermission>>> = listOf(
            null to highRisk,
            null to lowRisk,
            null to emptySet<PluginPermission>(),
            old(lowRisk) to lowRisk,
            old(lowRisk) to highRisk,
            old(highRisk) to lowRisk,
        )
        for ((prev, next) in cases) {
            val auth = resolvePluginUpgradeAuth(prev, next)
            assertEquals("declared 必须等于新 manifest 声明集: $next", next, auth.declared)
            assertTrue("granted 不得超出声明集", auth.granted.all { it in next })
        }
    }

    @Test
    fun `unchanged judgement ignores the granted set and compares declarations only`() {
        // 旧 granted 与 declared 不同 (用户部分确认) 时, 只要 declared 未变就必须走继承分支
        val declared = setOf(PluginPermission.LAYER_WRITE, PluginPermission.DOCUMENT_META)
        val prev = old(declared = declared, granted = setOf(PluginPermission.DOCUMENT_META), enabled = false)
        val auth = resolvePluginUpgradeAuth(prev, declared)
        assertEquals(setOf(PluginPermission.DOCUMENT_META), auth.granted)
        assertFalse(auth.enabled)
    }
}
