/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginSurfaceSandbox.kt - 插件悬浮面板/对话框级常驻 QuickJS 沙盒管理
 *
 * 打开面板/对话框期间保留轻量 QuickJS 实例 (16MiB 内存 / 1MiB 栈), 交互时直接 callBlocking,
 * 避免每次按钮/拖拽都冷启动虚拟机并允许脚本在闭包内缓存中间数据; 面板关闭/停用/卸载/切文档即销毁。
 */
package com.reverie.paint.core.plugin

import java.util.HashMap

internal object PluginSurfaceSandbox {

    private const val SURFACE_MEMORY_LIMIT = 16L * 1024 * 1024
    private const val SURFACE_STACK_LIMIT = 1L * 1024 * 1024
    private const val SURFACE_EVAL_TIMEOUT_MS = 5_000L

    private class LiveSandbox(
        val pluginId: String,
        val scriptPath: String,
        val runtime: PluginScriptRuntime,
    )

    private val lock = Any()
    private val sandboxes = HashMap<String, LiveSandbox>()

    fun call(
        surfaceKey: String,
        pluginId: String,
        scriptPath: String,
        sourceProvider: () -> String?,
        entry: String,
        paramsJson: String,
        runToken: Long,
        timeoutMs: Long,
    ): String {
        val existing: LiveSandbox? = synchronized(lock) {
            val cur = sandboxes[surfaceKey]
            if (cur != null && cur.pluginId == pluginId && cur.scriptPath == scriptPath && cur.runtime.isAlive) {
                cur
            } else {
                if (cur != null) {
                    sandboxes.remove(surfaceKey)
                    cur.runtime.destroy()
                }
                null
            }
        }

        val live = if (existing != null) {
            existing
        } else {
            val source = sourceProvider() ?: return PluginHostBridge.error("cannot read script source")
            val rt = PluginScriptRuntime(pluginId).apply { this.runToken = runToken }
            if (!rt.start(SURFACE_MEMORY_LIMIT, SURFACE_STACK_LIMIT)) {
                rt.destroy()
                return PluginHostBridge.error("cannot create script sandbox")
            }
            val evalError = rt.evalBlocking(source, scriptPath, SURFACE_EVAL_TIMEOUT_MS)
            if (evalError != null) {
                rt.destroy()
                return PluginHostBridge.error(evalError)
            }
            val created = LiveSandbox(pluginId, scriptPath, rt)
            synchronized(lock) {
                val prev = sandboxes.put(surfaceKey, created)
                if (prev != null && prev !== created) {
                    prev.runtime.destroy()
                }
            }
            created
        }

        live.runtime.runToken = runToken
        val envelope = live.runtime.callBlocking(entry, paramsJson, timeoutMs)
        // 超时或运行时异常不可恢复时清理常驻实例, 下次交互自动重建
        if (!live.runtime.isAlive || envelope.contains("timed out") || envelope.contains("runtime ")) {
            destroy(surfaceKey)
        }
        return envelope
    }

    fun destroy(surfaceKey: String) {
        val removed = synchronized(lock) { sandboxes.remove(surfaceKey) }
        removed?.runtime?.destroy()
    }

    fun destroyByPlugin(pluginId: String) {
        val victims = synchronized(lock) {
            val keys = sandboxes.entries.filter { it.value.pluginId == pluginId }.map { it.key }
            keys.mapNotNull { sandboxes.remove(it) }
        }
        victims.forEach { it.runtime.destroy() }
    }

    fun destroyAll() {
        val victims = synchronized(lock) {
            val list = sandboxes.values.toList()
            sandboxes.clear()
            list
        }
        victims.forEach { it.runtime.destroy() }
    }
}
