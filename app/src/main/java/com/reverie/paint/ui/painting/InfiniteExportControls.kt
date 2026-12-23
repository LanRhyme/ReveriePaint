// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.InfiniteExportArea
import com.reverie.paint.model.InfiniteTileWindow
import com.reverie.paint.ui.home.settingsInputGuard
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

internal data class ExportRectDraft(val x: String, val y: String, val width: String, val height: String) {
    fun area(): InfiniteExportArea? {
        val result = InfiniteExportArea(
            x.toIntOrNull() ?: return null, y.toIntOrNull() ?: return null,
            width.toIntOrNull() ?: return null, height.toIntOrNull() ?: return null,
        )
        return result.takeIf { it.valid }
    }
}

internal fun PaintViewModel.visibleExportRect(): ExportRectDraft {
    val area = canvasHost?.viewGeometrySnapshot()?.let { InfiniteExportArea.fromViewport(it) }
        ?: InfiniteExportArea(0, 0, coreW, coreH)
    return ExportRectDraft(area.x.toString(), area.y.toString(), area.width.toString(), area.height.toString())
}

@Composable
internal fun InfiniteExportControls(vm: PaintViewModel, value: ExportRectDraft, change: (ExportRectDraft) -> Unit) {
    val colors = RevoTheme.colors
    Text(stringResource(R.string.infinite_export_hint), color = colors.subText, fontSize = 12.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportNumber(vm, R.string.guide_grid_offset_x, value.x, Modifier.weight(1f), true) { change(value.copy(x = it)) }
        ExportNumber(vm, R.string.guide_grid_offset_y, value.y, Modifier.weight(1f), true) { change(value.copy(y = it)) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportNumber(vm, R.string.create_width, value.width, Modifier.weight(1f)) { change(value.copy(width = it)) }
        ExportNumber(vm, R.string.create_height, value.height, Modifier.weight(1f)) { change(value.copy(height = it)) }
    }
    RevoTextButton(onClick = { change(vm.visibleExportRect()) }) {
        Text(stringResource(R.string.infinite_export_view))
    }
    if (value.area() == null) {
        Text(infiniteExportLimitMessage(), color = colors.error, fontSize = 12.sp)
    }
}

@Composable
internal fun infiniteExportLimitMessage() = stringResource(
    R.string.infinite_export_limit, InfiniteTileWindow.LIMIT, InfiniteExportArea.MAX_EDGE, InfiniteExportArea.MAX_PIXELS,
)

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
        RevoTextInput(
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
