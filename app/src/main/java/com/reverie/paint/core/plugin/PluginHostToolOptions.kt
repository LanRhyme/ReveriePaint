/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginHostToolOptions.kt - 非笔刷工具属性 (tool.options.*) 与绘图辅助/对称参考线 (guide.*)
 *
 * 所有状态读写都在主线程经既有 VM 状态与更新器完成, 持久化口径与原生 UI 完全一致;
 * 并通过 PluginEvents 节流广播 tool.options.changed / guide.changed 事件。
 */
package com.reverie.paint.core.plugin

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.mainRead
import com.reverie.paint.core.mainSync
import com.reverie.paint.core.pluginSyncFailure
import com.reverie.paint.core.saveToolOptions
import com.reverie.paint.core.updateEncloseFillCloseGap
import com.reverie.paint.core.updateEncloseFillErase
import com.reverie.paint.core.updateEncloseFillExpand
import com.reverie.paint.core.updateEncloseFillFeather
import com.reverie.paint.core.updateEncloseFillIncludeContour
import com.reverie.paint.core.updateEncloseFillRegionMode
import com.reverie.paint.core.updateEncloseFillSampleLayers
import com.reverie.paint.core.updateEncloseFillSpecificColor
import com.reverie.paint.core.updateEncloseFillTolerance
import com.reverie.paint.core.updateFillCloseGap
import com.reverie.paint.core.updateFillExpand
import com.reverie.paint.core.updateFillFeather
import com.reverie.paint.core.updateFillSampleLayers
import com.reverie.paint.core.updateFillTolerance
import com.reverie.paint.core.updateGradientRepeat
import com.reverie.paint.core.updateGradientReverse
import com.reverie.paint.core.updateGradientType
import com.reverie.paint.core.updateLiquifyBrushSize
import com.reverie.paint.core.updateLiquifyHardness
import com.reverie.paint.core.updateLiquifyMode
import com.reverie.paint.core.updateLiquifyStrength
import com.reverie.paint.core.updatePickerSampleLayers
import com.reverie.paint.core.updateSelectionCloseGap
import com.reverie.paint.core.updateSelectionExpand
import com.reverie.paint.core.updateSelectionFeather
import com.reverie.paint.core.updateSelectionMode
import com.reverie.paint.core.updateSelectionSampleLayers
import com.reverie.paint.core.updateSelectionSmooth
import com.reverie.paint.core.updateSelectionTolerance
import com.reverie.paint.core.updateLassoSubMode
import com.reverie.paint.core.updateShapeFillMode
import com.reverie.paint.core.updateShapeKeepAspect
import com.reverie.paint.core.updateShapeStrokeWidth
import com.reverie.paint.core.updateStrokeScalableDistance
import com.reverie.paint.core.updateStrokeSmoothDistanceLocked
import com.reverie.paint.core.updateStrokeSmoothPressure
import com.reverie.paint.core.updateStrokeSmoothingType
import com.reverie.paint.core.updateStrokeSmoothnessDistanceMax
import com.reverie.paint.core.updateStrokeSmoothnessDistanceMin
import com.reverie.paint.core.updateStrokeStabilizer
import com.reverie.paint.core.updateFilterOptions
import com.reverie.paint.core.updateStrokeTailAggressiveness
import com.reverie.paint.model.EncloseFillRegionMode
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.PERSPECTIVE_RAY_COUNT_MAX
import com.reverie.paint.model.PERSPECTIVE_RAY_COUNT_MIN
import com.reverie.paint.model.SYMMETRY_RAY_COUNT_MAX
import com.reverie.paint.model.SYMMETRY_RAY_COUNT_MIN
import com.reverie.paint.model.SymmetryType
import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.parseHexColor
import org.json.JSONObject

private class ToolArgException(message: String) : Exception(message)

private val HEX_RGB_REGEX = Regex("^#[0-9a-fA-F]{6}$")
private val FILL_COMPOSITE_OPS = setOf("normal", "multiply", "screen", "overlay", "darken", "lighten", "difference")
private val TOOL_OPTION_SECTIONS = setOf(
    "stabilizer",
    "fill",
    "encloseFill",
    "selection",
    "gradient",
    "shapes",
    "liquify",
    "picker",
    "measure",
)

internal fun notifyPluginToolOptionsChanged(section: String) {
    PluginEvents.postThrottled("tool.options.changed", section, 80L)
}

internal fun notifyPluginGuideChanged(mode: GuideMode) {
    PluginEvents.postThrottled("guide.changed", mode.name.lowercase(), 80L)
}

internal val pluginToolOptionsMethods: Map<String, PluginHostHandler> = mapOf(
    "tool.options.get" to ::handleToolOptionsGet,
    "tool.options.set" to ::handleToolOptionsSet,
    "guide.get" to ::handleGuideGet,
    "guide.set" to ::handleGuideSet,
)

private fun handleToolOptionsGet(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val section = if (ctx.args.has("section") && !ctx.args.isNull("section")) {
        (ctx.args.opt("section") as? String)?.trim()
            ?: return PluginHostBridge.error("section must be a string")
    } else {
        "all"
    }
    if (section != "all" && section !in TOOL_OPTION_SECTIONS) {
        return PluginHostBridge.error("unknown tool options section: $section")
    }

    val snapshot = ctx.vm.mainRead {
        if (section == "all") {
            buildAllToolOptionsSnapshot(ctx.vm)
        } else {
            buildToolOptionsSectionSnapshot(ctx.vm, section)
        }
    } ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(snapshot)
}

private fun handleToolOptionsSet(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    val args = ctx.args
    val explicitSection = if (args.has("section") && !args.isNull("section")) {
        (args.opt("section") as? String)?.trim()
            ?: return PluginHostBridge.error("section must be a string")
    } else {
        null
    }
    if (explicitSection != null && explicitSection !in TOOL_OPTION_SECTIONS) {
        return PluginHostBridge.error("unknown tool options section: $explicitSection")
    }

    // 既支持 { section: "fill", tolerance: 24 }, 也支持一次传入多个分段 { fill: {...}, stabilizer: {...} }
    val sectionUpdates = LinkedHashMap<String, JSONObject>()
    if (explicitSection != null) {
        val nested = args.opt(explicitSection) as? JSONObject
        sectionUpdates[explicitSection] = nested ?: args
    } else {
        for (sec in TOOL_OPTION_SECTIONS) {
            if (!args.has(sec) || args.isNull(sec)) continue
            val obj = args.opt(sec) as? JSONObject
                ?: return PluginHostBridge.error("$sec must be an object")
            sectionUpdates[sec] = obj
        }
    }
    if (sectionUpdates.isEmpty()) {
        return PluginHostBridge.error("provide section or at least one section object")
    }

    var applyErr: String? = null
    var updatedSnapshot: JSONObject? = null
    val ok = ctx.vm.mainSync {
        try {
            val vm = ctx.vm
            for ((sec, payload) in sectionUpdates) {
                applySectionOptions(vm, sec, payload)
            }
            updatedSnapshot = if (explicitSection != null) {
                buildToolOptionsSectionSnapshot(vm, explicitSection)
            } else {
                buildAllToolOptionsSnapshot(vm)
            }
        } catch (e: ToolArgException) {
            applyErr = e.message ?: "invalid tool options"
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    applyErr?.let { return PluginHostBridge.error(it) }
    notifyPluginToolOptionsChanged(sectionUpdates.keys.joinToString(","))
    return PluginHostBridge.ok(updatedSnapshot ?: JSONObject())
}

private fun handleGuideGet(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.DOCUMENT_META)) return ctx.denied(PluginPermission.DOCUMENT_META)
    val snapshot = ctx.vm.mainRead { buildGuideSnapshot(ctx.vm) }
        ?: return ctx.vm.pluginSyncFailure("main thread timeout")
    return PluginHostBridge.ok(snapshot)
}

private fun handleGuideSet(ctx: PluginHostContext): String {
    if (!ctx.requirePerm(PluginPermission.LAYER_WRITE)) return ctx.denied(PluginPermission.LAYER_WRITE)
    val args = ctx.args
    if (args.length() == 0) {
        return PluginHostBridge.error("provide at least one guide field")
    }

    var parseErr: String? = null
    var snapshot: JSONObject? = null
    var newMode: GuideMode? = null
    val ok = ctx.vm.mainSync {
        try {
            val vm = ctx.vm
            var g = vm.drawingGuide
            var nextVisible = vm.drawingGuideLinesVisible
            var changed = false

            if (args.has("visible") && !args.isNull("visible")) {
                nextVisible = strictBoolean(args, "visible")
                changed = true
            }
            if (args.has("mode") && !args.isNull("mode")) {
                val raw = strictString(args, "mode").lowercase()
                val parsed = GuideMode.entries.firstOrNull { it.name.lowercase() == raw }
                    ?: throw ToolArgException("unknown guide mode: $raw")
                g = g.copy(mode = parsed)
                changed = true
            }
            if (args.has("assistedDrawing") && !args.isNull("assistedDrawing")) {
                g = g.copy(assistedDrawing = strictBoolean(args, "assistedDrawing"))
                changed = true
            }
            if (args.has("opacity") && !args.isNull("opacity")) {
                g = g.copy(opacity = strictDouble(args, "opacity").toFloat().coerceIn(0.05f, 1.0f))
                changed = true
            }
            if (args.has("colorHex") && !args.isNull("colorHex")) {
                val hex = strictString(args, "colorHex")
                if (!HEX_RGB_REGEX.matches(hex)) throw ToolArgException("colorHex must be #RRGGBB")
                g = g.copy(colorHex = hex.uppercase())
                changed = true
            }
            if (args.has("gridSize") && !args.isNull("gridSize")) {
                g = g.copy(gridSize = strictDouble(args, "gridSize").toFloat().coerceIn(4f, 512f))
                changed = true
            }
            if (args.has("gridOffsetX") && !args.isNull("gridOffsetX")) {
                g = g.copy(gridOffsetX = strictDouble(args, "gridOffsetX").toFloat().coerceIn(0f, 1f))
                changed = true
            }
            if (args.has("gridOffsetY") && !args.isNull("gridOffsetY")) {
                g = g.copy(gridOffsetY = strictDouble(args, "gridOffsetY").toFloat().coerceIn(0f, 1f))
                changed = true
            }
            if (args.has("gridRotationDeg") && !args.isNull("gridRotationDeg")) {
                g = g.copy(gridRotationDeg = strictDouble(args, "gridRotationDeg").toFloat().coerceIn(0f, 180f))
                changed = true
            }
            if (args.has("symmetryType") && !args.isNull("symmetryType")) {
                val raw = strictString(args, "symmetryType").lowercase()
                val sym = SymmetryType.entries.firstOrNull { it.name.lowercase() == raw }
                    ?: throw ToolArgException("unknown symmetryType: $raw")
                g = g.copy(symmetryType = sym)
                changed = true
            }
            if (args.has("symmetryCenterX") && !args.isNull("symmetryCenterX")) {
                g = g.copy(symmetryCenterX = strictDouble(args, "symmetryCenterX").toFloat().coerceIn(0.01f, 0.99f))
                changed = true
            }
            if (args.has("symmetryCenterY") && !args.isNull("symmetryCenterY")) {
                g = g.copy(symmetryCenterY = strictDouble(args, "symmetryCenterY").toFloat().coerceIn(0.01f, 0.99f))
                changed = true
            }
            if (args.has("symmetryRotationDeg") && !args.isNull("symmetryRotationDeg")) {
                g = g.copy(symmetryRotationDeg = strictDouble(args, "symmetryRotationDeg").toFloat().coerceIn(-360f, 360f))
                changed = true
            }
            if (args.has("symmetryRayCount") && !args.isNull("symmetryRayCount")) {
                g = g.copy(symmetryRayCount = strictInt(args, "symmetryRayCount").coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX))
                changed = true
            }
            if (args.has("symmetryRotational") && !args.isNull("symmetryRotational")) {
                g = g.copy(symmetryRotational = strictBoolean(args, "symmetryRotational"))
                changed = true
            }
            if (args.has("perspectiveRayCount") && !args.isNull("perspectiveRayCount")) {
                g = g.copy(perspectiveRayCount = strictInt(args, "perspectiveRayCount").coerceIn(PERSPECTIVE_RAY_COUNT_MIN, PERSPECTIVE_RAY_COUNT_MAX))
                changed = true
            }
            if (args.has("perspective3d") && !args.isNull("perspective3d")) {
                g = g.copy(perspective3d = strictBoolean(args, "perspective3d"))
                changed = true
            }
            if (args.has("perspectiveYawDeg") && !args.isNull("perspectiveYawDeg")) {
                g = g.copy(perspectiveYawDeg = strictDouble(args, "perspectiveYawDeg").toFloat().coerceIn(-180f, 180f))
                changed = true
            }
            if (args.has("perspectivePitchDeg") && !args.isNull("perspectivePitchDeg")) {
                g = g.copy(perspectivePitchDeg = strictDouble(args, "perspectivePitchDeg").toFloat().coerceIn(-85f, 85f))
                changed = true
            }
            if (args.has("perspectiveRollDeg") && !args.isNull("perspectiveRollDeg")) {
                g = g.copy(perspectiveRollDeg = strictDouble(args, "perspectiveRollDeg").toFloat().coerceIn(-90f, 90f))
                changed = true
            }
            if (args.has("perspectiveFovDeg") && !args.isNull("perspectiveFovDeg")) {
                g = g.copy(perspectiveFovDeg = strictDouble(args, "perspectiveFovDeg").toFloat().coerceIn(20f, 110f))
                changed = true
            }
            if (args.has("perspectiveShowGround") && !args.isNull("perspectiveShowGround")) {
                g = g.copy(perspectiveShowGround = strictBoolean(args, "perspectiveShowGround"))
                changed = true
            }
            if (args.has("perspectiveShowCube") && !args.isNull("perspectiveShowCube")) {
                g = g.copy(perspectiveShowCube = strictBoolean(args, "perspectiveShowCube"))
                changed = true
            }
            if (args.has("perspectiveGridDensity") && !args.isNull("perspectiveGridDensity")) {
                g = g.copy(perspectiveGridDensity = strictInt(args, "perspectiveGridDensity").coerceIn(4, 24))
                changed = true
            }
            if (args.has("perspectiveFisheye") && !args.isNull("perspectiveFisheye")) {
                g = g.copy(perspectiveFisheye = strictBoolean(args, "perspectiveFisheye"))
                changed = true
            }
            if (args.has("fisheyeCenterX") && !args.isNull("fisheyeCenterX")) {
                g = g.copy(fisheyeCenterX = strictDouble(args, "fisheyeCenterX").toFloat().coerceIn(0.05f, 0.95f))
                changed = true
            }
            if (args.has("fisheyeCenterY") && !args.isNull("fisheyeCenterY")) {
                g = g.copy(fisheyeCenterY = strictDouble(args, "fisheyeCenterY").toFloat().coerceIn(0.05f, 0.95f))
                changed = true
            }
            if (args.has("fisheyeRadius") && !args.isNull("fisheyeRadius")) {
                g = g.copy(fisheyeRadius = strictDouble(args, "fisheyeRadius").toFloat().coerceIn(0.05f, 0.95f))
                changed = true
            }
            if (!changed) {
                throw ToolArgException("no recognized guide fields provided")
            }

            if (nextVisible != vm.drawingGuideLinesVisible) {
                vm.drawingGuideLinesVisible = nextVisible
                if (vm.isAppContextReady()) {
                    vm.prefs.edit().putBoolean("drawing_guide_lines_visible", nextVisible).apply()
                }
            }
            vm.drawingGuide = g
            newMode = g.mode
            snapshot = buildGuideSnapshot(vm)
        } catch (e: ToolArgException) {
            parseErr = e.message ?: "invalid guide options"
        }
    }
    if (!ok) return ctx.vm.pluginSyncFailure("main thread timeout")
    parseErr?.let { return PluginHostBridge.error(it) }
    newMode?.let { notifyPluginGuideChanged(it) }
    return PluginHostBridge.ok(snapshot ?: JSONObject())
}

private fun applySectionOptions(vm: PaintViewModel, section: String, obj: JSONObject) {
    var updatedAny = false
    fun has(k: String): Boolean = obj.has(k) && !obj.isNull(k)
    when (section) {
        "stabilizer" -> {
            if (has("type")) {
                vm.updateStrokeSmoothingType(strictInt(obj, "type"))
                updatedAny = true
            }
            if (has("amount")) {
                vm.updateStrokeStabilizer(strictDouble(obj, "amount").toFloat())
                updatedAny = true
            }
            if (has("distanceLocked")) {
                vm.updateStrokeSmoothDistanceLocked(strictBoolean(obj, "distanceLocked"))
                updatedAny = true
            }
            if (has("distanceMin")) {
                vm.updateStrokeSmoothnessDistanceMin(strictDouble(obj, "distanceMin"))
                updatedAny = true
            }
            if (has("distanceMax")) {
                vm.updateStrokeSmoothnessDistanceMax(strictDouble(obj, "distanceMax"))
                updatedAny = true
            }
            if (has("smoothPressure")) {
                vm.updateStrokeSmoothPressure(strictBoolean(obj, "smoothPressure"))
                updatedAny = true
            }
            if (has("scalableDistance")) {
                vm.updateStrokeScalableDistance(strictBoolean(obj, "scalableDistance"))
                updatedAny = true
            }
            if (has("tailAggressiveness")) {
                vm.updateStrokeTailAggressiveness(strictDouble(obj, "tailAggressiveness"))
                updatedAny = true
            }
            val current = vm.filterOptions
            val next = current.copy(
                mass = if (has("mass")) strictDouble(obj, "mass") else current.mass,
                drag = if (has("drag")) strictDouble(obj, "drag") else current.drag,
                samples = if (has("samples")) strictInt(obj, "samples") else current.samples,
                delay = if (has("delay")) strictDouble(obj, "delay") else current.delay,
                finishCurve = if (has("finishCurve")) strictBoolean(obj, "finishCurve") else current.finishCurve,
                stabilizeSensors = if (has("stabilizeSensors")) {
                    strictBoolean(obj, "stabilizeSensors")
                } else current.stabilizeSensors,
                weightedSpeed = if (has("weightedSpeed")) {
                    strictDouble(obj, "weightedSpeed")
                } else current.weightedSpeed,
            )
            if (next != current) vm.updateFilterOptions(next)
            if (has("mass") || has("drag") || has("samples") || has("delay") ||
                has("finishCurve") || has("stabilizeSensors") || has("weightedSpeed")
            ) updatedAny = true
        }
        "fill" -> {
            if (has("tolerance")) {
                vm.updateFillTolerance(strictInt(obj, "tolerance"))
                updatedAny = true
            }
            if (has("sampleLayers")) {
                vm.updateFillSampleLayers(strictInt(obj, "sampleLayers").coerceIn(0, 1))
                updatedAny = true
            }
            if (has("expand")) {
                vm.updateFillExpand(strictInt(obj, "expand"))
                updatedAny = true
            }
            if (has("feather")) {
                vm.updateFillFeather(strictInt(obj, "feather"))
                updatedAny = true
            }
            if (has("closeGap")) {
                vm.updateFillCloseGap(strictInt(obj, "closeGap"))
                updatedAny = true
            }
            if (has("opacity")) {
                vm.fillOpacity = strictDouble(obj, "opacity").coerceIn(0.0, 1.0)
                vm.saveToolOptions()
                updatedAny = true
            }
            if (has("compositeOp")) {
                val cop = strictString(obj, "compositeOp").lowercase()
                if (cop !in FILL_COMPOSITE_OPS) throw ToolArgException("unsupported fill compositeOp: $cop")
                vm.fillCompositeOp = cop
                vm.saveToolOptions()
                updatedAny = true
            }
        }
        "encloseFill" -> {
            if (has("tolerance")) {
                vm.updateEncloseFillTolerance(strictInt(obj, "tolerance"))
                updatedAny = true
            }
            if (has("sampleLayers")) {
                vm.updateEncloseFillSampleLayers(strictInt(obj, "sampleLayers"))
                updatedAny = true
            }
            if (has("expand")) {
                vm.updateEncloseFillExpand(strictInt(obj, "expand"))
                updatedAny = true
            }
            if (has("feather")) {
                vm.updateEncloseFillFeather(strictInt(obj, "feather"))
                updatedAny = true
            }
            if (has("closeGap")) {
                vm.updateEncloseFillCloseGap(strictInt(obj, "closeGap"))
                updatedAny = true
            }
            if (has("regionMode")) {
                val raw = obj.opt("regionMode")
                val mode = when (raw) {
                    is Number -> {
                        val id = raw.toInt()
                        EncloseFillRegionMode.entries.firstOrNull { it.id == id }
                            ?: throw ToolArgException("invalid regionMode id: $id")
                    }
                    is String -> {
                        val name = raw.trim().lowercase()
                        EncloseFillRegionMode.entries.firstOrNull { it.name.lowercase() == name }
                            ?: throw ToolArgException("unknown regionMode: $name")
                    }
                    else -> throw ToolArgException("regionMode must be string or int")
                }
                vm.updateEncloseFillRegionMode(mode)
                updatedAny = true
            }
            if (has("includeContour")) {
                vm.updateEncloseFillIncludeContour(strictBoolean(obj, "includeContour"))
                updatedAny = true
            }
            if (has("erase")) {
                vm.updateEncloseFillErase(strictBoolean(obj, "erase"))
                updatedAny = true
            }
            if (has("specificColor")) {
                val hex = strictString(obj, "specificColor")
                val argb = parseHexColor(hex)
                    ?: throw ToolArgException("specificColor must be #RRGGBB or #AARRGGBB")
                vm.updateEncloseFillSpecificColor(argb)
                updatedAny = true
            }
        }
        "selection" -> {
            if (has("mode")) {
                val m = strictInt(obj, "mode")
                if (m !in 0..3) throw ToolArgException("selection mode must be 0..3")
                vm.updateSelectionMode(m)
                updatedAny = true
            }
            if (has("lassoSubMode")) {
                val s = strictInt(obj, "lassoSubMode")
                if (s !in 0..2) throw ToolArgException("lassoSubMode must be 0..2")
                vm.updateLassoSubMode(s)
                updatedAny = true
            }
            if (has("tolerance")) {
                vm.updateSelectionTolerance(strictInt(obj, "tolerance"))
                updatedAny = true
            }
            if (has("sampleLayers")) {
                vm.updateSelectionSampleLayers(strictInt(obj, "sampleLayers").coerceIn(0, 1))
                updatedAny = true
            }
            if (has("feather")) {
                vm.updateSelectionFeather(strictInt(obj, "feather"))
                updatedAny = true
            }
            if (has("closeGap")) {
                vm.updateSelectionCloseGap(strictInt(obj, "closeGap"))
                updatedAny = true
            }
            if (has("expand")) {
                vm.updateSelectionExpand(strictInt(obj, "expand"))
                updatedAny = true
            }
            if (has("smooth")) {
                vm.updateSelectionSmooth(strictInt(obj, "smooth"))
                updatedAny = true
            }
        }
        "gradient" -> {
            if (has("type")) {
                val t = strictInt(obj, "type")
                if (t !in 0..2) throw ToolArgException("gradient type must be 0..2")
                vm.updateGradientType(t)
                updatedAny = true
            }
            if (has("repeat")) {
                val r = strictInt(obj, "repeat")
                if (r !in 0..2) throw ToolArgException("gradient repeat must be 0..2")
                vm.updateGradientRepeat(r)
                updatedAny = true
            }
            if (has("reverse")) {
                vm.updateGradientReverse(strictBoolean(obj, "reverse"))
                updatedAny = true
            }
        }
        "shapes" -> {
            if (has("strokeWidth")) {
                val w = strictDouble(obj, "strokeWidth").coerceIn(0.5, 200.0)
                vm.updateShapeStrokeWidth(w)
                updatedAny = true
            }
            if (has("fillMode")) {
                val fm = strictInt(obj, "fillMode")
                if (fm !in 0..2) throw ToolArgException("shapes fillMode must be 0..2")
                vm.updateShapeFillMode(fm)
                updatedAny = true
            }
            if (has("keepAspect")) {
                vm.updateShapeKeepAspect(strictBoolean(obj, "keepAspect"))
                updatedAny = true
            }
        }
        "liquify" -> {
            if (has("mode")) {
                vm.updateLiquifyMode(strictInt(obj, "mode"))
                updatedAny = true
            }
            if (has("brushSize")) {
                vm.updateLiquifyBrushSize(strictDouble(obj, "brushSize").toFloat().coerceIn(8f, 1000f))
                updatedAny = true
            }
            if (has("strength")) {
                vm.updateLiquifyStrength(strictDouble(obj, "strength").toFloat())
                updatedAny = true
            }
            if (has("hardness")) {
                vm.updateLiquifyHardness(strictDouble(obj, "hardness").toFloat())
                updatedAny = true
            }
        }
        "picker" -> {
            if (has("sampleLayers")) {
                vm.updatePickerSampleLayers(strictInt(obj, "sampleLayers").coerceIn(0, 1))
                updatedAny = true
            }
        }
        "measure" -> {
            if (has("strokeWidth")) {
                vm.measureStrokeWidth = strictDouble(obj, "strokeWidth").toFloat().coerceIn(0.5f, 20f)
                vm.saveToolOptions()
                updatedAny = true
            }
        }
    }
    if (!updatedAny) {
        throw ToolArgException("no recognized option keys for section: $section")
    }
}

private fun buildAllToolOptionsSnapshot(vm: PaintViewModel): JSONObject {
    val root = JSONObject()
    for (sec in TOOL_OPTION_SECTIONS) {
        root.put(sec, buildToolOptionsSectionSnapshot(vm, sec))
    }
    return root
}

private fun buildToolOptionsSectionSnapshot(vm: PaintViewModel, section: String): JSONObject = when (section) {
    "stabilizer" -> JSONObject()
        .put("type", vm.strokeSmoothingType)
        .put("amount", vm.strokeStabilizer.toDouble())
        .put("distanceMin", vm.strokeSmoothnessDistanceMin)
        .put("distanceMax", vm.strokeSmoothnessDistanceMax)
        .put("distanceLocked", vm.strokeSmoothDistanceLocked)
        .put("smoothPressure", vm.strokeSmoothPressure)
        .put("scalableDistance", vm.strokeScalableDistance)
        .put("tailAggressiveness", vm.strokeTailAggressiveness)
        .put("mass", vm.filterOptions.mass)
        .put("drag", vm.filterOptions.drag)
        .put("samples", vm.filterOptions.samples)
        .put("delay", vm.filterOptions.delay)
        .put("finishCurve", vm.filterOptions.finishCurve)
        .put("stabilizeSensors", vm.filterOptions.stabilizeSensors)
        .put("weightedSpeed", vm.filterOptions.weightedSpeed)
    "fill" -> JSONObject()
        .put("tolerance", vm.fillTolerance)
        .put("sampleLayers", vm.fillSampleLayers)
        .put("expand", vm.fillExpand)
        .put("feather", vm.fillFeather)
        .put("closeGap", vm.fillCloseGap)
        .put("opacity", vm.fillOpacity)
        .put("compositeOp", vm.fillCompositeOp)
    "encloseFill" -> JSONObject()
        .put("tolerance", vm.encloseFillTolerance)
        .put("sampleLayers", vm.encloseFillSampleLayers)
        .put("expand", vm.encloseFillExpand)
        .put("feather", vm.encloseFillFeather)
        .put("closeGap", vm.encloseFillCloseGap)
        .put("regionMode", vm.encloseFillRegionMode.name.lowercase())
        .put("includeContour", vm.encloseFillIncludeContour)
        .put("erase", vm.encloseFillErase)
        .put("specificColor", String.format(java.util.Locale.US, "#%08X", vm.encloseFillSpecificColor))
    "selection" -> JSONObject()
        .put("mode", vm.selectionMode)
        .put("lassoSubMode", vm.lassoSubMode)
        .put("tolerance", vm.selectionTolerance)
        .put("sampleLayers", vm.selectionSampleLayers)
        .put("feather", vm.selectionFeatherRadius)
        .put("closeGap", vm.selectionCloseGap)
        .put("expand", vm.selectionExpand)
        .put("smooth", vm.selectionSmoothRadius)
    "gradient" -> JSONObject()
        .put("type", vm.gradientType)
        .put("repeat", vm.gradientRepeat)
        .put("reverse", vm.gradientReverse)
    "shapes" -> JSONObject()
        .put("strokeWidth", vm.shapeStrokeWidth)
        .put("fillMode", vm.shapeFillMode)
        .put("keepAspect", vm.shapeKeepAspect)
    "liquify" -> JSONObject()
        .put("mode", vm.liquifyMode)
        .put("brushSize", vm.liquifyBrushSize.toDouble())
        .put("strength", vm.liquifyStrength.toDouble())
        .put("hardness", vm.liquifyHardness.toDouble())
    "picker" -> JSONObject()
        .put("sampleLayers", vm.pickerSampleLayers)
    "measure" -> JSONObject()
        .put("strokeWidth", vm.measureStrokeWidth.toDouble())
    else -> JSONObject()
}

private fun buildGuideSnapshot(vm: PaintViewModel): JSONObject {
    val g = vm.drawingGuide
    return JSONObject()
        .put("visible", vm.drawingGuideLinesVisible)
        .put("mode", g.mode.name.lowercase())
        .put("assistedDrawing", g.assistedDrawing)
        .put("opacity", g.opacity.toDouble())
        .put("colorHex", g.colorHex)
        .put("gridSize", g.gridSize.toDouble())
        .put("gridOffsetX", g.gridOffsetX.toDouble())
        .put("gridOffsetY", g.gridOffsetY.toDouble())
        .put("gridRotationDeg", g.gridRotationDeg.toDouble())
        .put("symmetryType", g.symmetryType.name.lowercase())
        .put("symmetryCenterX", g.symmetryCenterX.toDouble())
        .put("symmetryCenterY", g.symmetryCenterY.toDouble())
        .put("symmetryRotationDeg", g.symmetryRotationDeg.toDouble())
        .put("symmetryRayCount", g.symmetryRayCount)
        .put("symmetryRotational", g.symmetryRotational)
        .put("perspectiveRayCount", g.perspectiveRayCount)
        .put("perspective3d", g.perspective3d)
        .put("perspectiveYawDeg", g.perspectiveYawDeg.toDouble())
        .put("perspectivePitchDeg", g.perspectivePitchDeg.toDouble())
        .put("perspectiveRollDeg", g.perspectiveRollDeg.toDouble())
        .put("perspectiveFovDeg", g.perspectiveFovDeg.toDouble())
        .put("perspectiveShowGround", g.perspectiveShowGround)
        .put("perspectiveShowCube", g.perspectiveShowCube)
        .put("perspectiveGridDensity", g.perspectiveGridDensity)
        .put("perspectiveFisheye", g.perspectiveFisheye)
        .put("fisheyeCenterX", g.fisheyeCenterX.toDouble())
        .put("fisheyeCenterY", g.fisheyeCenterY.toDouble())
        .put("fisheyeRadius", g.fisheyeRadius.toDouble())
}

private fun strictInt(obj: JSONObject, key: String): Int {
    val raw = obj.opt(key)
    if (raw is Boolean || raw !is Number) throw ToolArgException("$key must be an integer")
    val d = raw.toDouble()
    if (!d.isFinite() || d % 1.0 != 0.0) throw ToolArgException("$key must be an integer")
    return d.toInt()
}

private fun strictDouble(obj: JSONObject, key: String): Double {
    val raw = obj.opt(key)
    if (raw is Boolean || raw !is Number) throw ToolArgException("$key must be a number")
    val d = raw.toDouble()
    if (!d.isFinite()) throw ToolArgException("$key must be finite")
    return d
}

private fun strictBoolean(obj: JSONObject, key: String): Boolean {
    return obj.opt(key) as? Boolean ?: throw ToolArgException("$key must be a boolean")
}

private fun strictString(obj: JSONObject, key: String): String {
    val s = obj.opt(key) as? String ?: throw ToolArgException("$key must be a string")
    return s.trim().also { if (it.isEmpty()) throw ToolArgException("$key must not be blank") }
}
