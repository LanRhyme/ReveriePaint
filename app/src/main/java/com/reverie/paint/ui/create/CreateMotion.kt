// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.create

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.ui.components.transition.PanelContent
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

internal enum class CreateSection(val title: Int) {
    System(R.string.create_tab_system_presets),
    Saved(R.string.create_tab_my_presets),
    Custom(R.string.create_custom_badge),
    Templates(R.string.create_mode_templates),
}

internal enum class CreatePane {
    Presets, Inspector, Templates;

    // 自定义尺寸也可以保存为新预设。普通返回没有匹配项时，让预览随编辑器退出。
    fun linksPaper(wide: Boolean, hasSelectedPaper: Boolean): Boolean = !wide && when (this) {
        Presets -> hasSelectedPaper
        Inspector -> true
        Templates -> false
    }
}

// 另存时新卡片的 ID 此刻才生成，跨容器移动的一直是编辑器里这一张纸。
private object PreviewPaper

/** 同尺寸的自存预设可能不止一个。只让最后点过的那张纸交接，尺寸改变后重新核对。 */
internal fun List<CanvasPresetItem>.paperForPreview(
    preferredId: String?,
    width: Int,
    height: Int,
    ppi: Int,
    infinite: Boolean,
): CanvasPresetItem? {
    var first: CanvasPresetItem? = null
    for (item in this) {
        if (!item.matches(width, height, ppi, infinite)) continue
        if (item.id == preferredId) return item
        if (first == null) first = item
    }
    return first
}

/** 退出的列表仅供显示，不能再次触发创建、删除或导入。 */
private fun Modifier.pageInput(active: Boolean): Modifier = if (active) this else {
    clearAndSetSemantics {}.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

@Composable
private fun Modifier.paperAt(
    flights: RevoFlightScope,
    enabled: Boolean,
    slot: CreatePane,
    target: CreatePane,
): Modifier {
    if (!enabled) return this
    if (slot != target) return drawWithContent { }
    return with(flights) {
        this@paperAt.flightItem(PreviewPaper, slot, durationMillis = 325, arcHeight = 9.dp)
    }
}

/** 宽屏切换预设集只移动左列，右列的焦点、输入和滚动位置保持在同一份编辑器中。 */
@Composable
internal fun CreatePages(
    current: CreateSection,
    presetSection: CreateSection,
    wide: Boolean,
    hasSelectedPaper: Boolean,
    modifier: Modifier,
    templates: @Composable () -> Unit,
    presets: @Composable (CreateSection, Modifier) -> Unit,
    inspector: @Composable ColumnScope.(Modifier) -> Unit,
    compactActions: @Composable ColumnScope.() -> Unit,
) = key(wide) {
    val target = when (current) {
        CreateSection.Templates -> CreatePane.Templates
        CreateSection.Custom -> CreatePane.Inspector
        else -> CreatePane.Presets
    }
    val transfer = RevoTheme.motion != RevoMotion.Off && target.linksPaper(wide, hasSelectedPaper)
    RevoFlightHost(modifier) {
        val flights = this
        PanelContent(target, "createPage", Modifier.fillMaxSize(), depth = { it.ordinal }, resize = false) { page ->
            Column(
                Modifier.fillMaxSize().pageInput(page == target),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (page == CreatePane.Templates) {
                    templates()
                    return@Column
                }
                val editing = wide || page == CreatePane.Inspector
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (page == CreatePane.Presets) {
                        PanelContent(
                            targetState = presetSection,
                            label = "createPresets",
                            modifier = Modifier.weight(.92f),
                            depth = { it.ordinal },
                            resize = false,
                        ) { tab ->
                            Box(Modifier.fillMaxSize().pageInput(tab == presetSection)) {
                                // 两个列表共用一个位置，只有当前列表接收纸张。
                                val link = transfer && tab == presetSection
                                presets(tab, Modifier.paperAt(flights, link, CreatePane.Presets, target))
                            }
                        }
                    }
                    if (editing) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            inspector(Modifier.paperAt(flights, transfer, CreatePane.Inspector, target))
                        }
                    }
                }
                if (!editing) compactActions()
            }
        }
    }
}
