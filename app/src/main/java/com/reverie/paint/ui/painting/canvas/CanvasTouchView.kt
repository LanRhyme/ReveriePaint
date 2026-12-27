/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import androidx.compose.runtime.MutableState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.core.stylus.FrontBufferProbe
import com.reverie.paint.core.stylus.UniversalKalmanPredictor
import com.reverie.paint.model.*
import com.reverie.paint.ui.theme.parseColor
import android.graphics.PorterDuff
import com.reverie.paint.perf.FbGeomLog
import com.reverie.paint.perf.PerfHud
import kotlin.math.hypot

/** 单帧最多绘制的像素网格线条数, 超过则跳过网格 (防极端缩放下的掉帧) */
internal const val MAX_VISIBLE_GRID_LINES = CanvasDecorGeometry.MAX_VISIBLE_GRID_LINES
internal const val DYNAMIC_GUIDE_ABORT_FRAME = -1

// ---- 分格工具手势常量 ----
internal const val PANEL_DRAG_NONE = 0        // 无手势
internal const val PANEL_DRAG_HANDLE = 1      // 选中格角手柄拖形
internal const val PANEL_DRAG_EDGE = 2        // 共享边间隔拖动 (两格联动)
internal const val PANEL_DRAG_BODY = 3        // 格体拖移 (多选时整组)
internal const val PANEL_DRAG_BODY_PENDING = 4 // 未选中态压在格上: UP 无位移=点选, 位移=拖移
internal const val PANEL_DRAG_CREATE = 6      // 建格模式空白/缝隙拖拽: 贯穿切或建格
internal const val PANEL_DRAG_MARQUEE = 7     // 长按后拖动框选多选
internal const val PANEL_DRAG_CONSUMED = 8    // 双击进格已消费, 本手势不再处理
internal const val PANEL_DRAG_DIVIDE = 9      // 切分模式拖刀 (画布任意处起笔)
internal const val PANEL_DRAG_DIVIDE_PENDING = 10 // 切分模式压在格体: 等长按; slop 后转 DIVIDE
internal const val PANEL_DRAG_EDGE_MIDPOINT = 11 // 选中格边中点手柄拖动: 平行推拉整条边

/** 长按弹菜单延迟 (与系统长按观感一致) */
internal const val PANEL_LONG_PRESS_MS = 480L
/** 双击进格: 两次 DOWN 同一格体的最大间隔 */
internal const val PANEL_TAP_MS = 300L
/** 轻点判定 (屏幕 dp, 与 FILL/MAGICWAND 的 tap 阈值同族) */
internal const val PANEL_TAP_SLOP_DP = 12f
/** 建格最小拖划 (dp 屏幕距离): 小于此位移按"点空白"处理不建格 (tap slop 只管点击判定)。 */
internal const val PANEL_CREATE_MIN_DP = 24f
/** 共享边拖动的最小边长 (面积下限 8²=64px², 与引擎侧 MIN_PANEL_AREA 对齐) */
internal const val PANEL_MIN_EDGE = 8f
internal const val PANEL_MIN_AREA = 64f
/** 共享边判定: 角点重合容差 (doc px) */
internal const val PANEL_SHARED_EDGE_TOL = 1.5f
/** 吸附磁吸阈值 (dp 屏幕距离, 换算 doc): gutter 对齐与边框标尺共用 */
internal const val PANEL_SNAP_TOLERANCE_DP = 8f
/** 平行吸附角度容差 (弧度): 与目标方向差 < 2.5° 时吸附到精确平行 (角点拖形/共享边拖动共用) */
internal val PANEL_PARALLEL_SNAP_ANGLE_RAD = Math.toRadians(2.5).toFloat()
/** 切分线两端延伸兜底 (dp 屏幕距离, 换算 doc): 差一点没划到也能切 (见 segmentCutsQuad) */
internal const val PANEL_DIVIDE_EXTEND_DP = 12f

/**
 * 镜像缓冲的初始容量。实际分支数由当前对称配置决定 (旋转对称最多 35 支, 36 轴万花筒
 * 最多 71 支), 由 [ensureMirrorBranches] 按需扩容; 实时镜像另受
 * [PaintViewModel.MIRROR_BRANCH_COUNT] 限制, 超出的整笔改走抬笔重放。
 */
private const val INITIAL_MIRROR_BRANCH_CAPACITY = 8

internal const val SYMMETRY_SAMPLE_STRIDE = PaintViewModel.STROKE_SAMPLE_STRIDE_WITH_TIME

/**
 * C3-2 · 场通路的文档像素预算上限(源纹理 + 场纹理各留一份, 4M px 文档 ≈ 16MB + 8MB)。
 *
 * 注: 真正生效的预算由 [fieldPathBudgetPx] 动态给出 —— 它再叠加"堆上限 / 每像素 32B"的
 * 安全约束(见 [MemoryBudget])。这里的常量只是历史硬上限, 不是最终值。
 */
internal const val FIELD_PATH_MAX_PX = 4L * 1024L * 1024L

/** C3-2 · 低内存设备的场通路预算(压到 1/4; 超预算直接走经典路径, 宁可慢也不逼近 OOM)。 */
internal const val FIELD_PATH_MAX_PX_LOW_RAM = 1L * 1024L * 1024L

/**
 * 经典路径"单帧多补点一次提交"的批缓冲步长: `(fx, fy, tx, ty, strength, mode)` ——
 * 与 JNI `liquifyDabs` 同序(见 [`LiquifyPath.packDab`], 布局由单测守门)。
 */
internal const val LIQUIFY_BATCH_STRIDE = LiquifyPath.DAB_STRIDE

/**
 * 引擎队列积压背压阈值: `pendingCoreOps` 超过它时, 本帧不再推进新的液化补点。
 *
 * 高压拖动时引擎每帧要跑多个补点 + 一次渲染; 若输入侧继续无条件推进, 任务队列会越积越长,
 * 用户观感就是"越拖越卡、抬笔后画面还在继续变形"(无响应)。宁可追赶慢一点, 也不让队列雪崩。
 */
internal const val LIQUIFY_ENGINE_BACKLOG_LIMIT = 8

/** B4 · 静止降频: 交互结束后多久把帧率请求降回 [IDLE_FRAME_RATE_HZ]。 */
internal const val IDLE_DOWNCLOCK_MS = 1500L

/** B4 · 静止时请求的帧率(Hz): 不画的时候没必要把屏幕钉在 144Hz 上。 */
internal const val IDLE_FRAME_RATE_HZ = 60f

/** 50% 面板避让：进入半径 = 32dp + 笔刷屏幕半径。 */
internal const val EVADE_ENTER_DP = 32f

/** 50% 面板避让：离开半径 = 40dp + 笔刷屏幕半径（32dp + 8dp 双向滞后）。 */
internal const val EVADE_EXIT_DP = 40f

/** 抬笔后保持 50% 的延续窗口，消除高频排线/点画时的 50% <-> 100% 闪烁。 */
internal const val POST_UP_CONTINUATION_MS = 80L

/** Phase 5 · C3-2: 本地补点列表的步长(px, py, nx, ny, mode, strength, size)。 */
internal const val FIELD_DAB_STRIDE = 7

/**
 * 画世界 / Procreate 架构原生触控引擎 (CanvasTouchView)
 *
 * 核心架构设计：
 * 1. 硬件级光标渲染：在 View.onDraw 中直接通过 GPU Canvas 绘制笔刷光标环，彻底消除 Compose 每秒 480 次重组开销；
 * 2. 手/笔职责分流 (Huashijie Model)：手写笔落笔负责 100% 绘画，手指负责 100% 画布手势导航 (单指平移 / 双指缩放旋转 / 双指轻点撤销 / 长按吸色)；
 * 3. 悬停抗干扰：悬停事件由硬件独立驱动，绝不独占事件分发，手指手势与空中悬停 100% 并发无阻碍；
 * 4. 连续几何变换：跨碎片会话保持 + 两指近邻欧氏距离配对，0 延迟、0 门槛满帧响应。
 */
class CanvasTouchView(context: Context) : View(context), CanvasViewHost {

    /** 前缓冲真墨呈现 (续 #81), 渲染线程通过 [PaintViewModel.realInkSink] 回调它。 */
    internal val realInk = RealInkController(this)

    var vm: PaintViewModel? = null
        set(value) {
            val old = field
            if (old === value) return
            if (old != null) unbindCanvasHost()
            field = value
            if (isAttachedToWindow) bindCanvasHost()
        }

    private fun bindCanvasHost() {
        lastUiClipVersion = -1
        val owner = vm ?: return
        owner.activeTouchView?.takeIf { it !== this }?.unbindCanvasHost()
        owner.attachCanvasHost(this, realInk) { scheduleSnapshotRebuild() }
    }

    var tool: Tool = Tool.BRUSH
        set(value) {
            if (field != value) {
                field = value
                clearPredictionState(triggerInvalidate = true)
                abortVectorInk()
                if (strokeStarted) {
                    vm?.let { cancelActiveStroke(it) }
                    strokeStarted = false
                }
                if (value != Tool.PICKER && !isLongPressPickerActive) {
                    pickerActive?.value = false
                    layerSampler = null
                }
                if (value != Tool.PANEL) {
                    // 离开分格工具: 收长按菜单并作废任何进行中的分格手势, 切分模式复位回建格
                    panelInteraction?.dismissMenu()
                    cancelPanelGesture()
                    vm?.panelDivideMode = false
                }
                // 12 条强制复位路径之一：切换工具。
                vm?.let { clearAllEvasionState(it) }
                // 工具切换必须刷新协同门控镜像: applyTool 切走/切回 PLUGIN 时 core 的标志可能还没跟上
                vm?.refreshPluginStrokeCapability()
            }
        }
    var tfState: TransformState? = null

    /** 分格工具手势 ↔ 覆盖层共享预览状态 (CanvasView remember 后注入; null = 未接分格 UI)。 */
    internal var panelInteraction: PanelInteractionState? = null
    var docBitmap: Bitmap? = null

    internal val quickShapePath = QuickShapePath()
    internal val shapeHoldInput = QuickShapeInput()
    internal val quickShapeHold = Runnable { recognizeHeldShape() }

    internal var cachedDriver: com.reverie.paint.core.stylus.StylusDriver? = null

    // S Pen 悬停期间侧键状态追踪: 仅在按钮按下/释放边沿把 hover 事件喂给驱动层,
    // 避免每次悬停移动都走按钮状态机 (热路径零分配: 只做位比较, 无对象创建)。
    private var lastHoverButtonState = 0

    // 纸张摩擦音效的速度追踪 (文档坐标); lastSoundTimeMs == 0L 表示笔画尚无历史点
    internal var lastSoundDocPos = Offset.Zero
    internal var lastSoundTimeMs = 0L

    // 侧键按住=临时橡皮 (Samsung Notes 语义): 仅在笔接触的事件流中更新, 抬笔后由下一次落笔重判
    internal var heldContactTool: Tool? = null
    internal var tempEraseActive = false

    // 物理橡皮擦末端 (TOOL_TYPE_ERASER, 施德楼/Surface/Wacom EMR 笔尾): 倒转笔身时直接生效为橡皮
    internal var physicalEraserActive = false

    /** 绘画路径的生效工具: 侧键按住或物理橡皮擦末端时强制橡皮, 文本图层锁定期间保持 TEXT, 其余时刻跟随 UI 工具。 */
    internal fun effTool(): Tool {
        val override = when {
            physicalEraserActive -> Tool.ERASER
            heldContactTool != null -> heldContactTool
            tempEraseActive -> Tool.ERASER
            else -> null
        }
        return if (override == null || (override == Tool.ERASER && vm?.isCurrentLayerText == true)) tool else override
    }

    var viewW: Int = 1
    var viewH: Int = 1
    override var canvasZoom: Float = 1f
    @Volatile override var canvasRotation: Float = 0f
    override var canvasPanX: Float = 0f
    override var canvasPanY: Float = 0f
    override var canvasFitScale: Float = 1f
    internal val minimumCanvasZoom: Float
        get() = CanvasFit.minimumZoom(vm?.isInfiniteCanvas == true, canvasFitScale)

    /**
     * 视图翻转 (仅镜像显示, 不触碰像素)。与 canvasZoom/Rotation/Pan 同属视图状态:
     * 开启时位图绕画布中心镜像绘制, 坐标反算走 [CanvasViewTransform] 的 signX/signY,
     * 于是"看到哪就画到哪"依旧成立 —— 而完全翻转要逐层镜像像素, 图层多时会卡。
     */
    var canvasFlipX: Boolean = false
    var canvasFlipY: Boolean = false

    var onTransform: ((zoom: Float, rotation: Float, panX: Float, panY: Float) -> Unit)? = null

    /** 旋转进入 90° 倍数吸附区时回调 (视觉反馈: 高亮角度 HUD), 参数为当前吸附后角度 */
    var onRotationSnap: ((rotation: Float) -> Unit)? = null
    var onTextRequested: ((x: Float, y: Float) -> Unit)? = null
    var onPolyPoint: ((Offset) -> Unit)? = null
    var onPolyPopPoint: (() -> Unit)? = null
    internal var isPolyPointPendingOnTouch = false
    internal var shapeCreatedOnCurrentTouch = false
    internal var gradientCreatedOnCurrentTouch = false
    var onCropRect: ((Rect?) -> Unit)? = null

    var liveShapeStart: MutableState<Offset?>? = null
    var liveShapeEnd: MutableState<Offset?>? = null
    var measureStart: MutableState<Offset?>? = null
    var measureEnd: MutableState<Offset?>? = null
    /** 测量工具当前激活的手柄: 0 表示起点, 1 表示终点, -1 表示新建或未命中手柄 */
    internal var activeMeasureHandle: Int = -1
    var wandFlash: MutableState<Offset?>? = null
    var pickerActive: MutableState<Boolean>? = null
    var pickerScreenPos: MutableState<Offset>? = null
    var pickerInitialColor: MutableState<Color>? = null
    var pickerCurrentColor: MutableState<Color>? = null
    internal var layerSampler: LayerColorSampler? = null
    var liveSelectionPath: MutableState<Path?>? = null

    var fillTolerance: Int = 24
    var gradientType: Int = 0
    var liquifyStrength: Float = 0.9f
    var liquifyHardness: Float = 0.5f
    var liquifyBrushSize: Float = 60f

    /** True while any full-screen overlay panel is open (see isHoverOverUi). */
    @Volatile
    var overlayPanelsOpen: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                // 12 条强制复位路径之一：打开任一模态/半模态覆盖面板。
                if (value) vm?.let { clearAllEvasionState(it) }
            }
        }
    var liquifyMode: Int = 0
    @Volatile
    var frontBufferOverlay: FrontBufferPreviewOverlay? = null
        set(value) {
            if (field !== value) {
                abortAndClearRealInk()
                vm?.let { clearAllEvasionState(it) }
            }
            field = value
            value?.realInk = realInk
        }

    // 滤镜实时调节与手势驱动
    @Volatile
    var filterSessionActive: Boolean = false
    var onFilterSlideDelta: ((Float) -> Unit)? = null
    var onFilterHoldingCompare: ((Boolean) -> Unit)? = null
    internal var isFilterComparing = false
    internal var filterTouchStartX = 0f
    internal var filterTouchStartY = 0f
    internal var isFilterDragging = false
    internal val filterLongPressRunnable = Runnable {
        if (filterSessionActive && !isFilterDragging && !isTransformActive && fingerCount <= 1) {
            isFilterComparing = true
            onFilterHoldingCompare?.invoke(true)
        }
    }

    internal val density = context.resources.displayMetrics.density

    // 3D 参考图层交互状态
    internal var touch3DStartX = 0f
    internal var touch3DStartY = 0f
    internal var touch3DIsPinch = false
    internal var touch3DPinchDist = 0f
    internal var touch3DMidX = 0f
    internal var touch3DMidY = 0f
    internal var touch3DStartState: com.reverie.paint.model.Model3DState? = null
    /** 骨骼模式下上一次点中骨骼的时间戳 (连点同一根骨头 = 归零该骨骼) */
    internal var lastBoneTapTime = 0L
    internal val canvas3DDrawer = com.reverie.paint.core.gl3d.Canvas3DDrawer()

    // 触控交互锁 (手指接触期间，阻止外部 Compose 状态回冲覆盖)
    @Volatile override var isInteracting = false

    /** 渲染线程会读它, 判断这一笔还能不能留在前缓冲。 */
    @Volatile override var isTransformActive = false
    var isPinchMotion = false

    /**
     * 双指专用"旋转已成运动"标记。
     *
     * 只用于抑制双指轻点撤销 (及双指连续撤销), **不参与三指重做的门控** —— 三指重做继续
     * 只看 [isPinchMotion] (即改动前的三项旧判据), 因此三指路径逐点等价; 同时"双指落指
     * 阶段的抖动"也不会再把随后落下的第三指轻点重做挡掉。
     */
    internal var isTwoFingerRotation = false

    // 本地硬件光标状态 (0 Compose 开销)
    /** 局部失效时并入标尺块(debug 标尺专用; 正式版 [PerfHud.fillHudBounds] 恒 false)。 */
    internal val hudBoundsScratch = android.graphics.Rect()

    /** B4 · 静止降频: 当前是否已请求"面板最高帧率", 以及静止计时。 */
    internal var frameRateHigh = true
    internal val idleDownclockRunnable = Runnable { downclockWhenIdle() }

    // 热路径零分配 (AGENTS.md §4.4): 同 predictedScreenX/Y, 可空 Offset 拆双 Float + NaN。
    // 悬停/触控每事件赋值, 原 Offset? 写法每次装箱。
    internal var localCursorX: Float = Float.NaN
    internal var localCursorY: Float = Float.NaN
    internal val hasLocalCursorPos: Boolean
        get() = !localCursorX.isNaN() && !localCursorY.isNaN()

    internal var localIsHovering = false
    internal var localIsTouching = false

    val lastKnownCursorScreenPos: androidx.compose.ui.geometry.Offset?
        get() = if (hasLocalCursorPos && (localIsHovering || localIsTouching)) {
            androidx.compose.ui.geometry.Offset(localCursorX, localCursorY)
        } else null

    /** 运笔中 (孔洞掩码构建据此推迟到抬笔后)。 */
    internal val strokeInProgress: Boolean get() = localIsTouching

    /** H-1: 前缓冲孔洞掩码 (几何变化后在后台构建, 落笔只取现成的)。 */
    internal val holeMasks by lazy(LazyThreadSafetyMode.NONE) { FrontBufferHoleMaskBuilder(this) }

    // compose ([FrontBufferHolePolicy.MODE_COMPOSE]): 前缓冲重放的静态覆盖层 (像素网格 / 绘图辅助线),
    // 与窗口同一组绘制函数录成 Picture。只在覆盖层状态变了时重录 (空闲帧里, 不在落笔路径上)。
    internal val composeDecorRecorder by lazy(LazyThreadSafetyMode.NONE) { FrontBufferDecorRecorder(this) }
    internal var composeDecor: FrontBufferDecor? = null
    internal var localPressure = 1f
    internal var localCursorAngle = 0f
    internal var lastCursorMoveDocX = Float.NaN
    internal var lastCursorMoveDocY = Float.NaN

    // 硬件加速直出渲染 Paint
    var checkerboardPaint: Paint? = null
    internal val pixelGridPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 0f
    }
    internal var pixelGridShader: Any? = null
    internal var pixelGridShaderFailed = false
    internal val pixelGridShaderPaint = Paint().apply {
        style = Paint.Style.FILL
    }
    internal val directBitmapPaint = Paint().apply {
        isFilterBitmap = true
        isDither = true
    }

    // 光标绘制 Paint (超细精细发丝线条)
    internal val cursorPaintBlack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = android.graphics.Color.argb(130, 0, 0, 0)
    }
    internal val cursorPaintWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
        color = android.graphics.Color.argb(240, 255, 255, 255)
    }
    internal val crosshairPaintBlack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = android.graphics.Color.argb(120, 0, 0, 0)
    }
    internal val crosshairPaintWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f * density
        color = android.graphics.Color.argb(255, 255, 255, 255)
    }
    // 笔刷轮廓复用 Path 与专用 Paint (纯黑单层描边，不带白色)
    internal val brushOutlinePath = android.graphics.Path()
    internal val brushOutlinePaintBlack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.4f * density
        color = android.graphics.Color.argb(190, 0, 0, 0)
    }

    // 动态辅助吸附导引线: 画笔在 DynamicGuidePainter 里 (前缓冲 GL 线程另持一个实例)
    internal val dynamicGuidePainter = DynamicGuidePainter(density)
    internal val dynamicGuideSeg = FloatArray(DynamicGuidePainter.SEG_SIZE)

    var drawingGuidePanelOpen = false
    internal var currentStrokeDocPos = Offset.Zero
    internal var isSymmetryUndoMacroOpen = false

    // 绘制状态 (手写笔专属)
    internal var strokeTool: Tool? = null
    internal var strokeStarted = false
        set(value) {
            if (value && !field) strokeTool = effTool()
            field = value
            if (!value) strokeTool = null
            // 绘画态优先协议的唯一真源：面板据此决定是否被动避让。
            vm?.isStrokeSessionActive = value
        }
    /**
     * s13-C5: 本笔被笔画中的撤销/重做中止 ([abortActiveStrokeForHistory])。抬笔前的后续移动
     * 不再迟到起笔 (否则撤销后笔尖继续移动会画出一条新笔画); 落笔 / 抬笔时复位。
     */
    internal var strokeAbortedUntilUp = false
    internal var vectorInk: VectorInkGesture? = null
    internal var toolBlockedUntilUp = false

    /** 插件落笔回调 (A1) 的手势侧状态: 整笔复用一份批缓冲, 宿主落笔线程永不等待 JS */
    internal val pluginStroke = PluginStrokeGestureState()

    internal var firstDocPos = Offset.Zero
    internal var shapeEndDocPos = Offset.Zero
    internal var tapToolDownScreenPos = Offset.Zero
    internal var liveToleranceAdjusting = false
    internal var liveToleranceAnchorScreenX = 0f
    internal var liveToleranceBase = 16
    internal var liveToleranceCurrent = 16
    internal var previousSinglePos = Offset.Zero
    internal var priorStrokeScreenPos = Offset.Zero
    // 本帧已用于避让评估的屏幕包络（含历史/辅助点），供预测点并入后二次评估。
    internal var evasionEnvL = 0f
    internal var evasionEnvT = 0f
    internal var evasionEnvR = 0f
    internal var evasionEnvB = 0f
    internal var hasEvasionEnv = false
    internal val lassoPoints = mutableListOf<Offset>()
    internal var lastLassoPreviewNs = 0L
    // Phase 5 · C3-2 (docs/LIQUIFY-C3-FIELD-PLAN.md §3): 场通路的"拖动期零引擎解算"状态。
    // 拖动期不调 liquify()、不收 rebase、不物化 —— 位移只在 GPU 场里累加; 抬笔回读一次落盘。
    /** 本段手势是否走"GPU 场一次性落盘"。 */
    internal var liquifyFieldGesture = false

    /** 本段手势的补点(7 float/补点, 见 [FIELD_DAB_STRIDE]); 抬笔回读失败时用它重放给引擎。 */
    internal var liquifyDabBuf = FloatArray(0)
    internal var liquifyDabCount = 0

    /**
     * 经典路径的**批量提交**缓冲(复用, 每补点 [LIQUIFY_BATCH_STRIDE] 个 float)。
     *
     * 以前每个补点一次 `v.liquify()` = 一次 `runCore` post + 一次 `scheduleRender`; 大笔刷
     * 快拖时一帧 8~16 个补点就有 8~16 个任务压进引擎队列。现在一帧只 post 一次, 由引擎线程
     * 内循环调用 JNI(顺序与语义逐点不变), 队列长度与渲染调度次数都降到 1/8~1/16。
     */
    internal var liquifyBatchBuf = FloatArray(LIQUIFY_BATCH_STRIDE * 64)

    /** 受影响文档矩形(各补点影响圆的并集): 覆盖层绘制范围 + 抬笔回读范围都用它。 */
    internal var lqAffectedL = Float.MAX_VALUE
    internal var lqAffectedT = Float.MAX_VALUE
    internal var lqAffectedR = -Float.MAX_VALUE
    internal var lqAffectedB = -Float.MAX_VALUE

    /**
     * 相位 8: 上一次推给覆盖层的绘制矩形(整数, 文档坐标), null = 还没推过。
     *
     * 与推给引擎的"预览基座"矩形是**同一个值**(见 [LiquifyPath.previewRect]) —— 两者逐像素
     * 一致才不会有"被挖掉却没人补"(露背景线框)或"没被挖却在叠加"(深色描边)的差值环。
     */
    internal var liquifyDrawRect: IntArray? = null
    internal var liquifyWholeLayerRect: IntArray? = null

    /** 基座推进策略: 只跟到覆盖层"已上屏"的那一帧, 永远不领先(见 [LiquifyPreviewBasePolicy])。 */
    internal val liquifyBasePolicy = LiquifyPreviewBasePolicy()

    /** 读取"覆盖层已上屏矩形"的复用缓冲(热路径零分配)。 */
    internal val liquifyCommittedScratch = IntArray(4)

    // Phase 3A/3B: 液化交互态会话(latest-state-wins 状态机 + backlog 计数), 取代原先散落的
    // liquifyPrevPos / liquifyPendingTo / liquifyInputSinceFlush / liquifyMaxDabsPerFlush 字段。
    internal val liquifySession = LiquifyInteractionSession()
    internal var liquifyFlushPosted = false
    internal val liquifyFlushRunnable = Runnable { flushLiquifyPending() }
    internal var liquifyHoldTimeMs = 0L
    internal val liquifyHoldRunnable = object : Runnable {
        override fun run() {
            val v = vm ?: return
            if (!strokeStarted || effTool() != Tool.LIQUIFY || liquifyMode !in 1..4 ||
                !isAttachedToWindow || !hasWindowFocus()) return
            val now = android.os.SystemClock.uptimeMillis()
            val dt = (now - liquifyHoldTimeMs).coerceIn(0L, 40L)
            liquifyHoldTimeMs = now
            if (!liquifySession.hasPending && (lastLiquifyEventTimeMs == 0L || now - lastLiquifyEventTimeMs >= 40L) &&
                v.pendingCoreOps.get() <= LIQUIFY_ENGINE_BACKLOG_LIMIT && dt > 0L && liquifyPressureFactor() > 0f) {
                liquifyFlushNow(v, forceFull = false)
                val x = liquifySession.renderedX
                val y = liquifySession.renderedY
                val strength = liquifyStrength * liquifyPressureFactor() * dt / 1000f
                val guide = v.drawingGuide
                val hasSymmetry = guide.mode == GuideMode.SYMMETRY && guide.assistedDrawing
                val symCount = if (hasSymmetry) {
                    guide.writeSymmetricPoints(x, y, v.docWidth, v.docHeight, symScratchX, symScratchY)
                } else {
                    0
                }
                if (liquifyFieldGesture) {
                    emitSingleLiquifyDab(v, x, y, x, y, liquifyMode, strength, 0)
                    for (b in 0 until symCount) {
                        val sx = symScratchX[b]
                        val sy = symScratchY[b]
                        val symMode = LiquifyPath.mirroredMode(liquifyMode, guide.isSymmetricBranchReflected(b))
                        emitSingleLiquifyDab(v, sx, sy, sx, sy, symMode, strength, 0)
                    }
                    LiquifyGlesPreview.publishDabs()
                    val rect = liquifyWholeLayerRect ?: LiquifyPath.previewRect(
                        lqAffectedL, lqAffectedT, lqAffectedR, lqAffectedB, v.docWidth, v.docHeight,
                    )
                    if (rect != null) {
                        liquifyDrawRect = rect
                        LiquifyGlesPreview.pushDrawRect(
                            rect[0].toFloat(), rect[1].toFloat(), rect[2].toFloat(), rect[3].toFloat(),
                        )
                    }
                    postInvalidateOnAnimation()
                } else if (symCount == 0) {
                    v.liquify(x, y, x, y, liquifyMode, strength.toDouble())
                } else {
                    var batchCount = emitSingleLiquifyDab(v, x, y, x, y, liquifyMode, strength, 0)
                    for (b in 0 until symCount) {
                        val sx = symScratchX[b]
                        val sy = symScratchY[b]
                        val symMode = LiquifyPath.mirroredMode(liquifyMode, guide.isSymmetricBranchReflected(b))
                        batchCount = emitSingleLiquifyDab(v, sx, sy, sx, sy, symMode, strength, batchCount)
                    }
                    v.liquifyBatch(liquifyBatchBuf, batchCount)
                }
            }
            postOnAnimation(this)
        }
    }

    // Phase 6(手感/误触): 液化手势是否进行中 —— 多指误触保护与端到端延迟推导都靠它
    internal val isLiquifyGestureActive: Boolean
        get() = strokeStarted && effTool() == Tool.LIQUIFY

    /** Phase 6: 最近一次液化输入事件的时间戳(event.eventTime, uptime 基准), 用于延迟读数。 */
    internal var lastLiquifyEventTimeMs = 0L

    /** Phase 6: 本段液化手势是否有笔压输入(手写笔/橡皮端) —— 手指路径不参与压力调制。 */
    internal var liquifyPressureActive = false
    // Liquify V2 · Phase 2 (docs/LIQUIFY-V2-PLAN.md §4): 覆盖层局部失效所需的"光标环本帧位置"
    // (屏幕坐标)。环由本类 onDraw 画在同一张画布上, 因此局部重绘必须把环的前后位置一并失效,
    // 否则环的旧位置会留下残影。全部只在 UI 线程读写。
    internal var lqRingValid = false
    internal var lqRingCx = 0f
    internal var lqRingCy = 0f
    internal var lqRingR = 0f
    // docToScreen 的输出缓冲(必须是 FloatArray; 不能复用整型的 boundsScratch)
    internal val lqPointScratch = FloatArray(2)
    private val lqInvalidateRunnable = Runnable { scheduleLiquifyInvalidate() }
    internal var smoothedPressure = 0.8f

    // 手写笔传感器状态 (倾斜角与朝向)
    internal var touchTiltX: Double = 0.0
    internal var touchTiltY: Double = 0.0
    internal var touchRotation: Double = 0.0
    /** AXIS_RZ (笔身自转) 能力缓存: 设备 id + 是否上报; null = 未探测 */
    internal var barrelRotationSupported: Boolean? = null
    internal var barrelRotationDeviceId: Int = -1
    internal var cursorBarrelRoll = 0.0

    /** 已打印过能力清单的设备 id (每台设备一次, 避免热路径刷屏) */
    internal var loggedStylusDeviceId: Int = Int.MIN_VALUE

    // ---- 笔画有效倾角: 硬件倾角直通 (手指/零倾角笔为 0, 与 Krita 无倾角输入一致) ----
    // touchTiltX/Y 来自 updateStylusSensors; strokeTiltX/Y 是笔画采样真正下发的倾角。
    // 单位: 度, 幅值 = 自垂直倾角 (AXIS_TILT 口径), 范围 [-60,60]。
    internal var strokeTiltX: Double = 0.0
    internal var strokeTiltY: Double = 0.0

    /** 最近一次真实输入压感 (原始, 未过校准): 抬笔收尾补点的"真实末端压感"来源 */
    internal var lastStrokeRawPressure: Float = Float.NaN

    // 文本交互状态
    internal var activeTextHandle: Int = -1
    internal var textDragStartDocPos: Offset = Offset.Zero
    internal var textDragStartCfg: TypographyConfig = TypographyConfig()
    internal var lastTextTapTimeMs: Long = 0L
    internal var lastTextTapDocPos: Offset = Offset.Zero
    internal var textTouchDownDocPos: Offset = Offset.Zero
    internal var textSelectedBeforeDown: Boolean = false
    internal var textDraggedDuringGesture: Boolean = false
    internal var textPendingNewOnTap: Boolean = false

    // 形状交互状态
    internal var lastShapeTapTimeMs: Long = 0L
    internal var lastShapeTapDocPos: Offset = Offset.Zero

    // 多次操作套索状态
    internal var lastLassoTapTimeMs = 0L
    internal var lastLassoTapDocPos = Offset.Zero
    internal var justFinishedLassoInDown = false

    internal fun updateLiveSelectionPathFromPoints(points: List<Offset>, closed: Boolean = true) {
        if (points.size < 2) {
            liveSelectionPath?.value = null
            return
        }
        val v = vm
        val tiles = v?.displayTiles?.drawable()
        val bmp = if (tiles != null) null else (v?.displayBitmap ?: docBitmap)?.takeIf { !it.isRecycled }
        val bmpW = (tiles?.grid?.width ?: bmp?.width ?: v?.docWidth?.takeIf { it > 0 } ?: 1).toFloat()
        val bmpH = (tiles?.grid?.height ?: bmp?.height ?: v?.docHeight?.takeIf { it > 0 } ?: 1).toFloat()
        val docW = (if (v != null && v.docWidth > 0) v.docWidth else bmpW.toInt()).toFloat()
        val docH = (if (v != null && v.docHeight > 0) v.docHeight else bmpH.toInt()).toFloat()
        val scX = bmpW / docW
        val scY = bmpH / docH
        val halfW = bmpW / 2f
        val halfH = bmpH / 2f
        val p = Path().apply {
            moveTo(points[0].x * scX - halfW, points[0].y * scY - halfH)
            for (j in 1 until points.size) {
                lineTo(points[j].x * scX - halfW, points[j].y * scY - halfH)
            }
            if (closed) {
                close()
            }
        }
        liveSelectionPath?.value = p
    }
    internal var prevCentroid = Offset.Zero
    internal var prevDistance = 1f
    internal var prevAngle = 0f
    internal var initialCentroid = Offset.Zero
    internal var initialDistance = 1f
    internal var initialAngle = 0f
    internal var lastTransformTimestamp = 0L
    internal var maxTouchPointers = 0
    internal var touchDownTimeMs = 0L
    internal var lastPos0 = Offset.Zero
    internal var lastPos1 = Offset.Zero

    // ---- 双指旋转 90° 倍数磁性吸附状态 ----
    internal val rotationSnapGesture = RotationSnapGesture()

    // 上一帧是否处于吸附区 (用于进入沿触发一次反馈; 判定带迟滞)
    internal var rotationSnapEngaged = false

    // 手势结束后的"收敛到精确 90° 倍数"动画 (围绕最后双指中心, 不改变缩放/旋转中心)
    internal var snapAnimator: android.animation.ValueAnimator? = null

    // 画布变换的单一写入者仲裁 (新手势 / snap 动画 / fit 动画 三者只有一个能写)
    internal val transformWriterGuard = CanvasTransformWriterGuard()

    // 跨碎片延迟重置任务
    internal val resetTransformRunnable = Runnable {
        isTransformActive = false
        isPinchMotion = false
        isTwoFingerRotation = false
        isInteracting = false
        maxTouchPointers = 0
        lastPos0 = Offset.Zero
        lastPos1 = Offset.Zero
        clearTouchCursor(clearHover = true, triggerInvalidate = true)
    }

    internal val stylusPostUpHoverGuardRunnable = Runnable {
        if (!localIsTouching && localIsHovering) {
            localIsHovering = false
            clearLocalCursorPos()
            smoothedCursorPressure = -1f
            invalidate()
        }
    }

    // 防抖撤销任务与 Procreate 风格连续撤销/重做
    internal var pendingUndoRunnable: Runnable? = null
    override var isContinuousUndoing = false
    internal val editMenuSwipe = com.reverie.paint.model.ThreeFingerSwipe()
    internal val editMenuPointerIds = IntArray(3)
    internal var editMenuGestureActive = false
    internal var editMenuPointersReleased = false
    internal var touchAndSlideActive = false
    internal var touchAndSlideStartPos = Offset.Zero
    internal var lastTwoFingerTapTimeMs = 0L
    internal var lastThreeFingerTapTimeMs = 0L
    internal var singleFingerDownScreenPos = Offset.Zero
    internal var singleFingerDownDocPos = Offset.Zero
    internal var singleFingerDownTimeMs = 0L
    internal var lastSingleFingerTapTimeMs = 0L
    internal var lastSingleFingerTapScreenPos = Offset.Zero
    internal var lastSingleFingerTapDocPos = Offset.Zero
    internal var lastSingleFingerTapDrewStroke = false
    internal var isSingleFingerDoubleTapActive = false
    internal var continuousStepCount = 0

    internal val continuousUndoRunnable = object : Runnable {
        override fun run() {
            val v = vm ?: return
            if (!v.gestureContinuousUndo) return
            // 变换期间撤销被引擎拒绝 (见 isHistoryBlockedByTransform): 停止连撤, 别每 120ms 空转一次
            if (v.isHistoryBlockedByTransform) return
            // 多指误触保护: 液化手势进行中(含场通路的"零解算"阶段)第二指落下不得触发
            // 连续撤销，避免误吃形变
            if (maxTouchPointers == 2 && !isPinchMotion && !isTwoFingerRotation && isInteracting && !isLiquifyGestureActive) {
                isContinuousUndoing = true
                v.requestUndoBarShow()
                v.undo()
                continuousStepCount++
                // 阶梯缓动：首步留出 260ms 反应窗口防止误吞多步，随后进入 120ms 连撤
                val nextDelay = if (continuousStepCount == 1) 260L else 120L
                postDelayed(this, nextDelay)
            }
        }
    }

    internal val continuousRedoRunnable = object : Runnable {
        override fun run() {
            val v = vm ?: return
            if (!v.gestureContinuousUndo) return
            if (v.isHistoryBlockedByTransform) return
            if (maxTouchPointers >= 3 && !isPinchMotion && isInteracting && !isLiquifyGestureActive) {
                isContinuousUndoing = true
                v.requestUndoBarShow()
                v.redo()
                continuousStepCount++
                val nextDelay = if (continuousStepCount == 1) 260L else 120L
                postDelayed(this, nextDelay)
            }
        }
    }

    internal val threeFingerSlide = ThreeFingerSlide()
    internal var threeFingerSlideStartX = 0f
    internal var threeFingerSlideStartY = 0f
    internal var threeFingerSlideInitialSize = 0.0
    internal var threeFingerSlideInitialOpacity = 0.0
    internal var threeFingerSlideToolId = Tool.BRUSH.id
    internal var lastHapticOpacityStep = -1
    internal var lastHapticSizeStep = -1

    internal val twoFingerLongPressRunnable = Runnable {
        val v = vm ?: return@Runnable
        val tapAction = v.gestureConfig.getActionForTrigger(com.reverie.paint.model.GestureTrigger.TWO_FINGER_TAP)
        if (tapAction != null && tapAction != com.reverie.paint.model.GestureAction.NONE) return@Runnable
        val longPressAction = v.gestureConfig.getActionForTrigger(com.reverie.paint.model.GestureTrigger.TWO_FINGER_LONG_PRESS)
        if (longPressAction != null && longPressAction != com.reverie.paint.model.GestureAction.NONE && maxTouchPointers == 2 && !isPinchMotion && !isTwoFingerRotation) {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            v.dispatchGestureAction(longPressAction, anchor = initialCentroid, docPos = screenToDoc(initialCentroid))
            removeCallbacks(continuousUndoRunnable)
        }
    }

    internal val threeFingerLongPressRunnable = Runnable {
        val v = vm ?: return@Runnable
        val tapAction = v.gestureConfig.getActionForTrigger(com.reverie.paint.model.GestureTrigger.THREE_FINGER_TAP)
        if (tapAction != null && tapAction != com.reverie.paint.model.GestureAction.NONE) return@Runnable
        val longPressAction = v.gestureConfig.getActionForTrigger(com.reverie.paint.model.GestureTrigger.THREE_FINGER_LONG_PRESS)
        if (longPressAction != null && longPressAction != GestureAction.NONE &&
            !editMenuSwipe.moved && !threeFingerSlide.active
        ) {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            val anchor = Offset(threeFingerSlideStartX, threeFingerSlideStartY)
            v.dispatchGestureAction(longPressAction, anchor = anchor, docPos = screenToDoc(anchor))
            removeCallbacks(continuousRedoRunnable)
        }
    }

    // 空格键长按临时抓手平移状态 (Spacebar Hold-to-Pan)
    internal var spacePanStartPos = Offset.Zero
    internal var spacePanInitialPan = Offset.Zero
    internal var isSpaceDragging = false

    // R 键长按临时旋转状态 (Hold-to-Rotate)
    internal var rotateHoldStartPos = Offset.Zero
    internal var rotateHoldStartDownTime = 0L
    internal var rotateHoldPrevAngle = 0f
    internal var rotateHoldCumulativeRot = 0f
    internal var rotateHoldSnapped = false
    internal var isRotateHoldingDragging = false

    /**
     * 手势触发的旋转保持态 (单指长按绑定 [com.reverie.paint.model.GestureAction.ROTATE_HOLD])。
     *
     * 与 R 键按住不同: 长按触发时手指/笔**已经落下**, ACTION_DOWN 早就被落笔路径消费掉了,
     * 所以基准角不能在 DOWN 分支里取, 改由触发后的第一个 ACTION_MOVE 用当前触点初始化
     * ([startRotateHoldDrag])。抬笔 / 取消 / 多指介入时由 [endGestureRotateHold] 收尾,
     * 必须覆盖 up 与 cancel 两条路径, 否则会卡在旋转态。
     */
    internal var gestureRotateHoldActive = false

    /** 进入手势旋转保持态: 只置位, 基准角延后到首个 MOVE (避免用落点造成的角度跳变) */
    internal fun beginGestureRotateHold() {
        gestureRotateHoldActive = true
        isRotateHoldingDragging = false
        // 旋转分支会整段消费事件并回写画布变换: 期间禁止 CanvasView 把视口状态推回旧值
        isInteracting = true
        cancelCanvasTransformAnimators()
        // 先置宿主来源位再置视图侧标记: 重组只会读到已生效的状态, 不会把保持态误判成已结束。
        // 只置 GESTURE 这一位 —— 键盘 / 插件按住的保持态不受影响, 也不会被这次触发顶掉。
        vm?.setRotateHoldSource(ViewHoldSource.GESTURE, true)
        invalidate()
    }

    /** 以当前触点为基准初始化旋转拖拽 (与 R 键按住后的 ACTION_DOWN 同口径) */
    internal fun startRotateHoldDrag(screenX: Float, screenY: Float) {
        cancelCanvasTransformAnimators()
        rotateHoldStartPos = Offset(screenX, screenY)
        rotateHoldStartDownTime = android.os.SystemClock.uptimeMillis()
        val cx = viewW / 2f
        val cy = viewH / 2f
        rotateHoldPrevAngle = Math.toDegrees(kotlin.math.atan2((screenY - cy).toDouble(), (screenX - cx).toDouble())).toFloat()
        rotateHoldCumulativeRot = canvasRotation
        rotateHoldSnapped = false
        isRotateHoldingDragging = true
        isInteracting = true
    }

    /**
     * 手势旋转保持态收尾: 抬笔 / 取消 / 多指介入 / 视图卸载。
     *
     * **只清手势自己的来源位**: 键盘 R 按住 / 插件 view.holdRotate 置的保持态不能被一次抬笔抢走
     * (旧实现无条件写 `isRotateHolding = false`, 键盘按住会被手指抬笔杀掉)。
     */
    override fun endGestureRotateHold() {
        if (!gestureRotateHoldActive) {
            // 视图侧标记已不在, 来源位仍要清 (防漏: 否则标志会永久停在 true)
            vm?.setRotateHoldSource(ViewHoldSource.GESTURE, false)
            return
        }
        gestureRotateHoldActive = false
        isRotateHoldingDragging = false
        isInteracting = false
        vm?.setRotateHoldSource(ViewHoldSource.GESTURE, false)
        invalidate()
    }

    /** 视图卸载 / 切后台 / 离开绘画页: 手势保持态与 VM 侧所有来源的保持位一并复位 (B2) */
    private fun resetViewHoldStates() {
        vm?.documentTasks?.shortcutZoom?.reset()
        endGestureRotateHold()
        vm?.resetViewHolds()
    }

    // 缩放工具手势状态 (Tool.ZOOM)
    internal var zoomToolStartPos = Offset.Zero
    internal var zoomToolStartDownTime = 0L
    internal var zoomToolStartCanvasZoom = 1f
    internal var zoomToolStartPanX = 0f
    internal var zoomToolStartPanY = 0f
    internal var isZoomToolDragging = false

    /**
     * 供全屏覆盖层 (速创形状编辑器) 在编辑期间驱动画布平移/缩放。
     * 编辑器是 zIndex 最高的全屏 overlay, 双指事件到不了 CanvasTouchView;
     * 由编辑器算好新变换后回写, 编辑期间画布不再被锁死。
     */
    override fun applyViewTransform(zoom: Float, rotation: Float, panX: Float, panY: Float) {
        if (!zoom.isFinite() || !rotation.isFinite() || !panX.isFinite() || !panY.isFinite()) return
        cancelCanvasTransformAnimators()
        canvasZoom = zoom.coerceIn(minimumCanvasZoom, 128f)
        canvasRotation = rotation
        canvasPanX = panX
        canvasPanY = panY
        onTransform?.invoke(canvasZoom, canvasRotation, canvasPanX, canvasPanY)
        invalidate()
    }

    /**
     * 让文档像素 (docX, docY) 落在视口中心所需的平移量; 参数非有限时返回 null。
     *
     * 平移在屏幕空间是线性叠加 (centerX = viewW/2 + panX), 所以不必反解旋转/翻转/缩放:
     * 先按当前变换算出该文档点的屏幕位置 S, 再把整个视图平移 (视口中心 - S) 即可。
     * 走 [ensureViewTransform] + [viewTransform] 这同一套公式, 与绘制/命中判定零偏差。
     * 供插件 `canvas.setPan` 一次性调用 (非热路径, 允许分配)。
     */
    override fun panCenteringDocPoint(docX: Float, docY: Float): Pair<Float, Float>? {
        if (!docX.isFinite() || !docY.isFinite()) return null
        if (!canvasPanX.isFinite() || !canvasPanY.isFinite()) return null
        ensureViewTransform()
        val out = FloatArray(2)
        viewTransform.docToScreen(docX, docY, out)
        if (!out[0].isFinite() || !out[1].isFinite()) return null
        val nextPanX = canvasPanX + (viewW / 2f - out[0])
        val nextPanY = canvasPanY + (viewH / 2f - out[1])
        if (!nextPanX.isFinite() || !nextPanY.isFinite()) return null
        return nextPanX to nextPanY
    }

    /** 插件 `view.get` 的只读快照，沿用绘制和命中判定的坐标变换。 */
    override fun viewGeometrySnapshot(): CanvasViewportSnapshot {
        ensureViewTransform()
        val center = screenToDoc(Offset(viewW / 2f, viewH / 2f))
        return CanvasViewportSnapshot(
            zoom = canvasZoom,
            fitScale = canvasFitScale,
            rotationDeg = canvasRotation,
            panX = canvasPanX,
            panY = canvasPanY,
            viewportWidth = viewW,
            viewportHeight = viewH,
            docWidth = vm?.docWidth ?: 0,
            docHeight = vm?.docHeight ?: 0,
            viewportCenterDocX = center.x,
            viewportCenterDocY = center.y,
            flipX = canvasFlipX,
            flipY = canvasFlipY,
        )
    }

    fun setSpacePanning(active: Boolean) {
        if (!active) {
            isSpaceDragging = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val targetIcon = if (active) {
                if (isSpaceDragging) systemGrabPointer ?: systemHandPointer else systemHandPointer ?: systemDefaultPointer
            } else {
                val tool = this.tool
                val hideCursor = (effTool() == Tool.BRUSH || effTool() == Tool.ERASER || effTool() == Tool.SMUDGE || effTool() == Tool.LIQUIFY) &&
                    (vm?.cursorStyleMode != 4)
                if (hideCursor && systemNullPointer != null) systemNullPointer else systemDefaultPointer
            }
            if (targetIcon != null && pointerIcon != targetIcon) {
                pointerIcon = targetIcon
            }
        }
        invalidate()
    }

    fun setRotateHolding(active: Boolean) {
        if (!active) {
            // VM 侧已无任何来源按住: 视图侧的手势保持态必须一起收掉, 否则 gestureRotateHoldActive /
            // isInteracting 会永久停在 true (之后每个手势都被判成"视图忙", 键盘点按复位也被禁用)
            isRotateHoldingDragging = false
            gestureRotateHoldActive = false
            isInteracting = false
        }
        invalidate()
    }

    // 画布平滑复位动画 (Procreate Smooth Reset Animation)
    internal var fitAnimator: android.animation.ValueAnimator? = null

    // 长按吸色状态机 (按住不动延迟取色；移动立即画线；调出吸色后可随意移动取色)
    internal var isPendingLongPress = false
    internal var pendingDownDocPos = Offset.Zero
    internal var pendingDownScreenPos = Offset.Zero
    internal var pendingDownPressure = 1f
    internal var isLongPressPickerActive = false
    internal var pendingLongPressPointerId = -1
    internal var longPressPointerId = -1
    internal var longPressToken = 0L
    internal var activeLongPressToken = 0L

    internal val longPressRunnable = Runnable {
        val v = vm ?: return@Runnable
        if (activeLongPressToken == longPressToken && isPendingLongPress && !isTransformActive && maxTouchPointers <= 1) {
            isPendingLongPress = false
            vectorInk?.cancel()
            longPressPointerId = pendingLongPressPointerId
            // 12 条强制复位路径之一：长按吸色打断笔画。
            clearAllEvasionState(v)
            if (strokeStarted) {
                abortPluginStrokeIfNeeded()
                abortAndClearRealInk()
                v.touchCancel()
                strokeStarted = false
                safeEndSymmetryUndoMacro()
                resetMirrorBranches()
                clearPredictionState(triggerInvalidate = true)
            }
            cachedDriver?.feedbackManager?.setWritingHapticsEnabled(false)
            cachedDriver?.feedbackManager?.stopStrokeSound()
            val configuredAction = v.gestureConfig.getActionForTrigger(com.reverie.paint.model.GestureTrigger.SINGLE_FINGER_LONG_PRESS)
                ?: if (v.longPressEyedropperEnabled) com.reverie.paint.model.GestureAction.EYEDROPPER else com.reverie.paint.model.GestureAction.NONE

            if (configuredAction == com.reverie.paint.model.GestureAction.EYEDROPPER) {
                layerSampler = null
                isLongPressPickerActive = true
                pickerActive?.value = true
                val refHex = v.brushColor
                pickerInitialColor?.value = parseColor(refHex)
                sampleColorAtScreenPos(pendingDownScreenPos)
            } else if (configuredAction == com.reverie.paint.model.GestureAction.ROTATE_HOLD) {
                // 长按 + 滑动旋转: 在途笔画已在上面统一打断, 这里只把宿主旋转保持态置起来,
                // 之后的事件由 CanvasTouchViewTouchDispatch 的旋转分支整段消费 (全程不落墨)。
                // 抬笔 / 取消 / 多指介入的收尾在 endGestureRotateHold。
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                // 宿主来源位与视图侧标记在 beginGestureRotateHold 里一起置 (只置手势这一位)
                beginGestureRotateHold()
            } else if (configuredAction != com.reverie.paint.model.GestureAction.NONE) {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                v.dispatchGestureAction(configuredAction, anchor = pendingDownScreenPos, docPos = screenToDoc(pendingDownScreenPos))
            }
        }
    }

    // ---- 分格工具手势 (仅 Tool.PANEL 且单指时接管; 双指视口手势不受影响) ----
    // 约定与 TRANSFORM 一致: doc 阈值 = 18f * density / (canvasZoom * canvasFitScale)。
    // 预览全部写 [panelInteraction] (Compose 快照状态, 覆盖层即时重绘);
    // 引擎调用 (updatePanelShape/movePanelBy/createPanelAt) 只在抬笔发生 —— 拖动中不入撤销栈。

    // 拖动模式 (DOWN 判定优先级: 手柄 > 共享边 > 格体 > 空白), 取值见文件顶部 PANEL_DRAG_*
    internal var panelDragMode = PANEL_DRAG_NONE
    internal var panelDragStartDoc = Offset.Zero
    /** PANEL DOWN 的原始落点 (切分模式会把 panelDragStartDoc 吸附到边框, 距离判定用本值)。 */
    internal var panelDownRawDoc = Offset.Zero
    internal var panelDownScreenPos = Offset.Zero
    internal var panelDragCorner = -1
    internal var panelDragEdgeIndex = -1
    internal var panelDragSecondEdgeIndex = -1
    /**
     * 角点拖形的角度吸附目标方向集 (单位方向对, 模 180°): 其他格每条边方向 + 水平/垂直。
     * HANDLE DOWN 时构建一次 (拖形期间其他格不动, 缓存避免 MOVE 每帧重建), 见
     * [buildPanelCornerSnapDirs]。
     */
    internal var panelCornerSnapDirs: FloatArray = FloatArray(0)
    internal var panelDragIds: LongArray = longArrayOf()
    internal var panelDragStartQuads: List<PanelQuad> = emptyList()
    internal var panelPendingPanelId = -1L
    internal var panelLastTapTimeMs = 0L
    internal var panelLastTapPanelId = -1L
    internal var panelLongPressPending = false
    internal var panelLongPressPanelId = -1L
    internal var panelLongPressToken = 0L
    internal var panelActiveLongPressToken = 0L
    internal var panelMarqueeArmed = false

    /**
     * 长按 (复用 longPressRunnable 的 token 模式): 压在格上弹极简菜单。
     * 建格模式 (BODY/BODY_PENDING) 之后拖动转框选多选; 切分模式 (DIVIDE_PENDING)
     * 弹菜单后手势消费 (CONSUMED), 不再切分, 也不转框选。
     */
    internal val panelLongPressRunnable = Runnable {
        val st = panelInteraction ?: return@Runnable
        if (panelActiveLongPressToken == panelLongPressToken && panelLongPressPending &&
            (panelDragMode == PANEL_DRAG_BODY || panelDragMode == PANEL_DRAG_BODY_PENDING ||
                panelDragMode == PANEL_DRAG_DIVIDE_PENDING) &&
            !isTransformActive && maxTouchPointers <= 1
        ) {
            panelLongPressPending = false
            if (panelDragMode == PANEL_DRAG_DIVIDE_PENDING) {
                // 切分长按成功: 菜单保持, 本次手势不再切分 (MOVE/UP 对 CONSUMED 均直通)
                panelMarqueeArmed = false
                panelDragMode = PANEL_DRAG_CONSUMED
            } else {
                panelMarqueeArmed = true
            }
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            st.menuScreenPos = panelDownScreenPos
            st.menuPanelId = panelLongPressPanelId.takeIf { it >= 0 }
        }
    }

    // 边缘侧滑返回手势与起笔防误画缓冲 (仅针对手指触控，压感笔完全不受影响)
    internal var isPendingEdgeFinger = false
    internal var pendingEdgeScreenPos = Offset.Zero
    internal var pendingEdgeDocPos = Offset.Zero

    internal val flushEdgeFingerRunnable = Runnable {
        flushPendingEdgeFinger()
    }

    // ---- 笔尖前向超前预测 (OEM Reflection & Universal Kalman Motion Prediction) ----
    // 华为 官方笔迹预测引擎 (HwStrokeEstimate 反射包装)
    internal var huaweiPredictor: com.reverie.paint.core.stylus.HuaweiMotionPredictor? = null
    // 小米 官方笔迹预测引擎 (MiuiStrokeEstimate 反射包装)
    internal var xiaomiPredictor: com.reverie.paint.core.stylus.XiaomiMotionPredictor? = null
    // 注意: 严禁再接入 androidx.input:input-motionprediction / android.view.MotionPredictor。
    // 其 native 侧 MotionPredictor::initializeObjects() 在未内置预测模型的机型上直接
    // LOG_ALWAYS_FATAL -> abort() 杀进程 (vivo PA2473 实机 SIGABRT), Kotlin 侧 try/catch 无效。
    // 见 docs/incidents/INCIDENT-1.11.4-MOTIONPREDICTOR-ABORT.md。

    internal val tempOemPoint = FloatArray(3)

    internal val universalPredictor = com.reverie.paint.core.stylus.UniversalKalmanPredictor(
        predictionTargetMs = 40.0f,
        maxSteps = 8
    )
    // 热路径零分配 (AGENTS.md §4.4): Offset 为 @JvmInline value class, 声明为可空类型
    // Offset? 后每次赋值都会在堆上装箱分配。拆成两个 Float + NaN 哨兵, 热路径零分配。
    internal var predictedScreenX: Float = Float.NaN
    internal var predictedScreenY: Float = Float.NaN
    /** 是否持有有效预测点 (替代原来的可空 Offset 判空) */
    internal val hasPredictedScreenPoint: Boolean
        get() = !predictedScreenX.isNaN() && !predictedScreenY.isNaN()

    // STAMP 笔画级位图缓存引用 (单笔笔画期间复用, 避免在 120Hz/240Hz MOVE 热路径重复查表与分配 Key)
    internal var predictedPressure: Float = 1f
    internal val tempScalarPredPoint = FloatArray(3)

    // ---- 前缓冲 UI 裁剪快照 (Phase 1) ----
    // 所有面板的实测 bounds 由 Compose 侧 reportUiSlot 写入 vm.panelOcclusion;
    // 这里只在槽位版本变化/DOWN/arm/onSizeChanged 时构建不可变快照并 @Volatile 发布。
    // 渲染线程只读快照, 不接触任何可变 RectF。
    @Volatile
    internal var uiClipSnapshot: UiClipSnapshot = UiClipSnapshot.EMPTY
    internal var lastUiClipVersion: Int = -1

    // tracker.onChanged 在 UI 线程触发, 但 KDoc 禁止回调内同步重入 tracker;
    // 这里只置位并 post 一次, 同一帧内的多次槽位变化合并为一次快照重建。
    @Volatile
    internal var snapshotRebuildPending = false
    internal val snapshotRebuildRunnable = Runnable {
        snapshotRebuildPending = false
        rebuildUiExclusionSnapshot()
    }

    /** 正常抬笔后的 80ms 延续窗口；下一笔落点仍在 40dp 内则无缝保持 50%。 */
    internal val clearEvasionAfterUpRunnable = Runnable {
        if (!strokeStarted) {
            vm?.let { clearAllEvasionState(it) }
        }
    }

    internal val tipShaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // 物理触控采样环形缓冲区 (容量 64，热路径零分配)，用于提取已上屏真墨前沿并回填滞后空窗
    internal val touchHistoryX = FloatArray(64)
    internal val touchHistoryY = FloatArray(64)
    internal val touchHistoryTime = LongArray(64)
    internal var touchHistoryCount = 0
    internal var touchHistoryHead = 0

    // --- 低延迟预测光标与局部重绘状态 ---
    private var activePredictedTipScreenX = 0f
    private var activePredictedTipScreenY = 0f
    private var hasActivePredictedTip = false

    // 悬停运动前瞻 (1 帧 VSYNC 估算，空中挥笔如影随形)
    internal var lastHoverRawX = 0f
    internal var lastHoverRawY = 0f
    internal var lastHoverEventTimeMs = 0L

    // 光标压力平滑滤波 (EMA 阻尼 alpha = 0.35，防止瞬时物理压力噪点导致光标圆环呼吸抖动)
    internal var smoothedCursorPressure = -1f

    // 光标局部重绘脏区追踪 (避免无参 invalidate 全量整屏重绘)
    internal var prevCursorRectValid = false
    internal var prevCursorLeft = 0f
    internal var prevCursorTop = 0f
    internal var prevCursorRight = 0f
    internal var prevCursorBottom = 0f

    @Volatile internal var lastPredictionUptimeMs: Long = 0L
    internal var isWatchdogScheduled = false

    internal val predictionStagnationRunnable = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.uptimeMillis()
            val elapsed = now - lastPredictionUptimeMs
            if (elapsed >= 50L) {
                isWatchdogScheduled = false
                if (hasPredictedScreenPoint) {
                    clearPredictionState(triggerInvalidate = true)
                }
            } else {
                val nextDelay = (50L - elapsed).coerceAtLeast(16L)
                postDelayed(this, nextDelay)
            }
        }
    }

    // 预分配多指触控索引缓冲区 (热路径零分配 §4)
    internal val fingerIndices = IntArray(16)
    internal var fingerCount = 0

    // ---- 对称与透视绘图辅助 (Drawing Assist) ----
    // 对称绘制采样缓冲: 主笔画分支 (primary) 与镜像分支 (mirrored), 扁平存 [x, y, pressure]
    internal var primarySamples = FloatArray(48)
    internal var primarySampleSize = 0
    internal val mirroredSamples = ArrayList<FloatArray>(INITIAL_MIRROR_BRANCH_CAPACITY)
    // 必须与 mirroredSamples 等长: 分支数不再是固定的 8 (36 轴万花筒 = 71 支),
    // 固定长度会在 resetMirrorBranches 里踩到 IntArray 边界 (1.6.2 线上 AIOOBE)。
    internal var mirroredSizes = IntArray(INITIAL_MIRROR_BRANCH_CAPACITY)
    /** 本笔是否允许实时镜像入队 (分支数超过引擎上限时置 false, 整笔改走抬笔重放)。 */
    internal var mirrorLiveQueueAllowed = true
    @Volatile internal var isSymmetryReplaying = false

    /**
     * 对称采样缓冲里的时间戳基准 (uptime 毫秒)。第一个采样点落在 [0, 1) 秒, 之后按
     * `eventTime` 差值换算 —— 重放时引擎就能按真实间隔推进, 而不是把整笔挤成 0 秒。
     */
    internal var symmetryStrokeStartTimeMs = 0L

    internal val mirroredDrawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    internal val mirroredPointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    // 对称实时绘制笔迹压感查找表 (128阶，热路径零分配与零 JNI 锁开销)
    internal val symmetryPressureLut = FloatArray(129)
    internal var lastLutPresetIndex = -999
    internal var lastLutCurve = -1
    internal var lastLutEnabled = false
    internal var lastLutPressureSize = -1.0
    internal var lastLutGlobalCurvePoints: List<Offset>? = null

    // ---- 视图变换缓存与热路径零分配暂存区 (AGENTS.md §4) ----
    // 绘制覆盖层时每个点都要做一次 doc->screen, 旧实现每次现算三角函数; 缓存
    // 视图参数后整条笔迹共用一份变换, 并且只往复用数组里写结果, 全程零分配。
    internal val viewTransform = CanvasViewTransform()
    internal val pointScratch = FloatArray(2)
    internal val symScratchX = FloatArray(72)
    internal val symScratchY = FloatArray(72)
    internal val symEndScratchX = FloatArray(72)
    internal val symEndScratchY = FloatArray(72)
    internal val cursorSymScreenX = FloatArray(72)
    internal val cursorSymScreenY = FloatArray(72)
    internal val boundsScratch = IntArray(4)
    // 512 显示瓦片: 视口命中的瓦片列表 (复用) 与边缘 clamp 的着色器缓存
    internal var tileDrawScratch = IntArray(0)
    internal val clampedTiles = ClampedTileDrawer()

    /** 整图、超大图分块及动画代理帧的目标像素矩形。 */
    internal val bitmapDrawRect = android.graphics.RectF()

    /** 摄影机取景框 overlay scratch (暂停态标出导出画面区域) */
    internal val cameraBoxPath = android.graphics.Path()
    internal val cameraBoxPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2f
        color = com.reverie.paint.ui.theme.Morandi.accent.toArgb()
    }
    internal val cameraFrameMatrix = android.graphics.Matrix()
    internal val cameraBoxPts = FloatArray(8)
    internal val cameraBoxLabel: String by lazy {
        context.getString(com.reverie.paint.R.string.anim_camera_box_label)
    }
    internal var gridLinesBuffer = FloatArray(4096)
    internal val gridQuadX = FloatArray(4)
    internal val gridQuadY = FloatArray(4)
    internal val renderBoundsScratch = IntArray(4)
    internal val pixelScratch = IntArray(1)
    private val frontierPointScratch = FloatArray(2)
    @Volatile internal var lastInvalidateFromRenderUptimeNs = 0L
    internal var smoothedLeadMs = 20f

    /** 画笔颜色的解析缓存 (brushColor 是字符串, 每帧 parseColor 纯属浪费) */
    internal var cachedColorHex: String? = null
    internal var cachedColorInt: Int = android.graphics.Color.BLACK

    /** 压力曲线查表的量化缓存 (JNI 调用; 落笔期间压力连续但帧间变化很小) */
    internal var cachedPressureKey: Int = -1
    internal var cachedPressureFraction: Float = 1f

    /** 局部失效开关: 任一安全条件不满足时自动回退全量重绘 */
    var partialInvalidateEnabled: Boolean = true

    internal var assistLockedRay: AssistedDrawingGeometry.LockedAssistRay? = null
    internal var assistFirstScreenX: Float = 0f
    internal var assistFirstScreenY: Float = 0f
    internal var assistPendingDocX = FloatArray(32)
    internal var assistPendingDocY = FloatArray(32)
    internal var assistPendingPressure = FloatArray(32)
    internal var assistPendingTiltX = FloatArray(32)
    internal var assistPendingTiltY = FloatArray(32)
    internal var assistPendingRot = FloatArray(32)
    internal var assistPendingTime = LongArray(32)
    internal var assistPendingCount: Int = 0
    internal var assistPendingMaxScreenDist: Float = 0f
    internal var assistPendingFarthestIdx: Int = -1

    // 鱼眼吸附: 笔画开始时锁定选定的横/纵曲线或中心射线
    internal var assistFisheyeLocked = false
    internal var assistFisheyeFamily = 0 // 0 = 横向曲线, 1 = 纵向曲线, 2 = 中心射线
    internal var assistFisheyeA = 0.0

    internal var draggingGuideHandleIndex = -1 // -1: none, 100: symmetry center, 101: symmetry rotation, 200: 3D orbit, 0..N: VP index
    internal var lastOrbitDocPos = Offset.Zero

    internal val systemNullPointer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
    } else null

    private val systemDefaultPointer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_DEFAULT)
    } else null

    internal val systemHandPointer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_HAND)
    } else null

    internal val systemGrabPointer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_GRAB)
    } else null

    internal val systemZoomInPointer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ZOOM_IN)
    } else null

    init {
        setWillNotDraw(false)
        isFocusable = true
        isFocusableInTouchMode = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && systemNullPointer != null) {
            pointerIcon = systemNullPointer
        }
    }

    // 系统手势侧滑返回排除区状态 (API 29+ Android 10: 绘画页面全高全局排除两侧返回手势)
    private val gestureExclusionRects = mutableListOf<android.graphics.Rect>()
    private val leftExclusionRect = android.graphics.Rect()
    private val rightExclusionRect = android.graphics.Rect()
    private var lastShouldExclude: Boolean? = null
    private var lastExclusionW: Int = 0
    private var lastExclusionH: Int = 0

    override fun updateSystemGestureExclusion() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val v = vm
        val allowEdgeBack = v?.allowEdgeBackGesture ?: true
        val backKeyAction = v?.backKeyAction ?: BackKeyAction.OPEN_SETTINGS

        // 仅在用户关闭边缘侧滑返回、或返回键行为设为无行为且无浮层打开时，
        // 全高度排除左右边缘返回手势以防误触；反之释放排除区，让系统原生侧滑正常响应
        val shouldExclude = (!allowEdgeBack || backKeyAction == BackKeyAction.NONE) && !overlayPanelsOpen
        if (lastShouldExclude == shouldExclude && lastExclusionW == w && lastExclusionH == h) return
        lastShouldExclude = shouldExclude
        lastExclusionW = w
        lastExclusionH = h

        if (shouldExclude) {
            val edgeWidth = (48 * density).toInt() // 覆盖系统边缘手势感应区 (约 48dp)
            leftExclusionRect.set(0, 0, edgeWidth, h)
            rightExclusionRect.set((w - edgeWidth).coerceAtLeast(0), 0, w, h)

            gestureExclusionRects.clear()
            gestureExclusionRects.add(leftExclusionRect)
            gestureExclusionRects.add(rightExclusionRect)
            systemGestureExclusionRects = gestureExclusionRects
        } else {
            gestureExclusionRects.clear()
            systemGestureExclusionRects = emptyList()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        vm?.documentTasks?.shortcutZoom?.reset()
        if (w > 0 && h > 0) {
            universalPredictor.setScreenDiagonal(kotlin.math.hypot(w.toFloat(), h.toFloat()))
        }
        updateSystemGestureExclusion()
        rebuildUiExclusionSnapshot(force = true)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bindCanvasHost()
        getOrCreateStylusDriver()?.syncSettings()
        applyHighRefreshRateAndUnbuffered()
        val maxFps = if (Build.VERSION.SDK_INT >= 30) {
            val d = try { display } catch (_: Throwable) { null }
            d?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 144f
        } else 144f
        val dm = resources.displayMetrics
        val screenDiag = kotlin.math.hypot(dm.widthPixels.toFloat(), dm.heightPixels.toFloat())
        universalPredictor.setScreenDiagonal(screenDiag)
        universalPredictor.setRefreshRate(maxFps)
        if (huaweiPredictor == null && com.reverie.paint.core.stylus.HuaweiMotionPredictor.isHuaweiDeviceSupported()) {
            try {
                val hp = com.reverie.paint.core.stylus.HuaweiMotionPredictor(context.applicationContext)
                if (hp.isValid) {
                    huaweiPredictor = hp
                    android.util.Log.i("ReveriePerf", "HuaweiMotionPredictor initialized")
                }
            } catch (t: Throwable) {
                android.util.Log.w("ReveriePerf", "Failed to init HuaweiMotionPredictor: ${t.message}")
            }
        }
        if (xiaomiPredictor == null && com.reverie.paint.core.stylus.XiaomiMotionPredictor.isXiaomiDeviceSupported()) {
            try {
                val xp = com.reverie.paint.core.stylus.XiaomiMotionPredictor(context.applicationContext)
                if (xp.isValid) {
                    xiaomiPredictor = xp
                    android.util.Log.i("ReveriePerf", "XiaomiMotionPredictor initialized")
                }
            } catch (t: Throwable) {
                android.util.Log.w("ReveriePerf", "Failed to init XiaomiMotionPredictor: ${t.message}")
            }
        }
        post { updateSystemGestureExclusion() }
    }

    internal var lastRefreshRateCheckTime: Long = 0L

    override fun onCancelPendingInputEvents() {
        super.onCancelPendingInputEvents()
        finishThreeFingerSlide()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            applyHighRefreshRateAndUnbuffered()
            checkAndRestoreHighRefreshRate()
            // B4: 静止计时也从这里起算(进页面后一直不动也要降频)
            markInteractionFrameRate()
        } else {
            finishThreeFingerSlide()
            clearTouchCursor(clearHover = true, triggerInvalidate = true)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            applyHighRefreshRateAndUnbuffered()
            checkAndRestoreHighRefreshRate()
            markInteractionFrameRate()
        } else {
            finishThreeFingerSlide()
            // 切后台: 按键松开事件收不到, 手势保持态也会被系统打断 —— 一并复位 (B2)
            if (vm?.canvasHost === this) resetViewHoldStates()
        }
    }

    /** 新画布可能先于旧画布的 detach 到达，先收尾旧笔画，再交接 VM 回调。 */
    private fun unbindCanvasHost() {
        finishThreeFingerSlide()
        layerSampler = null
        removeCallbacks(snapshotRebuildRunnable)
        removeCallbacks(clearEvasionAfterUpRunnable)
        snapshotRebuildPending = false
        removeCallbacks(quickShapeHold)
        shapeHoldInput.reset()
        removeCallbacks(liquifyHoldRunnable)
        removeCallbacks(continuousUndoRunnable)
        removeCallbacks(continuousRedoRunnable)
        editMenuGestureActive = false
        isContinuousUndoing = false
        removeCallbacks(longPressRunnable)
        isPendingLongPress = false
        removeCallbacks(flushEdgeFingerRunnable)
        isPendingEdgeFinger = false
        removeCallbacks(stylusPostUpHoverGuardRunnable)
        longPressToken++

        val owner = vm ?: return
        if (owner.canvasHost !== this) return
        cancelCanvasTransformAnimators()
        owner.detachCanvasHost(this)
        owner.clearBarrelRoll()
        owner.clearAllSlotEvasion()
        owner.quickShapeCapture = null
        owner.cancelQuickShape()
        dismissPickerOverlay()
        abortAndClearRealInk()
        if (strokeStarted) {
            if (strokeTool == Tool.PLUGIN) pluginStrokeAbort(owner)
            owner.touchCancel()
            strokeStarted = false
        }
        safeEndSymmetryUndoMacro()
        resetViewHoldStates()
        owner.stopAirbrush()
        owner.disarmStrokeStartKick()
        // 保留 QuickShape 草稿时仍需走平滑收尾，不能丢弃待提交样本。
        if (!owner.isQuickShapeEditing) owner.clearPendingStrokeSamples()
        cachedDriver?.feedbackManager?.setWritingHapticsEnabled(false)
        cachedDriver?.feedbackManager?.stopStrokeSound()
        cachedDriver = null
    }

    override fun onDetachedFromWindow() {
        vectorInk?.cancel()
        unbindCanvasHost()
        holeMasks.shutdown()
        releaseLargeBitmapTiles()
        super.onDetachedFromWindow()
        huaweiPredictor?.destroy()
        huaweiPredictor = null
        xiaomiPredictor?.destroy()
        xiaomiPredictor = null
        clearPredictionState(triggerInvalidate = false)
        resetMirrorBranches()
        currentStrokeDocPos = Offset.Zero
    }

    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): PointerIcon? {
        val v = vm ?: return super.onResolvePointerIcon(event, pointerIndex)
        if (v.tabletSystemPointerHidden && systemNullPointer != null) {
            return systemNullPointer
        }
        val hideCursor = (effTool() == Tool.BRUSH || effTool() == Tool.ERASER || effTool() == Tool.SMUDGE || effTool() == Tool.LIQUIFY) &&
            v.cursorStyleMode != 4
        val overUi = isHoverOverUi(event.x, event.y)
        return if (!overUi && hideCursor && systemNullPointer != null) {
            systemNullPointer
        } else {
            systemDefaultPointer ?: super.onResolvePointerIcon(event, pointerIndex)
        }
    }

    /**
     * onDraw 薄壳: 只在性能标尺开启时计时并叠加标尺, 关闭时直接转发 (零额外开销)。
     * 标尺本体在 debug 专属源集里 ([PerfHud]), 正式版是空实现。
     */
    override fun invalidate() {
        if (LandDiag.enabled && LandDiag.armed) LandDiag.noteInvalidate(LandDiag.shortCaller())
        super.invalidate()
    }

    override fun postInvalidate() {
        if (LandDiag.enabled && LandDiag.armed) LandDiag.noteInvalidate("post:" + LandDiag.shortCaller())
        super.postInvalidate()
    }

    override fun postInvalidateOnAnimation() {
        if (LandDiag.enabled && LandDiag.armed) LandDiag.noteInvalidate("postOnAnim:" + LandDiag.shortCaller())
        super.postInvalidateOnAnimation()
    }

    override fun requestCanvasInvalidate() {
        postInvalidate()
    }

    override fun requestCanvasInvalidateOnAnimation() {
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val tInvalidate = lastInvalidateFromRenderUptimeNs
        if (tInvalidate > 0L) {
            lastInvalidateFromRenderUptimeNs = 0L
            val dt = SystemClock.elapsedRealtimeNanos() - tInvalidate
            if (dt > 0L) {
                PerfTrace.recordPresentWait(dt)
            }
        }
        if (!PerfHud.enabled) {
            if (realInk.held && realInk.strokeHoles != null && com.reverie.paint.perf.FbGeomLog.timingEnabled) {
                val th = System.nanoTime()
                drawCanvas(canvas)
                com.reverie.paint.perf.FbGeomLog.holeWindowDraw(System.nanoTime() - th)
                return
            }
            drawCanvas(canvas)
            return
        }
        PerfTrace.frameTick()
        val t0 = SystemClock.elapsedRealtimeNanos()
        try {
            drawCanvas(canvas)
        } finally {
            PerfHud.recordDraw(SystemClock.elapsedRealtimeNanos() - t0)
            PerfHud.draw(canvas, this)
        }
    }

    // Support drawing huge bitmaps (> 100MB, e.g. 6000x6000 = 144MB, 8192x8192 = 256MB)
    // without triggering android.graphics.RecordingCanvas.throwIfCannotDraw
    internal class LargeBitmapTile(
        val bitmap: Bitmap,
        val canvas: Canvas,
        val sx: Int,
        val sy: Int,
        val width: Int,
        val height: Int,
    )
    internal var largeBitmapTiles: Array<LargeBitmapTile>? = null
    internal var largeBitmapLastGenId: Int = -1
    internal var largeBitmapCols: Int = 0
    internal var largeBitmapRows: Int = 0
    internal val largeBitmapTilePaint = Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC)
    }
    internal val largeBitmapSrcRect = android.graphics.Rect()
    internal val largeBitmapDstRect = android.graphics.Rect()
    internal val largeBitmapDirtyScratch = android.graphics.Rect()

    internal val holeCursorPainter by lazy(LazyThreadSafetyMode.NONE) { HoldCursorPainter(density) }
    internal val holeCursorBox = IntArray(4)
    internal val holeCursorDstIn = Paint().apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        isFilterBitmap = false
    }

    // 上一次因光标压孔而失效的屏幕框 (noteHoldCursor 用来擦掉旧位置)
    internal var holeCursorBoxValid = false
    internal var holeCursorL = 0
    internal var holeCursorT = 0
    internal var holeCursorR = 0
    internal var holeCursorB = 0

    // ---- 前缓冲真墨 (续 #81) ----

    /**
     * 落笔时决定这一笔是否把真墨留在前缓冲 (之后主画布不再逐帧失效, 见 [RealInkController])。
     *
     * 不按住的情形 (这一笔走主画布正常刷新, 前缓冲仍可画 #81 的前沿段): 前缓冲开关关闭或
     * API < 29、对称辅助 (镜像分支由 onDraw 实时绘制)、画布走整图路径 (墨源只有显示瓦片)、
     * 设备不保留前缓冲内容 (见 [FrontBufferProbe.realInkHoldAllowed])。
     */
    // ---- L-02: 前缓冲就绪门控 (每笔落笔评估一次并锁定) ----
    /** 本笔落笔时的就绪判定; 未就绪落下的笔整笔不按住真墨、也不画 #81 前沿预览。 */
    internal var strokeFbReady = false
    internal var strokeFbDecision = FrontBufferReadyGate.NOT_READY
    internal var strokeFbMask = 0

    internal val holdGuideSeg = FloatArray(DynamicGuidePainter.SEG_SIZE)
    internal var holdGuidePrevKind = DynamicGuidePainter.KIND_NONE
    internal val holdGuidePrevSeg = FloatArray(DynamicGuidePainter.SEG_SIZE)
    internal val holdGuidePrevBox = IntArray(4)
    internal val holdGuideBox = IntArray(4)
    internal val holdGuideScratch = FloatArray(4)

    /**
     * Liquify V2 · Phase 2: 覆盖层有新位移场时调用 (可能来自引擎线程)。
     *
     * 原来这里的调用方是无条件 `postInvalidate()` 整屏重绘 —— 这是"每个 dab 都整屏"的来源
     * (见 docs/architecture/RENDER-OPTIMIZATION.md §4.10)。现在改成: 回到 UI 线程, 用
     * **本帧文档脏区(覆盖层自己算出) ∪ 光标环前后位置** 算一个最小重绘矩形;
     * 任一安全条件不满足时自行整屏回退 —— 宁可多画一次, 不允许边缘残影。
     *
     * 这条路径只服务 AGSL 覆盖层(默认关闭), 其余渲染路径完全不受影响。
     */
    override fun onLiquifyPreviewUpdated() {
        if (android.os.Looper.myLooper() === android.os.Looper.getMainLooper()) {
            scheduleLiquifyInvalidate()
        } else {
            post(lqInvalidateRunnable)
        }
    }

    internal fun scheduleLiquifyInvalidate() {
        val v = vm
        // Phase 5 · C3-2: 场通路的失效由**补点**驱动(见 invalidateLiquifyFieldDab): 那条路径没有网格,
        // "前后两帧位移场差分"根本不成立, 照旧算只会退化成每帧整屏重绘。这里直接让路。
        if (LiquifyGlesPreview.requested && LiquifyGlesPreview.fieldArmed) return
        if (!partialInvalidateEnabled || v == null || !canLiquifyPartialInvalidate(v)) {
            postInvalidate()
            return
        }
        // 覆盖层初判: 不可比(rebase/首帧)或没有脏区信息 → 整屏
        if (LiquifyGpuPreview.overlayDirtyFull) {
            postInvalidate()
            return
        }
        ensureViewTransform()
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE

        // 1) 本帧文档脏区 -> 屏幕包围盒(8px 余量, 与 LiquifyGpuPreview.draw 的绘制余量一致)
        if (LiquifyGpuPreview.overlayDirtyValid) {
            val dw = LiquifyGpuPreview.overlayDirtyW
            val dh = LiquifyGpuPreview.overlayDirtyH
            if (dw > 0 && dh > 0) {
                val x0 = LiquifyGpuPreview.overlayDirtyX.toFloat()
                val y0 = LiquifyGpuPreview.overlayDirtyY.toFloat()
                val x1 = x0 + dw
                val y1 = y0 + dh
                for (i in 0 until 4) {
                    viewTransform.docToScreen(
                        if (i == 0 || i == 2) x0 else x1,
                        if (i < 2) y0 else y1,
                        lqPointScratch,
                    )
                    val sx = lqPointScratch[0]
                    val sy = lqPointScratch[1]
                    if (sx < left) left = sx
                    if (sx > right) right = sx
                    if (sy < top) top = sy
                    if (sy > bottom) bottom = sy
                }
                left -= 8f
                top -= 8f
                right += 8f
                bottom += 8f
            }
        }

        // 2) 光标环: 旧位置与当前位置都要重绘
        if (lqRingValid) {
            left = minOf(left, lqRingCx - lqRingR - 2f)
            top = minOf(top, lqRingCy - lqRingR - 2f)
            right = maxOf(right, lqRingCx + lqRingR + 2f)
            bottom = maxOf(bottom, lqRingCy + lqRingR + 2f)
        }
        if (hasLocalCursorPos) {
            val r = if (lqRingValid) lqRingR else 0f
            left = minOf(left, localCursorX - r - 2f)
            top = minOf(top, localCursorY - r - 2f)
            right = maxOf(right, localCursorX + r + 2f)
            bottom = maxOf(bottom, localCursorY + r + 2f)
        }
        if (right <= left || bottom <= top) {
            // 这一帧位移场没变、环也没动: 连重绘都不需要
            return
        }
        // 标尺(debug)并进失效区 —— 与 [invalidateFromRender] 同理; 放在"无需重绘"判断之后,
        // 免得标尺把"一帧都不需要重绘"的情况变成每帧都重绘。
        if (PerfHud.fillHudBounds(hudBoundsScratch)) {
            if (hudBoundsScratch.left < left) left = hudBoundsScratch.left.toFloat()
            if (hudBoundsScratch.top < top) top = hudBoundsScratch.top.toFloat()
            if (hudBoundsScratch.right > right) right = hudBoundsScratch.right.toFloat()
            if (hudBoundsScratch.bottom > bottom) bottom = hudBoundsScratch.bottom.toFloat()
        }
        val l = left.toInt().coerceIn(0, viewW)
        val t = top.toInt().coerceIn(0, viewH)
        val r = right.toInt().coerceIn(0, viewW)
        val b = bottom.toInt().coerceIn(0, viewH)
        if (r <= l || b <= t) {
            postInvalidate()
            return
        }
        postInvalidate(l, t, r, b)
    }

    // ---- 笔尖落点校准: 输入坐标常量偏差补偿 (磁吸壳/磁化笔, 见 model/StylusTipOffset.kt) ----
    // 缓存"自然方向校准值 + 屏幕朝向"解析出的实际修正量: 逐事件只做三个 Int 比较, 仅在用户改动
    // 设置或屏幕旋转时才重新解析 (热路径零分配, AGENTS.md §4.4)。鼠标是绝对定位设备, 不参与补偿。
    private var tipOffsetCacheRawX = Int.MIN_VALUE
    private var tipOffsetCacheRawY = Int.MIN_VALUE
    private var tipOffsetCacheRotation = Int.MIN_VALUE
    private var tipOffsetCacheX = 0
    private var tipOffsetCacheY = 0
    private var appliedTipOffsetX = 0
    private var appliedTipOffsetY = 0

    private fun currentDisplayRotation(): Int = try {
        display?.rotation ?: 0
    } catch (_: Throwable) {
        0
    }

    /** @return true 表示当前存在非零修正量 */
    private fun ensureTipOffsetCache(): Boolean {
        val v = vm ?: return false
        val rawX = v.stylusTipOffsetX
        val rawY = v.stylusTipOffsetY
        // 默认(未校准)路径必须零开销: 不读 display 也不做解析, 只比较两个 Int
        if (rawX == 0 && rawY == 0) {
            if (tipOffsetCacheRawX != 0 || tipOffsetCacheRawY != 0) {
                tipOffsetCacheRawX = 0
                tipOffsetCacheRawY = 0
                tipOffsetCacheX = 0
                tipOffsetCacheY = 0
            }
            return false
        }
        val rotation = currentDisplayRotation()
        if (rawX != tipOffsetCacheRawX || rawY != tipOffsetCacheRawY || rotation != tipOffsetCacheRotation) {
            val resolved = StylusTipOffset(rawX, rawY).toDisplay(rotation)
            tipOffsetCacheRawX = rawX
            tipOffsetCacheRawY = rawY
            tipOffsetCacheRotation = rotation
            tipOffsetCacheX = resolved.x
            tipOffsetCacheY = resolved.y
        }
        return tipOffsetCacheX != 0 || tipOffsetCacheY != 0
    }

    /**
     * 只补偿手写笔: 磁化/磁吸壳影响的是电磁笔 (EMR) 那层的坐标标定, 电容层的手指触摸没有这个偏差;
     * 若把修正平移到手指上, 单指平移与面板点按会整体错位。鼠标是绝对定位设备, 同样豁免。
     */
    private fun hasStylusPointer(event: MotionEvent): Boolean {
        for (i in 0 until event.pointerCount) {
            val toolType = event.getToolType(i)
            if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
                return true
            }
        }
        return false
    }

    /** 施加修正; 返回 true 时调用方必须在 finally 中调用 [undoTipOffset] 精确还原共享事件对象 */
    private fun applyTipOffset(event: MotionEvent): Boolean {
        // 先做最便宜的零值判断, 未校准的用户不该为一层指针遍历买单
        if (!ensureTipOffsetCache() || !hasStylusPointer(event)) return false
        appliedTipOffsetX = tipOffsetCacheX
        appliedTipOffsetY = tipOffsetCacheY
        event.offsetLocation(appliedTipOffsetX.toFloat(), appliedTipOffsetY.toFloat())
        return true
    }

    private fun undoTipOffset(event: MotionEvent, applied: Boolean) {
        if (!applied) return
        event.offsetLocation(-appliedTipOffsetX.toFloat(), -appliedTipOffsetY.toFloat())
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // B4: 真实输入 ⇒ 帧率请求立刻提到最高(静止 1.5s 后自动降回 60Hz)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN,
            -> markInteractionFrameRate()
            else -> Unit
        }
        val tipApplied = applyTipOffset(event)
        try {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    recordPluginPointerMotion(com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_DOWN, event)
                MotionEvent.ACTION_MOVE ->
                    recordPluginPointerMotion(com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_MOVE, event)
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                -> recordPluginPointerMotion(com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_UP, event)
                else -> Unit
            }
            return super.dispatchTouchEvent(event)
        } finally {
            undoTipOffset(event, tipApplied)
        }
    }

    private fun recordPluginPointerMotion(phase: Int, event: MotionEvent) {
        ensureViewTransform()
        val x = event.x
        val y = event.y
        viewTransform.screenToDoc(x, y, pointScratch)
        val toolType = if (event.pointerCount > 0) event.getToolType(0) else MotionEvent.TOOL_TYPE_UNKNOWN
        com.reverie.paint.core.plugin.PluginPointerTracker.record(
            phase = phase,
            screenX = x,
            screenY = y,
            canvasX = pointScratch[0],
            canvasY = pointScratch[1],
            pressure = event.pressure,
            tilt = event.getAxisValue(MotionEvent.AXIS_TILT),
            orientation = event.getAxisValue(MotionEvent.AXIS_ORIENTATION),
            toolType = toolType,
            buttonState = event.buttonState,
        )
    }

    fun onDirectHover(localX: Float, localY: Float, actionMasked: Int, correctTipOffset: Boolean = true) {
        val v = vm ?: return
        // Activity 顶层转发的悬停同样要过落点校准, 否则开关面板时游标会相对画笔位置跳动
        val tipApplied = correctTipOffset && ensureTipOffsetCache()
        val hoverX = if (tipApplied) localX + tipOffsetCacheX else localX
        val hoverY = if (tipApplied) localY + tipOffsetCacheY else localY
        val hideCursor = (effTool() == Tool.BRUSH || effTool() == Tool.ERASER || effTool() == Tool.SMUDGE || effTool() == Tool.LIQUIFY) &&
            v.cursorStyleMode != 4

        when (actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                removeCallbacks(stylusPostUpHoverGuardRunnable)
                val predPos = calculatePredictedHoverPos(hoverX, hoverY, android.os.SystemClock.uptimeMillis())
                setLocalCursorPos(predPos.x, predPos.y)
                v.lastPointerScreenPosition = Offset(hoverX, hoverY)
                v.documentTasks.shortcutZoom.point(hoverX, hoverY, viewW, viewH)
                ensureViewTransform()
                viewTransform.screenToDoc(hoverX, hoverY, pointScratch)
                com.reverie.paint.core.plugin.PluginPointerTracker.record(
                    phase = com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_HOVER,
                    screenX = hoverX,
                    screenY = hoverY,
                    canvasX = pointScratch[0],
                    canvasY = pointScratch[1],
                    pressure = 0f,
                    tilt = 0f,
                    orientation = 0f,
                    toolType = MotionEvent.TOOL_TYPE_STYLUS,
                    buttonState = 0,
                )
                val overUi = isHoverOverUi(hoverX, hoverY)
                localIsHovering = !overUi
                localIsTouching = false
                localPressure = 1f
                invalidateCursor(predPos)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val targetIcon = if (!overUi && hideCursor && systemNullPointer != null) {
                        systemNullPointer
                    } else {
                        systemDefaultPointer
                    }
                    if (targetIcon != null && pointerIcon != targetIcon) {
                        pointerIcon = targetIcon
                    }
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                v.documentTasks.shortcutZoom.leave()
                removeCallbacks(stylusPostUpHoverGuardRunnable)
                lastHoverEventTimeMs = 0L
                localIsHovering = false
                localIsTouching = false
                clearLocalCursorPos()
                com.reverie.paint.core.plugin.PluginPointerTracker.record(
                    phase = com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_EXIT,
                    screenX = hoverX,
                    screenY = hoverY,
                    canvasX = 0f,
                    canvasY = 0f,
                    pressure = 0f,
                    tilt = 0f,
                    orientation = 0f,
                    toolType = MotionEvent.TOOL_TYPE_STYLUS,
                    buttonState = 0,
                )
                invalidateCursor(null)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    if (systemDefaultPointer != null && pointerIcon != systemDefaultPointer) {
                        pointerIcon = systemDefaultPointer
                    }
                }
            }
        }
    }

    public override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val tipApplied = applyTipOffset(event)
        try {
            return dispatchHoverEventInner(event)
        } finally {
            undoTipOffset(event, tipApplied)
        }
    }

    private fun dispatchHoverEventInner(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE ->
                vm?.documentTasks?.shortcutZoom?.point(event.x, event.y, viewW, viewH)
            MotionEvent.ACTION_HOVER_EXIT -> vm?.documentTasks?.shortcutZoom?.leave()
        }
        if (isInteracting || isTransformActive) {
            if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) {
                return super.dispatchHoverEvent(event)
            }
            if (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
                return true
            }
            setLocalCursorPos(event.x, event.y)
            invalidate()
            return true
        }
        return super.dispatchHoverEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val tipApplied = applyTipOffset(event)
        try {
            return dispatchGenericMotionEventInner(event)
        } finally {
            undoTipOffset(event, tipApplied)
        }
    }

    private fun dispatchGenericMotionEventInner(event: MotionEvent): Boolean {
        if (isInteracting || isTransformActive) {
            if (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                if (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
                    return true
                }
                setLocalCursorPos(event.x, event.y)
                invalidate()
                return true
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    // -------------------------------------------------------------
    // 1. 悬停处理 (空中手写笔 / 鼠标) - 原生硬件级重绘，极速低延迟
    // -------------------------------------------------------------
    override fun onHoverEvent(event: MotionEvent): Boolean {
        val v = vm ?: return super.onHoverEvent(event)
        val hideCursor = (effTool() == Tool.BRUSH || effTool() == Tool.ERASER || effTool() == Tool.SMUDGE || effTool() == Tool.LIQUIFY) &&
            v.cursorStyleMode != 4

        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_HOVER_MOVE,
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                if ((event.actionMasked == MotionEvent.ACTION_HOVER_ENTER ||
                        event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) &&
                    event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                ) {
                    return false
                }
                removeCallbacks(stylusPostUpHoverGuardRunnable)
                val predPos = calculatePredictedHoverPos(event.x, event.y, event.eventTime)
                setLocalCursorPos(predPos.x, predPos.y)
                vm?.lastPointerScreenPosition = Offset(event.x, event.y)
                recordPluginPointerMotion(com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_HOVER, event)
                val docPt = screenToDoc(predPos)
                val isEnter = event.actionMasked == MotionEvent.ACTION_HOVER_ENTER
                updateCursorAngleFromDocMove(docPt.x, docPt.y, isEnter)
                val overUi = isHoverOverUi(event.x, event.y)
                localIsHovering = !overUi
                localIsTouching = false
                localPressure = 1f
                physicalEraserActive = (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)

                // 悬空侧键: 按下/释放边沿时把事件交给驱动层状态机
                val hoverButton = event.buttonState
                val isButtonAction = event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS ||
                        event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE
                if (hoverButton != 0 || lastHoverButtonState != 0 || isButtonAction) {
                    getOrCreateStylusDriver()?.onStylusMotionEvent(event)
                }
                lastHoverButtonState = hoverButton

                val prevTempErase = tempEraseActive
                tempEraseActive = getOrCreateStylusDriver()?.isSideButtonEraseActive(event) == true
                if (prevTempErase != tempEraseActive) {
                    invalidate()
                } else {
                    invalidateCursor(predPos)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val targetIcon = if (!overUi && hideCursor && systemNullPointer != null) {
                        systemNullPointer
                    } else {
                        systemDefaultPointer
                    }
                    if (targetIcon != null && pointerIcon != targetIcon) {
                        pointerIcon = targetIcon
                    }
                }
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                // 侧键仍被追踪为按下时笔已离开悬停场: 通知驱动层冲销挂起的按压
                removeCallbacks(stylusPostUpHoverGuardRunnable)
                recordPluginPointerMotion(com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_EXIT, event)
                lastHoverEventTimeMs = 0L
                if (lastHoverButtonState != 0) {
                    getOrCreateStylusDriver()?.onStylusHoverExited()
                    lastHoverButtonState = 0
                }
                tempEraseActive = false
                physicalEraserActive = false
                localIsHovering = false
                localIsTouching = false
                clearLocalCursorPos()
                invalidateCursor(null)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    if (systemDefaultPointer != null && pointerIcon != systemDefaultPointer) {
                        pointerIcon = systemDefaultPointer
                    }
                }
                return true
            }
        }
        return super.onHoverEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val driver = getOrCreateStylusDriver()
        if (driver?.onGenericMotionEvent(event) == true) {
            return true
        }
        if (event.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER)) {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_HOVER_MOVE ||
                action == MotionEvent.ACTION_HOVER_ENTER ||
                action == MotionEvent.ACTION_BUTTON_PRESS ||
                action == MotionEvent.ACTION_BUTTON_RELEASE
            ) {
                if ((action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_ENTER) &&
                    event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                ) {
                    return false
                }
                removeCallbacks(stylusPostUpHoverGuardRunnable)
                val predPos = calculatePredictedHoverPos(event.x, event.y, event.eventTime)
                setLocalCursorPos(predPos.x, predPos.y)
                vm?.lastPointerScreenPosition = Offset(event.x, event.y)
                recordPluginPointerMotion(com.reverie.paint.core.plugin.PluginPointerTracker.PHASE_HOVER, event)
                val overUi = isHoverOverUi(event.x, event.y)
                localIsHovering = !overUi
                localIsTouching = false
                // 与 onHoverEvent 一致: 悬空侧键边沿接入驱动层 (部分 ROM 从此路径派发悬停与按键边沿)
                val hoverButton = event.buttonState
                val isButtonAction = action == MotionEvent.ACTION_BUTTON_PRESS ||
                        action == MotionEvent.ACTION_BUTTON_RELEASE
                if (hoverButton != 0 || lastHoverButtonState != 0 || isButtonAction) {
                    getOrCreateStylusDriver()?.onStylusMotionEvent(event)
                }
                lastHoverButtonState = hoverButton

                physicalEraserActive = (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)
                val prevTempErase = tempEraseActive
                tempEraseActive = getOrCreateStylusDriver()?.isSideButtonEraseActive(event) == true
                if (prevTempErase != tempEraseActive) {
                    invalidate()
                } else {
                    invalidateCursor(predPos)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val v = vm
                    val hideCursor = (effTool() == Tool.BRUSH || effTool() == Tool.ERASER || effTool() == Tool.SMUDGE || effTool() == Tool.LIQUIFY) &&
                        (v?.cursorStyleMode != 4)
                    val targetIcon = if (v?.isSpacePanning == true || effTool() == Tool.PAN) {
                        if (isSpaceDragging) systemGrabPointer ?: systemHandPointer else systemHandPointer ?: systemDefaultPointer
                    } else if (effTool() == Tool.ZOOM) {
                        systemZoomInPointer ?: systemDefaultPointer
                    } else if (!overUi && hideCursor && systemNullPointer != null) {
                        systemNullPointer
                    } else {
                        systemDefaultPointer
                    }
                    if (targetIcon != null && pointerIcon != targetIcon) {
                        pointerIcon = targetIcon
                    }
                }
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    // -------------------------------------------------------------
    // 2. 接触触控处理 (手写笔落笔绘画 vs 手指画布导航)
    // -------------------------------------------------------------
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 触摸派发里任何未捕获异常都会一路抛到 Android 输入管线: 输入线程不持有可重抛的
        // Java 栈, ART 在 MessageQueue::raiseAndClearException -> Thread::AssertNoPendingException
        // 处直接 abort 整个进程 —— 1.6.5 遥测 7db7fd4204 (SM-X700, SIGABRT) 就是这条栈,
        // 现场只有"载入工程 -> 切工具 -> 载入预设"三条面包屑, 看不出是谁抛的。
        // 兜住: 记日志 + 写一条 handled 报告给遥测, 画笔不至于把整进程带走。
        return try {
            if (threeFingerSlide.active && !canContinueThreeFingerSlide(event)) finishThreeFingerSlide()
            if (event.actionMasked == MotionEvent.ACTION_DOWN && editMenuGestureActive) {
                removeCallbacks(threeFingerLongPressRunnable)
                removeCallbacks(continuousRedoRunnable)
                editMenuGestureActive = false
                isContinuousUndoing = false
                isTransformActive = false
                isPinchMotion = false
                maxTouchPointers = 0
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    vm?.let { owner ->
                        val input = owner.shortcutInput
                        input.down = true
                        if (owner.holdTemporaryKey != null) input.usedTool = true
                        heldContactTool = if (filterSessionActive) null else input.contactTool()
                        owner.documentTasks.shortcutZoom.reset()
                    }
                }
                MotionEvent.ACTION_UP -> if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                    event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
                ) {
                    vm?.documentTasks?.shortcutZoom?.point(event.x, event.y, viewW, viewH, event.eventTime)
                }
                MotionEvent.ACTION_CANCEL -> vm?.documentTasks?.shortcutZoom?.reset()
            }
            if (vm?.isQuickShapeEditing == true || shapeHoldInput.waiting) {
                shapeHoldInput.dispatch(this, event)
            } else {
                handleShortcutTouch(event) || handleTouchEvent(event)
            }
        } catch (t: Throwable) {
            runCatching { finishThreeFingerSlide() }
            android.util.Log.e("ReverieTouch", "onTouchEvent threw: ${t}", t)
            runCatching {
                com.reverie.paint.core.CrashHandler.recordHandledException(context, t, "CanvasTouchView.onTouchEvent")
            }
            true
        } finally {
            if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP ||
                (event.actionMasked == MotionEvent.ACTION_POINTER_UP &&
                    event.getToolType(event.actionIndex) == MotionEvent.TOOL_TYPE_STYLUS)
            ) {
                heldContactTool = null
                vm?.finishShortcutContact(event.actionMasked == MotionEvent.ACTION_CANCEL)
            }
        }
    }

    /**
     * View 默认触摸实现的类内桥接: 拆分到扩展文件的 [handleTouchEvent] 无法直接写 `super`
     * (Kotlin 扩展函数没有 super), 由这里原样转发, 语义与直接调用 super 完全一致。
     */
    internal fun superOnTouchEvent(event: MotionEvent): Boolean = super.onTouchEvent(event)

    /** 同上: 拆到扩展文件的 [drawCanvas] 首行需要回落到 View 默认 onDraw 清屏。 */
    internal fun superOnDraw(canvas: Canvas) = super.onDraw(canvas)

    /**
     * s13-C5: 顶栏撤销/重做在笔画进行中被点下 (UI 线程)。按"取消当前笔画"收掉这一笔 (主笔与
     * 镜像同时回滚, 关对称撤销宏), 与双指撤销手势在笔画中的处理一致; 之后调用方照常执行撤销/重做。
     * 返回是否真的中止了一笔。液化等非画笔工具不处理 (保持原行为)。
     * 插件落笔工具 (Tool.PLUGIN) 与画笔同口径: 回滚引擎笔画 + 给落笔回调会话补空轨迹 END。
     */
    override fun abortActiveStrokeForHistory(): Boolean {
        if (abortVectorInk()) return true
        if (!strokeStarted) return false
        when (strokeTool) {
            Tool.BRUSH, Tool.ERASER, Tool.SMUDGE, Tool.PLUGIN -> Unit
            else -> return false
        }
        val v = vm ?: return false
        removeCallbacks(quickShapeHold)
        isPendingLongPress = false
        longPressToken++
        cachedDriver?.feedbackManager?.setWritingHapticsEnabled(false)
        cachedDriver?.feedbackManager?.stopStrokeSound()
        v.quickShapeCapture = null
        // 插件落笔工具: 回调会话侧补一个空轨迹 END + 还原笔刷参数快照 (与画笔同口径回滚引擎笔画)
        if (strokeTool == Tool.PLUGIN) pluginStrokeAbort(v)
        v.touchCancel()
        abortAndClearRealInk()
        clearAllEvasionState(v)
        strokeStarted = false
        strokeAbortedUntilUp = true
        safeEndSymmetryUndoMacro()
        resetMirrorBranches()
        resetAssistState()
        clearPredictionState(triggerInvalidate = true)
        currentStrokeDocPos = Offset.Zero
        firstDocPos = Offset.Zero
        shapeEndDocPos = Offset.Zero
        return true
    }

    internal fun CanvasTouchView.cancelActiveStroke(v: PaintViewModel) {
        firstDocPos = Offset.Zero
        shapeEndDocPos = Offset.Zero
        when (strokeTool) {
            Tool.BRUSH, Tool.ERASER, Tool.SMUDGE -> {
                cachedDriver?.feedbackManager?.setWritingHapticsEnabled(false)
                cachedDriver?.feedbackManager?.stopStrokeSound()
                v.quickShapeCapture = null
                abortAndClearRealInk()
                v.touchCancel()
                resetMirrorBranches()
                safeEndSymmetryUndoMacro()
                resetAssistState()
                clearPredictionState(triggerInvalidate = true)
                strokeStarted = false
            }
            Tool.LIQUIFY -> {
                removeCallbacks(liquifyFlushRunnable)
                liquifyFlushPosted = false
                liquifySession.reset()
                liquifyFieldGesture = false
                liquifyBasePolicy.reset()
                liquifyDrawRect = null
                v.liquifyCancel()
                strokeStarted = false
            }
            Tool.FILL, Tool.MAGICWAND, Tool.SELECT_SIMILAR -> {
                if (liveToleranceAdjusting) {
                    v.cancelLiveTolerancePreview()
                    liveToleranceAdjusting = false
                }
                strokeStarted = false
            }
            Tool.PLUGIN -> {
                // 两条取消路径必须分开:
                //  - 会话断开 (连续回调失败 → 宿主 exitPluginTool 切走工具): 只收尾回调会话并**正常收笔**,
                //    已落的墨必须保留 —— 绝不能 touchCancel (那会把用户已画的整笔回滚掉)
                //  - 用户主动切走工具 / 撤销: 与画笔同口径回滚引擎笔画 (touchCancel 内部照旧在同一个
                //    runCore 里发 PluginStrokeEvents.postEnd), 并给落笔回调会话一个空轨迹 END
                if (com.reverie.paint.core.plugin.PluginStrokeSession.consumeDisconnectLatch()) {
                    pluginStrokeFinishOnDisconnect(v)
                } else {
                    pluginStrokeAbort(v)
                    v.touchCancel()
                    strokeStarted = false
                }
            }
            else -> {
                strokeStarted = false
            }
        }
    }

    internal fun CanvasTouchView.updateStylusSensors(
        event: MotionEvent,
        pointerIndex: Int,
        isStylus: Boolean,
        historyPos: Int = -1,
    ) {
        if (!isStylus) {
            touchTiltX = 0.0
            touchTiltY = 0.0
            touchRotation = 0.0
            return
        }
        // 笔身旋转先于倾角解析: 它与倾角无关, 不能因为倾角缺失就一起清零 (见 resolveTouchRotation)
        touchRotation = resolveTouchRotation(event, pointerIndex, historyPos)

        val tiltRad = if (historyPos >= 0) {
            event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIndex, historyPos)
        } else {
            event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex)
        }
        if (!tiltRad.isFinite() || tiltRad < 0f) {
            touchTiltX = 0.0
            touchTiltY = 0.0
            return
        }
        val orientationRad = if (historyPos >= 0) {
            event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex, historyPos)
        } else {
            event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex)
        }
        if (orientationRad.isNaN()) {
            touchTiltX = 0.0
            touchTiltY = 0.0
            return
        }
        val canvasRotRad = Math.toRadians(canvasRotation.toDouble())
        val docOrientationRad = orientationRad.toDouble() - canvasRotRad
        val tiltDeg = (tiltRad.toDouble() * (180.0 / Math.PI)).coerceIn(0.0, 60.0)
        touchTiltX = (Math.sin(docOrientationRad) * tiltDeg).coerceIn(-60.0, 60.0)
        touchTiltY = (-Math.cos(docOrientationRad) * tiltDeg).coerceIn(-60.0, 60.0)
    }

    /**
     * 笔身旋转 (Barrel Rotation) 解析 —— Krita 的 Rotation 传感器输入。
     *
     * 来源是通用旋转轴 AXIS_RZ(弧度), 与倾角方位角 AXIS_ORIENTATION 无关: 后者是笔尖指向的
     * 方位角, 拿它当自转会让带朝向动态的笔刷在画弧线/折线时 dab 剧烈扭曲撕裂 (历史结论, 勿改回)。
     * 换算口径与 Krita/Qt 官方修复一致, 见 [BarrelRotationPolicy]。
     *
     * 设备未上报 AXIS_RZ 时必须保持 0: 该轴缺省读数是 0 弧度, 换算后是 180°,
     * 会把 Rotation 动态顶到曲线末端 —— 无自转硬件的用户会突然看到笔刷变形。
     */
    internal fun CanvasTouchView.resolveTouchRotation(event: MotionEvent, pointerIndex: Int, historyPos: Int): Double {
        val roll = vm?.barrelRoll
        if (roll != null) {
            val posture = roll.penPostureDegrees(event, pointerIndex, historyPos)
            if (posture.isFinite()) return posture
        }
        if (!deviceReportsBarrelRotation(event)) return 0.0
        val rz = if (historyPos >= 0) {
            event.getHistoricalAxisValue(MotionEvent.AXIS_RZ, pointerIndex, historyPos)
        } else {
            event.getAxisValue(MotionEvent.AXIS_RZ, pointerIndex)
        }
        return BarrelRotationPolicy.fromRadians(rz)
    }

    /**
     * 手写笔输入能力清单 —— 每台设备只打一条, 进 logcat 后会被「全景系统运行诊断」抓取。
     * 用来回答「为什么有些用户的倾斜/笔身旋转用不了」: 直接看该设备的 AXIS_TILT /
     * AXIS_ORIENTATION / AXIS_RZ 有没有实际量程, 而不是靠猜笔的型号。
     */
    internal fun CanvasTouchView.logStylusAxesOnce(event: MotionEvent, pointerIndex: Int) {
        if (loggedStylusDeviceId == event.deviceId) return
        val device = event.device ?: return
        loggedStylusDeviceId = event.deviceId
        fun range(axis: Int): String = try {
            val r = device.getMotionRange(axis)
            if (r == null) "none" else "${r.min}..${r.max}"
        } catch (_: Exception) {
            "err"
        }
        val toolType = when (event.getToolType(pointerIndex)) {
            MotionEvent.TOOL_TYPE_STYLUS -> "stylus"
            MotionEvent.TOOL_TYPE_ERASER -> "eraser"
            MotionEvent.TOOL_TYPE_MOUSE -> "mouse"
            else -> "other(${event.getToolType(pointerIndex)})"
        }
        val batterySummary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val bs = device.batteryState
                if (bs.isPresent && bs.capacity.isFinite() && bs.capacity >= 0f) {
                    " battery=${(bs.capacity * 100f).toInt()}%"
                } else {
                    ""
                }
            } catch (_: Exception) {
                ""
            }
        } else {
            ""
        }
        android.util.Log.i(
            "ReverieStylus",
            "stylus-axes device=${device.name} id=${event.deviceId} tool=$toolType " +
                "tilt=${range(MotionEvent.AXIS_TILT)} orientation=${range(MotionEvent.AXIS_ORIENTATION)} " +
                "rz=${range(MotionEvent.AXIS_RZ)} dist=${range(MotionEvent.AXIS_DISTANCE)} " +
                "pressure=${range(MotionEvent.AXIS_PRESSURE)}$batterySummary",
        )
    }

    /** AXIS_RZ 是否有实际量程 (按设备缓存一次; getDevice() 为空时按不支持处理) */
    internal fun CanvasTouchView.deviceReportsBarrelRotation(event: MotionEvent): Boolean {
        val deviceId = event.deviceId
        val cached = barrelRotationSupported
        if (cached != null && barrelRotationDeviceId == deviceId) return cached
        val supported = try {
            event.device?.getMotionRange(MotionEvent.AXIS_RZ) != null
        } catch (_: Exception) {
            false
        }
        barrelRotationSupported = supported
        barrelRotationDeviceId = deviceId
        return supported
    }

    /** 落笔: 倾角直通硬件值 (docX/docY 不再使用, 保留签名以免改动全部调用点) */
    @Suppress("UNUSED_PARAMETER")
    internal fun CanvasTouchView.beginStrokeTilt(hwTiltX: Double, hwTiltY: Double, docX: Float, docY: Float) {
        strokeTiltX = StrokeTiltPolicy.component(hwTiltX)
        strokeTiltY = StrokeTiltPolicy.component(hwTiltY)
    }

    /** 每个采样点: 倾角直通硬件值; 必须在消费该点坐标的 touchMove 之前调用 */
    @Suppress("UNUSED_PARAMETER")
    internal fun CanvasTouchView.resolveStrokeTilt(hwTiltX: Double, hwTiltY: Double, docX: Float, docY: Float) {
        strokeTiltX = StrokeTiltPolicy.component(hwTiltX)
        strokeTiltY = StrokeTiltPolicy.component(hwTiltY)
    }

    internal fun CanvasTouchView.setPredictedScreenPoint(x: Float, y: Float) {
        predictedScreenX = x
        predictedScreenY = y
    }

    internal fun CanvasTouchView.clearPredictedScreenPoint() {
        predictedScreenX = Float.NaN
        predictedScreenY = Float.NaN
    }

    internal fun CanvasTouchView.recordTouchSample(x: Float, y: Float, timeMs: Long) {
        if (!x.isFinite() || !y.isFinite()) return
        touchHistoryX[touchHistoryHead] = x
        touchHistoryY[touchHistoryHead] = y
        touchHistoryTime[touchHistoryHead] = timeMs
        touchHistoryHead = (touchHistoryHead + 1) % 64
        if (touchHistoryCount < 64) touchHistoryCount++
    }

    internal fun CanvasTouchView.resetTouchHistory() {
        touchHistoryCount = 0
        touchHistoryHead = 0
    }

    internal fun CanvasTouchView.clearPredictionState(triggerInvalidate: Boolean = false) {
        frontBufferOverlay?.clearPreview()
        if (isWatchdogScheduled) {
            removeCallbacks(predictionStagnationRunnable)
            isWatchdogScheduled = false
        }
        val had = hasPredictedScreenPoint
        clearPredictedScreenPoint()
        smoothedCursorPressure = -1f
        priorStrokeScreenPos = Offset.Zero
        smoothedLeadMs = 20f
        resetTouchHistory()
        try {
            huaweiPredictor?.reset()
        } catch (_: Throwable) {}
        try {
            xiaomiPredictor?.reset()
        } catch (_: Throwable) {}
        universalPredictor.reset()
        if (triggerInvalidate && had) {
            postInvalidateOnAnimation()
        }
    }

    /**
     * 计算悬空状态手写笔 1 帧 VSYNC 极轻量前向外推位置，补偿显示呈现延迟。
     */
    internal fun CanvasTouchView.calculatePredictedHoverPos(rawX: Float, rawY: Float, eventTimeMs: Long): Offset {
        val dt = if (lastHoverEventTimeMs > 0L) eventTimeMs - lastHoverEventTimeMs else 0L
        var predX = rawX
        var predY = rawY

        if (vm?.frontBufferPredictionEnabled == true && dt in 2L..100L) {
            val vx = (rawX - lastHoverRawX) / dt
            val vy = (rawY - lastHoverRawY) / dt
            val speed = hypot(vx, vy)
            // 仅在真实移动时前瞻，静止不产生漂移 (最低阈值 0.05px/ms)
            if (speed > 0.05f) {
                val reportRateMs = universalPredictor.avgReportRateMs.coerceIn(6f, 20f)
                var leadDx = vx * reportRateMs
                var leadDy = vy * reportRateMs
                val leadDist = hypot(leadDx, leadDy)
                val maxLeadPx = 25f * density
                if (leadDist > maxLeadPx) {
                    val scale = maxLeadPx / leadDist
                    leadDx *= scale
                    leadDy *= scale
                }
                predX += leadDx
                predY += leadDy
            }
        }

        lastHoverRawX = rawX
        lastHoverRawY = rawY
        lastHoverEventTimeMs = eventTimeMs

        val w = width.toFloat()
        val h = height.toFloat()
        val clampedX = if (w > 0f) predX.coerceIn(0f, w) else predX
        val clampedY = if (h > 0f) predY.coerceIn(0f, h) else predY
        return Offset(clampedX, clampedY)
    }

    /** 预测笔尖圆点只给纯色高不透明的一级预测笔刷 (半透明/水彩/纹理笔刷上画点会露馅)。 */
    internal fun CanvasTouchView.predictedTipEligible(v: PaintViewModel): Boolean =
        RealInkHoldPolicy.isRealInkTool(tool, effTool()) &&
            v.effectivePredictionTier == PaintViewModel.PredictionFidelityTier.TIER_1 &&
            v.brushOpacity >= 0.85 && (v.brushFlow <= 0.0 || v.brushFlow >= 0.85)

    /**
     * 按住期间的预测笔尖: 沿预测方向从当前触点外推, 最多 0.85 倍笔宽 (与真墨末端重叠衔接,
     * 不脱节成孤立点)。只写快照, 不进引擎, 零分配。
     */
    internal fun CanvasTouchView.updatePredictedTip(v: PaintViewModel, rawX: Float, rawY: Float) {
        val hasSymmetry = v.drawingGuide.mode == GuideMode.SYMMETRY && v.drawingGuide.assistedDrawing
        if (hasSymmetry ||
            AssistedDrawingGeometry.isDirectionalAssistActive(v.drawingGuide) ||
            !hasPredictedScreenPoint ||
            !predictedTipEligible(v)
        ) {
            realInk.tipWidth = 0f
            return
        }
        val scale = (canvasZoom * canvasFitScale).coerceAtLeast(0.001f)
        val pForWidth =
            if (predictedPressure.isFinite() && predictedPressure > 0.02f) predictedPressure else localPressure
        val pFrac = if (v.brushPressureEnabled) pressureFractionCached(pForWidth) else 1f
        val w = (v.brushSize.toFloat() * scale * pFrac).coerceAtLeast(1.5f)
        val dx = predictedScreenX - rawX
        val dy = predictedScreenY - rawY
        val dist = hypot(dx, dy)
        if (!dist.isFinite() || dist < 1.5f) {
            realInk.tipWidth = 0f
            return
        }
        val maxLead = maxOf(w * 0.85f, 6f * density).coerceAtMost(28f * density)
        val d = dist.coerceAtMost(maxLead)
        realInk.tipX = rawX + dx / dist * d
        realInk.tipY = rawY + dy / dist * d
        realInk.tipColor = (resolveBrushColorCached(v.brushColor) and 0x00FFFFFF) or (0xFF shl 24)
        realInk.tipWidth = w
    }

    /** 按住期间光标不走视图失效, 位置/半径记进快照, 由前缓冲随墨一起画。 */
    internal fun CanvasTouchView.noteHoldCursor(screenX: Float, screenY: Float, pressure: Float) {
        val v = vm
        var cx = screenX
        var cy = screenY
        if (hasPredictedScreenPoint && predictedScreenX.isFinite() && predictedScreenY.isFinite()) {
            val dx = predictedScreenX - screenX
            val dy = predictedScreenY - screenY
            val dist = hypot(dx, dy)
            val maxLead = 24f * density
            if (dist in 0.5f..maxLead) {
                cx = screenX + dx * 0.65f
                cy = screenY + dy * 0.65f
            } else if (dist > maxLead) {
                val s = (maxLead * 0.65f) / dist
                cx = screenX + dx * s
                cy = screenY + dy * s
            }
        }
        realInk.cursorX = cx
        realInk.cursorY = cy
        if (!realInk.held || v == null) {
            realInk.cursorR = 0f
            realInk.symCursorCount = 0
            if (holeCursorBoxValid) invalidateHoleCursor()
            return
        }
        val t = effTool()
        val cursorMode = if (t == Tool.ERASER) v.eraserCursorMode else v.brushCursorMode
        val style = v.cursorStyleMode
        realInk.cursorStyle = style
        val showWhileDrawing = cursorMode == 1 || cursorMode == 3
        if (!showWhileDrawing || style == 4 || (t != Tool.BRUSH && t != Tool.ERASER && t != Tool.SMUDGE) ||
            dynamicGuideAbortsFrame(v)
        ) {
            realInk.cursorR = 0f
            realInk.symCursorCount = 0
            if (holeCursorBoxValid) invalidateHoleCursor()
            return
        }
        val scale = (canvasZoom * canvasFitScale).coerceAtLeast(0.001f)
        val size = if (t == Tool.ERASER && tool != Tool.ERASER) {
            v.getToolEffectiveSize("eraser").toFloat()
        } else {
            v.brushSize.toFloat()
        }
        val sample = if (pressure.isFinite()) pressure.coerceIn(0f, 1f) else 1f
        smoothedCursorPressure =
            if (smoothedCursorPressure < 0f) sample else smoothedCursorPressure * 0.65f + sample * 0.35f
        realInk.cursorR = CursorOutlineGeometry.outlineRadius(
            size, scale, pressureFractionCached(smoothedCursorPressure), v.cursorOutlineReflectsActualSize,
        )

        // 记入对称镜像分支光标位置 (由前缓冲随墨一起在 GL 线程直出)
        if (v.drawingGuide.mode == GuideMode.SYMMETRY && v.drawingGuide.assistedDrawing) {
            ensureViewTransform()
            viewTransform.screenToDoc(cx, cy, pointScratch)
            val count = v.drawingGuide.writeSymmetricPoints(
                pointScratch[0], pointScratch[1],
                v.docWidth, v.docHeight,
                symScratchX, symScratchY
            )
            for (i in 0 until count) {
                viewTransform.docToScreen(symScratchX[i], symScratchY[i], pointScratch)
                realInk.symCursorX[i] = pointScratch[0]
                realInk.symCursorY[i] = pointScratch[1]
            }
            realInk.symCursorCount = count
        } else {
            realInk.symCursorCount = 0
        }
        if (realInk.strokeHoles != null || holeCursorBoxValid) invalidateHoleCursor()
    }

    /** 画笔颜色字符串 -> 颜色值的解析缓存 (brushColor 每帧都可能被读取) */
    internal fun CanvasTouchView.resolveBrushColorCached(hex: String): Int {
        val cached = cachedColorHex
        if (cached === hex || cached == hex) return cachedColorInt
        val parsed =
            try {
                android.graphics.Color.parseColor(hex)
            } catch (_: Throwable) {
                android.graphics.Color.BLACK
            }
        cachedColorHex = hex
        cachedColorInt = parsed
        return parsed
    }

    /**
     * 压力曲线的量化缓存。压力曲线由引擎侧提供 (JNI), 落笔期间压力逐帧连续
     * 变化但幅度很小, 按 1/256 量化后绝大多数帧直接命中缓存。
     */
    internal fun CanvasTouchView.pressureFractionCached(p: Float): Float {
        val key = (p.coerceIn(0f, 1f) * 256f).toInt()
        if (key == cachedPressureKey) return cachedPressureFraction
        val frac =
            try {
                ReverieCoreBridge.brushPressureFraction(p)
            } catch (_: Throwable) {
                1f
            }
        cachedPressureKey = key
        cachedPressureFraction = frac
        return frac
    }

    /**
     * 渲染线程写完一帧后调用: 只让真正变化的区域重绘 (配合渲染路径分离,
     * 位图不变的区域不再重绘, 省下大画幅下每帧的整屏 GPU 填充)。
     *
     * 任何"会在脏区之外重绘"的覆盖层处于活动状态时 (光标 / 预测笔迹 /
     * 镜像笔迹 / 像素网格 / 画布旋转 / 变换会话) 一律回退全量重绘 ——
     * 宁可多画一次, 也不允许出现边缘残影。
     */
    override fun invalidateFromRender() {
        lastInvalidateFromRenderUptimeNs = SystemClock.elapsedRealtimeNanos()
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            postInvalidate()
            return
        }
        val v = vm
        val snap = v?.renderDirtySnapshot
        if (!partialInvalidateEnabled || v == null || snap == null) {
            postInvalidate()
            return
        }
        val dw = snap[2]
        val dh = snap[3]
        if (dw <= 0 || dh <= 0 || !canPartialInvalidate(v, dw, dh)) {
            postInvalidate()
            return
        }
        ensureViewTransform()
        viewTransform.bitmapRectToScreenBounds(
            snap[0].toFloat(),
            snap[1].toFloat(),
            (snap[0] + dw).toFloat(),
            (snap[1] + dh).toFloat(),
            renderBoundsScratch,
        )
        var left = renderBoundsScratch[0].coerceAtLeast(0)
        var top = renderBoundsScratch[1].coerceAtLeast(0)
        var right = renderBoundsScratch[2].coerceAtMost(viewW)
        var bottom = renderBoundsScratch[3].coerceAtMost(viewH)
        if (right <= left || bottom <= top) {
            postInvalidate()
            return
        }
        // 标尺(debug)必须整块重绘: 它的行数会随数据出现/消失, 只刷新损坏区会留下两代文本
        // 拼接的残迹。标尺关闭时这里是纯读一次布尔(见 PerfHud.fillHudBounds)。
        if (PerfHud.fillHudBounds(hudBoundsScratch)) {
            if (hudBoundsScratch.left < left) left = hudBoundsScratch.left
            if (hudBoundsScratch.top < top) top = hudBoundsScratch.top
            if (hudBoundsScratch.right > right) right = hudBoundsScratch.right
            if (hudBoundsScratch.bottom > bottom) bottom = hudBoundsScratch.bottom
        }
        postInvalidate(left, top, right, bottom)
    }

    /** 局部失效的安全条件, 任一条不满足就整屏重绘 */
    internal fun CanvasTouchView.canPartialInvalidate(v: PaintViewModel, dirtyW: Int, dirtyH: Int): Boolean {
        // 回放与动画播放按帧整体切换画面, 只失效引擎回报的脏区会留下上一帧残影
        if (v.currentPage == Page.REPLAY || v.anim.isPlaying) return false
        if (!viewTransform.isAxisAligned) return false
        if (v.pixelGridEnabled && viewTransform.currentScale >= 4f) return false
        if (v.brushStudioOpen || v.moreSettingsOpen || overlayPanelsOpen) return false
        if (hasLocalCursorPos || localIsTouching || localIsHovering) return false
        if (hasPredictedScreenPoint) return false
        if (isTransformActive || isInteracting) return false
        val guide = v.drawingGuide
        if (guide.mode == GuideMode.SYMMETRY && guide.assistedDrawing && mirrorBranchHasSamples()) return false
        val viewArea = viewW.toLong() * viewH.toLong()
        if (viewArea <= 0L) return false
        // 脏区超过视口一半时就省不下什么了, 整屏一次画完更划算
        return dirtyW.toLong() * dirtyH.toLong() * 2L <= viewArea
    }

    /**
     * Phase 2: 局部失效的安全条件。与 [canPartialInvalidate] 的唯一区别是**不再因光标活动而整屏**
     * —— 液化手势期间光标环必然活动且 `isInteracting` 恒为 true, 若沿用旧条件该优化等于不存在。
     * 改为把环的前后位置并进失效矩形; 其余"会在脏区之外重绘"的覆盖层仍一律整屏。
     */
    internal fun CanvasTouchView.canLiquifyPartialInvalidate(v: PaintViewModel): Boolean {
        if (v.currentPage == Page.REPLAY || v.anim.isPlaying) return false
        if (!viewTransform.isAxisAligned) return false
        if (v.pixelGridEnabled) return false
        if (v.brushStudioOpen || v.moreSettingsOpen || overlayPanelsOpen) return false
        if (isTransformActive || isPinchMotion || maxTouchPointers >= 2) return false
        val guide = v.drawingGuide
        // 对称镜像会在光标之外多画几个环, 不在失效矩形内 ⇒ 整屏
        if (guide.mode == GuideMode.SYMMETRY && guide.assistedDrawing) return false
        return viewW > 0 && viewH > 0
    }

    // ---------------- Phase 5 · C3-2: 场通路(拖动期零引擎解算 + 抬笔一次性提交) ----------------

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (event != null && getOrCreateStylusDriver()?.onStylusKeyEvent(event) == true) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (event != null && getOrCreateStylusDriver()?.onStylusKeyEvent(event) == true) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

/** UI 侧需要 View 专有操作时，使用所属绘画会话的已挂载画布。 */
internal val PaintViewModel.activeTouchView: CanvasTouchView?
    get() = canvasHost as? CanvasTouchView
