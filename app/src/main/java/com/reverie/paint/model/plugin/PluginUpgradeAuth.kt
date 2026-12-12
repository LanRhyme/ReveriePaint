/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginUpgradeAuth.kt - 覆盖升级/首次安装时的授权与启停判定 (纯 Kotlin, 无 Android 依赖)
 *
 * 这段判定原本埋在 PluginRepository.install 的 Android 安装路径里 (读 prefs 注册表 JSON),
 * 是 fail-closed 的关键分支, 却没有任何单测。这里抽成纯函数, 行为与原实现逐位等价:
 * - 权限集不变 → 保留旧授权与旧启停 (含"旧条目存在但被用户停用"的情形)
 * - 权限集变化且含高危权限 → 强制停用 + 清空授权, 等用户重新确认
 * - 权限集变化但无高危权限 → 直接按新权限授权并启用
 */
package com.reverie.paint.model.plugin

/**
 * 注册表条目 (或升级后的新状态) 的授权快照。
 *
 * [declared] 是该版本 manifest 声明的权限集 (用于"权限是否变化"的判定),
 * [granted] 是用户已确认的授权集, [enabled] 是注册表里的启停位。
 */
data class PluginAuthSnapshot(
    val declared: Set<PluginPermission>,
    val granted: Set<PluginPermission>,
    val enabled: Boolean,
)

/**
 * 覆盖升级 (或首次安装) 后应落盘的授权与启停。
 *
 * @param oldEntry 注册表里的旧条目; null = 首次安装 (没有任何历史授权可继承)
 * @param newPermissions 新 manifest 声明的权限集
 */
fun resolvePluginUpgradeAuth(
    oldEntry: PluginAuthSnapshot?,
    newPermissions: Set<PluginPermission>,
): PluginAuthSnapshot {
    val old = oldEntry ?: return grantForFreshInstall(newPermissions)
    // 权限集逐项相同才允许继承旧授权 (含旧条目被用户停用的情形)
    if (old.declared == newPermissions) {
        return PluginAuthSnapshot(
            declared = newPermissions,
            granted = old.granted,
            enabled = old.enabled,
        )
    }
    return grantForFreshInstall(newPermissions)
}

/** 权限集变化 (或首次安装): 无高危权限直接授权并启用, 含高危权限则停用并清空授权待用户确认 */
private fun grantForFreshInstall(newPermissions: Set<PluginPermission>): PluginAuthSnapshot {
    // 与 PluginManifest.highRiskPermissions 同口径: 声明集里的高危权限
    val highRisk = newPermissions.filterTo(linkedSetOf()) { it.isHighRisk }
    return if (highRisk.isEmpty()) {
        PluginAuthSnapshot(declared = newPermissions, granted = newPermissions, enabled = true)
    } else {
        PluginAuthSnapshot(declared = newPermissions, granted = emptySet(), enabled = false)
    }
}
