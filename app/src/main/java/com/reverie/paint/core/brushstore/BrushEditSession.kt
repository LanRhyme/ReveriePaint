/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import java.io.File

/**
 * 笔刷重置与测试会话管理 (W-06)。
 * 实际编辑与防抖统一走 BrushStoreVm，此处仅收拢 reset 逻辑。
 */
object BrushEditSession {

    private val lock = Any()

    /** 提交互斥执行（回滚与提交锁） */
    fun <T> locked(block: () -> T): T = synchronized(lock) { block() }

    /** 重置（W-06）：保留 rawKeys 与元数据，清空覆盖，有效文件退回初始字节 */
    fun reset(id: String, presetDir: File): EffectivePresetBuilder.Result? = synchronized(lock) {
        if (BrushStoreBootstrap.readOnly) return null
        // rawKeys 是导入时生成的外部引用（W-08），METADATA_KEYS 是预设元数据（保存时填写的作者信息）
        val cur = BrushOverrideStore.get(id)
        val meta = cur.controls.filterKeys { it in PresetReadback.METADATA_KEYS }
        val next = BrushOverrideStore.Overrides(controls = meta, rawKeys = cur.rawKeys)
        restore(id, presetDir, next)
    }

    /** Keep the current overrides if the snapshot cannot be read or the new preset cannot be written. */
    internal fun restore(
        id: String,
        presetDir: File,
        next: BrushOverrideStore.Overrides,
    ): EffectivePresetBuilder.Result? = synchronized(lock) {
        if (BrushStoreBootstrap.readOnly) return null
        val entry = BrushStoreBootstrap.managedEntry(id) ?: return null
        val result = try {
            EffectivePresetBuilder.materializeEntry(entry, presetDir, next)
        } catch (e: Exception) {
            BrushDiagnostics.log("restore_failed", "id" to id, "err" to e.toString())
            null
        } ?: return null
        BrushOverrideStore.replace(id, next)
        BrushDiagnostics.log("restore", "id" to id, "md5" to result.md5)
        result
    }

    /** 仅供单测重置测试状态使用 */
    fun resetForTest() {
        // no-op, kept for test suite compatibility
    }
}
