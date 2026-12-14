/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginWidgetExtendedNodes.kt - 插件受限控件树扩展节点模型 (12 种进阶与绘图组件, 无 Android 依赖)
 */
package com.reverie.paint.model.plugin

/** 步进微调器 (- / 数值+单位 / +): min < max, step > 0, value ∈ [min, max] */
data class PluginWidgetStepper(
    val id: String,
    val label: String,
    val value: Double,
    val min: Double,
    val max: Double,
    val step: Double = 1.0,
    val unit: String? = null,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.STEPPER
}

/** 双端区间滑杆: min < max, step > 0, min <= low <= high <= max */
data class PluginWidgetRangeSlider(
    val id: String,
    val label: String,
    val low: Double,
    val high: Double,
    val min: Double,
    val max: Double,
    val step: Double = 0.01,
    val unit: String? = null,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.RANGE_SLIDER
}

/** 流式选择标签组 (单选或多选): options 为非空字符串列表, selected 为去重下标 */
data class PluginWidgetChips(
    val id: String,
    val label: String?,
    val options: List<String>,
    val selected: List<Int>,
    val multi: Boolean = true,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.CHIPS
}

/** 原生下拉选择器 (适合较多选项): value 为 options 下标 */
data class PluginWidgetDropdown(
    val id: String,
    val label: String,
    val options: List<String>,
    val value: Int,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.DROPDOWN
}

/** 可折叠分组容器: id 可选 (省略时由宿主按本地状态切换展开, 给出时可回传脚本), items 必须非空 */
data class PluginWidgetCollapsible(
    val id: String?,
    val title: String,
    val expanded: Boolean = false,
    val items: List<PluginWidgetNode>,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.COLLAPSIBLE
}

/** 语义提示卡: tone ∈ info / success / warning / error */
data class PluginWidgetCallout(
    val title: String?,
    val text: String,
    val tone: String = "info",
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.CALLOUT
}

/** 指标数据卡: tone ∈ neutral / accent / success / warning / error */
data class PluginWidgetStat(
    val label: String,
    val value: String,
    val delta: String? = null,
    val tone: String = "neutral",
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.STAT
}

/** 紧凑键值对列表 (1..16 条) */
data class PluginWidgetKv(
    val items: List<Pair<String, String>>,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.KV
}

/** 多行文本输入 (焦点变更/确认按钮提交) */
data class PluginWidgetTextarea(
    val id: String,
    val label: String,
    val value: String,
    val placeholder: String = "",
    val lines: Int = 3,
    val maxLength: Int = 500,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.TEXTAREA
}

/** 图标按钮: icon 支持内置图标名 (`brush`, `sliders`...) 或 `pkg:<安全包内路径>`; style ∈ default/primary/danger */
data class PluginWidgetIconButton(
    val id: String,
    val icon: String,
    val label: String? = null,
    val style: String = "default",
    val active: Boolean = false,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.ICON_BUTTON
}

/** 交互式样条曲线控制点编辑器: 2..12 个点, 坐标 ∈ [0, 1] 且 x 严格递增 */
data class PluginWidgetCurve(
    val id: String,
    val label: String?,
    val points: List<Pair<Double, Double>>,
    val height: Int = 120,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.CURVE
}

/** 圆形角度旋钮 (0..360°): step ∈ (0, 90] */
data class PluginWidgetAngle(
    val id: String,
    val label: String,
    val value: Double,
    val step: Double = 1.0,
) : PluginWidgetNode {
    override val type get() = PluginWidgetType.ANGLE
}
