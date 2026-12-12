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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object PluginDiagnostics {
    const val TAG = "ReveriePlugin"
    const val MAX_BYTES = 512 * 1024L
    const val DIR = "plugin_diag"
    const val LOG_NAME = "plugin.log"

    /** 内存队列上限: 脚本刷日志时丢弃最旧, 不让写盘拖垮调用线程也不无限占内存 */
    private const val MAX_QUEUE = 512

    @Volatile
    private var logDir: File? = null
    private val lock = Any()
    private val queue = ArrayDeque<String>(MAX_QUEUE)

    /** 写盘只在这一条后台线程做: 调用方可能是 UI 线程 (启停插件/打开日志面板), 同步 append 等于主线程 IO */
    private val writer: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reverie-plugin-diag").apply { isDaemon = true }
    }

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
            if (queue.size >= MAX_QUEUE) queue.removeFirst()
            queue.addLast(line)
        }
        writer.execute { drain(dir) }
    }

    private fun drain(dir: File) {
        val batch = synchronized(lock) {
            if (queue.isEmpty()) return
            val out = queue.toList()
            queue.clear()
            out
        }
        try {
            dir.mkdirs()
            val f = File(dir, LOG_NAME)
            val text = batch.joinToString("\n", postfix = "\n")
            if (f.exists() && f.length() + text.length > MAX_BYTES) {
                val rolled = File(dir, "$LOG_NAME.1")
                rolled.delete()
                f.renameTo(rolled)
            }
            f.appendText(text)
        } catch (_: Throwable) {
        }
    }

    /** 等后台写盘排空 (有界): 读日志/清日志前调用, 保证顺序与可见性 */
    fun flush(timeoutMs: Long = 2_000L) {
        val dir = logDir ?: return
        val latch = CountDownLatch(1)
        writer.execute {
            try {
                drain(dir)
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    /** 日志面板/诊断报告用: 取末尾 [maxBytes] 字节 (不足时连带滚动文件) */
    fun tail(maxBytes: Int = 64 * 1024): String {
        val dir = logDir ?: return ""
        flush()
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
        synchronized(lock) { queue.clear() }
        writer.execute {
            try {
                File(dir, LOG_NAME).delete()
                File(dir, "$LOG_NAME.1").delete()
            } catch (_: Throwable) {
            }
        }
    }
}