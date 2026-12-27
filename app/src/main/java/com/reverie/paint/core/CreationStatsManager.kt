/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.content.Context
import com.reverie.paint.model.CreationStatsSummary
import com.reverie.paint.model.CreationStatistics
import com.reverie.paint.model.Project
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 创作数据与活跃热力图管理单例 (Creation Stats & Daily Activity Heatmap Manager)
 * 负责持久化每日作画时长、笔画数、画作数以及智能回溯既有画作数据
 */
object CreationStatsManager {
    private const val FILE_NAME = "creation_stats.json"

    @Volatile
    private var cachedSummary: CreationStatsSummary? = null

    /**
     * 今天 (yyyy-MM-dd)。
     *
     * 刻意**每次新建** SimpleDateFormat: 它非线程安全, 而这个函数被渲染线程(保存/自动保存)、
     * UI(统计页) 与小组件刷新同时调用 —— 共享一个实例会偶发解析出乱码日期, 直接写成一条新
     * 的"天"记录, 统计里多出一堆异常日期。
     */
    fun getTodayString(): String = newDateFormat().format(Date())

    /** 每次新建: SimpleDateFormat 非线程安全, 而统计读写来自渲染线程 / UI / 小组件。 */
    private fun newDateFormat(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun getFile(context: Context): File = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun loadRaw(context: Context): JSONObject {
        val file = getFile(context)
        if (!file.exists()) return JSONObject()
        return try {
            JSONObject(file.readText(Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    /** 最近一次成功汇总的结果; 仅用于首帧占位, 调用方仍需在后台刷新 [getSummary] (无锁读取, 不阻塞主线程) */
    fun peekCachedSummary(): CreationStatsSummary? = cachedSummary

    @Synchronized
    fun saveRaw(context: Context, json: JSONObject) {
        try {
            val file = getFile(context)
            // 原子写: 先写 .tmp 再 rename。直接 writeText 时进程被杀/崩溃会留下半截 JSON,
            // loadRaw 解析失败后返回空对象 —— 用户的历史统计一次性全没 (与 BACKUP-ATOMIC-RESTORE
            // 一个道理, 这里是最容易踩的一处)。
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                // rename 失败 (极少数文件系统状态): 退回直接覆盖, 至少不丢这次数据
                file.writeText(json.toString(), Charsets.UTF_8)
                tmp.delete()
            }
            cachedSummary = null
            context.appServices?.refreshCreationStatsWidget()
        } catch (_: Exception) {}
    }

    /**
     * 智能回溯既有画作库，预热历史活跃网格（仅首次执行一次）
     */
    @Synchronized
    fun backfillIfFirstTime(context: Context, projects: List<Project>) {
        val root = loadRaw(context)
        if (root.optBoolean("backfilled", false)) return
        // 桌面小组件也会调 getSummary(context)，而它拿不到画作列表 (projects 为空)。
        // 那时若就把 backfilled 置成 true，一次性回溯就永远跑不掉了——历史活跃网格
        // 会一直是空的 (用户反馈过"统计里什么都没有")。没有可回溯的数据就什么都不做。
        if (projects.isEmpty()) return

        val format = newDateFormat()
        for (project in projects) {
            if (project.isFolder || project.lastModified <= 0L) continue
            CreationStatistics.addActivity(
                root, format.format(Date(project.lastModified)),
                project.strokeCount, project.elapsedSeconds, canvases = 1,
            )
        }
        root.put("backfilled", true)
        saveRaw(context, root)
    }

    /**
     * 记录本次绘画会话（落笔数与耗时增量）
     */
    @Synchronized
    fun recordSession(context: Context, addedStrokes: Int, addedDurationSeconds: Long) {
        if (addedStrokes <= 0 && addedDurationSeconds <= 0L) return
        val root = loadRaw(context)
        CreationStatistics.addActivity(root, getTodayString(), addedStrokes, addedDurationSeconds)
        saveRaw(context, root)
        try {
            context.appServices?.refreshCreationStatsWidget()
        } catch (_: Throwable) {}
    }

    /**
     * 清空全部每日活跃数据 (设置页"清空创作统计"入口)。
     *
     * 保留 `backfilled` 标记: 否则下次冷启动会重新用画作库的历史统计回填一遍,
     * 用户"清空"完又变回原样。清空之后只从这一刻重新累计。
     */
    @Synchronized
    fun reset(context: Context) {
        saveRaw(context, JSONObject().put("backfilled", true))
    }

    /**
     * 记录新画布创建
     */
    @Synchronized
    fun recordCanvasCreated(context: Context) {
        val root = loadRaw(context)
        CreationStatistics.addActivity(root, getTodayString(), canvases = 1)
        saveRaw(context, root)
        try {
            context.appServices?.refreshCreationStatsWidget()
        } catch (_: Throwable) {}
    }

    /**
     * 记录笔刷使用频次
     */
    @Synchronized
    fun recordBrushUsage(context: Context, brushName: String) {
        if (brushName.isBlank()) return
        val root = loadRaw(context)
        CreationStatistics.addBrush(root, brushName)
        saveRaw(context, root)
    }

    /**
     * 计算连续作画天数与最长连击天数
     */
    fun computeStreaks(activeDates: Set<String>, todayStr: String): Pair<Int, Int> =
        CreationStatistics.computeStreaks(activeDates, todayStr)

    @Synchronized
    fun getSummary(context: Context, projects: List<Project> = emptyList()): CreationStatsSummary {
        backfillIfFirstTime(context, projects)
        val prefs = context.getSharedPreferences("paint_prefs", Context.MODE_PRIVATE)
        return CreationStatistics.summary(
            loadRaw(context), getTodayString(),
            canvasSizes = projects.filterNot { it.isFolder }.map { it.width to it.height },
            exports = prefs.getInt("export_count", 0),
            launches = prefs.getInt("launch_count", 0),
        ).also { cachedSummary = it }
    }
}
