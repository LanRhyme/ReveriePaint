// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.resolveCustomToolIconFile
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.TopBarActions
import com.reverie.paint.studio.PaintingTopBarActionEditor
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.painting.quickaction.AdvancedActionsBrowser
import com.reverie.paint.ui.painting.quickaction.AvailableActionChip

@Composable
internal fun TopBarActionEditor(
    vm: PaintViewModel,
    draft: SnapshotStateList<String>,
    modifier: Modifier = Modifier,
) {
    val common = remember(vm.installedPlugins, vm.pluginTexts) { TopBarActions.commonIds() }
    fun add(id: String) = TopBarActions.add(draft, id)
    PaintingTopBarActionEditor(
        draft, common, modifier,
        title = { topBarActionTitle(vm, it) ?: it },
        glyph = { id, title, tint, size -> TopBarActionGlyph(vm, id, title, tint, size) },
        chip = { id -> AvailableActionChip(id, onAdd = { add(id) }) },
    ) { actionIds, size ->
        AdvancedActionsBrowser(
            currentActionIds = actionIds + TopBarActions.fixedIds,
            onAddActionId = ::add,
            modifier = size,
            additionalActionIds = common,
        )
    }
}

@Composable
internal fun topBarActionTitle(vm: PaintViewModel, id: String): String? {
    QuickActionCatalog.resolveTitleRes(id)?.let { return stringResource(it) }
    // Plugin titles are registered after preferences load, and can change with the locale.
    return remember(id, vm.installedPlugins, vm.pluginTexts) {
        QuickActionCatalog.dynamicAction(id)?.title ?: QuickActionCatalog.resolveShortcut(id)?.dynamicLabel
    }
}

@Composable
internal fun TopBarActionGlyph(vm: PaintViewModel, id: String, title: String, tint: Color, size: Dp) {
    // 按钮或相邻文字已提供完整标题，避免重复朗读自定义图标。
    Box(Modifier.clearAndSetSemantics {}) {
        CustomIconGlyph(
            defaultIconRes = QuickActionCatalog.resolveDefaultIconRes(id),
            fallbackLabel = title,
            customIcon = vm.customToolIcons[QuickActionCatalog.customIconKey(id)],
            tint = tint,
            size = size,
            contentDescription = title,
            resolveFile = { vm.resolveCustomToolIconFile(it) },
        )
    }
}
