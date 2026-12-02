/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.animationRequestDeleteTrack
import com.reverie.paint.core.animationAddBlankKeyframeAt
import com.reverie.paint.core.animationClearKeyframe
import com.reverie.paint.core.animationClearLayerMarker
import com.reverie.paint.core.animationCopyCurrentFrameTo
import com.reverie.paint.core.animationFramesToLayers
import com.reverie.paint.core.animationGenerateInbetween
import com.reverie.paint.core.animationPropagateColorFrom
import com.reverie.paint.core.animationRemoveKeyframe
import com.reverie.paint.core.animationRippleDeleteKeyframe
import com.reverie.paint.core.animationSeek
import com.reverie.paint.core.animationSetKeyframeTag
import com.reverie.paint.core.animationSetLayerMarker
import com.reverie.paint.core.clearLayer
import com.reverie.paint.core.copyLayer
import com.reverie.paint.core.frameThumbKey
import com.reverie.paint.core.playbackEndFrame
import com.reverie.paint.core.playbackStartFrame
import com.reverie.paint.core.setCurrentLayer
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.roundToInt
import com.reverie.paint.core.showActionToast

/** 长按菜单命中态: 命中的图层索引 + 块起始帧 (空白格则该格帧号) + 弹出锚点 (Canvas 局部 px) */
internal class FrameMenuState(
    val layer: Int,
    val time: Int,
    val anchorX: Float,
    val anchorY: Float,
    // true = 长按命中已有帧块 (全量菜单+可拖拽); false = 长按空白格 (仅新建帧/粘贴)
    val onBlock: Boolean,
)

/** 轨道头长按菜单态: 图层索引 + 图层名称 + 锚点坐标 */
internal class TrackMenuState(
    val layerIndex: Int,
    val layerName: String,
    val anchorX: Float,
    val anchorY: Float,
)

/** 帧剪贴板 (Kotlin 层记录) */
internal var frameClipboard: Pair<Int, Int>? = null

/** 长按上下文菜单里的单行 (支持按下动效与徽标) */
@Composable
internal fun FrameMenuItem(
    text: String,
    textColor: Color = Morandi.text,
    isDestructive: Boolean = false,
    badge: String? = null,
    onTap: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val bgAnim by animateColorAsState(
        targetValue = if (isPressed) {
            if (isDestructive) Color(0xFFE55D42).copy(alpha = 0.16f)
            else Morandi.accent.copy(alpha = 0.16f)
        } else Color.Transparent,
        animationSpec = spring(stiffness = 600f),
        label = "menuItemBg",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bgAnim)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (isDestructive) Color(0xFFE55D42) else textColor,
            fontSize = 12.5.sp,
            fontWeight = if (isDestructive || badge != null) FontWeight.SemiBold else FontWeight.Medium,
        )
        if (badge != null) {
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Morandi.accent.copy(alpha = 0.20f))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
            ) {
                Text(
                    text = badge,
                    color = Morandi.accent,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** 关键帧长按上下文菜单 */
@Composable
internal fun FrameMenuPopup(
    menu: FrameMenuState,
    vm: PaintViewModel,
    canvasWpx: Float,
    trackAreaTopInWindow: Float = 0f,
    rowPx: Float,
    haptics: HapticFeedback,
    onDismiss: () -> Unit,
) {
    val menuShape = RoundedCornerShape(14.dp)
    val menuW = 176.dp

    val canPaste = frameClipboard?.let { (cl, ct) ->
        vm.anim.keyframeCache[cl].orEmpty().contains(ct)
    } == true

    fun nextFreeSlot(layer: Int, from: Int): Int {
        val times = vm.anim.keyframeCache[layer].orEmpty()
        var t = from
        var guard = 0
        while (times.contains(t) && guard < 512) {
            t++
            guard++
        }
        return t
    }

    val strInbetween = androidx.compose.ui.res.stringResource(R.string.timeline_inbetween)
    val strPropagate = androidx.compose.ui.res.stringResource(R.string.anim_autocolor_menu)
    val strNewFrame = androidx.compose.ui.res.stringResource(R.string.timeline_new_frame)
    val strNewFrameHere = androidx.compose.ui.res.stringResource(R.string.timeline_new_frame_here)
    val strDupPrevHere = androidx.compose.ui.res.stringResource(R.string.timeline_dup_prev_here)
    val strDupFrame = androidx.compose.ui.res.stringResource(R.string.timeline_duplicate_frame)
    val strCopy = androidx.compose.ui.res.stringResource(R.string.timeline_copy_frame)
    val strCut = androidx.compose.ui.res.stringResource(R.string.timeline_cut_frame)
    val strPaste = androidx.compose.ui.res.stringResource(R.string.timeline_paste_frame)
    val strClearFrame = androidx.compose.ui.res.stringResource(R.string.anim_clear_frame)
    val strDeleteFrame = androidx.compose.ui.res.stringResource(R.string.timeline_delete_frame)
    val strRippleDelete = androidx.compose.ui.res.stringResource(R.string.anim_ripple_delete_frame)

    val trackTimes = vm.anim.keyframeCache[menu.layer].orEmpty()
    val isSrtPrimaryTrack = menu.layer == vm.anim.storyboard.trackIndex

    val items: List<Pair<String, () -> Unit>> = buildList {
        if (menu.onBlock) {
            val curIdx = trackTimes.indexOf(menu.time)
            val hasNextKey = curIdx in trackTimes.indices && curIdx + 1 < trackTimes.size
            if (hasNextKey) {
                add(strInbetween to {
                    vm.animationGenerateInbetween(menu.layer, menu.time)
                })
            }
            if (curIdx > 0) {
                add(strPropagate to {
                    vm.animationPropagateColorFrom(trackTimes[curIdx - 1], menu.time, menu.layer)
                })
            }
            add(strNewFrame to {
                vm.animationAddBlankKeyframeAt(menu.layer, menu.time + 1)
            })
            add(strDupFrame to {
                val t2 = nextFreeSlot(menu.layer, menu.time + 1)
                vm.animationCopyCurrentFrameTo(
                    t2,
                    menu.layer,
                    share = true,
                    fromTime = menu.time,
                )
                vm.animationSeek(t2)
            })
            add(strCopy to {
                frameClipboard = menu.layer to menu.time
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            })
            add(strCut to {
                frameClipboard = menu.layer to menu.time
                vm.animationRemoveKeyframe(menu.layer, menu.time)
            })
            if (canPaste) {
                val clip = frameClipboard
                if (clip != null) {
                    val clipTime = clip.second
                    val target = nextFreeSlot(menu.layer, menu.time + 1)
                    add(strPaste to {
                        vm.animationCopyCurrentFrameTo(
                            target,
                            menu.layer,
                            share = false,
                            fromTime = clipTime,
                        )
                        vm.animationSeek(target)
                    })
                }
            }
            add(strClearFrame to {
                vm.animationClearKeyframe(menu.layer, menu.time)
            })
            add(strDeleteFrame to {
                vm.animationRemoveKeyframe(menu.layer, menu.time)
            })
            if (trackTimes.size > 1 && !isSrtPrimaryTrack) {
                add(strRippleDelete to {
                    vm.animationRippleDeleteKeyframe(menu.layer, menu.time)
                })
            }
        } else {
            // 真正无关键帧的空白格: 保证菜单永不为空
            add(strNewFrameHere to {
                vm.animationAddBlankKeyframeAt(menu.layer, menu.time, exactSlot = true)
                vm.animationSeek(menu.time)
            })
            val prevTime = trackTimes.lastOrNull { it < menu.time }
            if (prevTime != null) {
                add(strDupPrevHere to {
                    vm.animationCopyCurrentFrameTo(
                        menu.time,
                        menu.layer,
                        share = true,
                        fromTime = prevTime,
                    )
                    vm.animationSeek(menu.time)
                })
            }
            if (canPaste) {
                val clip = frameClipboard
                if (clip != null) {
                    val clipTime = clip.second
                    add(strPaste to {
                        vm.animationCopyCurrentFrameTo(
                            menu.time,
                            menu.layer,
                            share = false,
                            fromTime = clipTime,
                        )
                        vm.animationSeek(menu.time)
                    })
                }
            }
        }
    }

    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val screenHeightPx = with(density) { config.screenHeightDp.dp.toPx() }
    val menuWpx = with(density) { menuW.toPx() }
    val tagBarH = if (menu.onBlock) 36 else 0
    val menuHpx = with(density) { (items.size * 32 + 14 + tagBarH).dp.toPx() }
    val padPx = with(density) { 8.dp.toPx() }

    val x = (menu.anchorX - menuWpx / 2f)
        .coerceIn(padPx, (canvasWpx - menuWpx - padPx).coerceAtLeast(padPx))

    val idealY = menu.anchorY - menuHpx - padPx
    val idealScreenY = trackAreaTopInWindow + idealY
    val clampedScreenY = idealScreenY.coerceIn(padPx, (screenHeightPx - menuHpx - padPx).coerceAtLeast(padPx))
    val y = clampedScreenY - trackAreaTopInWindow

    val animProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        animProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        )
    }

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(x.roundToInt(), y.roundToInt()),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .graphicsLayer {
                    val p = animProgress.value
                    scaleX = 0.85f + 0.15f * p
                    scaleY = 0.85f + 0.15f * p
                    alpha = p
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .clip(menuShape)
                .background(Morandi.panelHi.copy(alpha = 0.96f))
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.05f),
                        ),
                    ),
                    shape = menuShape,
                )
                .width(menuW)
                .padding(horizontal = 2.dp, vertical = 5.dp),
        ) {
            if (menu.onBlock) {
                val curKey = frameThumbKey(menu.layer, menu.time)
                val curTag = vm.anim.keyframeTags[curKey] ?: 0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = androidx.compose.ui.res.stringResource(R.string.timeline_color_tag),
                        color = Morandi.subText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val tags = listOf(
                            0 to Morandi.subText.copy(alpha = 0.35f),
                            1 to Color(0xFFE55D42), // 原画 Key (橙红)
                            2 to Color(0xFF3F77B0), // 中割 Breakdown (群青)
                            3 to Color(0xFF4FA06B), // 草稿 Guide (青绿)
                        )
                        tags.forEach { (tagVal, color) ->
                            val isSel = curTag == tagVal
                            val scale by animateFloatAsState(
                                targetValue = if (isSel) 1.15f else 1.0f,
                                label = "tagScale",
                            )
                            Box(
                                modifier = Modifier
                                    .size(17.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                    .clip(CircleShape)
                                    .background(color)
                                    .clickable {
                                        onDismiss()
                                        vm.setCurrentLayer(menu.layer)
                                        vm.animationSetKeyframeTag(menu.layer, menu.time, tagVal)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSel) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(Color.White),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.8.dp)
                        .background(Morandi.border.copy(alpha = 0.5f))
                        .padding(bottom = 2.dp),
                )
            }
            items.forEach { (label, action) ->
                val isDestructive = label == strDeleteFrame || label == strRippleDelete
                val isAi = label == strInbetween
                FrameMenuItem(
                    text = label,
                    isDestructive = isDestructive,
                    badge = if (isAi) "AI" else null,
                ) {
                    onDismiss()
                    vm.setCurrentLayer(menu.layer)
                    action()
                }
            }
        }
    }
}

/** 轨道头长按上下文菜单 (图层管理) */
@Composable
internal fun TrackMenuPopup(
    menu: TrackMenuState,
    vm: PaintViewModel,
    canvasWpx: Float,
    trackAreaTopInWindow: Float = 0f,
    rowPx: Float,
    onDismiss: () -> Unit,
) {
    val menuShape = RoundedCornerShape(14.dp)
    val menuW = 146.dp
    val canDelete = vm.layers.size > 1

    val strCopyLayer = androidx.compose.ui.res.stringResource(R.string.layer_op_duplicate)
    val strClearLayer = androidx.compose.ui.res.stringResource(R.string.clear)
    val strDeleteLayer = androidx.compose.ui.res.stringResource(R.string.layer_op_delete_layer)
    val strCannotDelete = androidx.compose.ui.res.stringResource(R.string.timeline_cannot_delete_only_layer)
    val strSetBg = androidx.compose.ui.res.stringResource(R.string.anim_marker_set_background)
    val strSetFg = androidx.compose.ui.res.stringResource(R.string.anim_marker_set_foreground)
    val strClearBg = androidx.compose.ui.res.stringResource(R.string.anim_marker_clear_background)
    val strClearFg = androidx.compose.ui.res.stringResource(R.string.anim_marker_clear_foreground)

    // 背景/前景层在时间轴上不画帧格, 所以菜单里要能一键取消;
    // 已经是标记层时项名切换成"取消…", 避免点两次才反应过来。
    val isBackground = vm.anim.backgroundLayerIndex == menu.layerIndex
    val isForeground = vm.anim.foregroundLayerIndex == menu.layerIndex

    // 组折叠(时间轴): 只有组能折; 折叠状态按组名记
    val isGroupLayer = vm.layers.firstOrNull { it.index == menu.layerIndex }?.isGroup == true
    val isCollapsedGroup = isGroupLayer && menu.layerName in vm.anim.timelineCollapsedGroups
    val strCollapseGroup = androidx.compose.ui.res.stringResource(R.string.tl_collapse_group)
    val strExpandGroup = androidx.compose.ui.res.stringResource(R.string.tl_expand_group)

    // 组折叠项: 不是组就没有这一项(null 会被 listOfNotNull 滤掉)
    val groupCollapseItem: Pair<String, () -> Unit>? = if (isGroupLayer) {
        (if (isCollapsedGroup) strExpandGroup else strCollapseGroup) to {
            vm.anim.timelineCollapsedGroups =
                if (isCollapsedGroup) {
                    vm.anim.timelineCollapsedGroups - menu.layerName
                } else {
                    vm.anim.timelineCollapsedGroups + menu.layerName
                }
        }
    } else {
        null
    }

    val items = listOfNotNull(
        groupCollapseItem,
        (if (isBackground) strClearBg else strSetBg) to {
            if (isBackground) {
                vm.animationClearLayerMarker(toFront = false)
            } else {
                vm.animationSetLayerMarker(menu.layerIndex, toFront = false)
            }
        },
        (if (isForeground) strClearFg else strSetFg) to {
            if (isForeground) {
                vm.animationClearLayerMarker(toFront = true)
            } else {
                vm.animationSetLayerMarker(menu.layerIndex, toFront = true)
            }
        },
        androidx.compose.ui.res.stringResource(R.string.f2l_menu) to {
            // 帧转图层取的是**这一条轨道**的画面, 源就是菜单点中的这条轨道。
            // 帧号: 多选态下用用户选中的那些(空集才回落成"整条轨道的全部关键帧"),
            // 非多选时也用整条轨道 —— 这条轨道里有几个关键帧就拆几个图层。
            val picked =
                if (vm.anim.isMultiSelectMode) vm.anim.selectedFrames.toList()
                else emptyList()
            vm.animationFramesToLayers(menu.layerIndex, picked)
        },
        androidx.compose.ui.res.stringResource(R.string.anim_cycle_menu) to {
            val sel = vm.anim.selectedFrames
            vm.anim.cycleDialogRange =
                if (vm.anim.isMultiSelectMode && sel.isNotEmpty()) {
                    intArrayOf(sel.min(), sel.max())
                } else {
                    intArrayOf(vm.playbackStartFrame(), vm.playbackEndFrame())
                }
        },
        strCopyLayer to { vm.copyLayer(menu.layerIndex) },
        strClearLayer to { vm.clearLayer(menu.layerIndex) },
        strDeleteLayer to {
            if (canDelete) {
                vm.animationRequestDeleteTrack(menu.layerIndex)
            } else {
                vm.showActionToast(strCannotDelete, R.drawable.ic_x)
            }
        },
    )

    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val screenHeightPx = with(density) { config.screenHeightDp.dp.toPx() }
    val menuWpx = with(density) { menuW.toPx() }
    val menuHpx = with(density) { (items.size * 32 + 12).dp.toPx() }
    val padPx = with(density) { 8.dp.toPx() }

    val x = (menu.anchorX - menuWpx / 2f).coerceIn(padPx, (canvasWpx - menuWpx - padPx).coerceAtLeast(padPx))
    val idealY = menu.anchorY - menuHpx - padPx
    val idealScreenY = trackAreaTopInWindow + idealY
    val clampedScreenY = idealScreenY.coerceIn(padPx, (screenHeightPx - menuHpx - padPx).coerceAtLeast(padPx))
    val y = clampedScreenY - trackAreaTopInWindow

    val animProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        animProgress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        )
    }

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(x.roundToInt(), y.roundToInt()),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .graphicsLayer {
                    val p = animProgress.value
                    scaleX = 0.85f + 0.15f * p
                    scaleY = 0.85f + 0.15f * p
                    alpha = p
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .clip(menuShape)
                .background(Morandi.panelHi.copy(alpha = 0.96f))
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.05f),
                        ),
                    ),
                    shape = menuShape,
                )
                .width(menuW)
                .padding(horizontal = 2.dp, vertical = 5.dp),
        ) {
            items.forEach { (label, action) ->
                val isDelete = label == strDeleteLayer
                FrameMenuItem(
                    text = label,
                    isDestructive = isDelete,
                ) {
                    onDismiss()
                    action()
                }
            }
        }
    }
}
