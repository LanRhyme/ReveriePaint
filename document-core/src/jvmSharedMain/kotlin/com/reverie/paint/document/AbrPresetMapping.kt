// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

internal fun AbrDescriptorNode.brushes(): List<AbrDescriptorValue> = when (val brushes = items["Brsh"]) {
    is AbrDescriptorValue.ValueList -> brushes.list
    is AbrDescriptorValue.Descriptor -> listOf(brushes)
    else -> emptyList()
}

/** The two hosts share all Photoshop field names, unit conversions and dynamic controls. */
class AbrPresetMapping(
    private val modes: AbrBlendMapping = AbrBlendMapping(),
    private val strict: Boolean = false,
) {
    private companion object {
        const val SCATTER_MAX = 5.0
        const val MAX_SCATTER_COUNT = 16
    }

    private fun extractDouble(v: AbrDescriptorValue?): Double? {
        return when (v) {
            is AbrDescriptorValue.DoubleVal -> v.value
            is AbrDescriptorValue.UnitFloatVal -> v.value
            is AbrDescriptorValue.IntVal -> v.value.toDouble()
            is AbrDescriptorValue.LongVal -> v.value.toDouble()
            else -> if (strict && v != null) fail(ProjectIssue.DAMAGED) else null
        }
    }

    private fun extractString(v: AbrDescriptorValue?): String? {
        return when (v) {
            is AbrDescriptorValue.StringVal -> v.value
            is AbrDescriptorValue.EnumVal -> v.enumValue
            else -> if (strict && v != null) fail(ProjectIssue.DAMAGED) else null
        }
    }

    private fun extractBool(v: AbrDescriptorValue?): Boolean {
        return when (v) {
            is AbrDescriptorValue.BoolVal -> v.value
            is AbrDescriptorValue.IntVal -> v.value != 0
            else -> if (strict && v != null) fail(ProjectIssue.DAMAGED) else false
        }
    }

    private fun extractItems(v: AbrDescriptorValue?): Map<String, AbrDescriptorValue> {
        return when (v) {
            is AbrDescriptorValue.Descriptor -> v.items
            else -> if (strict && v != null) fail(ProjectIssue.DAMAGED) else emptyMap()
        }
    }

    fun extract(
        root: AbrDescriptorNode,
        tipIndices: Map<String, Int>,
        basePackName: String,
    ): List<AbrPresetInfo> {
        val presets = mutableListOf<AbrPresetInfo>()
        for ((idx, itemVal) in root.brushes().withIndex()) {
            if (strict) valid(itemVal is AbrDescriptorValue.Descriptor)
            val itemDesc = itemVal as? AbrDescriptorValue.Descriptor ?: continue
            val items = itemDesc.items

            val presetName = extractString(items["Nm  "])?.takeIf { it.isNotBlank() } ?: "$basePackName ${idx + 1}"

            val tipDesc = itemDesc.items["Brsh"] as? AbrDescriptorValue.Descriptor
            val tipItems = tipDesc?.items ?: emptyMap()
            val isSampled = tipDesc?.classId == "sampledBrush"
            if (strict) {
                val tool = items["toolOptions"]
                valid(tool == null || tool is AbrDescriptorValue.Descriptor)
                val toolId = (tool as? AbrDescriptorValue.Descriptor)?.classId.orEmpty()
                if (toolId != "" && toolId != "PbTl" && toolId != "toolOptions") continue
                valid(tipDesc != null)
                if (!isSampled && tipDesc?.classId != "computedBrush") continue
                valid(isSampled || "sampledData" !in tipItems)
            }

            val diameter = extractDouble(tipItems["Dmtr"]) ?: 30.0
            val spacingPercent = extractDouble(tipItems["Spcn"]) ?: 25.0
            val spacing = (spacingPercent / 100.0).coerceIn(0.01, 5.0)
            val angleDeg = extractDouble(tipItems["Angl"]) ?: 0.0
            val roundnessPercent = extractDouble(tipItems["Rndn"]) ?: 100.0
            val roundness = (roundnessPercent / 100.0).coerceIn(0.01, 1.0)
            val hardnessPercent = extractDouble(tipItems["Hrdn"]) ?: 100.0
            val hardness = (hardnessPercent / 100.0).coerceIn(0.0, 1.0)
            val flipX = extractBool(tipItems["flipX"])
            val flipY = extractBool(tipItems["flipY"])

            // 形状动态顶层 flipX/flipY 才是 Flip X/Y Jitter（与 Brsh.flipX/flipY 静态笔尖翻转不同）
            val useTipDynamicsForFlip = extractBool(items["useTipDynamics"])
            val flipXJitter = useTipDynamicsForFlip && extractBool(items["flipX"])
            val flipYJitter = useTipDynamicsForFlip && extractBool(items["flipY"])

            val tipUuid = if (isSampled) extractString(tipItems["sampledData"]) else null
            if (strict && isSampled && (tipUuid == null || tipUuid !in tipIndices)) {
                throw AbrPresetReader.TipException(AbrPresetReader.TipIssue.MISSING)
            }

            // Blend Mode：Photoshop 随预设保存的工具选项（toolOptions.brushPreset=true）里的 Md  才是真实位置；
            // 预设顶层的 mode / Md   只是旧布局兜底。映射表见 AbrBlendMapping（逐项对照 Krita ASL 序列化器）
            val toolOptionsForMode = extractItems(items["toolOptions"])
            val savedMode = if (extractBool(toolOptionsForMode["brushPreset"])) {
                extractString(toolOptionsForMode["Md  "])
            } else null
            val rawMode = savedMode ?: extractString(items["mode"]) ?: extractString(items["Md  "])
            val compOp = modes.brush(rawMode)

            // Airbrush
            // `Rpt `＝Photoshop 画笔面板的「喷枪/Build-up」开关（推测：实心喷枪 #22、炭笔类预设 Rpt=true 印证它是 Airbrush；未用 PS 逐项核对）
            val airbrush = extractBool(items["airbrush"]) || extractBool(items["buildUp"]) || extractBool(items["Rpt "])

            // Shape Dynamics
            val useTipDynamics = extractBool(items["useTipDynamics"])
            var pressureSize = false
            var tiltSize = false
            var sizeJitter = 0.0
            var minDiameterRatio = 0.0
            var followDirection = false
            var tiltAngle = false
            var angleControlRaw = 0
            var angleJitter = 0.0
            var roundnessJitter = 0.0
            var minRoundness = 0.0
            var pressureRoundness = false
            var tiltRoundness = false

            if (useTipDynamics) {
                val szVr = extractItems(items["szVr"])
                val szControl = extractDouble(szVr["bVTy"])?.toInt() ?: 0
                if (szControl == 2) pressureSize = true
                else if (szControl == 3) tiltSize = true

                sizeJitter = ((extractDouble(szVr["jitter"]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
                // 最小直径取值（真实描述符实证）：szVr['Mnm ']>0 时优先；Mnm 缺失或为 0（抖动子控制
                // 缺省值，并非"完整压感范围"）时吃顶层 minimumDiameter——#1 十九号（计算笔，顶层 70%）
                // 与 #48 肌理-粗糙（采样笔，顶层 72%）布局相同，顶层值就是 PS 形状动态面板的"最小直径"。
                // 旧规则"Mnm 恒优先"把 Mnm=0 误当完整压感范围，丢失了 70/72% 的真实压感下限
                val minD = extractDouble(szVr["Mnm "])?.takeIf { it > 0.0 } ?: extractDouble(items["minimumDiameter"])
                if (minD != null) {
                    minDiameterRatio = (minD / 100.0).coerceIn(0.0, 1.0)
                }

                val angVr = extractItems(items["angleDynamics"]).ifEmpty { extractItems(items["angVr"]) }
                val angControl = extractDouble(angVr["bVTy"])?.toInt() ?: 0
                angleControlRaw = angControl
                if (angControl in 6..8) followDirection = true
                else if (angControl == 3) tiltAngle = true

                angleJitter = ((extractDouble(angVr["jitter"]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)

                val rndVr = extractItems(items["roundnessDynamics"]).ifEmpty { extractItems(items["rndVr"]) }
                roundnessJitter = ((extractDouble(rndVr["jitter"]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
                val rndControl = extractDouble(rndVr["bVTy"])?.toInt() ?: 0
                if (rndControl == 2) pressureRoundness = true
                else if (rndControl == 3) tiltRoundness = true
                val minR = extractDouble(items["minimumRoundness"]) ?: extractDouble(rndVr["Mnm "])
                if (minR != null) {
                    minRoundness = (minR / 100.0).coerceIn(0.0, 1.0)
                }
            }

            // 最小圆度顶层键：Photoshop 新版把 minimumRoundness 写在 brushPreset 顶层
            // （与 useTipDynamics 块无关），旧格式才在 rndVr["Mnm "]（块内兜底，上文已读）。
            extractDouble(items["minimumRoundness"])?.let { topMinRoundness ->
                minRoundness = (topMinRoundness / 100.0).coerceIn(0.0, 1.0)
            }

            // Scattering
            val useScatter = extractBool(items["useScatter"])
            var scatterVal = 0.0
            // Photoshop bothAxes=false 只沿垂直笔画方向散布；没开散布时保持引擎默认双轴
            val scatterBothAxes = !useScatter || extractBool(items["bothAxes"])
            var scatterCount = 1
            var scatterPressure = false
            if (useScatter) {
                val scVr = extractItems(items["scatterDynamics"])
                scatterPressure = extractDouble(scVr["bVTy"])?.toInt() == 2
                val jf = extractDouble(scVr["jitter"]) ?: 0.0
                // PS 散布 0..1000%；Krita Scattering/Amount 范围 0..5（KisScatterOptionData.cpp），按 Krita 上限截断
                scatterVal = (jf / 100.0).coerceIn(0.0, SCATTER_MAX)
                scatterCount = (extractDouble(items["Cnt "]) ?: 1.0).toInt().coerceIn(1, MAX_SCATTER_COUNT)
            }

            // Transfer / Paint Dynamics
            val usePaintDynamics = extractBool(items["usePaintDynamics"]) ||
                extractBool(items["useTransfer"]) ||
                extractBool(items["useOtherDynamics"])
            var pressureOpacity = false
            var tiltOpacity = false
            var opacityJitter = 0.0
            var pressureFlow = false
            var tiltFlow = false
            var flowJitter = 0.0
            var opacityMin = 0.0
            var flowMin = 0.0

            if (usePaintDynamics) {
                val opVr = extractItems(items["opVr"]).ifEmpty { extractItems(items["opacityDynamics"]) }
                val opControl = extractDouble(opVr["bVTy"])?.toInt() ?: 0
                if (opControl == 2) pressureOpacity = true
                else if (opControl == 3) tiltOpacity = true
                opacityJitter = ((extractDouble(opVr["jitter"]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
                opacityMin = ((extractDouble(opVr["Mnm "]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)

                val prVr = extractItems(items["prVr"])
                    .ifEmpty { extractItems(items["flVr"]) }
                    .ifEmpty { extractItems(items["flowDynamics"]) }
                val flControl = extractDouble(prVr["bVTy"])?.toInt() ?: 0
                if (flControl == 2) pressureFlow = true
                else if (flControl == 3) tiltFlow = true
                flowJitter = ((extractDouble(prVr["jitter"]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
                flowMin = ((extractDouble(prVr["Mnm "]) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
            }

            // 工具选项：Include Tool Settings（brushPreset=true）时随预设保存的不透明度 / 流量 / 工具类型
            val toolOptionsDesc = items["toolOptions"] as? AbrDescriptorValue.Descriptor
            val toolClass = toolOptionsDesc?.classId ?: ""
            val toolOptions = toolOptionsDesc?.items ?: extractItems(items["toolOptions"])
            val useToolOptions = extractBool(toolOptions["brushPreset"])
            fun toolAmount(key: String) = if (useToolOptions) {
                ((extractDouble(toolOptions[key]) ?: 100.0) / 100.0).coerceIn(0.0, 1.0)
            } else 1.0
            val toolOpacity = toolAmount("Opct")
            val toolFlow = toolAmount("flow")
            val smudgeStrength = ((extractDouble(toolOptions["Prs"]) ?: 100.0) / 100.0).coerceIn(0.0, 1.0)
            val wetness = (extractDouble(toolOptions["wetness"]) ?: 0.0).coerceIn(0.0, 1.0)
            val mix = (extractDouble(toolOptions["mix"]) ?: 0.0).coerceIn(0.0, 1.0)
            val dryness = (extractDouble(toolOptions["dryness"]) ?: 0.0).coerceIn(0.0, 1.0)

            // Dual Brush
            // useDualBrush 开关在 Photoshop 新格式里写在嵌套 dualBrush 描述符内部，
            // 旧格式写在顶层；两处任一为 true 即启用，参数仍从嵌套描述符读取。
            val dualDesc = items["dualBrush"] as? AbrDescriptorValue.Descriptor
            val useDualBrush = extractBool(dualDesc?.items?.get("useDualBrush")) || extractBool(items["useDualBrush"])
            val dualBrushInfo = if (useDualBrush) {
                if (dualDesc != null) {
                    val dualTipDesc = dualDesc.items["Brsh"] as? AbrDescriptorValue.Descriptor
                    val dTipItems = dualTipDesc?.items ?: emptyMap()
                    val dTipUuid = extractString(dTipItems["sampledData"])
                    val dDiam = extractDouble(dTipItems["Dmtr"]) ?: 30.0
                    val dSpcn = ((extractDouble(dTipItems["Spcn"]) ?: 25.0) / 100.0).coerceIn(0.01, 5.0)
                    // 双重画笔散布在嵌套 scatterDynamics.jitter（useScatter 控制），混合模式键是 BlnM
                    val dScat = if (extractBool(dualDesc.items["useScatter"])) {
                        val scatter = extractItems(dualDesc.items["scatterDynamics"])
                        ((extractDouble(scatter["jitter"]) ?: 0.0) / 100.0).coerceIn(0.0, SCATTER_MAX)
                    } else 0.0
                    val dualScatterOn = extractBool(dualDesc.items["useScatter"])
                    val dModeRaw = extractString(dualDesc.items["BlnM"])
                        ?: extractString(dualDesc.items["Md  "]) ?: "Mltp"
                    val dMode = modes.dual(dModeRaw, AbrBlendMapping.Policy.PRECISION).id
                    AbrDualBrushInfo(
                        tipUuid = dTipUuid,
                        diameter = dDiam,
                        spacing = dSpcn,
                        scatter = dScat,
                        compositeOp = dMode,
                        rawMode = dModeRaw,
                        // 双重画笔面板的 `Flip`＝逐印章随机水平翻转（推测：只翻水平轴）；笔尖自带 flipX/flipY 仍按旧语义
                        flipX = extractBool(dTipItems["flipX"]) || extractBool(dualDesc.items["Flip"]),
                        flipY = extractBool(dTipItems["flipY"]),
                        scatterBothAxes = !dualScatterOn || extractBool(dualDesc.items["bothAxes"]),
                        count = (extractDouble(dualDesc.items["Cnt "]) ?: 1.0).toInt().coerceIn(1, MAX_SCATTER_COUNT),
                        angle = extractDouble(dTipItems["Angl"]) ?: 0.0,
                        roundness = ((extractDouble(dTipItems["Rndn"]) ?: 100.0) / 100.0).coerceIn(0.01, 1.0),
                    ).takeIf {
                        // An absent optional sample must never select an unrelated numbered tip or
                        // enable the automatic circle. Only an explicit computed brush needs no UUID.
                        if (dTipUuid == null) dualTipDesc?.classId == "computedBrush"
                        else !strict || dTipUuid.isNotBlank() && dTipUuid in tipIndices
                    }
                } else null
            } else null

            // Texture
            // Photoshop 新版把纹理键（useTexture/textureBlendMode/textureScale/textureDepth/
            // Txtr/InvT）直接写在 brushPreset 描述符顶层；旧格式才有嵌套 "texture" 子描述符。
            // 嵌套子描述符存在且自带 useTexture 时以其开关为准，否则读顶层开关；
            // 其余键在两种布局里统一从 texItems（嵌套优先、顶层兜底）读取。
            val nestedTexDesc = items["texture"] as? AbrDescriptorValue.Descriptor
            val texItems: Map<String, AbrDescriptorValue> = nestedTexDesc?.items ?: items
            val useTexture = if (nestedTexDesc != null && nestedTexDesc.items.containsKey("useTexture")) {
                extractBool(nestedTexDesc.items["useTexture"])
            } else {
                extractBool(items["useTexture"])
            }
            val textureInfo = if (useTexture) {
                val patDesc = texItems["Txtr"] as? AbrDescriptorValue.Descriptor
                val patName = extractString(patDesc?.items?.get("Nm  ")) ?: ""
                val patUuid = extractString(patDesc?.items?.get("Idnt")) ?: ""
                fun textureAmount(key: String, old: String, fallback: Double = 0.0) =
                    extractDouble(texItems[key]) ?: extractDouble(texItems[old]) ?: fallback
                val scale = (textureAmount("textureScale", "Scl ", 100.0) / 100.0).coerceIn(0.01, 10.0)
                val depth = (textureAmount("textureDepth", "Dpt ", 50.0) / 100.0).coerceIn(0.0, 1.0)
                val modeRaw = extractString(texItems["textureBlendMode"]) ?: extractString(texItems["Md  "]) ?: "Mltp"
                val mode = modes.texture(modeRaw, AbrBlendMapping.Policy.PRECISION).id
                val inv = extractBool(texItems["InvT"])
                val brightness = textureAmount("textureBrightness", "Brgh").toInt().coerceIn(-150, 150)
                val contrast = textureAmount("textureContrast", "Cntr").toInt().coerceIn(-50, 100)
                val depthDynamics = extractItems(texItems["textureDepthDynamics"])
                    .ifEmpty { extractItems(items["textureDepthDynamics"]) }
                val depthMin = extractDouble(texItems["minimumDepth"]) ?: extractDouble(items["minimumDepth"]) ?: 0.0
                AbrTextureInfo(
                    patternName = patName,
                    patternUuid = patUuid,
                    scale = scale,
                    depth = depth,
                    mode = mode,
                    rawMode = modeRaw,
                    invert = inv,
                    brightness = brightness,
                    contrast = contrast,
                    depthPressure = extractDouble(depthDynamics["bVTy"])?.toInt() == 2,
                    depthMin = (depthMin / 100.0).coerceIn(0.0, 1.0),
                )
            } else null

            // Color Dynamics
            val useColorDynamics = extractBool(items["useColorDynamics"])
            val colorDynamicsInfo = if (useColorDynamics) {
                // 真实 PS 预设把色彩动态直接写在预设顶层：H=色相抖动、Strt=饱和度抖动、Brgh=亮度抖动、
                // purity=纯度、clVr.jitter=前景/背景抖动；旧版夹具才有 colorDynamics/clVr 内的 hJtr/sJtr/bJtr，保留兜底。
                val clDesc = (items["colorDynamics"] ?: items["clVr"]) as? AbrDescriptorValue.Descriptor
                fun pct(top: String, legacy: String): Double =
                    (extractDouble(items[top]) ?: extractDouble(clDesc?.items?.get(legacy)) ?: 0.0)
                val hJ = (pct("H   ", "hJtr") / 100.0).coerceIn(0.0, 1.0)
                val sJ = (pct("Strt", "sJtr") / 100.0).coerceIn(0.0, 1.0)
                val bJ = (pct("Brgh", "bJtr") / 100.0).coerceIn(0.0, 1.0)
                val mix = ((extractDouble(clDesc?.items?.get("jitter")) ?: 0.0) / 100.0).coerceIn(0.0, 1.0)
                // 前景/背景抖动控制键：bVTy 在 clVr 描述符内（与 szVr/opVr 同款读取惯例），兼容顶层散写
                val fgBgControl = extractDouble(clDesc?.items?.get("bVTy"))?.toInt()
                    ?: (extractDouble(items["bVTy"])?.toInt() ?: 0)
                if (hJ > 0.0 || sJ > 0.0 || bJ > 0.0 || mix > 0.0 || fgBgControl != 0) {
                    AbrColorDynamicsInfo(
                        hueJitter = hJ, satJitter = sJ, valJitter = bJ, secondaryMix = mix, fgBgControl = fgBgControl,
                    )
                } else null
            } else null

            presets.add(
                AbrPresetInfo(
                    name = presetName,
                    tipUuid = tipUuid,
                    tipIndex = if (tipUuid != null) {
                        tipIndices[tipUuid] ?: (idx + 1)
                    } else idx + 1,
                    diameter = diameter.coerceIn(1.0, 2000.0),
                    spacing = spacing,
                    angle = angleDeg,
                    roundness = roundness,
                    hardness = hardness,
                    scatter = scatterVal,
                    scatterBothAxes = scatterBothAxes,
                    toolOpacity = toolOpacity,
                    toolFlow = toolFlow,
                    pressureRoundness = pressureRoundness,
                    tiltRoundness = tiltRoundness,
                    pressureSize = pressureSize,
                    pressureOpacity = pressureOpacity,
                    pressureFlow = pressureFlow,
                    tiltSize = tiltSize,
                    tiltOpacity = tiltOpacity,
                    tiltFlow = tiltFlow,
                    tiltAngle = tiltAngle,
                    angleControl = angleControlRaw,
                    sizeJitter = sizeJitter,
                    angleJitter = angleJitter,
                    roundnessJitter = roundnessJitter,
                    opacityJitter = opacityJitter,
                    flowJitter = flowJitter,
                    minDiameterRatio = minDiameterRatio,
                    minRoundness = minRoundness,
                    followDirection = followDirection,
                    flipX = flipX,
                    flipY = flipY,
                    flipXJitter = flipXJitter,
                    flipYJitter = flipYJitter,
                    scatterCount = scatterCount,
                    scatterPressure = scatterPressure,
                    opacityMin = opacityMin,
                    flowMin = flowMin,
                    isComputed = !isSampled,
                    dualBrush = dualBrushInfo,
                    texture = textureInfo,
                    colorDynamics = colorDynamicsInfo,
                    airbrush = airbrush,
                    compositeOp = compOp.id,
                    compositeApproximate = strict && !compOp.exact,
                    toolClass = toolClass,
                    smudgeStrength = smudgeStrength,
                    wetness = wetness,
                    mix = mix,
                    dryness = dryness,
                )
            )
        }

        return presets
    }
}
