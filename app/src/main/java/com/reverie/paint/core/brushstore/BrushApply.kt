/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core.brushstore

import com.reverie.paint.model.CanvasBrushLimits
import com.reverie.paint.core.BrushParams
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.BrushStoreVm
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.ReverieCoreBridge
import com.reverie.paint.core.applySensorXmlToDynamicOptions
import com.reverie.paint.core.fetchBrushOutlinePolygons
import java.io.File
import com.reverie.paint.core.runCore
import com.reverie.paint.core.checkBrushSizeLimit
import com.reverie.paint.core.brushAngle
import com.reverie.paint.core.brushCompositeOp
import com.reverie.paint.core.brushFlow
import com.reverie.paint.core.brushOpacity
import com.reverie.paint.core.brushRotation
import com.reverie.paint.core.brushSize
import com.reverie.paint.core.tipAngleForBase
import java.util.concurrent.ConcurrentHashMap

/**
 * select 的尺寸决策（纯函数，输入均为基础类型，供 JVM 单测；只服务 select 完整分支，轻量 reload 不用）：
 * 1. 按工具记忆优先（语义与原 `mem?.getOrNull(0) ?: eff.size` 的记忆分支一致，值原样透传）；
 * 2. kpp 显式声明了尺寸（[PresetReadback.rawSize] 非 null，即回读 readValues 含 SIZE）→ 用回读值 [effSize]；
 * 3. 否则（原生 inkP / 位图笔尖水彩预设既无 paintopSize 也无笔尖 width/height，回读会落 20px 缺省）→
 *    用引擎解析出的原生默认尺寸（[nativeDefaults] 的第 0 项 = paintOpSize，C++ 侧已对非正/NaN 兜底 20）；
 * 4. defaults 数组为空/取不到 → 维持历史 20px 缺省（与改前行为一致）。
 */
internal fun resolveSelectSize(
    memSize: Double?, effSize: Double, sizeExplicit: Boolean, nativeDefaults: DoubleArray?
): Double =
    memSize ?: when {
        sizeExplicit -> effSize
        else -> nativeDefaults?.getOrNull(0)?.takeIf { it.isFinite() && it > 0.0 } ?: 20.0
    }

/**
 * 引擎侧唯一笔刷状态施加入口（S4：原生分发只走 BrushApply）。
 *
 * 有效 kpp 已经包含了完整的 XML 参数。在 loadBrushPreset 之后，这里只施加
 * "非 preset 状态"：颜色、副色、橡皮标志、橡皮 compositeOp 覆盖、工具级尺寸记忆 paramMemory overlay，
 * 以及附加旋转偏角。严禁调用任何 REBUILD 类 setter。
 */
object BrushApply {

    interface EngineFacade {
        fun loadBrushPreset(index: Int): Boolean
        fun setPresetIsEraser(isEraser: Boolean)
        fun setBrushCompositeOp(op: String)
        fun setBrushColor(color: String)
        fun setBrushSecondaryColor(color: String)
        fun setBrushSize(v: Double)
        fun setBrushOpacity(v: Double)
        fun setBrushFlow(v: Double)
        fun setBrushAngle(deg: Double)
        /**
         * 附加旋转偏角: 引擎内部按 (基础角度 + 偏角) 合成静态笔尖角度, 与 setBrushAngle 同属 LIVE。
         * 默认空实现只为测试替身省样板 (生产实现只有 [NativeEngine] 一处)。
         */
        fun setBrushRotation(deg: Double) {}
        fun loadBrushPresetFile(path: String): Boolean = true
        fun currentTipResolved(): Boolean = true
        fun loadPatternResources(path: String): Int = 0
        fun setToolMode(mode: Int) {}
        fun beginPresetOverrideSnapshot(): Boolean = true
        fun endPresetOverrideSnapshot(): Boolean = true
        fun brushPresetCount(): Int = ReverieCoreBridge.brushPresetCount()
        fun brushPresetName(index: Int): String = ReverieCoreBridge.brushPresetName(index)
        fun brushPresetDefaults(index: Int): DoubleArray = ReverieCoreBridge.brushPresetDefaults(index)
    }

    object NativeEngine : EngineFacade {
        override fun loadBrushPreset(index: Int): Boolean = ReverieCoreBridge.loadBrushPreset(index)
        override fun loadBrushPresetFile(path: String): Boolean = ReverieCoreBridge.loadBrushPresetFile(path)
        override fun currentTipResolved(): Boolean = ReverieCoreBridge.currentTipResolved()
        override fun loadPatternResources(path: String): Int = ReverieCoreBridge.loadPatternResources(path)
        override fun setPresetIsEraser(isEraser: Boolean) = ReverieCoreBridge.setPresetIsEraser(isEraser)
        override fun setBrushCompositeOp(op: String) =
            ReverieCoreBridge.setBrushCompositeOp(BrushCompositeIds.forStroke(BrushCompositeIds.canonical(op)))
        override fun setBrushColor(color: String) = ReverieCoreBridge.setBrushColor(color)
        override fun setBrushSecondaryColor(color: String) = ReverieCoreBridge.setBrushSecondaryColor(color)
        override fun setBrushSize(v: Double) = ReverieCoreBridge.setBrushSize(v)
        override fun setBrushOpacity(v: Double) = ReverieCoreBridge.setBrushOpacity(v)
        override fun setBrushFlow(v: Double) = ReverieCoreBridge.setBrushFlow(v)
        override fun setBrushAngle(deg: Double) = ReverieCoreBridge.setBrushAngle(deg)
        override fun setBrushRotation(deg: Double) = ReverieCoreBridge.setBrushRotation(deg)
        override fun setToolMode(mode: Int) = ReverieCoreBridge.setToolMode(mode)
        override fun beginPresetOverrideSnapshot(): Boolean = ReverieCoreBridge.beginPresetOverrideSnapshot()
        override fun endPresetOverrideSnapshot(): Boolean = ReverieCoreBridge.endPresetOverrideSnapshot()
        override fun brushPresetCount(): Int = ReverieCoreBridge.brushPresetCount()
        override fun brushPresetName(index: Int): String = ReverieCoreBridge.brushPresetName(index)
        override fun brushPresetDefaults(index: Int): DoubleArray = ReverieCoreBridge.brushPresetDefaults(index)
    }

    /**
     * 回放读的是旧录制格式（CONTEXT_EXT/CONTEXT_FADE 逐笔携带实时形状参数，v1 录制没有预设文件可载），
     * 所以这几个 REBUILD 类 setter 只给回放用，且只在这一处：不进 [EngineFacade]，实时编辑的 applier 看不到它们。
     */
    interface ReplayEngine {
        fun setBrushSoftness(v: Double)
        fun setBrushSpacing(v: Double)
        fun setBrushScatter(v: Double)
        fun setBrushRotation(v: Double)
        fun setBrushRatio(v: Double)
        fun setBrushSharpness(v: Double)
        fun setBrushSmudgeRate(v: Double)
        fun setBrushSmudgeLength(v: Double)
        fun setBrushAirbrush(enabled: Boolean, rate: Double)
        fun setBrushFade(v: Double)
    }

    object NativeReplay : ReplayEngine {
        override fun setBrushSoftness(v: Double) = ReverieCoreBridge.setBrushSoftness(v)
        override fun setBrushSpacing(v: Double) = ReverieCoreBridge.setBrushSpacing(v)
        override fun setBrushScatter(v: Double) = ReverieCoreBridge.setBrushScatter(v)
        override fun setBrushRotation(v: Double) = ReverieCoreBridge.setBrushRotation(v)
        override fun setBrushRatio(v: Double) = ReverieCoreBridge.setBrushRatio(v)
        override fun setBrushSharpness(v: Double) = ReverieCoreBridge.setBrushSharpness(v)
        override fun setBrushSmudgeRate(v: Double) = ReverieCoreBridge.setBrushSmudgeRate(v)
        override fun setBrushSmudgeLength(v: Double) = ReverieCoreBridge.setBrushSmudgeLength(v)
        override fun setBrushAirbrush(enabled: Boolean, rate: Double) = ReverieCoreBridge.setBrushAirbrush(enabled, rate)
        override fun setBrushFade(v: Double) = ReverieCoreBridge.setBrushFade(v)
    }

    // The UI may have queued edits behind a slow preset load before its callback reaches main.
    internal fun mergeLiveBrushEdits(before: BrushParams, current: BrushParams, resolved: BrushParams): BrushParams {
        if (current === before) return resolved
        return resolved.copy(
            size = if (current.size != before.size) current.size else resolved.size,
            opacity = if (current.opacity != before.opacity) current.opacity else resolved.opacity,
            flow = if (current.flow != before.flow) current.flow else resolved.flow,
        )
    }

    private data class NativePresetMeta(
        val compositeOp: String?,
        val paintOpId: String?,
        val defaults: DoubleArray?,
    )

    private val nativeMetaCache = ConcurrentHashMap<String, NativePresetMeta>()

    internal fun cachedDefaultSize(presetId: String): Double? =
        nativeMetaCache[presetId]?.defaults?.getOrNull(0)?.takeIf { it.isFinite() && it > 0.0 }

    internal fun invalidateNativeMetaCache(presetId: String? = null) {
        if (presetId == null) nativeMetaCache.clear() else nativeMetaCache.remove(presetId)
    }

    /** 仅应在引擎线程 (runCore) 调用: 查询并缓存原生 preset 元数据, 绝不阻塞 UI 主线程。 */
    internal fun resolveAndCacheNativeDefaultSizeOnEngineThread(presetId: String, index: Int): Double? {
        cachedDefaultSize(presetId)?.let { return it }
        if (index < 0) return null
        val defaults = engine.brushPresetDefaults(index)
        val comp = ReverieCoreBridge.brushPresetCompositeOp(index)
        val opId = ReverieCoreBridge.brushPresetPaintOpId(index)
        nativeMetaCache[presetId] = NativePresetMeta(comp, opId, defaults)
        return defaults.getOrNull(0)?.takeIf { it.isFinite() && it > 0.0 }
    }

    var engine: EngineFacade = NativeEngine
    var replayEngine: ReplayEngine = NativeReplay

    fun resetEngineForTest() {
        engine = NativeEngine
        replayEngine = NativeReplay
        nativeMetaCache.clear()
    }

    /** CONTEXT 事件的实时值：必须在 loadBrushPreset(File) 之后施加，预设加载会重置尺寸/不透明度/流量 */
    fun applyReplayContext(toolMode: Int, size: Double, opacity: Double, flow: Double, compositeOp: String, color: String) {
        engine.setToolMode(toolMode)
        engine.setBrushSize(size)
        engine.setBrushOpacity(opacity)
        engine.setBrushFlow(flow)
        engine.setBrushCompositeOp(compositeOp)
        engine.setBrushColor(color)
    }

    /** CONTEXT_EXT：形状参数只在预设被自定义过（或无预设会话）时施加；定制过但没动间距的预设保留原生间距 */
    fun applyReplayExt(
        preset: Int, overrides: Int,
        softness: Double, spacing: Double, angle: Double, scatter: Double, rotation: Double, ratio: Double, sharpness: Double,
        smudgeRate: Double, smudgeLength: Double, secondaryColor: String, airbrushEnabled: Boolean, airbrushRate: Double,
    ) {
        if (com.reverie.paint.model.RecordedBrushOverrides.applyShape(preset, overrides)) {
            replayEngine.setBrushSoftness(softness)
            if (com.reverie.paint.model.RecordedBrushOverrides.applySpacing(preset, overrides)) replayEngine.setBrushSpacing(spacing)
            engine.setBrushAngle(angle)
            replayEngine.setBrushScatter(scatter)
            replayEngine.setBrushRotation(rotation)
            replayEngine.setBrushRatio(ratio)
            replayEngine.setBrushSharpness(sharpness)
        }
        replayEngine.setBrushSmudgeRate(smudgeRate)
        replayEngine.setBrushSmudgeLength(smudgeLength)
        engine.setBrushSecondaryColor(secondaryColor)
        replayEngine.setBrushAirbrush(airbrushEnabled, airbrushRate)
    }

    fun applyReplayFade(v: Double) = replayEngine.setBrushFade(v)

    data class NonPresetState(
        val isEraser: Boolean,
        val color: String,
        val secondaryColor: String,
        val compositeOverride: String? = null,
        val size: Double? = null,
        val opacity: Double? = null,
        val flow: Double? = null,
        /** 基础角度 (brush_definition angle 的度数); 与 [rotationDeg] 分开下发, 引擎内部合成 */
        val angleDeg: Double? = null,
        /** 附加旋转偏角 (ReverieRotation); 由引擎 setBrushRotation 与基础角度相加, 不能预先合并再走 setBrushAngle */
        val rotationDeg: Double? = null,
    )

    fun applyAfterLoad(engine: EngineFacade, st: NonPresetState) {
        engine.setPresetIsEraser(st.isEraser)
        st.compositeOverride?.let { engine.setBrushCompositeOp(it) }
        engine.setBrushColor(st.color)
        engine.setBrushSecondaryColor(st.secondaryColor)
        st.size?.takeIf { it.isFinite() && it > 0.0 }?.let { engine.setBrushSize(it) }
        st.opacity?.takeIf { it.isFinite() }?.let { engine.setBrushOpacity(it.coerceIn(0.0, 1.0)) }
        st.flow?.takeIf { it.isFinite() }?.let { engine.setBrushFlow(it.coerceIn(0.0, 1.0)) }
        st.angleDeg?.takeIf { it.isFinite() }?.let { engine.setBrushAngle(it) }
        st.rotationDeg?.takeIf { it.isFinite() }?.let { engine.setBrushRotation(it) }
    }

    inline fun <T> override(block: () -> T): T {
        beginOverride()
        try {
            return block()
        } finally {
            endOverride()
        }
    }

    fun beginOverride(): Boolean {
        return engine.beginPresetOverrideSnapshot()
    }

    fun endOverride(): Boolean {
        return engine.endPresetOverrideSnapshot()
    }

    fun beginEraserOverride(eraserPresetIdx: Int, currentPresetIdx: Int, size: Double, opacity: Double, flow: Double) {
        engine.beginPresetOverrideSnapshot()
        if (eraserPresetIdx >= 0 && eraserPresetIdx != currentPresetIdx) {
            engine.loadBrushPreset(eraserPresetIdx)
        }
        engine.setPresetIsEraser(true)
        engine.setBrushCompositeOp("erase")
        engine.setBrushSize(size)
        engine.setBrushOpacity(opacity)
        engine.setBrushFlow(flow)
        engine.setToolMode(1)
    }

    fun applySymmetry(mode: Int, isEraser: Boolean) {
        engine.setToolMode(mode)
        if (isEraser) {
            engine.setPresetIsEraser(true)
            engine.setBrushCompositeOp("erase")
        }
    }

    fun applyToolMode(mode: Int) {
        engine.setToolMode(mode)
    }

    fun applyToolResume(size: Double, opacity: Double, flow: Double) {
        engine.setBrushSize(size)
        engine.setBrushOpacity(opacity)
        engine.setBrushFlow(flow)
    }

    fun applyLive(controlId: ControlId, v: Any?) {
        when (controlId) {
            ControlId.SIZE -> (v as? Number)?.toDouble()?.let { engine.setBrushSize(it) }
            ControlId.OPACITY -> (v as? Number)?.toDouble()?.let { engine.setBrushOpacity(it.coerceIn(0.0, 1.0)) }
            ControlId.FLOW -> (v as? Number)?.toDouble()?.let { engine.setBrushFlow(it.coerceIn(0.0, 1.0)) }
            ControlId.ANGLE -> (v as? Number)?.toDouble()?.let { engine.setBrushAngle(it) }
            ControlId.ROTATION -> (v as? Number)?.toDouble()?.let { engine.setBrushRotation(it) }
            else -> {}
        }
    }

    /** 笔尖能解析：只对 kpp 有意义；.myb 由引擎转换成 MyPaint 预设，没有位图笔尖可查 */
    private fun tipOk(f: File): Boolean = !f.extension.equals("kpp", ignoreCase = true) || engine.currentTipResolved()

    /** 回放选笔：engine 里的目标序号 + 是否橡皮擦。 */
    data class ReplayTarget(val index: Int, val isEraser: Boolean)

    /**
     * 新录制（选笔事件带 md5 / presetId）按 id 找当前的那支笔，改名不影响；
     * 找不到（已删除）就沿用录制的序号，橡皮擦标志按录制的名字判断，绝不看"序号上现在是谁"。
     * 旧录制（没有 md5）保持原来的"名字 → 序号"。
     */
    fun replayTarget(sel: PlaybackPresetCache.Select, presets: List<BrushPresetInfo>): ReplayTarget {
        if (sel.md5.isNotEmpty()) {
            val byId = if (sel.presetId.isNotEmpty()) presets.firstOrNull { it.id == sel.presetId } else null
            if (byId != null) return ReplayTarget(byId.index, BrushStoreVm.isEraserPreset(byId))
            val ghost = BrushPresetInfo(index = sel.index, id = sel.presetId, name = sel.name)
            return ReplayTarget(sel.index, BrushStoreVm.isEraserPreset(ghost))
        }
        val byName = if (sel.name.isNotEmpty()) presets.firstOrNull { it.name == sel.name } else null
        val index = byName?.index ?: sel.index
        val info = byName ?: presets.firstOrNull { it.index == index }
        val eraser = info != null && BrushStoreVm.isEraserPreset(info)
        return ReplayTarget(index, eraser)
    }

    fun applyReplay(sel: PlaybackPresetCache.Select, isEraser: Boolean = false): PlaybackPresetCache.Resolution {
        val res = PlaybackPresetCache.resolve(sel)
        val root = BrushStoreBootstrap.storeRootDir
        when (res) {
            PlaybackPresetCache.Resolution.EXACT -> {
                val presetDir = BrushStoreBootstrap.presetDir
                val e = BrushStoreBootstrap.managedEntry(sel.presetId)
                val eff = if (e != null && presetDir != null) EffectivePresetBuilder.targetFile(presetDir, e) else null
                var ok = false
                if (eff != null && eff.isFile) {
                    val loaded = engine.loadBrushPresetFile(eff.absolutePath)
                    ok = loaded && tipOk(eff)
                }
                if (!ok) {
                    BrushDiagnostics.log("playback_missing", "id" to sel.presetId, "md5" to sel.md5, "reason" to "exact_load_or_tip_failed")
                    engine.setPresetIsEraser(isEraser)
                    return PlaybackPresetCache.Resolution.MISSING
                }
            }
            PlaybackPresetCache.Resolution.CACHED -> {
                val cached = root?.let { PlaybackPresetCache.findCached(it, sel.md5) }
                var ok = false
                if (cached != null) {
                    val loaded = engine.loadBrushPresetFile(cached.absolutePath)
                    ok = loaded && tipOk(cached)
                }
                if (!ok) {
                    BrushDiagnostics.log("playback_missing", "id" to sel.presetId, "md5" to sel.md5, "reason" to "cached_load_or_tip_failed")
                    engine.setPresetIsEraser(isEraser)
                    return PlaybackPresetCache.Resolution.MISSING
                }
            }
            PlaybackPresetCache.Resolution.MISSING -> {
                // 新录制（有 md5）但录制时的字节找不到：用该笔的快照（原始字节）重建，
                // 之后由 CONTEXT_EXT 的形状值叠加（= 快照 + 覆盖）。旧录制（没有 md5）不走这里，沿用当前笔。
                val rebuilt = if (sel.md5.isNotEmpty()) PlaybackPresetCache.rebuildFromSnapshot(sel.presetId) else null
                if (rebuilt != null && engine.loadBrushPresetFile(rebuilt.absolutePath) && tipOk(rebuilt)) {
                    BrushDiagnostics.log("playback_rebuilt", "id" to sel.presetId, "md5" to sel.md5, "file" to rebuilt.name)
                    engine.setPresetIsEraser(isEraser)
                    return PlaybackPresetCache.Resolution.REBUILT
                }
                BrushDiagnostics.log("playback_missing", "id" to sel.presetId, "md5" to sel.md5, "rebuilt" to (rebuilt != null))
            }
            PlaybackPresetCache.Resolution.REBUILT -> {}
        }
        engine.setPresetIsEraser(isEraser)
        return res
    }

    /**
     * [notifyUi] = false 时为轻量 reload（flush 后的重载）：只重载预设文件并重放非预设状态，
     * 跳过"回读灌 UI"三件套（readback / vm.brushParams 整替 / applySensorXmlToDynamicOptions），
     * 输入全部取 VM 现态——落盘往返幂等由 K1 保证，重载期间不打断用户的编辑手势。
     */
    fun select(
        vm: PaintViewModel,
        index: Int,
        preset: BrushPresetInfo?,
        notifyUi: Boolean = true,
        onComplete: (() -> Unit)? = null,
    ) {
        if (preset == null) {
            BrushDiagnostics.log("select_preset_missing", "index" to index)
            onComplete?.invoke()
            return
        }
        val isEraserPreset = BrushStoreVm.isEraserPreset(preset)
        if (!notifyUi) {
            val effectiveEraser = vm.currentToolId == "eraser" || vm.brushParams.eraserMode
            val compOverride = if (effectiveEraser) {
                "erase"
            } else {
                vm.brushParams.compositeOp.takeIf { it.isNotBlank() && it != "erase" } ?: "normal"
            }
            vm.runCore(after = { onComplete?.invoke() }) {
                if (engine.loadBrushPreset(index)) {
                    com.reverie.paint.core.Breadcrumbs.record("Brush", "Reload preset [$index]: ${preset.name}")
                    applyAfterLoad(
                        engine,
                        NonPresetState(
                            isEraser = effectiveEraser,
                            color = vm.brushColor,
                            secondaryColor = vm.brushSecondaryColor,
                            compositeOverride = compOverride,
                            size = vm.brushSize,
                            opacity = vm.brushOpacity,
                            flow = vm.brushFlow,
                            angleDeg = vm.tipAngleForBase(vm.brushAngle),
                            rotationDeg = vm.brushRotation,
                        ),
                    )
                }
            }
            return
        }
        val id = preset.id
        val isKpp = BrushStoreVm.resolveEntry(id)?.ext?.equals("kpp", ignoreCase = true) != false
        val read = if (isKpp) BrushStoreVm.readback(id) else null
        val eff = read?.first ?: run {
            if (isKpp) BrushDiagnostics.log("select_readback_missing", "id" to id, "fallback" to "baseline")
            PresetReadback.baseline(id)
        }
        val cachedMeta = nativeMetaCache[id]
        val presetEraser = if (read != null && isKpp) eff.eraserMode else isEraserPreset
        val displayCompOp = eff.compositeOp.takeIf { it.isNotBlank() && it != "erase" }
            ?: cachedMeta?.compositeOp?.takeIf { it.isNotBlank() && it != "erase" }
            ?: "normal"
        val effectiveEraser = vm.currentToolId == "eraser" || presetEraser
        val mem = vm.toolBrushStates[vm.currentToolId]?.paramMemory?.get(id)
        val rawSize = read?.second?.takeIf { it.isFile }?.let { f -> PresetReadback.rawSize(f) }
        val finalSize = resolveSelectSize(mem?.getOrNull(0), eff.size, rawSize != null, cachedMeta?.defaults)
        val finalOpacity = mem?.getOrNull(1) ?: eff.opacity
        val finalFlow = mem?.getOrNull(2) ?: eff.flow
        val resolvedPaintOpId = if (eff.paintOpId.isBlank() || eff.paintOpId == "defaultpaintop") {
            cachedMeta?.paintOpId?.takeIf { it.isNotBlank() } ?: "paintbrush"
        } else {
            eff.paintOpId
        }

        val optimisticParams = eff.copy(
            size = finalSize,
            opacity = finalOpacity,
            flow = finalFlow,
            compositeOp = displayCompOp,
            eraserMode = presetEraser,
            paintOpId = resolvedPaintOpId,
            author = if (preset.isBuiltIn) "Krita" else eff.author,
            isAuthorLocked = if (preset.isBuiltIn) true else eff.isAuthorLocked,
        )
        // 唯一所有者 brushParams 在主线程立即同步换成目标预设值: 全程不调阻塞 JNI, 防止主线程 ANR。
        val infinite = vm.isInfiniteCanvas
        val followCanvas = vm.brushSizeScalesWithCanvas
        val displayed = CanvasBrushLimits.presetSize(
            finalSize, infinite, followCanvas, eff.minSizeLimit, eff.maxSizeLimit,
        )
        vm.canvasBrushSizeMemory.bind(finalSize, displayed)
        vm.brushParams = if (displayed == finalSize) optimisticParams else optimisticParams.copy(size = displayed)
        // 曲线 UI 只从有效 kpp 回读值灌入: 不清掉就会沿用上一支笔的曲线
        vm.applySensorXmlToDynamicOptions(eff.dynamicOptions)

        var resolvedParamsOnEngine: BrushParams? = null
        var resolvedDynamicOptionsOnEngine: Map<String, String>? = null
        try {
            vm.runCore(after = {
                try {
                    val resolved = resolvedParamsOnEngine
                    if (resolved != null && vm.brushPresetIndex == index) {
                        // Compare requested sizes: a temporary canvas limit is not a user edit.
                        val current = vm.brushParams
                        val requested = vm.canvasBrushSizeMemory.requested(current.size)
                        val live = if (current.size == requested) current else current.copy(size = requested)
                        val refined = mergeLiveBrushEdits(optimisticParams, live, resolved)
                        if (refined != live) {
                            vm.canvasBrushSizeMemory.clear()
                            vm.brushParams = refined
                            vm.checkBrushSizeLimit()
                        }
                        resolvedDynamicOptionsOnEngine?.let { vm.applySensorXmlToDynamicOptions(it) }
                    }
                    vm.fetchBrushOutlinePolygons()
                } finally {
                    onComplete?.invoke()
                }
            }) {
                val engineRead = if (!isKpp) BrushStoreVm.readback(id) else read
                val engineEff = engineRead?.first ?: eff
                val engineEraser = if (engineRead != null && isKpp) engineEff.eraserMode else isEraserPreset
                val needsComp = engineEff.compositeOp.isBlank() || engineEff.compositeOp == "erase"
                val needsSize = mem?.getOrNull(0) == null && rawSize == null
                val needsPaintOp = engineEff.paintOpId.isBlank() || engineEff.paintOpId == "defaultpaintop"

                var meta = nativeMetaCache[id]
                if (index >= 0 && (needsComp || needsSize || needsPaintOp) && meta == null) {
                    val comp = if (needsComp) ReverieCoreBridge.brushPresetCompositeOp(index) else null
                    val defaults = if (needsSize) engine.brushPresetDefaults(index) else null
                    val opId = if (needsPaintOp) ReverieCoreBridge.brushPresetPaintOpId(index) else null
                    meta = NativePresetMeta(comp, opId, defaults)
                    nativeMetaCache[id] = meta
                } else if (index >= 0 && meta != null) {
                    val comp = if (needsComp && meta.compositeOp == null) ReverieCoreBridge.brushPresetCompositeOp(index) else meta.compositeOp
                    val defaults = if (needsSize && meta.defaults == null) engine.brushPresetDefaults(index) else meta.defaults
                    val opId = if (needsPaintOp && meta.paintOpId == null) ReverieCoreBridge.brushPresetPaintOpId(index) else meta.paintOpId
                    if (comp !== meta.compositeOp || defaults !== meta.defaults || opId !== meta.paintOpId) {
                        meta = NativePresetMeta(comp, opId, defaults)
                        nativeMetaCache[id] = meta
                    }
                }

                val exactDisplayComp = engineEff.compositeOp.takeIf { it.isNotBlank() && it != "erase" }
                    ?: meta?.compositeOp?.takeIf { it.isNotBlank() && it != "erase" }
                    ?: "normal"
                val exactEffectiveEraser = (vm.currentToolId == "eraser") || engineEraser
                val exactEffectiveComp = if (exactEffectiveEraser) "erase" else exactDisplayComp
                val exactSize = resolveSelectSize(mem?.getOrNull(0), engineEff.size, rawSize != null, meta?.defaults)
                val exactOpacity = mem?.getOrNull(1) ?: engineEff.opacity
                val exactFlow = mem?.getOrNull(2) ?: engineEff.flow
                val exactPaintOp = if (engineEff.paintOpId.isBlank() || engineEff.paintOpId == "defaultpaintop") {
                    meta?.paintOpId?.takeIf { it.isNotBlank() } ?: "paintbrush"
                } else {
                    engineEff.paintOpId
                }
                resolvedParamsOnEngine = engineEff.copy(
                    size = exactSize,
                    opacity = exactOpacity,
                    flow = exactFlow,
                    compositeOp = exactDisplayComp,
                    eraserMode = engineEraser,
                    paintOpId = exactPaintOp,
                    author = if (preset.isBuiltIn) "Krita" else engineEff.author,
                    isAuthorLocked = if (preset.isBuiltIn) true else engineEff.isAuthorLocked,
                )
                if (!isKpp) {
                    resolvedDynamicOptionsOnEngine = engineEff.dynamicOptions
                }

                val loaded = engine.loadBrushPreset(index)
                if (loaded) {
                    com.reverie.paint.core.Breadcrumbs.record("Brush", "Load preset [$index]: ${preset.name}")
                }
                val nonPreset = NonPresetState(
                    isEraser = exactEffectiveEraser,
                    color = vm.brushColor,
                    secondaryColor = vm.brushSecondaryColor,
                    compositeOverride = exactEffectiveComp,
                    size = CanvasBrushLimits.presetSize(
                        exactSize, infinite, followCanvas, engineEff.minSizeLimit, engineEff.maxSizeLimit,
                    ),
                    opacity = exactOpacity,
                    flow = exactFlow,
                    angleDeg = vm.tipAngleForBase(engineEff.angle, engineEff.rotationSensor),
                    rotationDeg = engineEff.rotation,
                )
                applyAfterLoad(engine, nonPreset)
            }
            // Queue any UI size clamp after the preset load, so the new preset receives it.
            vm.checkBrushSizeLimit()
        } catch (t: Throwable) {
            onComplete?.invoke()
            throw t
        }
    }

    fun restore(vm: PaintViewModel, reloadPreset: Boolean = false) {
        val saved = vm.strokeSaved
        val origPreset = saved.presetIndex
        val origSize = saved.size
        val origOpacity = saved.opacity
        val origFlow = saved.flow
        val origOp = saved.compositeOp
        val origMode = saved.toolMode
        val origIsEraser = (vm.currentToolId == "eraser")

        val preset = if (reloadPreset && origPreset >= 0) vm.brushPresets.firstOrNull { it.index == origPreset } else null
        if (reloadPreset && origPreset >= 0 && preset == null) {
            BrushDiagnostics.log("restore_preset_missing", "index" to origPreset)
        }
        if (preset != null) {
            val isEraserPreset = BrushStoreVm.isEraserPreset(preset)
            val id = preset.id
            val read = BrushStoreVm.readback(id)
            val eff = read?.first ?: run {
                BrushDiagnostics.log("restore_readback_missing", "id" to id, "fallback" to "baseline")
                PresetReadback.baseline(id)
            }
            val nativeCompOp = ReverieCoreBridge.brushPresetCompositeOp(origPreset)
            val isKpp = BrushStoreVm.resolveEntry(id)?.ext?.equals("kpp", ignoreCase = true) != false
            val presetEraser = if (read != null && isKpp) eff.eraserMode else isEraserPreset
            val effectiveEraser = origIsEraser || presetEraser
            val displayCompOp = eff.compositeOp.takeIf { it.isNotBlank() && it != "erase" }
                ?: nativeCompOp.takeIf { it.isNotBlank() && it != "erase" }
                ?: "normal"
            val effectiveCompOp = if (effectiveEraser) "erase" else displayCompOp

            if (engine.loadBrushPreset(origPreset)) {
                com.reverie.paint.core.Breadcrumbs.record("Brush", "Restore preset [$origPreset]: ${preset.name}")
                val nonPreset = NonPresetState(
                    isEraser = effectiveEraser,
                    color = vm.brushColor,
                    secondaryColor = vm.brushSecondaryColor,
                    compositeOverride = effectiveCompOp,
                    size = origSize,
                    opacity = origOpacity,
                    flow = origFlow,
                    angleDeg = vm.tipAngleForBase(eff.angle, eff.rotationSensor),
                    rotationDeg = eff.rotation,
                )
                applyAfterLoad(engine, nonPreset)
            }
            engine.setToolMode(origMode)
            vm.fetchBrushOutlinePolygons()
        } else {
            engine.setPresetIsEraser(origIsEraser)
            engine.setBrushCompositeOp(origOp)
            engine.setBrushSize(origSize)
            engine.setBrushOpacity(origOpacity)
            engine.setBrushFlow(origFlow)
            engine.setToolMode(origMode)
        }
    }

    fun restoreFromUi(vm: PaintViewModel) {
        val mode = when (vm.currentToolId) {
            "brush" -> 0
            "eraser" -> 1
            "smudge" -> 3
            else -> -1
        }
        if (mode >= 0) {
            engine.setToolMode(mode)
        }
        val effectiveEraser = vm.currentToolId == "eraser" || vm.brushParams.eraserMode
        if (vm.brushPresetIndex >= 0) {
            engine.loadBrushPreset(vm.brushPresetIndex)
            engine.setPresetIsEraser(effectiveEraser)
            engine.setBrushSize(vm.brushSize)
            engine.setBrushOpacity(vm.brushOpacity)
            engine.setBrushFlow(vm.brushFlow)
        }
        val compOp = if (effectiveEraser) "erase" else vm.brushCompositeOp
        engine.setBrushCompositeOp(compOp)
        engine.setBrushColor(vm.brushColor)
    }
}
