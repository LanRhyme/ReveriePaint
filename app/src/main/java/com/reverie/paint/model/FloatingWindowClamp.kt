/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

/**
 * 悬浮窗原点夹取的结果容器。
 *
 * 拖拽期每帧要对 6 个窗各夹一次; 复用一个容器, 避免每帧产生 Pair 与两次装箱
 * (Float 只有 -128..127 命中装箱缓存)。只在主线程使用, 用完立即取值, 不跨帧保存。
 */
class WindowOrigin {
    var x: Float = 0f
    var y: Float = 0f
}

/**
 * 悬浮窗「尚未定位」的哨兵坐标值。
 *
 * 内存初值与 SharedPreferences 历史数据统一用 `(-1f, -1f)` 表示尚未由用户或开窗居中定位。
 * 按拖把手夹取允许合法坐标在左沿或左上角出现负值 (例如左沿 `x = -352f`, 或横向笔刷窗左上角
 * `x = -6f, y = -13f`), 因此必须双轴整体比对哨兵, 绝不能把单轴 `< 0f` 或任意双轴 `< 0f`
 * 当作未定位。
 */
const val FLOATING_WINDOW_UNPOSITIONED = -1f

/**
 * 判断悬浮窗坐标 `(x, y)` 是否处于「尚未定位」哨兵状态。
 */
fun isFloatingWindowUnpositioned(x: Float, y: Float): Boolean =
    !x.isFinite() || !y.isFinite() ||
        (x == FLOATING_WINDOW_UNPOSITIONED && y == FLOATING_WINDOW_UNPOSITIONED)

/**
 * 判断悬浮窗坐标 `(x, y)` 是否已经定位 (包括合法的左沿/顶沿负坐标)。
 */
fun isFloatingWindowPositioned(x: Float, y: Float): Boolean =
    !isFloatingWindowUnpositioned(x, y)

/**
 * 悬浮窗拖把手几何常量 (dp)。
 *
 * 同一组数字被两侧消费, 改这里即可两边同时生效:
 * - ui 侧: 各窗拖把手的 Compose 尺寸 (DragPillHandle / 顶栏 / 侧握把)
 * - core 侧: [com.reverie.paint.core.PaintViewModel.clampQuickWindowsToSafeArea]
 *   在把手尚未测量 (首帧, 宿主测量早于子节点 place) 时的兜底夹取
 *
 * 放在 model 是因为 core 不能引用 ui, 而两侧都要用。
 */
object DragGripSpec {
    /** 顶部小横条把手: 颜色窗/OKLCH 窗展开态, 也是通用 DragPillHandle 的尺寸 */
    const val PILL_WIDTH_DP = 60f
    const val PILL_HEIGHT_DP = 16f

    /** 外置悬浮极简小横条热区尺寸 */
    const val EXTERNAL_PILL_WIDTH_DP = 64f
    const val EXTERNAL_PILL_HEIGHT_DP = 15f

    /** 参考窗顶栏 (展开态) */
    const val REFERENCE_TOP_BAR_HEIGHT_DP = 38f

    /** 参考窗收起态拖动条 */
    const val REFERENCE_STRIP_HEIGHT_DP = 28f

    /** 快捷操作窗展开态顶栏 */
    const val QUICK_ACTION_TOP_BAR_HEIGHT_DP = 24f

    /** 快捷图层面板展开态顶栏 */
    const val QUICK_LAYER_TOP_BAR_HEIGHT_DP = 38f

    /** 笔刷竖向胶囊: 顶部握把 */
    const val QUICK_BRUSH_TOP_WIDTH_DP = 42f
    const val QUICK_BRUSH_TOP_HEIGHT_DP = 20f

    /** 笔刷横向胶囊: 左端握把, 其左缘偏移等于胶囊行内留白 */
    const val QUICK_BRUSH_SIDE_WIDTH_DP = 14f
    const val QUICK_BRUSH_SIDE_HEIGHT_DP = 28f
    const val QUICK_BRUSH_SIDE_INSET_DP = 6f
}

/**
 * 悬浮小窗原点夹取的纯函数 (无 Android 依赖, 可单测)。
 *
 * 夹取对象是窗内拖把手, 不是整窗。窗体可以出屏, 把手必须还能抓住。
 *
 * 规则:
 * - parent 是绘画页布局尺寸, 不是 Configuration 上报的屏幕宽高。
 * - 把手矩形相对窗口原点: (gripLeft, gripTop, gripW, gripH), 单位与 parent 相同 (像素)。
 * - X 允许出屏, 但把手左右各留 keepInsidePx。把手比 keepInside 窄时整段留在父级内。
 * - 把手顶缘不能小于 0。下沿只留 keepY, 窗口下半部分可以超出底边。
 * - 布局尺寸非法 (<=0) 时原样返回, 不做夹取。
 *
 * 整窗就是把手时传入 gripLeft=0, gripTop=0, gripW=width, gripH=height。
 *
 * 「未定位哨兵」(x 与 y 同时 < 0, 常见 -1,-1) 的跳过逻辑由调用方 (PaintViewModel) 负责,
 * 统一通过 [isFloatingWindowPositioned] / [isFloatingWindowUnpositioned] 判定, 本函数不认识哨兵。
 *
 * 结果写入调用方持有的 [out] 并原样返回 (便于链式取值), 热路径请复用同一个容器。
 */
fun clampPlacedWindowOrigin(
    x: Float,
    y: Float,
    parentW: Float,
    parentH: Float,
    gripLeft: Float,
    gripTop: Float,
    gripW: Float,
    gripH: Float,
    keepInsidePx: Float,
    out: WindowOrigin,
): WindowOrigin {
    if (parentW <= 0f || parentH <= 0f) {
        out.x = x
        out.y = y
        return out
    }
    val safeGripW = gripW.coerceAtLeast(0f)
    val safeGripH = gripH.coerceAtLeast(0f)
    val keepX = keepInsidePx.coerceIn(1f, safeGripW.coerceAtLeast(1f))
    val keepY = keepInsidePx.coerceIn(1f, safeGripH.coerceAtLeast(1f))
    val minGripX = keepX - safeGripW
    val maxGripX = (parentW - keepX).coerceAtLeast(minGripX)
    val minGripY = 0f
    val maxGripY = (parentH - keepY).coerceAtLeast(minGripY)
    val gripX = (x + gripLeft).coerceIn(minGripX, maxGripX)
    val gripY = (y + gripTop).coerceIn(minGripY, maxGripY)
    out.x = gripX - gripLeft
    out.y = gripY - gripTop
    return out
}

/**
 * 悬浮面板相对屏幕边缘的锚点。
 *
 * 屏幕旋转、分屏或窗口尺寸变化时，面板不再按固定左上角像素位置挤压，而是以距离最近的两条屏幕边缘
 * （左/右 + 顶/底）及对应边距（像素）作为参考进行重定位：
 * - [anchorRight] == false 时 [marginX] 为面板左缘距宿主左缘的距离；为 true 时为面板右缘距宿主右缘的距离。
 * - [anchorBottom] == false 时 [marginY] 为面板顶缘距宿主顶缘的距离；为 true 时为面板底缘距宿主底缘的距离。
 * - 用户主动将面板拖至屏幕边缘之外藏边时，允许边距为负值，解析时回退到把手安全夹取。
 */
data class FloatingEdgeAnchor(
    val anchorRight: Boolean,
    val anchorBottom: Boolean,
    val marginX: Float,
    val marginY: Float,
) {
    fun encode(): String =
        "${if (anchorRight) 'R' else 'L'}:$marginX,${if (anchorBottom) 'B' else 'T'}:$marginY"

    companion object {
        fun decode(raw: String?): FloatingEdgeAnchor? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(',')
            if (parts.size != 2) return null
            val xPart = parts[0].trim()
            val yPart = parts[1].trim()
            if (xPart.length < 3 || yPart.length < 3 || xPart[1] != ':' || yPart[1] != ':') return null
            val anchorRight = when (xPart[0]) {
                'R' -> true
                'L' -> false
                else -> return null
            }
            val anchorBottom = when (yPart[0]) {
                'B' -> true
                'T' -> false
                else -> return null
            }
            val marginX = xPart.substring(2).toFloatOrNull() ?: return null
            val marginY = yPart.substring(2).toFloatOrNull() ?: return null
            if (!marginX.isFinite() || !marginY.isFinite()) return null
            return FloatingEdgeAnchor(
                anchorRight = anchorRight,
                anchorBottom = anchorBottom,
                marginX = marginX,
                marginY = marginY,
            )
        }
    }
}

/**
 * 根据当前坐标、面板尺寸与宿主尺寸捕获最近边缘锚点。
 * 宿主尺寸非法或坐标为未定位哨兵时返回 null。
 */
fun captureEdgeAnchor(
    x: Float,
    y: Float,
    panelW: Float,
    panelH: Float,
    parentW: Float,
    parentH: Float,
): FloatingEdgeAnchor? {
    if (parentW <= 0f || parentH <= 0f || isFloatingWindowUnpositioned(x, y)) return null
    val safeW = panelW.coerceAtLeast(0f)
    val safeH = panelH.coerceAtLeast(0f)
    val distLeft = x
    val distRight = parentW - (x + safeW)
    val anchorRight = distRight < distLeft
    val marginX = if (anchorRight) distRight else distLeft

    val distTop = y
    val distBottom = parentH - (y + safeH)
    val anchorBottom = distBottom < distTop
    val marginY = if (anchorBottom) distBottom else distTop

    return FloatingEdgeAnchor(
        anchorRight = anchorRight,
        anchorBottom = anchorBottom,
        marginX = marginX,
        marginY = marginY,
    )
}

/**
 * 在新的宿主尺寸下，根据 [anchor] 重新解析面板原点并执行安全夹取。
 *
 * - 当边距非负（面板原本在屏内）且面板尺寸不超过宿主尺寸时，保证整窗完全留在屏幕内，不会半截出屏。
 * - 当面板超出缩窄后的宿主尺寸，或用户主动将面板藏出屏外（负边距）时，退回 [clampPlacedWindowOrigin] 保证把手可抓。
 */
fun resolveEdgeAnchor(
    anchor: FloatingEdgeAnchor,
    panelW: Float,
    panelH: Float,
    parentW: Float,
    parentH: Float,
    gripLeft: Float,
    gripTop: Float,
    gripW: Float,
    gripH: Float,
    keepInsidePx: Float,
    out: WindowOrigin,
): WindowOrigin {
    if (parentW <= 0f || parentH <= 0f) {
        out.x = if (anchor.anchorRight) 0f else anchor.marginX
        out.y = if (anchor.anchorBottom) 0f else anchor.marginY
        return out
    }
    val safeW = panelW.coerceAtLeast(0f)
    val safeH = panelH.coerceAtLeast(0f)
    val rawX = if (anchor.anchorRight) parentW - safeW - anchor.marginX else anchor.marginX
    val rawY = if (anchor.anchorBottom) parentH - safeH - anchor.marginY else anchor.marginY

    clampPlacedWindowOrigin(
        rawX, rawY, parentW, parentH, gripLeft, gripTop, gripW, gripH, keepInsidePx, out,
    )
    if (anchor.marginX >= 0f && safeW <= parentW) {
        out.x = rawX.coerceIn(0f, parentW - safeW)
    }
    if (anchor.marginY >= 0f && safeH <= parentH) {
        out.y = rawY.coerceIn(0f, parentH - safeH)
    }
    return out
}

/**
 * 悬浮小窗折叠/展开切换时的位置锚定策略。
 * - [TOP_GRIP]: 竖条模式（顶部横向抓握条），切换时顶缘固定在抓握条所在 Y，水平按贴边/居中对齐。
 * - [TOP_CENTER]: 顶部外置居中横条模式，切换时始终以顶缘正中横条位置对称对齐，不向左右贴边吸附。
 * - [LEFT_GRIP]: 横条模式（左侧纵向抓握条），切换时左缘固定在抓握条所在 X，垂直居中对齐。
 * - [TOP_LEFT]: 多列网格模式（左上角折叠入口），切换时固定左上角原点。
 */
enum class FloatingCollapseAnchorMode {
    TOP_GRIP,
    TOP_CENTER,
    LEFT_GRIP,
    TOP_LEFT,
}

/**
 * 计算悬浮小窗在折叠/展开引起尺寸从 ([oldW], [oldH]) 变为 ([newW], [newH]) 时的目标左上角原点，
 * 使折叠胶囊落回触发折叠的抓握条（横条/竖条）位置，并在合法范围内贴合宿主边界。
 */
fun resolveCollapseTransitionOrigin(
    originX: Float,
    originY: Float,
    oldW: Float,
    oldH: Float,
    newW: Float,
    newH: Float,
    parentW: Float,
    parentH: Float,
    edgeSnapThresholdPx: Float,
    mode: FloatingCollapseAnchorMode,
    out: WindowOrigin,
): WindowOrigin {
    val rawX: Float
    val rawY: Float
    when (mode) {
        FloatingCollapseAnchorMode.TOP_GRIP -> {
            rawY = originY
            val distLeft = originX
            val distRight = parentW - (originX + oldW)
            rawX = when {
                parentW > 0f && distRight < distLeft && distRight <= edgeSnapThresholdPx ->
                    originX + oldW - newW
                distLeft <= edgeSnapThresholdPx -> originX
                else -> originX + (oldW - newW) / 2f
            }
        }
        FloatingCollapseAnchorMode.TOP_CENTER -> {
            rawX = originX + (oldW - newW) / 2f
            rawY = originY
        }
        FloatingCollapseAnchorMode.LEFT_GRIP -> {
            rawX = originX
            rawY = originY + (oldH - newH) / 2f
        }
        FloatingCollapseAnchorMode.TOP_LEFT -> {
            rawX = originX
            rawY = originY
        }
    }
    out.x = if (parentW > 0f && newW <= parentW) {
        rawX.coerceIn(0f, parentW - newW)
    } else {
        rawX.coerceAtLeast(0f)
    }
    out.y = if (parentH > 0f && newH <= parentH) {
        rawY.coerceIn(0f, parentH - newH)
    } else {
        rawY.coerceAtLeast(0f)
    }
    return out
}
