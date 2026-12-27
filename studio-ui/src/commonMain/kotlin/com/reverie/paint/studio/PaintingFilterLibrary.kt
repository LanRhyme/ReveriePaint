// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Navigation stays in the layers panel. A host only sees selections it can preview and commit. */
@Composable
fun PaintingFilterLibrary(
    onBack: () -> Unit,
    onSelectFilter: (Int, String) -> Unit,
    count: Int = 1,
    initialCategoryId: String? = null,
    available: Set<Int>? = null,
    onPlugins: (() -> Unit)? = null,
    inputGuard: @Composable () -> Unit = {},
) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    val categories = remember(available) { supportedFilterCategories(available) }
    var category by remember(initialCategoryId, categories) {
        mutableStateOf(categories.firstOrNull { it.id == initialCategoryId })
    }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    fun back() {
        when {
            searching -> {
                query = ""
                searching = false
            }
            category != null -> category = null
            else -> onBack()
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val action = Modifier.size(32.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
            if (searching) {
                var focused by remember { mutableStateOf(false) }
                if (focused) inputGuard()
                PaintingBrushSearch(
                    query, { query = it }, ::back, stringResource(Res.string.common_search),
                    stringResource(Res.string.settings_search_clear), stringResource(Res.string.common_cancel),
                    Modifier.onFocusChanged { focused = it.isFocused },
                )
            } else {
                Box(action.clickable(onClick = ::back), contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(Res.drawable.ic_chevron), stringResource(Res.string.common_back),
                        Modifier.size(18.dp), colors.icon,
                    )
                }
                val title = category?.let { stringResource(it.nameRes) } ?: if (count > 1) {
                    pluralStringResource(Res.plurals.filter_library_multi_layers, count, count)
                } else stringResource(Res.string.filter_library_title)
                Text(
                    title, Modifier.weight(1f), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                )
                Box(action.clickable { searching = true }, contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(Res.drawable.ic_search), stringResource(Res.string.common_search),
                        Modifier.size(16.dp), colors.icon,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        AnimatedContent(
            targetState = category, label = "FilterNav",
            transitionSpec = {
                if (motion == RevoMotion.Off) EnterTransition.None togetherWith ExitTransition.None
                else fadeIn(motion.enterSpring()) togetherWith fadeOut(motion.exitTween(100))
            },
        ) { selected ->
            val scroll = rememberScrollState()
            val keyword = query.trim()
            LaunchedEffect(keyword) { scroll.scrollTo(0) }
            Box(Modifier.heightIn(max = 480.dp)) {
                Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                    if (selected == null && keyword.isEmpty()) {
                        for (group in categories) {
                            val size = group.filters.size
                            FilterLibraryRow(
                                stringResource(group.nameRes),
                                pluralStringResource(Res.plurals.filter_count_format, size, size),
                                group.iconRes,
                            ) {
                                category = group
                                query = ""
                                searching = false
                            }
                        }
                        if (onPlugins != null) {
                            FilterLibraryRow(
                                stringResource(Res.string.plugin_filters_entry),
                                stringResource(Res.string.plugin_manager_entry_desc),
                                Res.drawable.ic_plugin, onPlugins,
                            )
                        }
                    } else {
                        var empty = true
                        for (group in categories) {
                            if (selected != null && selected != group) continue
                            val matchGroup = stringResource(group.nameRes).contains(keyword, ignoreCase = true)
                            for (filter in group.filters) {
                                val name = stringResource(filter.nameRes)
                                val desc = stringResource(filter.descRes)
                                if (matchGroup || name.contains(keyword, true) || desc.contains(keyword, true)) {
                                    empty = false
                                    FilterLibraryRow(name, desc) { onSelectFilter(filter.id, name) }
                                }
                            }
                        }
                        if (empty) {
                            Text(
                                stringResource(Res.string.filter_search_empty), Modifier.padding(14.dp),
                                color = colors.subText, fontSize = 13.sp,
                            )
                        }
                    }
                }
                RevoTopRightScrollIndicator(
                    scrollState = scroll, topPadding = 6.dp, endPadding = 4.dp,
                    minOverflowRatio = .75f, minOverflowDp = 180.dp,
                )
            }
        }
    }
}

@Composable
private fun FilterLibraryRow(name: String, desc: String, icon: DrawableResource? = null, onClick: () -> Unit) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Box(
                Modifier.size(30.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(colors.accent.copy(alpha = .12f)), contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), null, Modifier.size(16.dp), colors.accent)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(name, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(desc, color = colors.subText, fontSize = 11.sp)
        }
        Icon(painterResource(Res.drawable.ic_chevron), null, Modifier.size(14.dp), colors.subText.copy(alpha = .5f))
    }
}
