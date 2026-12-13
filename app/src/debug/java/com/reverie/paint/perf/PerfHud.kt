/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.perf

import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.LiquifyGlesPreview
import com.reverie.paint.core.LiquifyGpuPreview
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.PerfTrace
import com.reverie.paint.model.CanvasViewTransform
import com.reverie.paint.ui.home.SettingCategoryTitle
import com.reverie.paint.ui.home.SettingDropdownGroupItem
import com.reverie.paint.ui.home.SettingGroup
import com.reverie.paint.ui.home.SettingSwitchGroupItem
import com.reverie.paint.ui.home.settingGroupShape
import com.reverie.paint.core.updateLiquifyCoalesceSteps
import com.reverie.paint.core.updateLiquifyField
import com.reverie.paint.core.updateLiquifyHostDraw
import com.reverie.paint.core.updateLiquifyProxyPercent
import com.reverie.paint.core.updatePerfHudEnabled

/**
 * 性能标尺 (开发/量测用, **debug 构建专属**)。
 *
 * 定位: 它回答的是"卡在哪"这类研发问题 —— 渲染走的是全量/增量/跳过哪条路径、
 * 每帧纹理重传多少 MB、脏区占比多少(= 分块上传的收益上限)、保存耗时里快照/编码/
 * 写盘各占多少。这些数字是决定要不要做 tile 化缓冲、动态分辨率的前提。
 *
 * 释放版里没有这个东西: [`app/src/release/.../PerfHud.kt`] 提供同名同签名的空实现,
 * 正式包既没有设置入口、也不含 HUD 绘制代码与文案资源。要量数据时用 debug 包,
 * 或在正式包上用 `adb shell setprop debug.reverie.perf 1`(那种情况下只有 logcat,
 * 不显示 HUD)。
 */
internal object PerfHud {

    /** 是否显示标尺: 跟随设置页开关或 setprop (见 PerfTrace) */
    val enabled: Boolean get() = PerfTrace.enabled

    /** 设置页偏好 (仅 debug 构建读取; release 恒 false, 防止残留偏好默默开着标尺) */
    fun readPref(prefs: SharedPreferences): Boolean = prefs.getBoolean("perfHud", false)

    /** 实验 A: 应用内代理分辨率档位 (0 = 跟随 property/构建档位) */
    fun readLiquifyProxyPercent(prefs: SharedPreferences): Int =
        prefs.getInt("liquifyProxyPercent", 0)

    /** Phase 3B: 应用内合并步数档位 (-1 = 跟随 property/构建档位) */
    fun readLiquifyCoalesceSteps(prefs: SharedPreferences): Int =
        prefs.getInt("liquifyCoalesceSteps", -1)

    /** Phase 5 · C2: 应用内"预览由谁画"档位 (0 = 自动, 见 LiquifyGpuPreview.HOST_OVERRIDE_*) */
    fun readLiquifyHostDraw(prefs: SharedPreferences): Int =
        prefs.getInt("liquifyHostDraw", 0)

    /** Phase 5 · C3: 应用内"位移场来源"档位 (0 = 自动, 见 LiquifyGlesPreview.FIELD_OVERRIDE_*) */
    fun readLiquifyField(prefs: SharedPreferences): Int =
        prefs.getInt("liquifyField", 0)

    /** 记录一次 onDraw 的耗时, 汇总成 p95 */
    fun recordDraw(nanos: Long) = PerfTrace.drawFrame(nanos)

    /**
     * 标尺块的屏幕矩形(像素) —— 供 CanvasTouchView 的**局部失效**把标尺一并算进损坏区。
     *
     * 为什么必须带上它: 标尺的行数会随数据出现/消失(液化/泵/快照等行), 局部重绘只刷新损坏区,
     * 于是屏幕上是"两代文本拼接"的残迹(真机表现为整行文字缺头/缺尾)。把标尺块并进失效区后,
     * 每次局部重绘都会把整块标尺刷新一遍。未绘制过(或标尺关闭)时返回 false。
     */
    fun fillHudBounds(out: Rect): Boolean {
        if (!hudBoundsValid) return false
        out.set(hudBounds)
        return true
    }

    // 颜色刻意不取主题色: 它要压在任意画布内容上, 只有"半透明黑底 + 白字"才稳定可读
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val bgPaint = Paint().apply { color = 0x88101010.toInt() }
    private var cachedText = ""
    private var cachedLines = emptyArray<String>()
    private var cachedWidth = 0f
    private val hudBounds = Rect()
    private var hudBoundsValid = false

    // ---- 内存峰值与抬笔回读健康读数 (见 docs/LIQUIFY-STABILITY.md §6) ----
    // 无数据线做真机高压回归时, 这是**唯一**能记录"内存峰值 / 回读超时"的通道:
    // 堆与 native 各自记一个历史峰值, 标尺上多一行; 回读超时/放弃计数来自
    // LiquifyGlesPreview, 验收标准要求它们在一次高压测试里保持不变。
    private var memLine = ""
    private var memSampleAtMs = 0L
    private var peakJavaBytes = 0L
    private var peakNativeBytes = 0L

    /** 采样间隔: 250ms 与 PerfTrace 的文本重建同频, 不额外增加每帧开销。 */
    private val memSampleIntervalMs = 250L

    private fun memoryLine(): String {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - memSampleAtMs < memSampleIntervalMs) return memLine
        memSampleAtMs = now
        try {
            val rt = Runtime.getRuntime()
            val javaUsed = rt.totalMemory() - rt.freeMemory()
            if (javaUsed > peakJavaBytes) peakJavaBytes = javaUsed
            val nativeAlloc = android.os.Debug.getNativeHeapAllocatedSize()
            if (nativeAlloc > peakNativeBytes) peakNativeBytes = nativeAlloc
            memLine = "内存 堆${javaUsed shr 20}/${rt.maxMemory() shr 20}MB" +
                " 峰${peakJavaBytes shr 20}" +
                " nat${nativeAlloc shr 20}MB 峰${peakNativeBytes shr 20}" +
                " 回读超时${LiquifyGlesPreview.commitTimeouts}" +
                " 放弃${LiquifyGlesPreview.commitAborts}"
        } catch (_: Throwable) {
            // 读数失败不能影响绘制: 保留上一次文本
        }
        return memLine
    }

    /**
     * 在画布左侧偏中(避开顶栏与底部工具条)叠加标尺。
     * 文本每 250ms 才由 PerfTrace 重建一次, 这里再按"内容变化"才 split, 避免标尺自己
     * 成为掉帧与 GC 的来源 —— 否则量出来的数据不可信。
     */
    fun draw(canvas: Canvas, view: View) {
        val base = PerfTrace.hudText()
        if (base.isEmpty()) return
        // 追加一行"内存峰值 + 回读健康": 无数据线做高压回归时的唯一记录通道
        val text = base + '\n' + memoryLine()
        val d = view.resources.displayMetrics.density
        textPaint.textSize = 11f * d
        if (text != cachedText) {
            cachedText = text
            cachedLines = text.split('\n').toTypedArray()
            // 文本实际宽度: 底衬仍是固定宽(不让超长行铺满整屏), 但**失效矩形**要盖住全部文字
            var w = 0f
            for (line in cachedLines) {
                val lw = textPaint.measureText(line)
                if (lw > w) w = lw
            }
            cachedWidth = w
        }
        val lineHeight = 14f * d
        val x = 10f * d
        var y = view.height * 0.30f
        // 记录标尺块的矩形(文本范围), 供局部失效使用; 见 [fillHudBounds]
        hudBounds.set(
            (x - 6f * d).toInt(),
            (y - lineHeight + 2f * d).toInt(),
            (x + cachedWidth + 8f * d).toInt().coerceAtMost(view.width),
            (y + lineHeight * (cachedLines.size - 1) + 4f * d).toInt(),
        )
        hudBoundsValid = true
        val save = canvas.save()
        canvas.setMatrix(null) // 忽略画布自身的缩放/旋转/平移, 固定画在屏幕坐标系
        canvas.drawRect(
            x - 6f * d,
            y - lineHeight + 2f * d,
            x + 215f * d,
            y + lineHeight * (cachedLines.size - 1) + 4f * d,
            bgPaint,
        )
        for (line in cachedLines) {
            canvas.drawText(line, x, y, textPaint)
            y += lineHeight
        }
        canvas.restoreToCount(save)
    }

    // ---- 液化网格可视化 (Phase 2 自检用, 见 docs/architecture/RENDER-OPTIMIZATION.md §9.1) ----
    /** 是否把当前液化网格叠加到画布上: `setprop debug.reverie.lqgrid 1` */
    val gridOverlayEnabled: Boolean get() = enabled && PerfTrace.gridOverlayByProp

    private var gridData: FloatArray? = null

    /** 由引擎线程每秒取一次的快照 (见 PaintViewModel.pollLiquifyGrid) */
    fun setLiquifyGrid(data: FloatArray?) {
        gridData = data
    }

    private val gridLinkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
        color = 0xFFFFC107.toInt() // 琥珀: 位移方向
    }
    private val gridDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4FC3F7.toInt() // 浅蓝: 位移后的位置
    }
    private val gridScratch = FloatArray(2)

    /**
     * 把当前液化网格画成位移场: 每个采样点从 `original` 画一条线到 `original + offset`, 终点画点。
     * 用途是在写 CPU/GPU Preview 之前, 肉眼确认三件事与最终结果一致:
     * ① 网格几何(单元格步长与 bounds) ② 位移方向(向右拖 ⇒ dx > 0) ③ 文档→屏幕的坐标映射。
     *
     * 直接画在屏幕坐标系(复用与手势/光标同一套 [CanvasViewTransform.docToScreen]), 且**只画采样点**
     * (最多约 40×40), 避免标尺自己成为掉帧来源。
     */
    fun drawLiquifyGrid(canvas: Canvas, vt: CanvasViewTransform) {
        val g = gridData ?: return
        if (g.size < 8) return
        val cols = g[4].toInt()
        val rows = g[5].toInt()
        val count = g[7].toInt()
        if (cols <= 0 || rows <= 0 || count <= 0) return
        val step = maxOf(1, maxOf(cols, rows) / 40)
        val save = canvas.save()
        canvas.setMatrix(null) // 屏幕坐标系
        var i = 0
        while (i < count) {
            val base = 8 + i * 4
            if (base + 3 < g.size) {
                val col = i % cols
                val row = i / cols
                if (col % step == 0 && row % step == 0) {
                    val ox = g[base]
                    val oy = g[base + 1]
                    val dx = g[base + 2]
                    val dy = g[base + 3]
                    vt.docToScreen(ox, oy, gridScratch)
                    val sx = gridScratch[0]
                    val sy = gridScratch[1]
                    if (dx != 0f || dy != 0f) {
                        vt.docToScreen(ox + dx, oy + dy, gridScratch)
                        canvas.drawLine(sx, sy, gridScratch[0], gridScratch[1], gridLinkPaint)
                        canvas.drawCircle(gridScratch[0], gridScratch[1], 2f, gridDotPaint)
                    }
                }
            }
            i++
        }
        canvas.restoreToCount(save)
    }

    /** 液化预览代理分辨率档位的可选值(与下拉项一一对应) */
    private val PROXY_VALUES = intArrayOf(0, 100, 75, 50, 25)

    /** latest-state-wins 合并步数的可选值(与下拉项一一对应) */
    private val COALESCE_VALUES = intArrayOf(-1, 0, 2, 4, 8)

    /** Phase 5 · C2: 预览方式的可选值(与下拉项一一对应): 自动 / 引擎 CPU / AGSL / GLES */
    private val HOST_VALUES = intArrayOf(
        LiquifyGpuPreview.HOST_OVERRIDE_AUTO,
        LiquifyGpuPreview.HOST_OVERRIDE_ENGINE,
        LiquifyGpuPreview.HOST_OVERRIDE_AGSL,
        LiquifyGpuPreview.HOST_OVERRIDE_GLES,
    )

    /** Phase 5 · C3: 位移场来源的可选值(与下拉项一一对应): 自动 / 常驻浮点场 / Krita 网格 */
    private val FIELD_VALUES = intArrayOf(
        LiquifyGlesPreview.FIELD_OVERRIDE_AUTO,
        LiquifyGlesPreview.FIELD_OVERRIDE_ON,
        LiquifyGlesPreview.FIELD_OVERRIDE_OFF,
    )

    /** 设置页"诊断"分组: 标尺开关 + 液化实验档位 (debug 构建才有这个入口) */
    @Composable
    fun SettingsSection(vm: PaintViewModel) {
        SettingCategoryTitle(stringResource(R.string.settings_diagnostics))
        SettingGroup {
            // 属性强制打开时开关显示为开: 只看偏好会出现"开关关着, 标尺却在画"的错配。
            // 点掉它会撤掉属性强制状态 (见 PaintViewModel.updatePerfHudEnabled);
            // 用 vm 上的状态镜像而不是直接读 PerfTrace, 否则关掉后这一行不会重组。
            val forcedByProp = vm.perfHudForcedByProp
            SettingSwitchGroupItem(
                icon = Icons.Rounded.Schedule,
                title = stringResource(R.string.settings_perf_hud),
                summary = if (forcedByProp) {
                    stringResource(R.string.settings_perf_hud_forced_by_prop)
                } else {
                    stringResource(R.string.settings_perf_hud_sub)
                },
                checked = vm.perfHudEnabled || forcedByProp,
                shape = settingGroupShape(0, 4),
                onCheckedChange = { vm.updatePerfHudEnabled(it) },
            )
            val autoText = stringResource(R.string.settings_experiment_auto)
            val offText = stringResource(R.string.settings_experiment_off)
            SettingDropdownGroupItem(
                title = stringResource(R.string.settings_liquify_proxy),
                summary = stringResource(R.string.settings_liquify_proxy_sub),
                currentText = if (vm.liquifyProxyPercent <= 0) autoText else "${vm.liquifyProxyPercent}%",
                options = listOf(autoText, "100%", "75%", "50%", "25%"),
                shape = settingGroupShape(1, 5),
                onSelect = { idx -> vm.updateLiquifyProxyPercent(PROXY_VALUES[idx]) },
            )
            SettingDropdownGroupItem(
                title = stringResource(R.string.settings_liquify_coalesce),
                summary = stringResource(R.string.settings_liquify_coalesce_sub),
                currentText = when {
                    vm.liquifyCoalesceSteps < 0 -> autoText
                    vm.liquifyCoalesceSteps == 0 -> offText
                    else -> vm.liquifyCoalesceSteps.toString()
                },
                options = listOf(autoText, offText, "2", "4", "8"),
                shape = settingGroupShape(2, 5),
                onSelect = { idx -> vm.updateLiquifyCoalesceSteps(COALESCE_VALUES[idx]) },
            )
            // Phase 5 · C2: 预览由谁画 —— **没有数据线时**做 AGSL↔GLES A/B 的唯一入口。
            // 标尺里的"预览"一格会显示实际生效的那条路, 所以切完拖一笔即可确认。
            val engineText = stringResource(R.string.settings_liquify_host_engine)
            val agslText = stringResource(R.string.settings_liquify_host_agsl)
            val glesText = stringResource(R.string.settings_liquify_host_gles)
            SettingDropdownGroupItem(
                title = stringResource(R.string.settings_liquify_host),
                summary = stringResource(R.string.settings_liquify_host_sub),
                currentText = when (vm.liquifyHostDraw) {
                    LiquifyGpuPreview.HOST_OVERRIDE_ENGINE -> engineText
                    LiquifyGpuPreview.HOST_OVERRIDE_AGSL -> agslText
                    LiquifyGpuPreview.HOST_OVERRIDE_GLES -> glesText
                    else -> autoText
                },
                options = listOf(autoText, engineText, agslText, glesText),
                shape = settingGroupShape(3, 5),
                onSelect = { idx -> vm.updateLiquifyHostDraw(HOST_VALUES[idx]) },
            )
            // Phase 5 · C3: 位移场来源 —— "常驻浮点场"与"Krita 网格"的同笔 A/B 入口。
            // 标尺 4.5 行的"场"一格会显示实际生效的场规模(或"已回退网格"), 切完拖一笔即可确认。
            val fieldText = stringResource(R.string.settings_liquify_field_field)
            val gridText = stringResource(R.string.settings_liquify_field_grid)
            SettingDropdownGroupItem(
                title = stringResource(R.string.settings_liquify_field),
                summary = stringResource(R.string.settings_liquify_field_sub),
                currentText = when (vm.liquifyField) {
                    LiquifyGlesPreview.FIELD_OVERRIDE_ON -> fieldText
                    LiquifyGlesPreview.FIELD_OVERRIDE_OFF -> gridText
                    else -> autoText
                },
                options = listOf(autoText, fieldText, gridText),
                shape = settingGroupShape(4, 5),
                onSelect = { idx -> vm.updateLiquifyField(FIELD_VALUES[idx]) },
            )
        }
    }
}
