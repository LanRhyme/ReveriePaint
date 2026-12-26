// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import com.reverie.paint.ui.components.NumberInputSpec
import com.reverie.paint.ui.components.PaintNumberField
import com.reverie.paint.ui.components.paintNumberPad
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.requestInfiniteContentArea
import com.reverie.paint.model.ExportRectDraft
import com.reverie.paint.model.InfiniteExportArea
import com.reverie.paint.model.InfiniteTileWindow
import com.reverie.paint.ui.home.settingsInputGuard
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

internal enum class InfiniteExportRange(val label: Int) {
    CONTENT(R.string.infinite_export_content),
    VIEW(R.string.infinite_export_view),
    CUSTOM(R.string.infinite_export_custom),
}

/** 保存本次导出的手动输入，切换范围或临时隐藏设置面板不会覆盖它。 */
internal class InfiniteExportSettings {
    var range by mutableStateOf(InfiniteExportRange.CONTENT)
    var draft by mutableStateOf<ExportRectDraft?>(null)
    var content by mutableStateOf<InfiniteExportArea?>(null)
    var pending by mutableStateOf(true)
    var viewport by mutableStateOf<InfiniteExportArea?>(null)

    val area: InfiniteExportArea?
        get() = when (range) {
            InfiniteExportRange.CONTENT -> content
            InfiniteExportRange.VIEW -> viewport
            InfiniteExportRange.CUSTOM -> draft?.area()
        }

    @Composable
    fun errorText() = when (range) {
        InfiniteExportRange.CONTENT -> stringResource(
            if (pending) R.string.common_loading else R.string.infinite_export_empty,
        )
        InfiniteExportRange.VIEW -> stringResource(R.string.infinite_export_no_view)
        InfiniteExportRange.CUSTOM -> stringResource(R.string.infinite_export_limit, InfiniteTileWindow.LIMIT)
    }
}

private fun PaintViewModel.visibleExportArea() =
    canvasHost?.viewGeometrySnapshot()?.let { InfiniteExportArea.fromViewport(it) }

@Composable
internal fun rememberInfiniteExportSettings(vm: PaintViewModel, enabled: Boolean): InfiniteExportSettings {
    val settings = remember(vm.documentTasks) { InfiniteExportSettings() }
    if (enabled && settings.range == InfiniteExportRange.CONTENT) {
        DisposableEffect(settings, vm.layerRevision) {
            var active = true
            settings.pending = true
            settings.content = null
            vm.requestInfiniteContentArea { area ->
                if (active) {
                    settings.content = area
                    settings.pending = false
                }
            }
            onDispose { active = false }
        }
    }
    if (enabled && settings.range == InfiniteExportRange.VIEW) {
        val config = LocalConfiguration.current
        DisposableEffect(settings, config.screenWidthDp, config.screenHeightDp, vm.displayRevision) {
            settings.viewport = vm.visibleExportArea()
            onDispose {}
        }
    }
    return settings
}

@Composable
internal fun InfiniteExportControls(
    vm: PaintViewModel,
    settings: InfiniteExportSettings,
    onPick: (InfiniteExportSettings) -> Unit,
) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    val focus = LocalFocusManager.current
    val labelHeight = with(LocalDensity.current) { 16.sp.toDp() }
    RevoSegmentedBar(
        count = InfiniteExportRange.entries.size,
        selectedIndex = settings.range.ordinal,
        onSelect = { index ->
            focus.clearFocus()
            settings.range = InfiniteExportRange.entries[index]
            if (settings.range == InfiniteExportRange.CUSTOM && settings.draft == null) {
                val visible = vm.visibleExportArea() ?: InfiniteExportArea(0, 0, vm.coreW, vm.coreH)
                settings.draft = ExportRectDraft(visible)
            }
        },
        modifier = Modifier.fillMaxWidth().height(labelHeight + 18.dp),
        trackColor = colors.panel,
        pillColor = colors.accent.copy(alpha = 0.18f),
        trackCornerRadius = corners.md,
        pillCornerRadius = corners.sm,
        trackPadding = 3.dp,
    ) { index, active ->
        Text(
            text = stringResource(InfiniteExportRange.entries[index].label),
            color = if (active) colors.accent else colors.text,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
    val draft = settings.draft
    if (settings.range == InfiniteExportRange.CUSTOM && draft != null) {
        RevoTextButton(
            onClick = {
                focus.clearFocus()
                onPick(settings)
            },
            modifier = Modifier.fillMaxWidth(),
            primary = true,
        ) {
            Text(stringResource(R.string.infinite_export_pick))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExportNumber(vm, R.string.guide_grid_offset_x, draft.x, Modifier.weight(1f), true) {
                settings.draft = draft.copy(x = it)
            }
            ExportNumber(vm, R.string.guide_grid_offset_y, draft.y, Modifier.weight(1f), true) {
                settings.draft = draft.copy(y = it)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExportNumber(vm, R.string.create_width, draft.width, Modifier.weight(1f)) {
                settings.draft = draft.copy(width = it)
            }
            ExportNumber(vm, R.string.create_height, draft.height, Modifier.weight(1f)) {
                settings.draft = draft.copy(height = it)
            }
        }
    }
    val area = settings.area
    if (area == null) {
        val warning = settings.range == InfiniteExportRange.CUSTOM
        Text(settings.errorText(), color = if (warning) colors.error else colors.subText, fontSize = 12.sp)
    } else {
        if (settings.range != InfiniteExportRange.CUSTOM) {
            Text(
                stringResource(R.string.infinite_export_bounds, area.x, area.y, area.width, area.height),
                color = colors.subText,
                fontSize = 12.sp,
            )
        }
        if (area.scaled) {
            Text(
                stringResource(
                    R.string.infinite_export_scaled, InfiniteExportArea.MAX_EDGE, InfiniteExportArea.MAX_PIXELS,
                ),
                color = colors.subText,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun ExportNumber(
    vm: PaintViewModel,
    label: Int,
    value: String,
    modifier: Modifier,
    signed: Boolean = false,
    change: (String) -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(label), color = RevoTheme.colors.subText, fontSize = 11.sp)
        if (paintNumberPad != null) {
            val limit = InfiniteTileWindow.LIMIT.toDouble()
            val range = if (signed) -limit..(limit - 1) else 1.0..(2 * limit)
            PaintNumberField(
                NumberInputSpec(value, range, unit = "px"),
                Modifier.fillMaxWidth().height(42.dp),
                filled = true,
            ) { change(it.toInt().toString()) }
        } else RevoTextInput(
            value = value,
            onValueChange = {
                val digits = if (signed) it.removePrefix("-") else it
                if (it.length <= 7 && digits.all { c -> c in '0'..'9' }) change(it)
            },
            placeholder = "",
            keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Text else KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().settingsInputGuard(vm),
        )
    }
}
