/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

fun inferBrushGroup(name: String): String = com.reverie.paint.model.inferBrushGroup(name)

typealias BrushParams = com.reverie.paint.document.kpp.BrushParams

/** A bundled Krita brush preset (.kpp / .myb) metadata entry without pinned PNG bytes. */
data class BrushPresetInfo(
    val index: Int,
    /** 稳定身份（BrushIdentity id）；唯一的查找键。[name] 只用于显示和磁盘文件名。 */
    val id: String,
    val name: String,
    val filePath: String = "",
    val thumbVersion: Long = 0L,
    val group: String = "", // effective group (custom override or inferred)
    val isBuiltIn: Boolean = false,
)

val BUILT_IN_BRUSH_GROUPS: Set<String> = BrushGroupIds.BUILT_IN

fun isBuiltInBrushGroup(group: String, presets: List<BrushPresetInfo> = emptyList()): Boolean {
    val id = canonicalBrushGroupId(group)
    if (BUILT_IN_BRUSH_GROUPS.contains(id)) return true
    if (presets.any { it.isBuiltIn && canonicalBrushGroupId(it.group) == id }) return true
    return false
}

fun PaintViewModel.isBuiltInGroup(group: String): Boolean {
    if (customBrushGroups.contains(group)) return false
    return isBuiltInBrushGroup(group, brushPresets)
}
