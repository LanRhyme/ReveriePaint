/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.installedPlugins
import com.reverie.paint.core.pluginTexts
import com.reverie.paint.core.resolveCustomToolIconFile
import com.reverie.paint.model.QuickActionCatalog
import com.reverie.paint.model.TopBarActions
import com.reverie.paint.ui.components.ReDialogSurface
import com.reverie.paint.ui.components.ReIconButton
import com.reverie.paint.ui.components.ReSectionTitle
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.painting.quickaction.AdvancedActionsBrowser
import com.reverie.paint.ui.painting.quickaction.AvailableActionChip
import com.reverie.paint.ui.theme.Theme

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TopBarActionEditor(
    vm: PaintViewModel,
    draft: SnapshotStateList<String>,
    modifier: Modifier = Modifier,
) {
    var browsing by remember { mutableStateOf(false) }
    val common = remember(vm.installedPlugins, vm.pluginTexts) { TopBarActions.commonIds() }
    // Render a stable snapshot, but let retained lazy rows always edit the live draft.
    val actionIds = draft.toList()
    val available = common.filterNot { it in actionIds }

    fun add(id: String) = TopBarActions.add(draft, id)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReTextButton(
                text = stringResource(R.string.floating_topbar_browse_actions),
                icon = R.drawable.ic_search,
                onClick = { browsing = true },
                fontSize = 12.sp,
                primary = true,
            )
            if (actionIds.isNotEmpty()) {
                ReTextButton(
                    text = stringResource(R.string.floating_topbar_shortcuts_clear_all),
                    onClick = { draft.clear() },
                    fontSize = 12.sp,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (actionIds.isNotEmpty()) {
                item { ReSectionTitle(stringResource(R.string.floating_topbar_shortcuts_added_title)) }
                itemsIndexed(actionIds, key = { _, id -> id }) { index, id ->
                    TopBarActionRow(vm, id, index, draft)
                }
            }
            if (available.isNotEmpty()) {
                item {
                    ReSectionTitle(stringResource(R.string.floating_topbar_shortcuts_add_title))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        available.forEach { id -> AvailableActionChip(id, onAdd = { add(id) }) }
                    }
                }
            }
        }
    }

    if (browsing) {
        ReDialogSurface(
            onDismissRequest = { browsing = false },
            modifier = Modifier.heightIn(max = 560.dp),
            maxWidth = 520.dp,
            containerColor = Theme.current.panel,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.floating_topbar_shortcuts_count, actionIds.size),
                    color = Theme.current.text,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                )
                ReTextButton(stringResource(R.string.common_done), onClick = { browsing = false })
            }
            AdvancedActionsBrowser(
                currentActionIds = actionIds + TopBarActions.fixedIds,
                onAddActionId = ::add,
                modifier = Modifier.fillMaxWidth().weight(1f),
                additionalActionIds = common,
            )
        }
    }
}

@Composable
private fun TopBarActionRow(
    vm: PaintViewModel,
    id: String,
    index: Int,
    draft: SnapshotStateList<String>,
) {
    val colors = Theme.current
    val title = topBarActionTitle(vm, id) ?: id

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.panelHi, RoundedCornerShape(Theme.corners.sm))
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TopBarActionGlyph(vm, id, title, colors.accent, 16.dp)
        Text(
            text = title,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            color = colors.text,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ReIconButton(
            R.drawable.ic_arrow_up,
            stringResource(R.string.canvas_edit_move_up, title),
            onTap = { TopBarActions.move(draft, id, -1) },
            enabled = index > 0,
            size = 28.dp,
            iconSize = 14.dp,
        )
        ReIconButton(
            R.drawable.ic_arrow_down,
            stringResource(R.string.canvas_edit_move_down, title),
            onTap = { TopBarActions.move(draft, id, 1) },
            enabled = index < draft.lastIndex,
            size = 28.dp,
            iconSize = 14.dp,
        )
        ReIconButton(
            R.drawable.ic_trash,
            stringResource(R.string.canvas_edit_remove, title),
            onTap = { draft.remove(id) },
            size = 28.dp,
            iconSize = 14.dp,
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
    // Text glyphs show only a couple of characters. Keep the full title for accessibility.
    Box(Modifier.clearAndSetSemantics { contentDescription = title }) {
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
