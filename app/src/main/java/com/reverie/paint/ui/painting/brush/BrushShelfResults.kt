// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.isFavoriteBrush
import com.reverie.paint.core.loadBrushPresets
import com.reverie.paint.core.updateBrushPanelCategory
import top.reverienook.revo.ui.RevoCircularProgressIndicator
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

private fun BrushPresetInfo.matches(context: Context, query: String) = matchesBrushQuery(
    name, group, query, brushCategoryDisplayName(context, group), BrushPresetTranslations.translation(context, name),
)

@Composable
internal fun rememberBrushResults(vm: PaintViewModel, category: String, query: String): List<BrushPresetInfo> {
    val context = LocalContext.current
    val group = remember(category, vm.brushPresets, vm.favoriteBrushIds, vm.recentBrushIds) {
        when (category) {
            BrushGroupIds.ALL -> vm.brushPresets
            BrushGroupIds.FAVORITE -> vm.brushPresets.filter { vm.isFavoriteBrush(it.id) }
            BrushGroupIds.RECENT -> vm.recentBrushIds.mapNotNull { id -> vm.brushPresets.firstOrNull { it.id == id } }
            else -> vm.brushPresets.filter { it.group == category }
        }
    }
    return remember(group, query, LocalConfiguration.current) {
        if (query.isBlank()) group else group.filter { it.matches(context, query) }
    }
}

private enum class EmptyShelf { Loading, Elsewhere, NotFound, Reload, Favorites, Recent, Group }

@Composable
internal fun EmptyBrushShelf(vm: PaintViewModel, category: String, query: String, modifier: Modifier = Modifier) {
    val colors = RevoTheme.colors
    val context = LocalContext.current
    // 仅在当前分组确实没有匹配结果时，才搜索其他分组。
    val count = remember(query, vm.brushPresets, category, LocalConfiguration.current) {
        if (query.isBlank() || category == BrushGroupIds.ALL) 0
        else vm.brushPresets.count { it.matches(context, query) }
    }
    val empty = when {
        vm.isBrushPresetsLoading -> EmptyShelf.Loading
        count > 0 -> EmptyShelf.Elsewhere
        query.isNotBlank() -> EmptyShelf.NotFound
        vm.brushPresets.isEmpty() -> EmptyShelf.Reload
        category == BrushGroupIds.FAVORITE -> EmptyShelf.Favorites
        category == BrushGroupIds.RECENT -> EmptyShelf.Recent
        else -> EmptyShelf.Group
    }
    RevoSwap(empty, modifier.padding(16.dp), distance = 5.dp, contentAlignment = Alignment.Center) { page ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (page == EmptyShelf.Loading) {
                RevoCircularProgressIndicator(modifier = Modifier.size(28.dp))
            } else {
                val icon = when (page) {
                    EmptyShelf.Elsewhere, EmptyShelf.NotFound -> R.drawable.ic_search
                    EmptyShelf.Favorites -> R.drawable.ic_star
                    EmptyShelf.Recent -> R.drawable.ic_clock
                    else -> R.drawable.ic_brush
                }
                Icon(painterResource(icon), null, Modifier.size(36.dp), colors.subText.copy(alpha = .35f))
            }
            val title = when (page) {
                EmptyShelf.Loading -> R.string.brush_presets_loading
                EmptyShelf.Elsewhere -> R.string.brush_search_empty_current_group
                EmptyShelf.NotFound -> R.string.brush_search_empty_title
                EmptyShelf.Favorites -> R.string.brush_empty_fav_title
                EmptyShelf.Recent -> R.string.brush_empty_recent_title
                else -> R.string.brush_empty_category_title
            }
            Text(stringResource(title), color = colors.subText, fontSize = 13.sp, textAlign = TextAlign.Center)
            when (page) {
                EmptyShelf.Loading -> Unit
                EmptyShelf.Elsewhere -> RevoTextButton(
                    enabled = page == empty, onClick = { vm.updateBrushPanelCategory(BrushGroupIds.ALL) },
                ) { Text(stringResource(R.string.brush_search_in_all_count, count), fontSize = 12.sp) }
                EmptyShelf.Reload -> RevoTextButton(
                    enabled = page == empty, onClick = { vm.loadBrushPresets(force = true) },
                ) { Text(stringResource(R.string.brush_presets_reload), fontSize = 12.sp) }
                else -> {
                    val hint = when (page) {
                        EmptyShelf.NotFound -> R.string.brush_search_empty_desc
                        EmptyShelf.Favorites -> R.string.brush_empty_fav_desc
                        EmptyShelf.Recent -> R.string.brush_empty_recent_desc
                        else -> R.string.brush_empty_category_desc
                    }
                    Text(
                        stringResource(hint), color = colors.subText.copy(alpha = .7f),
                        fontSize = 11.sp, textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
