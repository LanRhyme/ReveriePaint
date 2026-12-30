// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

data class AbrDualBrushInfo(
    val tipUuid: String? = null,
    val diameter: Double = 30.0,
    val spacing: Double = 0.25,
    val scatter: Double = 0.0,
    val compositeOp: String = "multiply",
    val rawMode: String = "",
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    /** 双重画笔 `bothAxes`：false 只沿笔画法线散布（KisScatterOption AxisY）；缺省沿用引擎默认双轴 */
    val scatterBothAxes: Boolean = true,
    /** 双重画笔 `Cnt `（每步印章数）；Krita masking brush 每个主 dab 只盖一个遮罩，只记录不应用 */
    val count: Int = 1,
    /** 双重画笔笔尖角度（度，`dualBrush.Brsh.Angl`）；写进 masking brush_definition 的 angle（KisBrush d->angle，叠加到 dab 旋转上） */
    val angle: Double = 0.0,
    /** 双重画笔笔尖圆度（0..1，`Rndn`）；masking brush 无法表达（只记录并写日志） */
    val roundness: Double = 1.0,
)

data class AbrTextureInfo(
    val patternName: String = "",
    val patternUuid: String = "",
    val scale: Double = 1.0,
    val depth: Double = 0.5,
    val mode: String = "multiply",
    val rawMode: String = "",
    val invert: Boolean = false,
    /** PS 纹理亮度 -150..150（textureBrightness / Brgh） */
    val brightness: Int = 0,
    /** PS 纹理对比度 -50..100（textureContrast / Cntr） */
    val contrast: Int = 0,
    /** 纹理「深度抖动 → 控制」= 钢笔压力（textureDepthDynamics.bVTy==2）：深度随压力在 minimumDepth..depth 间变化 */
    val depthPressure: Boolean = false,
    /** PS 纹理「最小深度」minimumDepth（0..1，压感 0 时的深度占比） */
    val depthMin: Double = 0.0,
)

data class AbrColorDynamicsInfo(
    val hueJitter: Double = 0.0,
    val satJitter: Double = 0.0,
    val valJitter: Double = 0.0,
    val secondaryMix: Double = 0.0,
    /** clVr.bVTy（前景/背景抖动 → 控制）：0=关（逐印章随机前背景抖动，非常量混色），2=钢笔压力 */
    val fgBgControl: Int = 0,
)

data class AbrPresetInfo(
    val name: String,
    val tipUuid: String? = null,
    val tipIndex: Int = -1,
    val diameter: Double = 30.0,
    val spacing: Double = 0.25, // fraction 0.01 .. 5.0
    val angle: Double = 0.0, // degrees 0 .. 360
    val roundness: Double = 1.0, // fraction 0.01 .. 1.0
    val hardness: Double = 1.0,
    val scatter: Double = 0.0,
    /** useScatter 时取 `bothAxes`；没开散布保持引擎默认（双轴） */
    val scatterBothAxes: Boolean = true,
    /** `toolOptions{brushPreset=true}` 里的 Opct / flow（0..1）；缺省 1.0 */
    val toolOpacity: Double = 1.0,
    val toolFlow: Double = 1.0,
    val pressureRoundness: Boolean = false,
    val tiltRoundness: Boolean = false,
    val pressureSize: Boolean = false,
    val pressureOpacity: Boolean = false,
    val pressureFlow: Boolean = false,
    val tiltSize: Boolean = false,
    val tiltOpacity: Boolean = false,
    val tiltFlow: Boolean = false,
    val tiltAngle: Boolean = false,
    /** PS 角度控制原始值（1=渐隐 4=笔轮 5=笔身旋转 在 Krita/本应用无对应传感器，仅记录） */
    val angleControl: Int = 0,
    val sizeJitter: Double = 0.0,
    val angleJitter: Double = 0.0,
    val roundnessJitter: Double = 0.0,
    val opacityJitter: Double = 0.0,
    val flowJitter: Double = 0.0,
    val minDiameterRatio: Double = 0.0,
    val minRoundness: Double = 0.0,
    val followDirection: Boolean = false,
    val flipX: Boolean = false,
    val flipY: Boolean = false,
    /** 形状动态顶层 flipX/flipY（Flip X/Y Jitter，每个印章随机翻转），不是笔尖静态翻转（那是 Brsh.flipX/flipY） */
    val flipXJitter: Boolean = false,
    val flipYJitter: Boolean = false,
    /** scatterDynamics.bVTy==2：散布量受钢笔压力控制（压力小散得少） */
    val scatterPressure: Boolean = false,
    /** 散布面板 `Cnt `（每步印章数，useScatter 时有效），1..16 */
    val scatterCount: Int = 1,
    /** 传递面板不透明度/流量压感 `Mnm `（压感 0 时的最小值，0..1） */
    val opacityMin: Double = 0.0,
    val flowMin: Double = 0.0,
    val isComputed: Boolean = false,
    val dualBrush: AbrDualBrushInfo? = null,
    val texture: AbrTextureInfo? = null,
    val colorDynamics: AbrColorDynamicsInfo? = null,
    val airbrush: Boolean = false,
    val compositeOp: String = "normal",
    /** PS 原生工具类（toolOptions.classId）："SmTl"（涂抹）、"MixB"（混合器）、"PbTl"（画笔）；缺省空字符串 */
    val toolClass: String = "",
    /** PS 涂抹强度（toolOptions.Prs，0..100 折算为 0.0..1.0）；缺省 1.0 */
    val smudgeStrength: Double = 1.0,
    /** PS 混合器画笔参数（0.0..1.0） */
    val wetness: Double = 0.0,
    val mix: Double = 0.0,
    val dryness: Double = 0.0,
    /** Strict import can surface a substituted or unrecognized Photoshop brush blend mode. */
    val compositeApproximate: Boolean = false,
)

/** Keep numbered Photoshop tips identifiable across packs without renaming descriptive brushes. */
fun abrPresetName(rawName: String, packBaseName: String, index: Int): String {
    val trimmed = rawName.trim()
    if (trimmed.isBlank()) return "$packBaseName ${index + 1}"
    if (trimmed.any { it.isLetter() }) return trimmed
    // Unnamed samples may already carry the pack and the original index, even after filtering.
    val number = trimmed.removePrefix("$packBaseName ")
    if (number != trimmed && number.isNotEmpty() && number.all { it.isDigit() }) return trimmed
    return "${packBaseName}_$trimmed"
}
