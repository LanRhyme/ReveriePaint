/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginDiagnostics.kt - 插件系统结构化运行日志 (同构 brushstore/BrushDiagnostics)
 *
 * 每条事件一行: `<时间> <event> k=v ...`, 双写 logcat (tag ReveriePlugin) 与
 * filesDir/plugin_diag/plugin.log (512KB 滚动到 .log.1), 供插件日志面板与诊断报告取用
 */
package com.reverie.paint.core.plugin

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PluginDiagnostics {
    const val TAG = "ReveriePlugin"
    const val MAX_BYTES = 512 * 1024L
    const val DIR = "plugin_diag"
    const val LOG_NAME = "plugin.log"

    @Volatile
    private var logDir: File? = null
    private val lock = Any()

    fun init(filesDir: File) {
        logDir = File(filesDir, DIR).also { it.mkdirs() }
    }

    fun format(event: String, kv: List<Pair<String, Any?>>): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(System.currentTimeMillis()))
        val sb = StringBuilder().append(ts).append(' ').append(event)
        for ((k, v) in kv) {
            sb.append(' ').append(k).append('=').append(formatValue(v))
        }
        return sb.toString()
    }

    private fun formatValue(v: Any?): String {
        val s = v?.toString() ?: "null"
        val oneLine = s.replace("\r", "\\r").replace("\n", "\\n")
        return if (oneLine.isEmpty() || oneLine.any { it == ' ' || it == '"' || it == '=' }) {
            "\"" + oneLine.replace("\"", "\\\"") + "\""
        } else {
            oneLine
        }
    }

    fun log(event: String, vararg kv: Pair<String, Any?>) {
        val line = format(event, kv.toList())
        try {
            android.util.Log.i(TAG, line)
        } catch (_: Throwable) {
            // JVM 单测里 android.util.Log 是桩实现
        }
        val dir = logDir ?: return
        synchronized(lock) {
            try {
                dir.mkdirs()
                val f = File(dir, LOG_NAME)
                if (f.exists() && f.length() + line.length + 1 > MAX_BYTES) {
                    val rolled = File(dir, "$LOG_NAME.1")
                    rolled.delete()
                    f.renameTo(rolled)
                }
                f.appendText(line + "\n")
            } catch (_: Throwable) {
            }
        }
    }

    /** 日志面板/诊断报告用: 取末尾 [maxBytes] 字节 (不足时连带滚动文件) */
    fun tail(maxBytes: Int = 64 * 1024): String {
        val dir = logDir ?: return ""
        synchronized(lock) {
            val cur = File(dir, LOG_NAME).takeIf { it.exists() }?.readText().orEmpty()
            val prev = File(dir, "$LOG_NAME.1").takeIf { it.exists() }?.readText().orEmpty()
            val all = prev + cur
            if (all.length <= maxBytes) return all
            val cut = all.substring(all.length - maxBytes)
            val nl = cut.indexOf('\n')
            return if (nl >= 0 && nl + 1 < cut.length) cut.substring(nl + 1) else cut
        }
    }

    fun clear() {
        val dir = logDir ?: return
        synchronized(lock) {
            try {
                File(dir, LOG_NAME).delete()
                File(dir, "$LOG_NAME.1").delete()
            } catch (_: Throwable) {
            }
        }
    }
}