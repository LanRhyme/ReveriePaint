// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import top.reverienook.revo.ui.*

private data class BlendModeCategory(
    val titleRes: StringResource,
    val opIds: List<String>,
)

private val blendModeCategories = listOf(
    BlendModeCategory(
        Res.string.blend_category_basic,
        listOf("normal", "erase"),
    ),
    BlendModeCategory(
        Res.string.blend_category_darken,
        listOf("darken", "multiply", "burn", "linear_burn"),
    ),
    BlendModeCategory(
        Res.string.blend_category_lighten,
        listOf("lighten", "screen", "dodge", "linear_dodge", "add", "luminosity_sai", "glow"),
    ),
    BlendModeCategory(
        Res.string.blend_category_contrast,
        listOf("overlay", "soft_light", "hard_light", "vivid_light", "pin_light", "linear light"),
    ),
    BlendModeCategory(
        Res.string.blend_category_inversion,
        listOf("difference", "exclusion", "subtract", "divide"),
    ),
    BlendModeCategory(
        Res.string.blend_category_component,
        listOf("hue", "saturation", "color", "value"),
    ),
)

private val modeIcons = mapOf(
        "normal" to Res.drawable.ic_blend_normal,
        "multiply" to Res.drawable.ic_blend_multiply,
        "screen" to Res.drawable.ic_blend_screen,
        "overlay" to Res.drawable.ic_blend_hardlight,
        "darken" to Res.drawable.ic_blend_darken,
        "lighten" to Res.drawable.ic_blend_lighten,
        "dodge" to Res.drawable.ic_blend_dodge,
        "burn" to Res.drawable.ic_blend_burn,
        "linear_burn" to Res.drawable.ic_blend_darken,
        "linear_dodge" to Res.drawable.ic_blend_add,
        "difference" to Res.drawable.ic_blend_difference,
        "add" to Res.drawable.ic_blend_add,
        "subtract" to Res.drawable.ic_blend_subtract,
        "divide" to Res.drawable.ic_blend_divide,
        "hard_light" to Res.drawable.ic_blend_hardlight,
        "soft_light" to Res.drawable.ic_blend_softlight,
        "vivid_light" to Res.drawable.ic_blend_dodge,
        "pin_light" to Res.drawable.ic_blend_burn,
        "linear light" to Res.drawable.ic_blend_softlight,
        "exclusion" to Res.drawable.ic_blend_difference,
        "hue" to Res.drawable.ic_blend_hue,
        "saturation" to Res.drawable.ic_blend_saturation,
        "color" to Res.drawable.ic_blend_color,
        "value" to Res.drawable.ic_blend_value,
        "luminosity_sai" to Res.drawable.ic_blend_dodge,
        "glow" to Res.drawable.ic_blend_add,
    )
private fun iconFor(opId: String) = modeIcons[opId] ?: Res.drawable.ic_blend_normal

/** Use the native engine's supported IDs while keeping category order and icons identical. */
@Composable
fun PaintingBlendModes(
    title: String,
    back: String,
    current: String?,
    onBack: () -> Unit,
    categoryTitle: @Composable (StringResource) -> String,
    modeTitle: @Composable (String) -> String,
    applyMode: (String) -> Unit,
    supported: Set<String>? = null,
) {
    val colors = RevoTheme.colors
    val listState = rememberLazyListState()
    val listHeight = 320.dp
    val selected = if (current == "diff") "difference" else current
    val groups = remember(supported) {
        if (supported == null) blendModeCategories else blendModeCategories.map { group ->
            group.copy(opIds = group.opIds.filter { it in supported })
        }.filter { it.opIds.isNotEmpty() }
    }
    val haptic = LocalHapticFeedback.current

    // 打开时把当前模式滚动到可见区域
    LaunchedEffect(Unit) {
        var targetIndex = 0
        var found = false
        for ((catIdx, cat) in groups.withIndex()) {
            if (catIdx > 0) targetIndex++ // 分隔线
            targetIndex++ // 标题
            val idx = cat.opIds.indexOf(selected)
            if (idx != -1) {
                targetIndex += idx
                found = true
                break
            }
            targetIndex += cat.opIds.size
        }
        if (found && targetIndex > 2) {
            listState.scrollToItem(maxOf(0, targetIndex - 2))
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        PaintingLayerHeading(title, back, onBack)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(listHeight)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.md)),
            contentAlignment = Alignment.Center,
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = 6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                groups.forEachIndexed { catIdx, cat ->
                    if (catIdx > 0) {
                        item(key = "div_${catIdx}") {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                                    .height(0.8.dp)
                                    .background(colors.hairline)
                            )
                        }
                    }
                    item(key = "head_${catIdx}") {
                        Text(
                            text = categoryTitle(cat.titleRes),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.subText.copy(alpha = 0.65f),
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    items(cat.opIds, key = { it }) { opId ->
                        val name = modeTitle(opId)
                        val isSelected = opId == selected
                        val rowSource = remember { MutableInteractionSource() }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 1.5.dp)
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                                .background(if (isSelected) colors.accent.copy(alpha = 0.16f) else Color.Transparent)
                                .pressScale(rowSource, pressedScale = 0.98f)
                                .clickable(interactionSource = rowSource, indication = null) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    applyMode(opId)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    painterResource(iconFor(opId)),
                                    contentDescription = null,
                                    tint = if (isSelected) colors.accent else colors.icon,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    name,
                                    color = if (isSelected) colors.accent else colors.text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Spacer(Modifier.weight(1f))
                                if (isSelected) {
                                    Icon(
                                        painterResource(Res.drawable.ic_check),
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            RevoTopRightScrollIndicator(
                listState = listState,
                topPadding = 6.dp,
                endPadding = 2.dp,
                minOverflowRatio = 0.75f,
                minOverflowDp = 180.dp,
            )
        }
    }
}
