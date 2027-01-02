/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import android.graphics.Bitmap

/**
 * JNI bridge to the C++ ReverieCore engine (Krita-based painting core).
 * All methods are thin wrappers over the native library.
 */
object ReverieCoreBridge {
    /**
     * The engine links Qt6Core (for Krita's QObject-based classes) and
     * KF6I18n, whose KCatalogStaticData ctor calls
     * QAndroidApplication::context() and invokes getAssets() on it without
     * checking validity. In a pure Compose Activity Qt has no registered
     * context, so context() returns null and the call crashes with
     * "GetMethodID received NULL jclass".
     *
     * QtActivity normally registers the Activity via QtNative.setActivity.
     * We emulate that with reflection: set the private static m_activity
     * field so Qt's context() returns our Activity. The class loader is
     * registered first for the same reason (Qt finds its classes through
     * the app class loader).
     */
    fun initQtAndroid() {
        try {
            val qtNative = Class.forName("org.qtproject.qt.android.QtNative")
            qtNative
                .getMethod("setClassLoader", ClassLoader::class.java)
                .invoke(null, this.javaClass.classLoader)
            android.util.Log.i("RP-BRIDGE", "QtNative.setClassLoader OK")

            val activityField = qtNative.getDeclaredField("m_activity")
            activityField.isAccessible = true
            val activityClass = Class.forName("android.app.Activity")
            val act = mainActivity
            if (act != null) {
                activityField.set(null, activityClass.cast(act))
                android.util.Log.i("RP-BRIDGE", "QtNative.m_activity registered")
            } else {
                android.util.Log.w("RP-BRIDGE", "mainActivity null, skip activity registration")
            }
        } catch (t: Throwable) {
            android.util.Log.e("RP-BRIDGE", "Qt init failed", t)
        }
    }

    /** Called from MainActivity.onResume so Qt always has a live context. */
    fun syncActivity(activity: android.app.Activity) {
        mainActivity = activity
        // The native library may already be loaded; re-register the
        // activity if the field update matters for later context() calls.
        try {
            val qtNative = Class.forName("org.qtproject.qt.android.QtNative")
            val activityField = qtNative.getDeclaredField("m_activity")
            activityField.isAccessible = true
            val activityClass = Class.forName("android.app.Activity")
            activityField.set(null, activityClass.cast(activity))
            android.util.Log.i("RP-BRIDGE", "syncActivity: m_activity registered OK")
        } catch (t: Throwable) {
            android.util.Log.e("RP-BRIDGE", "syncActivity failed", t)
        }
    }

    @Volatile
    var mainActivity: android.app.Activity? = null

    @Volatile
    private var nativeLoaded = false

    /**
     * Must be called from MainActivity.onCreate AFTER the activity exists,
     * so Qt's C++ side (initJNI) reads a live activity reference into its
     * global g_jActivity cache. Calling it earlier (in a class-init block)
     * would cache null and KF6I18n's context() calls would still crash.
     */
    fun ensureLoaded() {
        if (nativeLoaded) return
        nativeLoaded = true
        initQtAndroid()
        System.loadLibrary("reverie_jni")
        mainActivity?.let { act ->
            CrashHandler.init(act)
            val swapDir = java.io.File(act.cacheDir, "swap").apply { mkdirs() }
            try {
                configureTileEngine(swapDir.absolutePath)
            } catch (e: UnsatisfiedLinkError) {
                android.util.Log.w("ReverieCoreBridge", "configureTileEngine not available in native library", e)
            }
        }
    }

    external fun newDocument(
        w: Int,
        h: Int,
    ): Boolean

    external fun newDocumentEx(
        w: Int,
        h: Int,
        infiniteCanvas: Boolean,
    ): Boolean

    external fun setInfiniteCanvas(infinite: Boolean)

    external fun isInfiniteCanvas(): Boolean
    external fun infiniteContentBounds(): IntArray?
    external fun renderInfiniteStrip(
        bitmap: Bitmap,
        x: Int,
        y: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        outputHeight: Int,
        outputTop: Int,
    ): Boolean

    external fun fillBackground(color: String)

    external fun clearCanvas()

    external fun addLayer(name: String)

    external fun removeLayer(index: Int)

    external fun setCurrentLayer(index: Int)

    external fun layerCount(): Int

    external fun findLayersAtPoint(x: Int, y: Int, radius: Int = 4): IntArray

    // ---- 图层只读快照 (P0, 见 docs/plans/CORE-SPLIT.md) ----

    /** 快照字节数 (header + n*152), 失败返回 -1 */
    external fun nativeSnapshotSize(): Int

    /** 把快照写进直接缓冲, 返回 rev; 失败返回 -1 */
    external fun nativeSnapshotFill(buffer: java.nio.ByteBuffer): Int

    external fun layerName(index: Int): String

    external fun setLayerBlendMode(
        index: Int,
        opId: String,
    )

    external fun layerBlendMode(index: Int): String

    external fun setReferenceLayer(layerId: Long, enabled: Boolean): Boolean

    external fun setLayerVisible(
        index: Int,
        visible: Boolean,
    )

    external fun layerVisible(index: Int): Boolean

    /** -1 failed, 0 unchanged, 1 applied as a single undo step. */
    external fun applyLayerComp(states: String, label: String): Int

    /** maxEdge = 0 for full resolution, positive for a preview. Preserves undo and redo. */
    external fun renderLayerCompPng(states: String, path: String, maxEdge: Int): Boolean

    external fun currentLayerIndex(): Int

    external fun layerId(index: Int): Long

    // ===== 动画: 帧 / 轨道 / 关键帧 =====
    // 每条轨道 = 一个图层; 帧数据由 Krita 的 KisRasterKeyframeChannel 持有

    external fun animationEnabled(): Boolean

    external fun animationCurrentTime(): Int

    external fun setAnimationCurrentTime(
        time: Int,
        recordUndo: Boolean,
    )

    external fun animationFramerate(): Int

    external fun setAnimationFramerate(fps: Int)

    external fun animationLength(): Int

    external fun animationPlaybackRange(): IntArray

    external fun setAnimationPlaybackRange(
        start: Int,
        end: Int,
    )

    /**
     * 全局洋葱皮配置 (KisImageConfig) + 应用到所有动画位图图层。
     *
     * @param tintBackwardArgb 过去帧着色色板 (ARGB, alpha 忽略), 0 = 不改
     * @param tintForwardArgb  未来帧着色色板 (ARGB, alpha 忽略), 0 = 不改
     */
    external fun configureOnionSkin(
        enabled: Boolean,
        prev: Int,
        next: Int,
        maxOpacity: Int,
        tintFactor: Int,
        tintBackwardArgb: Int,
        tintForwardArgb: Int,
    )

    /** 显式离散偏移与衰减透明度洋葱皮配置 (供仅关键帧模式与自定义衰减曲线使用) */
    external fun configureOnionSkinExplicit(
        enabled: Boolean,
        offsets: IntArray,
        opacities: IntArray,
        tintFactor: Int = 100,
        tintBackwardArgb: Int = 0,
        tintForwardArgb: Int = 0,
    )

    external fun anyLayerOnionSkin(): Boolean

    external fun setLayerOnionSkinMode(layerIndex: Int, mode: Int)

    external fun allLayerOnionSkinModes(): IntArray

    external fun animationEmptyKeyframes(): IntArray

    /** 读回洋葱皮全局配置: [过去色 ARGB, 未来色 ARGB, 着色强度 0~255] */
    external fun onionSkinConfig(): IntArray

    /**
     * 丢弃洋葱皮图层缓存。**改动画布任何一帧的像素后都要调** ——
     * 洋葱皮缓存的失效判据是 (currentTime, configSeqNo, channelHash),
     * 不含帧内像素改动, 不调就会看到邻帧的旧叠影。
     * 内部对未开洋葱皮的文档直接返回, 可无条件调用。
     */
    external fun flushOnionSkinCaches()

    external fun revAssetNames(): Array<String>

    external fun revAssetBytes(name: String): ByteArray?

    external fun importKeyframeFromBitmap(
        layerIndex: Int,
        time: Int,
        bitmap: Bitmap,
    ): Boolean

    external fun storeRevAsset(
        name: String,
        data: ByteArray,
    )

    external fun layerAnimated(index: Int): Boolean

    external fun layerAnimatable(index: Int): Boolean

    external fun enableLayerAnimation(index: Int): Boolean

    external fun hasKeyframe(
        layerIndex: Int,
        time: Int,
    ): Boolean

    external fun keyframeCount(layerIndex: Int): Int

    external fun keyframeTimes(layerIndex: Int): IntArray

    external fun addKeyframe(
        layerIndex: Int,
        time: Int,
    ): Boolean

    external fun addDuplicateKeyframe(
        layerIndex: Int,
        time: Int,
    ): Boolean

    external fun removeKeyframe(
        layerIndex: Int,
        time: Int,
    ): Boolean

    external fun copyKeyframe(
        layerIndex: Int,
        fromTime: Int,
        toTime: Int,
    ): Boolean

    external fun cloneKeyframe(
        layerIndex: Int,
        fromTime: Int,
        toTime: Int,
    ): Boolean

    external fun copyKeyframeToClipboard(
        layerIndex: Int,
        time: Int,
    ): Boolean

    external fun pasteKeyframeFromClipboard(
        layerIndex: Int,
        toTime: Int,
    ): Boolean

    external fun hasKeyframeClipboard(): Boolean

    external fun moveKeyframe(
        layerIndex: Int,
        fromTime: Int,
        toTime: Int,
    ): Boolean

    external fun previousKeyframeTime(
        layerIndex: Int,
        time: Int,
    ): Int

    external fun nextKeyframeTime(
        layerIndex: Int,
        time: Int,
    ): Int

    external fun keyframeDuration(
        layerIndex: Int,
        time: Int,
    ): Int

    external fun setAllKeyframesDuration(
        layerIndex: Int,
        duration: Int,
    ): Boolean

    external fun setSelectedKeyframesDuration(
        layerIndex: Int,
        selectedTimes: IntArray,
        duration: Int,
    ): Boolean

    /**
     * 把图层 [layerIndex] 在 [time] 处的关键帧画面渲染进 [bitmap] (时间轴帧块缩略图)。
     * 引擎侧走 writeToDevice 拷帧, 不改变文档 currentTime, 画布不会跳帧。
     */
    external fun renderKeyframeThumb(
        layerIndex: Int,
        time: Int,
        bitmap: Bitmap,
    ): Boolean

    /**
     * 渲染关键帧完整画布内容到指定 [bitmap] (供透光台对位 Shift & Trace 使用)。
     */
    external fun renderKeyframeFull(
        layerIndex: Int,
        time: Int,
        bitmap: Bitmap,
    ): Boolean

    /** 帧缩略图缓存代际: 变化即表示 UI 侧 (图层, 帧号) 缓存整体过期。 */
    external fun keyframeThumbGen(): Long

    /**
     * 取走并清空帧缩略图"精准失效"脏帧集合, 交替 [layer0, time0, layer1, ...]。
     * 命中的帧必须重渲染, 其余帧在代际未变时照常复用。
     * 只能在 reverie-render 线程调用。
     */
    external fun takeDirtyKeyframeThumbs(): IntArray

    /**
     * 播放期洋葱皮抑制: true = 播放开始 (隐藏洋葱皮), false = 暂停/停止 (还原)。
     * 只能在 reverie-render 线程调用 (与其他引擎调用同线程串行)。
     */
    external fun setOnionSkinSuppressed(suppressed: Boolean)

    /** 自动中割: 在 timeA 与 timeB 之间按 t(0~1) 距离场插值生成中间帧并写入 targetTime */
    external fun animationGenerateInbetween(
        layerIndex: Int,
        timeA: Int,
        timeB: Int,
        targetTime: Int,
        t: Float,
    ): Boolean

    /** 动画 WebP 编码会话 (vendored libwebp) */
    external fun webpAnimStart(w: Int, h: Int, lossless: Boolean, quality: Int, loopCount: Int): Boolean
    external fun webpAnimAddFrame(bitmap: Bitmap, durationMs: Int): Boolean
    external fun webpAnimFinish(): ByteArray?
    external fun webpAnimCancel()

    /** 跨帧自动上色: 把 fromTime 帧的平涂色传播到 toTime 帧的线稿闭区域, 返回填充区域数 */
    external fun animationPropagateColor(layerIndex: Int, fromTime: Int, toTime: Int): Int

    /** 查询关键帧色标 (0=无, 1=原画, 2=中割, 3=草稿) */
    external fun animationKeyframeTag(
        layerIndex: Int,
        time: Int,
    ): Int

    /** 设置关键帧色标并记录撤销 */
    external fun animationSetKeyframeTag(
        layerIndex: Int,
        time: Int,
        tag: Int,
    )

    /** 读取所有关键帧色标: 交替 [layer, time, tag, ...] */
    external fun animationAllKeyframeTags(): IntArray

    /** 查询轨道末帧持续帧数 (默认 1) */
    external fun animationLastFrameHold(layerIndex: Int): Int

    /** 设置轨道末帧持续帧数并记录撤销 */
    external fun animationSetLastFrameHold(
        layerIndex: Int,
        hold: Int,
        recordUndo: Boolean,
    )

    /** 读取所有轨道末帧持续帧数: 交替 [layer, hold, ...] */
    external fun animationAllLastFrameHolds(): IntArray

    external fun setToolMode(mode: Int)

    external fun drawPolygon(
        xs: IntArray,
        ys: IntArray,
        count: Int,
        closed: Boolean,
    )

    external fun gradientFill(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        type: Int,
        repeat: Int = 0,
        reverse: Boolean = false,
        opacity: Float = 1f,
    )

    external fun gradientFillV3(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        type: Int,
        repeat: Int,
        reverse: Boolean,
        opacity: Float,
        blendMode: String,
        dither: Boolean,
        stopPositions: FloatArray,
        stopColors: IntArray,
    )

    external fun selectShape(
        kind: Int,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
    )

    external fun selectPolygon(
        xs: IntArray,
        ys: IntArray,
        count: Int,
    )

    external fun moveLayerContent(
        dx: Int,
        dy: Int,
    )

    external fun cropCanvas(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
    )

    external fun scaleImage(
        w: Int,
        h: Int,
        filterType: Int,
    )

    external fun contentBounds(): IntArray?

    external fun contentBoundsLayers(layers: IntArray): IntArray?

    external fun applyTransform(
        xscale: Double,
        yscale: Double,
        xshear: Double,
        yshear: Double,
        rotationRad: Double,
        xtranslate: Double,
        ytranslate: Double,
        originX: Double = -1.0,
        originY: Double = -1.0,
    ): Boolean

    external fun applyPerspectiveTransform(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
        x3: Double,
        y3: Double,
        origX: Double,
        origY: Double,
        origW: Double,
        origH: Double,
    ): Boolean

    external fun applyPerspectiveTransformLayers(
        layers: IntArray,
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
        x3: Double,
        y3: Double,
        origX: Double,
        origY: Double,
        origW: Double,
        origH: Double,
    ): Boolean

    external fun applyWarpMeshTransform(
        origXs: DoubleArray,
        origYs: DoubleArray,
        transfXs: DoubleArray,
        transfYs: DoubleArray,
        count: Int,
        origX: Double,
        origY: Double,
        origW: Double,
        origH: Double,
    ): Boolean

    external fun applyWarpMeshTransformLayers(
        layers: IntArray,
        origXs: DoubleArray,
        origYs: DoubleArray,
        transfXs: DoubleArray,
        transfYs: DoubleArray,
        count: Int,
        origX: Double,
        origY: Double,
        origW: Double,
        origH: Double,
    ): Boolean

    external fun setBrushSecondaryColor(color: String)

    external fun setNextFillViewport(x: Int, y: Int, width: Int, height: Int)

    external fun floodFillAt(
        x: Int,
        y: Int,
        tolerance: Int,
        sampleLayers: Int = 1,
        expand: Int = 0,
        feather: Int = 0,
        closeGap: Int = 4,
        opacity: Double = 1.0,
    )

    external fun beginFillPreview(
        x: Int,
        y: Int,
        tolerance: Int,
        sampleLayers: Int = 1,
        expand: Int = 0,
        feather: Int = 0,
        closeGap: Int = 4,
        opacity: Double = 1.0,
    ): Boolean

    external fun updateFillPreview(tolerance: Int)

    external fun commitFillPreview()

    external fun cancelFillPreview()

    external fun encloseAndFill(
        xs: IntArray,
        ys: IntArray,
        count: Int,
        tolerance: Int,
        sampleLayers: Int = 1,
        expand: Int = 0,
        feather: Int = 0,
        closeGap: Int = 4,
        regionSelectionMethod: Int = 0,
        regionColorArgb: Int = 0,
        includeContourRegions: Boolean = false,
        erase: Boolean = false,
    )

    external fun setBrushSize(size: Double)

    /** 当前预设 Size 压感曲线求值：pressure(0..1) → 实际笔刷直径比例(0..1)，光标环同源缩放 */
    external fun brushPressureFraction(pressure: Float): Float

    /** 获取当前笔刷的基准归一化轮廓多边形点集 (以半宽半高归一化到 [-1, 1]) */
    external fun getCurrentBrushOutline(): FloatArray?

    external fun setBrushColor(color: String)

    external fun setBrushOpacity(opacity: Double)

    external fun loadBrushPresetsFromDir(dirPath: String): Int

    external fun loadBrushResources(dirPath: String): Int

    external fun loadPatternResources(dirPath: String): Int

    external fun loadBrushPreset(index: Int): Boolean

    external fun loadBrushPresetFile(path: String): Boolean

    external fun currentTipResolved(): Boolean

    /** #116: 临时橡皮覆盖开始前快照引擎活状态 (当前 preset 对象 + 镜像变量) */
    external fun beginPresetOverrideSnapshot(): Boolean

    /** #116: 临时橡皮结束后原样还原快照的引擎活状态; 无快照返回 false (调用方退回旧恢复链) */
    external fun endPresetOverrideSnapshot(): Boolean

    external fun brushPresetCount(): Int

    external fun brushPresetDefaults(index: Int): DoubleArray

    external fun brushPresetName(index: Int): String

    external fun brushPresetPath(index: Int): String

    external fun setBrushCacheBudgetMb(budgetMb: Int)

    external fun brushPresetPaintOpId(index: Int): String
    external fun brushPresetCompositeOp(index: Int): String

    external fun currentBrushPaintOpId(): String

    external fun brushPresetTipFilename(index: Int): String

    external fun brushPresetThumbData(index: Int): ByteArray?

    external fun currentBrushPreset(): Int

    external fun setBrushFlow(flow: Double)

    external fun setBrushSmudgeRate(rate: Double)

    external fun setBrushSmudgeLength(length: Double)

    external fun setBrushAirbrush(enabled: Boolean, rate: Double)

    external fun strokeAirbrushTick(): Boolean

    external fun setPresetIsEraser(isEraser: Boolean)

    external fun setBrushSpacing(v: Double)

    external fun setBrushAngle(v: Double)

    external fun setBrushScatter(v: Double)

    external fun setBrushFade(v: Double)

    external fun setBrushSoftness(v: Double)

    external fun setBrushRatio(v: Double)

    external fun setBrushSharpness(v: Double)

    external fun setBrushRotation(v: Double)

    external fun setPigmentMixing(enabled: Boolean): Boolean

    external fun pigmentMixing(): Boolean

    /** Commands and display buffer belong to the scratch palette, independent of the open project. */
    external fun processMixingPalette(buffer: FloatArray, count: Int, bitmap: Bitmap): Long

    external fun setBrushCompositeOp(op: String)

    @Deprecated("Retired in Krita physics parity")
    fun setBrushPressureDynamics(
        enabled: Boolean,
        sizeStrength: Double,
        opacityStrength: Double,
        flowStrength: Double,
        curveType: Int,
    ) {}

    @Deprecated("Retired in Krita physics parity")
    fun setBrushOptionDynamics(
        optionName: String,
        enabled: Boolean,
        sensorId: String,
        curvePoints: String,
        strength: Double,
    ) {}

    @Deprecated("Retired in Krita physics parity")
    fun setBrushFollowDirection(enabled: Boolean) {}

    @Deprecated("Retired in Krita physics parity")
    fun setBrushJitter(jitterAngle: Double, jitterSize: Double) {}

    external fun setBrushMirror(flipX: Boolean, flipY: Boolean)

    /**
     * 大笔刷最小 dab 步长保护开关 (默认开)。开启后大直径笔刷的 dab 步长有下限,
     * 快画不再因 dab 数量爆炸而卡顿, 代价是笔触密度略低; 关闭后恢复预设原始密度。
     */
    external fun setMinDabStepEnabled(enabled: Boolean)

    external fun touchStrokeStart(
        x: Double,
        y: Double,
        pressure: Double,
    )

    external fun touchStrokeStartWithSensors(
        x: Double,
        y: Double,
        pressure: Double,
        tiltX: Double,
        tiltY: Double,
        rotation: Double,
    )

    external fun touchStrokeStartWithTime(
        x: Double,
        y: Double,
        pressure: Double,
        timeSeconds: Double,
    )

    external fun touchStrokeMove(
        x: Double,
        y: Double,
        pressure: Double,
    )

    external fun touchStrokeMoveWithTime(
        x: Double,
        y: Double,
        pressure: Double,
        timeSeconds: Double,
    ): Boolean

    external fun resetStrokeCounter()

    /** Batched stroke transport: [coords] holds [x,y,pressure] triplets,
     *  [count] is the triplet count. Drains every pending sample in one JNI
     *  call (no intermediate points lost) and returns true when a flush
     *  painted new ink — only then does the caller schedule a render. */
    external fun touchStrokeMoveBatch(coords: FloatArray, count: Int): Boolean

    /** 只有本批最后一个样本是实际终点，其他样本仍按普通间距处理。 */
    external fun touchStrokeMoveBatchWithTerminal(coords: FloatArray, count: Int): Boolean

    /** 对称实时镜像: 把一条 7 元镜像折线画进当前已经打开的原生笔触。
     *  [coords] 长度必须精确等于 [count] * 7。[strokeSeq] 是这些点所属笔画的笔画号
     *  (见 [setMirrorStrokeSeq])。返回 1 = 已接受 (实时出墨), 0 = 引擎拒绝 (调用方走抬笔重放),
     *  -1 = 过期 (引擎当前没有打开这一笔, 点被丢弃)。 */
    external fun touchStrokeMirrorBatch(coords: FloatArray, count: Int, branchIndex: Int, strokeSeq: Int): Int

    /** 只有本批最后一个样本是实际终点，其他样本仍按普通间距处理。 */
    external fun touchStrokeMirrorBatchWithTerminal(
        coords: FloatArray, count: Int, branchIndex: Int, strokeSeq: Int,
    ): Int

    /** s12-F1: 在 touchStrokeStart 之后 (同一渲染线程任务内) 告诉引擎当前打开笔画的笔画号。
     *  touchStrokeStart / touchStrokeEnd / touchStrokeCancel 都会把它清 0。 */
    external fun setMirrorStrokeSeq(strokeSeq: Int)

    /** Flush the pending stroke-start dot when no movement arrived yet
     *  (pen-down instant-ink feedback). Returns true when ink was painted. */
    external fun touchStrokeKickIdle(): Boolean

    external fun touchStrokeEnd()

    external fun touchStrokeCancel()

    // ---- 插件 dab 级笔迹会话 ----
    // 插件给出每一个墨点的文档像素坐标, 宿主用当前笔刷引擎逐点落墨 (不走预设 spacing 插值)。
    // 返回码: 0 = 成功, 负数 = 失败码
    //   -1 引擎未就绪   -2 用户笔画在途 (拒绝, 不打断用户)   -3 当前层不可画
    //   -4 未加载笔刷   -5 蒙版/非增量预设暂不支持            -6 选区 + 引擎绕过选区裁剪
    //   -7 协同房间内   -8 会话未打开                         -9 参数非法
    //   -10 目标层中途被切换/删除/文档被关                    -11 内部错误
    // 会话与用户笔迹互斥; 一笔 = 一个撤销步; cancel 无残留像素。

    external fun pluginStrokeBegin(): Int

    /** 批量落墨。[coords] 每点 [x, y, pressure, tiltX, tiltY, rotation] (stride 6)
     *  或 [x, y, pressure] (stride 3), 坐标为文档像素, 长度须 >= [count] * stride。
     *  返回本批实际落墨的 dab 数 (>= 0) 或负数失败码 (失败时会话已被干净回滚)。 */
    external fun pluginStrokeDab(coords: FloatArray, count: Int): Int

    external fun pluginStrokeEnd(): Int

    external fun pluginStrokeCancel(): Int

    external fun setStrokeReplayClock(pixelsPerSecond: Double)
    external fun setStrokeReplaySeed(seed: Int)
    external fun currentStrokeSeed(): Int
    external fun lastFlushHadInk(): Boolean
    external fun stashOpenStrokePatch(): Boolean
    external fun restoreStashedStrokePatchOpen(): Boolean
    external fun commitStashedStrokePatch()
    external fun revertOpenRestorePatch()
    external fun discardStashedStrokePatch()

    external fun scratchpadStart(width: Int, height: Int): Boolean
    external fun scratchpadStrokeStart(
        x: Double,
        y: Double,
        pressure: Double,
        tiltX: Double = 0.0,
        tiltY: Double = 0.0,
        rotation: Double = 0.0,
    ): Boolean
    external fun scratchpadStrokeMove(
        x: Double,
        y: Double,
        pressure: Double,
        tiltX: Double = 0.0,
        tiltY: Double = 0.0,
        rotation: Double = 0.0,
    ): Boolean
    external fun scratchpadStrokeEnd()
    external fun scratchpadClear()
    external fun scratchpadRender(bitmap: Bitmap): Boolean
    external fun scratchpadEnd()
    external fun renderBrushStrokePreview(presetIndex: Int, bitmap: Bitmap): Boolean

    external fun renderToBuffer(
        bitmap: Bitmap,
        forceFull: Boolean = false,
        outDirty: IntArray? = null,
    ): Boolean

    /** Dirty content exists but the projection recomposite is still running. */
    external fun renderPendingDirty(): Boolean

    /**
     * 显示瓦片网格的帧准备: 合成脏区并把本帧脏区快照进 [outRects]
     * (`x,y,w,h` x N, 文档坐标), 返回块数 (最多 8)。0 表示这一帧没有新像素。
     * 无限画布传 33 项，最后一项接收该帧文档底色 ARGB，独显或隐藏背景时可透明。
     * 必须在同一帧的 [renderTileToBuffer] 或 [renderInfiniteTileToBuffer] 之前调用。
     */
    external fun beginRenderTiles(outRects: IntArray): Int

    external fun renderInfiniteTileToBuffer(dst: Bitmap, left: Int, top: Int, sample: Int): Boolean

    /** 仅覆盖位图内 [local] 指定的 x、y、宽、高，left/top 仍是整张瓦片的文档坐标。 */
    external fun renderInfiniteTileRegion(dst: Bitmap, left: Int, top: Int, sample: Int, local: IntArray): Boolean

    /**
     * 把文档坐标 `(docX, docY)` 起、尺寸 = [bitmap] 的一块写进瓦片位图 (原点 0,0 = 瓦片左上角,
     * 必须是 ARGB_8888 且行步长 = 宽 * 4)。[dirtyRects] 是本帧脏区 (`x,y,w,h` x N, 文档坐标);
     * 空数组表示整块瓦片都要重写。[outWritten] 回传实际写过的区域 (瓦片局部坐标, `x,y,w,h`)。
     * 返回 false 表示这块瓦片本帧没有像素要写, 调用方不要发布它。
     */
    external fun renderTileToBuffer(
        bitmap: Bitmap,
        docX: Int,
        docY: Int,
        dirtyRects: IntArray,
        outWritten: IntArray,
    ): Boolean

    external fun pickLayerArgb(x: Int, y: Int, sampleLayers: Int): Int

    external fun pickColorAt(
        x: Int,
        y: Int,
        currentLayerOnly: Boolean = false,
    ): String?

    external fun undo()

    external fun redo()

    external fun canUndo(): Boolean

    external fun canRedo(): Boolean

    /** 可撤销步数 (撤销栈 index), 与 canUndo 语义一致: 0 步 <=> !canUndo */
    external fun undoCount(): Int

    /** 可重做步数 (count - index), 与 canRedo 语义一致: 0 步 <=> !canRedo */
    external fun redoCount(): Int

    /** 当前待撤销动作的名称描述 (栈顶命令的 actionText/text) */
    external fun undoText(): String?

    /** 当前待重做动作的名称描述 */
    external fun redoText(): String?

    external fun setUndoCaptureEnabled(on: Boolean)

    external fun clearUndoHistory()

    /** 设置撤销历史上限 (命令条数, 0 = 无上限); 超限命令在下次 push 时从栈底释放 */
    external fun setUndoLimit(limit: Int)

    /** 释放当前文档的全部 native 资源 (图层 tile/undo 栈/渲染与洋葱皮缓存)。回主页时调用: g_core 是进程级单例, 不释放则旧文档一直驻留内存 */
    external fun closeDocument()

    external fun beginUndoMacro(text: String = "")

    external fun endUndoMacro()

    external fun liquify(
        fx: Int,
        fy: Int,
        tx: Int,
        ty: Int,
        strength: Double,
        mode: Int,
    )

    /** Open one undo transaction for a whole liquify drag. A non-empty
     *  [layers] list liquifies those layers together (multi-select). */
    /** Subpixel coordinates for live input and recording playback; legacy Int entry remains available. */
    external fun liquifyAt(fx: Float, fy: Float, tx: Float, ty: Float, strength: Double, mode: Int)

    external fun liquifyBegin(layers: IntArray? = null)

    /** Commit the liquify drag transaction. */
    external fun liquifyEnd()
    external fun setLiquifyProfile(professional: Boolean, hardness: Double)

    /** Revert the whole liquify drag. */
    external fun liquifyCancel()

    /**
     * Phase 5 · C3-2: 取一份"未形变的源像素"给 GPU 常驻位移场当源纹理。
     *
     * 与 [liquify] 无关 —— 只读目标图层**当前**的像素(拖动期图层不会被改写 ⇒ 天然未形变),
     * 不做网格/形变/写回, 也不生成 CPU 预览。结果走既有 [liquifyPreviewSourceMeta] /
     * [liquifyPreviewSourcePixels] 通道, 因此覆盖层的取数链路无需新增。
     *
     * @return false = 不可用(无目标图层 / 非 8bit BGRA / 超预算 / 空矩形), 调用方回退经典路径
     */
    external fun liquifyFieldSource(x: Int, y: Int, w: Int, h: Int): Boolean

    /**
     * Phase 5 · C3-2: 抬笔时把 GPU 已经算好的形变结果**一次性**写回图层。
     *
     * 选区冻结 / Alpha 锁只动颜色 / 脏区 + 立即投影合成 / 一条撤销, 语义与经典 liquefy 路径一致。
     *
     * @param pixels   RGBA8888(预乘)像素, 至少 `w * h * 4` 字节
     * @param bottomUp true = 首行是矩形的最后一行(GL 读回的原始行序, 引擎内部翻正)
     */
    external fun liquifyFieldCommit(
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        pixels: ByteArray,
        bottomUp: Boolean,
    ): Boolean

    /**
     * Phase 7(性能): **批量 dab 提交** —— 一次 JNI 提交整帧的补点。
     *
     * 每补点 6 个 float: `(fx, fy, tx, ty, strength, mode)`, 与 [liquify] 参数同序;
     * 引擎在 native 内按序循环调用同一实现, 语义与逐点调用逐条一致。
     * 旧路径每补点一次 JNI(一帧最多 24 次), 快速长距离拖动时是可见的帧时间抖动源。
     *
     * @param count 有效补点数(缓冲可能更大, 只读前 `count * 6` 个 float)
     */
    external fun liquifyDabs(params: FloatArray, count: Int)

    /** Phase 5 · C3-2: 当前手势是否走"场一次性落盘"通路(纯读数)。 */
    external fun liquifyFieldMode(): Boolean

    /**
     * Phase 6(稳定性 v2): 分帧物化的"空闲推进"。
     *
     * 引擎把整块物化(真机峰值 126ms)拆成 64 行的行带入队, 每次本调用最多消费
     * `debug.reverie.lqmatbudget`(默认 4ms) 的量。**必须在引擎线程调用**(JNI 契约)。
     *
     * @return true = 仍有积压, 调用方应继续按帧调用(否则拖动期会出现"半物化"残留)。
     */
    external fun liquifyMaterializeTick(): Boolean

    external fun setLiquifyBrushSize(size: Double)

    /** Move several layers' content at once (one undo step).
     *  ignoreSelection=true 时忽略用户选区整层平移 (分格内容移动等工具路径)。 */
    external fun moveLayerContentLayers(
        layers: IntArray?,
        dx: Int,
        dy: Int,
        ignoreSelection: Boolean = false,
    )

    external fun applyTransformLayers(
        layers: IntArray?,
        xscale: Double,
        yscale: Double,
        xshear: Double,
        yshear: Double,
        rotationRad: Double,
        xtranslate: Double,
        ytranslate: Double,
        originX: Double = -1.0,
        originY: Double = -1.0,
    ): Boolean

    external fun applyTransformLayersEx(
        layers: IntArray?,
        xscale: Double,
        yscale: Double,
        xshear: Double,
        yshear: Double,
        rotationRad: Double,
        xtranslate: Double,
        ytranslate: Double,
        originX: Double = -1.0,
        originY: Double = -1.0,
        copyOnly: Boolean = false,
    ): Boolean

    external fun lassoSelect(
        xs: IntArray,
        ys: IntArray,
        count: Int,
    )

    external fun selectContiguousAt(
        x: Int,
        y: Int,
        tolerance: Int,
        sampleLayers: Int = 1,
        expand: Int = 0,
        feather: Int = 0,
        closeGap: Int = 4,
        smooth: Int = 0,
    )

    external fun selectSimilarAt(
        x: Int,
        y: Int,
        tolerance: Int,
        sampleLayers: Int = 1,
        expand: Int = 0,
        feather: Int = 0,
        smooth: Int = 0,
    )

    external fun beginSelectionPreview(
        isSimilar: Boolean,
        x: Int,
        y: Int,
        tolerance: Int,
        sampleLayers: Int = 1,
        expand: Int = 0,
        feather: Int = 0,
        closeGap: Int = 4,
        smooth: Int = 0,
    ): Boolean

    external fun updateSelectionPreview(tolerance: Int)

    external fun commitSelectionPreview()

    external fun cancelSelectionPreview()

    external fun lassoFill(
        xs: IntArray,
        ys: IntArray,
        count: Int,
    )

    external fun lassoClear(
        xs: IntArray,
        ys: IntArray,
        count: Int,
    )

    external fun drawText(
        x: Int,
        y: Int,
        text: String,
        fontSize: Double,
    )

    external fun stampBitmap(
        x: Int,
        y: Int,
        bitmap: android.graphics.Bitmap,
    )

    external fun setShapeStrokeWidth(w: Double)

    external fun setShapeFilled(f: Boolean)

    external fun drawShape(
        kind: Int,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        filled: Boolean,
    )

    external fun savePng(path: String): Boolean

    external fun exportJpg(
        path: String,
        quality: Int = 90,
    ): Boolean

    external fun exportPsd(path: String): Boolean

    external fun saveRevp(
        path: String,
        extraMetaJson: String = "",
        recordingBlob: ByteArray? = null,
    ): Boolean

    /**
     * 保存 .revp 并返回结构化结果 JSON (含 ok, stage, errno, detail, timestamp)。
     */
    external fun saveRevpDetailed(
        path: String,
        extraMetaJson: String = "",
        recordingBlob: ByteArray? = null,
    ): String

    /**
     * 获取最近一次保存（含异步保存）的结构化结果 JSON。
     */
    external fun getLastSaveError(): String

    /**
     * 上一次 .revp 保存的阶段耗时(ms)与产物体积, 供性能标尺显示:
     * `[total, snapshot, encode, write, pngCount, pngBytes, fileBytes, async]`。
     * 典型用法是保存后或每秒钟取一次 (见 `PaintViewModel.pollSaveStats`)。
     */
    external fun revpSaveStats(): LongArray?

    /**
     * 上一次液化 apply 的分段耗时(ms)与规模, 供性能标尺显示 —— 用来判断液化卡在
     * "Krita 网格形变 / 补洞内存流量 / 图层回写 / 投影合成"哪一段:
     * `[total, warp, seed, blit, composite, areaPx, targets, count, precision, cells]`
     * (count 单调递增, 供调用方判断是否有新数据; precision 为本次 worker 的网格精度,
     * cells 为网格单元数的估算值 —— 用于对照"单元数 → 形变耗时"的曲线)。
     * 典型用法是每秒取一次 (见 `PaintViewModel.pollLiquifyStats`)。
     */
    external fun liquifyStats(): LongArray?

    /**
     * Phase 3 埋点 (docs/LIQUIFY-REBASE-INVESTIGATION.md §8): rebase / materialize 生命周期读数。
     *
     * `[rebaseCount, reason, flushMs, flushMaxMs, cloneMs, oldAreaPx, newAreaPx,
     *   innerOverflowPx, gridPoints, throttleCount, throttleMs, throttleMaxMs,
     *   callCount, callUs, callMaxUs]`
     *
     * `reason`: 0 = 无, 1 = 首个 dab(worker 未创建), 2 = 笔尖走出 bounds 内框。
     * `callCount/callUs/callMaxUs`: 一次 `liquify()` 调用的次数 / 累计 µs / 峰值 µs
     *   —— 拖动热路径的**单位成本**。注意 `liquifyStats` 的"形变 52ms"是**单次 apply**的拆分,
     *   AGSL 预览模式下拖动期间通常不触发 apply(`物化 0`), 因此它衡量不了拖动是否卡。
     * `rebaseCount` / `throttleCount` / `callCount` 单调递增, 调用方按窗口取增量。
     * 与 [liquifyStats] **互相独立**(不改动后者的 10 元契约)。
     */
    external fun liquifyRebaseStats(): LongArray?

    /**
     * 当前液化网格的只读导出(row-major, 点坐标为文档坐标):
     * `[bx, by, bw, bh, columns, rows, precision, count, (origX, origY, dx, dy) × count]`,
     * 其中 `dx/dy = transformed - original` —— 与 Krita `run()` 做分段线性 warping 用的是同一份网格。
     * 供标尺的网格可视化与后续"交互态预览"原型使用; 无活动网格时 `count = 0`。
     */
    external fun liquifyGrid(): FloatArray?

    /**
     * 交互态预览元数据: `[previewW, previewH, docX, docY, docW, docH, seq]`。
     * 仅当打开诊断开关 (`setprop debug.reverie.liquifyPreview 1`) 且手势进行中时 `previewW > 0`
     * (手势结束/取消后归 0); `seq` 单调递增, 供调用方判断是否有新预览帧。正常使用时恒为 0,
     * 因为预览默认由引擎在渲染时直接叠加进显示缓冲, Kotlin 侧不需要读像素。
     */
    external fun liquifyPreviewMeta(): IntArray?

    /**
     * 当前预览像素 (RGBA8888, `previewW × previewH`), 与 [liquifyPreviewMeta] 配套。
     * 引擎内部已经把它混进显示缓冲, 这个入口只留给调试时把预览单独导出来比对。
     */
    external fun liquifyPreviewPixels(): ByteArray?

    /**
     * Phase 2B 主机侧(AGSL)绘制的输入元信息: `[cropW, cropH, docX, docY, docW, docH, seq]`。
     * `cropW = 0` 表示当前没有可用源裁剪(不在预览态 / 非 8bit BGRA 文档 / 超出面积预算),
     * 调用方据此回退到引擎侧 CPU 预览; 裁剪内容只在 rebase 时变, 因此源纹理整段手势只上传一次。
     */
    /**
     * Phase 5 · C3-2 收尾: 同一份源裁剪像素, 但**填进 [out]**(长度 ≥ `cropW*cropH*4`)。
     *
     * 调用方复用同一块缓冲 ⇒ 每段手势不再新分配一份 16MB(4M px 文档), 连续压测下没有那阵
     * 大对象垃圾。长度不足时不做任何事(不抛异常), 调用方按"本帧没有新源"处理。
     */
    external fun liquifyPreviewSourcePixelsInto(out: ByteArray)

    external fun liquifyPreviewSourceMeta(): IntArray?

    /** 未形变的 bounds 裁剪(RGBA8888, 1 像素 = 1 文档像素)。只在 rebase 后取一次。 */
    external fun liquifyPreviewSourcePixels(): ByteArray?
    external fun liquifyPreviewUnderlayPixelsInto(out: ByteArray): Boolean

    /**
     * 覆盖引擎的"主机侧绘制"判定: -1 跟随 system property(默认), 0 强制引擎侧 CPU 叠加,
     * 1 强制主机侧绘制, 2 禁用单图层预览并正常物化/合成文档
     * AGSL 不可用/初始化失败时用 0 回退
     */
    external fun setLiquifyPreviewHostDrawMode(mode: Int)

    /**
     * 覆盖层上报"本帧预览真正覆盖的文档矩形"(场通路的源裁剪是整篇文档, 真正出图的只有受影响
     * 矩形)。引擎据此把这块区域的画布合成换成"不含液化目标图层"的底图, 消除形变搬走原始像素
     * 后的残影(透明画布/半透明图层尤其明显)。w/h <= 0 = 清空。
     */
    external fun setLiquifyPreviewBaseRect(x: Int, y: Int, w: Int, h: Int)

    external fun saveRevpAsync(
        path: String,
        extraMetaJson: String = "",
        recordingBlob: ByteArray? = null,
    ): Boolean

    external fun loadRevp(path: String): Boolean

    external fun isLastLoadHealed(): Boolean

    external fun loadPsd(path: String): Boolean

    external fun saveKra(path: String): Boolean

    external fun setAuthorProfile(json: String): Boolean

    external fun loadPng(path: String): Boolean

    external fun renderLayerThumb(
        index: Int,
        bitmap: Bitmap,
    ): Boolean

    external fun renderLayerCanvas(
        index: Int,
        bitmap: Bitmap,
    ): Boolean

    external fun renderDocumentThumb(
        bitmap: Bitmap,
    ): Boolean

    external fun transformPreviewArea(layers: IntArray?, clipboard: Boolean): IntArray?

    external fun startTransformPreview(bitmap: Bitmap): Boolean

    external fun startTransformPreviewLayers(
        layers: IntArray,
        bitmap: Bitmap,
    ): Boolean

    external fun startTransformPreviewLayersEx(
        layers: IntArray,
        bitmap: Bitmap,
        copyOnly: Boolean,
    ): Boolean

    external fun startClipboardTransformPreview(bitmap: Bitmap): IntArray?

    external fun cancelTransformPreview()

    external fun puppetWarpBuildMesh(density: Int, expansion: Float): FloatArray?

    external fun puppetWarpSolve(
        pinsFlat: FloatArray,
        pinCount: Int,
        outVerts: FloatArray,
        outTriOrder: IntArray,
    ): Boolean

    external fun puppetWarpCommitLayers(
        layers: IntArray,
        pinsFlat: FloatArray,
        pinCount: Int,
    ): Boolean

    external fun puppetWarpClear()

    external fun docWidth(): Int

    external fun docHeight(): Int

    // ---- Full layer system ----
    external fun addGroupLayer(name: String): Int

    external fun copyLayer(index: Int): Int

    external fun copySelectionToNewLayer(cut: Boolean): Int
    external fun canvasClipboardCapabilities(): Int
    external fun copyCanvasToClipboard(cut: Boolean): Boolean
    external fun pasteCanvasClipboard(): Int

    /** 清空图层或将透明蒙版重置为全透光。无改动或设备有未完成的事务时返回 false。 */
    external fun clearLayer(index: Int): Boolean

    /** 透明蒙版专用真清空 (透明=遮挡语义, 释放全部瓦片), 分格稀疏蒙版兜底重画用;
     *  与 [clearLayer] 的语义差异: clearLayer 对透明蒙版会铺全画布白底 (等于关掉
     *  分格裁剪), 本函数不做特判, 一律清成全透明 */
    external fun clearLayerToTransparent(layerIndex: Int)

    external fun setLayerName(
        index: Int,
        name: String,
    )

    external fun setLayerOpacity(
        index: Int,
        opacity: Double,
    )

    // Opacity change without pushing an undo step (slider drag preview); the
    // drag release commits through setLayerOpacity so one drag = one undo step
    external fun setLayerOpacityDirect(
        index: Int,
        opacity: Double,
    )

    external fun layerOpacity(index: Int): Double

    external fun setLayerLocked(
        index: Int,
        locked: Boolean,
    )

    external fun layerLocked(index: Int): Boolean

    external fun setLayerAlphaLocked(
        index: Int,
        locked: Boolean,
    )

    external fun layerAlphaLocked(index: Int): Boolean

    external fun setLayerColorLabel(
        index: Int,
        label: Int,
    )

    external fun layerColorLabel(index: Int): Int

    external fun layerIsGroup(index: Int): Boolean

    /** NodeType 值域: 0paint/1group/2fill/3adjust/5clone/10-13四mask, 越界-1 */

    /** 创建真 KisAdjustmentLayer（滤镜类型为 reverie-f<filterType>，参数 p1-p4，可选 lut） */
    external fun createAdjustmentLayer(
        name: String,
        filterType: Int,
        p1: Double,
        p2: Double,
        p3: Double,
        p4: Double,
        lut: ByteArray? = null,
        groupId: Long = 0L,
        aboveGroup: Boolean = false,
    ): Boolean

    /** 预览调整层滤镜配置（不入撤销栈，用于滑块拖拽实时渲染） */
    external fun previewAdjustmentLayerConfig(
        index: Int,
        filterType: Int,
        p1: Double,
        p2: Double,
        p3: Double,
        p4: Double,
        lut: ByteArray? = null,
    ): Boolean

    /** 更新调整层滤镜配置并入撤销栈；lut 仅曲线 LUT(768B)/渐变映射(1024B)时非空；origConfigJson 为进入面板前的配置快照 */
    external fun setAdjustmentLayerConfig(
        index: Int,
        filterType: Int,
        p1: Double,
        p2: Double,
        p3: Double,
        p4: Double,
        lut: ByteArray? = null,
        origConfigJson: String? = null,
    ): Boolean

    /** 读取调整层当前配置 JSON（{"type","p1"-"p4","lut":base64}），非调整层返回空串 */
    external fun getAdjustmentLayerConfig(index: Int): String
    // 原生填充层换色 (KisGeneratorLayer + reverie-solid-color); 非填充层返回 false
    external fun setFillLayerColor(index: Int, colorArgb: Int): Boolean
    external fun setFillLayerPattern(index: Int, png: ByteArray): Boolean
    external fun floodFillPatternAt(
        x: Int, y: Int, tolerance: Int, sampleLayers: Int, expand: Int, feather: Int,
        closeGap: Int, opacity: Double, compositeOp: String, png: ByteArray,
    ): Boolean

    external fun beginPatternFillPreview(
        x: Int, y: Int, tolerance: Int, sampleLayers: Int, expand: Int, feather: Int,
        closeGap: Int, opacity: Double, compositeOp: String, png: ByteArray,
    ): Boolean

    external fun layerDepth(index: Int): Int

    external fun layerBackground(index: Int): Boolean

    external fun setBackgroundColor(
        color: Int,
        commit: Boolean = true,
    )

    external fun layerClipped(index: Int): Boolean

    external fun setLayerClipped(
        index: Int,
        clipped: Boolean,
    )

    // ---- 漫画分格 (panel = 图层组 + 首子层裁剪蒙版) ----

    /** 分格元数据 JSON (四角+样式); 无/非分格返回 null */
    external fun panelMeta(layerIndex: Int): String?

    /** 写入分格元数据; 空串表示清除分格标记 */
    external fun setPanelMeta(layerIndex: Int, json: String)

    /** 分格实线绘制: 在目标颜料层上填充四边形 (与用户笔刷/选区无关); eraseFill=true 时擦除;
     *  antiAlias=false 关闭多边形填充抗锯齿 (硬边, 边界像素全覆盖) —— 老 quad 清除/ERASE
     *  用, 避免 AA 边缘残留 (蒙版透明≡遮挡, 见 PixelAlpha::applyMaskModulation)。常规调用用下方 4 参包装 */
    external fun paintPanelQuad(
        layerIndex: Int,
        cornersXY: FloatArray,
        argb: Int,
        eraseFill: Boolean,
        antiAlias: Boolean,
    ): Boolean

    /** [paintPanelQuad] 默认开启多边形抗锯齿的包装 (新 quad/边框/填充/ERASE 挖洞场景) */
    fun paintPanelQuad(layerIndex: Int, cornersXY: FloatArray, argb: Int, eraseFill: Boolean): Boolean =
        paintPanelQuad(layerIndex, cornersXY, argb, eraseFill, true)

    external fun layerAlphaInherited(index: Int): Boolean

    external fun setLayerAlphaInherited(
        index: Int,
        enable: Boolean,
    )

    external fun flipLayerHorizontal(index: Int)

    external fun flipLayerVertical(index: Int)

    external fun flipCanvasHorizontal()

    external fun flipCanvasVertical()

    external fun fillLayer(index: Int)

    external fun stampVisibleLayers(): Int

    external fun moveLayer(
        from: Int,
        to: Int,
    ): Boolean

    external fun moveLayerAbove(
        from: Int,
        above: Int,
    ): Boolean

    external fun moveLayerToGroup(
        from: Int,
        group: Int,
    ): Boolean

    external fun moveLayersToGroup(
        fromIndices: IntArray,
        group: Int,
    ): Boolean

    external fun moveLayerRelative(
        from: Int,
        target: Int,
        placeAbove: Boolean,
    ): Boolean

    external fun moveLayersRelative(
        fromIndices: IntArray,
        target: Int,
        placeAbove: Boolean,
    ): Boolean

    external fun moveLayerUp(index: Int): Boolean

    external fun moveLayerDown(index: Int): Boolean

    external fun moveLayerOut(index: Int): Boolean

    external fun addMaskToLayer(
        layerIndex: Int,
        maskType: Int,
    ): Boolean

    external fun removeMask(layerIndex: Int): Boolean
 
    external fun invertMask(layerIndex: Int): Boolean

    external fun applyMask(layerIndex: Int): Boolean

    external fun rasterizeLayer(index: Int): Boolean


    external fun setLayerStrokeParams(
        index: Int,
        size: Int,
        color: Int,
        position: Int,
        opacity: Int,
    ): Boolean

    external fun setLayerStrokeParamsDirect(
        index: Int,
        size: Int,
        color: Int,
        position: Int,
        opacity: Int,
    ): Boolean


    external fun rasterizeLayerStroke(index: Int): Boolean

    external fun flattenGroup(index: Int): Boolean

    external fun setGroupPassThrough(
        index: Int,
        passThrough: Boolean,
    ): Boolean


    external fun mergeDown(index: Int): Boolean

    external fun soloLayer(index: Int)

    external fun layerSoloed(index: Int): Boolean

    external fun soloActive(): Boolean


    external fun layerSoloRawMode(): Boolean

    external fun toggleLayerSoloRawMode()

    external fun applyFilter(
        index: Int,
        filterId: Int,
    )

    external fun applyFilterMulti(
        indices: IntArray,
        filterId: Int,
    )

    // A null batch cancels just this gesture. Offset/count are in samples.
    external fun previewVectorInk(
        layerId: Long,
        gestureId: Long,
        samples: FloatArray?,
        offset: Int,
        count: Int,
        size: Float,
        argb: Int,
        action: Int,
        radius: Float,
    ): Boolean

    external fun editVectorInk(
        layerId: Long,
        gestureId: Long,
        action: Int,
        samples: FloatArray,
        size: Float,
        argb: Int,
        radius: Float,
    ): Boolean

    external fun addLayerWithType(
        name: String,
        type: Int,
        fillColor: Int,
        groupId: Long = 0L,
        aboveGroup: Boolean = false,
    ): Boolean

    external fun beginFilterPreview(index: Int)
    external fun beginFilterPreviewMulti(indices: IntArray)

    /** 滤镜备份会话是否在途 (引擎真身); 插件一次性滤镜在 op 内先查它, 避免与 UI 滤镜会话竞态 */
    external fun filterPreviewActive(): Boolean

    external fun applyFilterPreview(
        index: Int,
        filterType: Int,
        p1: Double,
        p2: Double,
        p3: Double,
        p4: Double,
    )

    external fun applyFilterPreviewMulti(
        indices: IntArray,
        filterType: Int,
        p1: Double,
        p2: Double,
        p3: Double,
        p4: Double,
    )

    external fun applyCurvesLUTPreview(
        index: Int,
        lutR: ByteArray,
        lutG: ByteArray,
        lutB: ByteArray,
    )

    external fun applyCurvesLUTPreviewMulti(
        indices: IntArray,
        lutR: ByteArray,
        lutG: ByteArray,
        lutB: ByteArray,
    )

    external fun applyGradientMapPreview(
        index: Int,
        gradientLut: IntArray,
    )

    external fun applyGradientMapPreviewMulti(
        indices: IntArray,
        gradientLut: IntArray,
    )

    external fun commitFilter(
        index: Int,
        filterName: String,
    )

    external fun commitFilterMulti(
        indices: IntArray,
        filterName: String,
    )

    external fun cancelFilter(index: Int)
    external fun cancelFilterMulti(indices: IntArray)

    // ===== 插件系统 (Phase 2: Shader 滤镜像素桥) =====
    /** 读取滤镜备份(或当前)图层像素, 预乘 BGRA → 预乘 RGBA 写入 bitmap (须为文档尺寸) */
    external fun pluginShaderReadSource(index: Int, bitmap: android.graphics.Bitmap): Boolean

    /** 将 GL 渲染结果 (预乘 RGBA) 选区混合后写回目标图层并刷新投影 (预览, 不入撤销) */
    external fun pluginShaderWritePreview(indices: IntArray, bitmap: android.graphics.Bitmap): Boolean

    // ===== 插件系统 (Phase 3: QuickJS 脚本沙盒) =====
    /** 创建独立 JS 运行时 (内存/栈上限字节); 返回 handle, 0 = 失败 */
    external fun pluginJsCreate(pluginId: String, memoryLimit: Long, stackLimit: Long): Long

    /** 执行全局脚本; 返回空串 = 成功, 否则错误描述 */
    external fun pluginJsEval(handle: Long, code: String, filename: String, timeoutMs: Long): String

    /** 调用全局函数; 返回 JSON 信封 {"ok":bool,"value":...|"error":...} */
    external fun pluginJsCall(handle: Long, fnName: String, argsJson: String, timeoutMs: Long): String

    external fun pluginJsDestroy(handle: Long)

    // ===== 插件系统 (Phase 4: WASM 像素沙盒) =====
    /** wasm3 原地处理 bitmap 像素 (预乘 RGBA); 返回空串 = 成功, 否则错误描述 */
    external fun pluginWasmProcess(
        wasmBytes: ByteArray,
        entryFunc: String,
        bitmap: android.graphics.Bitmap,
        paramsJson: String,
        maxPixels: Long,
    ): String

    /** wasm3 原地处理预乘 RGBA 字节数组 (供脚本 wasm.run 按需调用); 返回空串 = 成功, 否则错误描述 */
    external fun pluginWasmProcessBytes(
        pluginId: String,
        wasmBytes: ByteArray,
        entryFunc: String,
        rgbaBytes: ByteArray,
        width: Int,
        height: Int,
        paramsJson: String,
        maxPixels: Long,
        timeoutMs: Long,
    ): String

    external fun selectionFromLayer(index: Int, mode: Int = 0): Boolean

    external fun hasSelection(): Boolean

    external fun selectionMask(): ByteArray?

    external fun selectionOverlayScaled(
        vw: Int,
        vh: Int,
    ): IntArray?

    external fun previewLassoOverlay(
        xs: IntArray,
        ys: IntArray,
        count: Int,
        vw: Int,
        vh: Int,
    ): IntArray?

    external fun selectionOutline(): IntArray?

    external fun selectAll()

    external fun invertSelection()

    external fun setSelectionMode(mode: Int)

    external fun selectionMode(): Int

    external fun featherSelection(radius: Int)

    external fun expandSelection(px: Int)

    external fun contractSelection(px: Int)

    external fun applySelectionExpandContract(px: Int)

    external fun applySelectionModifiers(expandPx: Int, smoothRadius: Int, featherRadius: Int)

    external fun smoothSelection(radius: Int)

    external fun clearSelection()

    // 存储选区 (选区历史与存储槽位)
    external fun saveCurrentSelection(name: String? = null): Int
    external fun loadStoredSelection(index: Int, mode: Int = 0): Boolean
    external fun deleteStoredSelection(index: Int): Boolean
    external fun updateStoredSelection(index: Int): Boolean
    external fun renameStoredSelection(index: Int, name: String): Boolean
    external fun storedSelectionCount(): Int
    external fun storedSelectionName(index: Int): String
    external fun storedSelectionId(index: Int): String
    external fun storedSelectionThumbnail(index: Int, w: Int, h: Int): IntArray?
    external fun clearStoredSelections()

    // Native Crash Handler & Breadcrumbs
    external fun initNativeCrashHandler(logDir: String, appVersion: String)
    external fun addNativeBreadcrumb(tag: String, msg: String)
    external fun updateNativeCrashState(stateJson: String)

    // Krita Tile Engine Memory & Swap Configuration
    external fun configureTileEngine(swapDir: String)
    external fun trimNativeMemory(aggressive: Boolean)
    external fun nativeMemoryStats(): LongArray?

    // CPU Affinity & Performance Core Binding
    external fun bindCurrentThreadToPerformanceCores(): Boolean

    // P2P 协同茶绘 (Magma 图层所有权 + libdatachannel 传输 + 多路并发)
    external fun layerUuid(index: Int): String
    external fun layerIndexByUuid(uuid: String): Int
    external fun layerOwnerPeerId(index: Int): String
    external fun setLayerOwnerPeerId(index: Int, ownerPeerId: String)
    external fun layerCollabPermission(index: Int): Int
    external fun setLayerCollabPermission(index: Int, permission: Int)
    external fun collabLayersMetaJson(): String

    external fun collabStartSession(
        roomCode: String,
        selfPeerId: String,
        selfName: String,
        hostPeerId: String,
        iceServersJson: String,
        cacheDir: String,
    ): Boolean

    external fun collabStopSession()
    external fun collabIsActive(): Boolean
    external fun collabCanEditCurrentLayer(): Boolean

    external fun collabOnPeerJoined(
        peerId: String,
        name: String,
        isHostPeer: Boolean,
    )

    external fun collabOnPeerLeft(peerId: String)
    external fun collabOnHostChanged(newHostPeerId: String)

    external fun collabOnRemoteSignal(
        fromPeerId: String,
        payloadJson: String,
    )

    external fun collabSyncOnReconnect(
        hostPeerId: String,
        iceServersJson: String,
        peersJson: String,
    )

    external fun collabRetryPeer(peerId: String)
    external fun collabApplyModeration(voting: Boolean, removedPeerIds: String): Boolean
    external fun collabPruneNonOwnLayersForExit(selfPeerId: String, strict: Boolean = false): Boolean
    external fun setProjectCollabMeta(isCollab: Boolean, roomCode: String)
    external fun isCollabProject(): Boolean
    external fun collabProjectRoomCode(): String

    external fun collabDrainInbound(): Boolean
    external fun collabPollEventsJson(): String
    external fun collabPollCursorsJson(): String
    external fun collabNetStatusJson(): String

    external fun collabSendLocalCursor(
        docX: Float,
        docY: Float,
        isDrawing: Boolean,
    )

    external fun collabTestSimulateRemoteStroke(
        peerId: String,
        layerUuid: String,
        colorArgb: Int,
        brushSize: Float,
        xyPoints: FloatArray,
        commit: Boolean,
    ): Boolean
}

