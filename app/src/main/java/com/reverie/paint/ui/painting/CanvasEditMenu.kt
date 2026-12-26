/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.executeCanvasEditAction
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.QuickMenuLayout
import com.reverie.paint.model.QuickMenuSlotOffset
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import kotlin.math.roundToInt
import top.reverienook.revo.ui.glassBorder

/** Floating capsules around the editor entry with smooth burst-in physics animation. */
@Composable
internal fun CanvasEditMenu(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onCustomize: () -> Unit,
    visible: Boolean = true,
) {
    val popupState = rememberAnchorPopupState(expanded = visible)
    if (!popupState.mounted) {
        return
    }

    val pages = vm.canvasEditMenuActions.chunked(6)
    var requestedPage by rememberSaveable { mutableIntStateOf(0) }
    val page = requestedPage.coerceIn(0, pages.lastIndex)
    val hasClipboard = pages[page].any { it is CanvasEditAction.Clipboard }
    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current
    val windowHeight = with(density) { windowInfo.containerSize.height.toDp() }
    val customizeLabel = stringResource(R.string.canvas_edit_customize)

    val anchor = vm.quickMenuAnchor
    val menuWidth = 360.dp
    val hasPager = pages.size > 1
    val marginPx = with(density) { 16.dp.roundToPx() }
    val radialCenterYPx = with(density) { 82.dp.roundToPx() }

    val positionProvider = remember(anchor, marginPx, radialCenterYPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val w = popupContentSize.width.coerceAtLeast(1)
                val h = popupContentSize.height.coerceAtLeast(1)
                val maxX = (windowSize.width - w - marginPx).coerceAtLeast(marginPx)
                val maxY = (windowSize.height - h - marginPx).coerceAtLeast(marginPx)
                val (offset, origin) = if (anchor != null) {
                    val ax = anchor.x.roundToInt()
                    val ay = anchor.y.roundToInt()
                    val x = (ax - w / 2).coerceIn(marginPx, maxX)
                    val y = (ay - radialCenterYPx.coerceIn(0, h)).coerceIn(marginPx, maxY)
                    val pivotX = ((ax - x).toFloat() / w.toFloat()).coerceIn(0.08f, 0.92f)
                    val pivotY = ((ay - y).toFloat() / h.toFloat()).coerceIn(0.08f, 0.92f)
                    IntOffset(x, y) to TransformOrigin(pivotX, pivotY)
                } else {
                    val x = ((windowSize.width - w) / 2).coerceIn(marginPx, maxX)
                    val y = ((windowSize.height - h) / 2).coerceIn(marginPx, maxY)
                    IntOffset(x, y) to TransformOrigin.Center
                }
                popupState.markPositioned(origin, isOpenBelow = true)
                return offset
            }
        }
    }

    val morphFraction = popupState.progress.value.coerceIn(0f, 1f)
    val clipHintTargetCorner = Theme.corners.lg
    val clipHintStartCorner = Theme.corners.sm.coerceAtMost(clipHintTargetCorner)
    val clipHintShape = PaintCornerShape(lerp(clipHintStartCorner, clipHintTargetCorner, morphFraction))

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = Modifier
                .width(menuWidth)
                .heightIn(max = (windowHeight - 32.dp).coerceAtLeast(120.dp))
                .graphicsLayer {
                    alpha = popupState.contentAlpha(visible)
                    scaleX = popupState.currentScaleX()
                    scaleY = popupState.currentScaleY()
                    transformOrigin = popupState.resolvedOrigin
                }
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CanvasEditCapsules(
                actions = pages[page],
                hoverIndex = vm.quickMenuHoverIndex,
                actionContent = { action, isHovered ->
                    CanvasEditActionButton(vm, action, isHovered, onDismiss)
                },
                centerContent = {
                    FilledTonalButton(
                        onClick = onCustomize,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { contentDescription = customizeLabel },
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Morandi.text, contentColor = Morandi.panel,
                        ),
                    ) {
                        Text(
                            stringResource(R.string.canvas_edit_title), fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                },
            )
            if (hasPager) {
                val pagerShape = RoundedCornerShape(50)
                Surface(
                    shape = pagerShape,
                    color = Morandi.panelHi.copy(alpha = 0.96f),
                    modifier = Modifier.clip(pagerShape).glassBorder(pagerShape),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val colors = IconButtonDefaults.iconButtonColors(
                            contentColor = Morandi.text, disabledContentColor = Morandi.subText.copy(alpha = 0.5f),
                        )
                        IconButton(onClick = { requestedPage = page - 1 }, enabled = page > 0, colors = colors) {
                            Icon(
                                painterResource(R.drawable.ic_arrow_left),
                                stringResource(R.string.canvas_edit_previous_page),
                            )
                        }
                        Text(
                            stringResource(R.string.canvas_edit_page, page + 1, pages.size),
                            color = Morandi.text, fontSize = 12.sp,
                        )
                        IconButton(
                            onClick = { requestedPage = page + 1 }, enabled = page < pages.lastIndex, colors = colors,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_arrow_left),
                                stringResource(R.string.canvas_edit_next_page), Modifier.rotate(180f),
                            )
                        }
                    }
                }
            }
            if (hasClipboard) {
                Surface(
                    shape = clipHintShape,
                    color = Morandi.panelHi.copy(alpha = 0.96f),
                    modifier = Modifier.clip(clipHintShape).glassBorder(clipHintShape),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            stringResource(
                                when {
                                    vm.canvasEditBusy -> R.string.canvas_edit_loading
                                    !vm.canvasClipboardAvailable -> R.string.canvas_edit_unavailable
                                    vm.canvasEditCapabilities and 1 == 0 -> R.string.canvas_edit_no_pixels
                                    vm.hasSelection -> R.string.canvas_edit_selection_hint
                                    else -> R.string.canvas_edit_layer_hint
                                },
                            ),
                            color = Morandi.text, fontSize = 12.sp,
                        )
                        Text(
                            stringResource(R.string.canvas_edit_clipboard_hint),
                            color = Morandi.text.copy(alpha = 0.75f), fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

/** Measure labels first so translations and enlarged fonts cannot overlap adjacent capsules. */
@Composable
private fun CanvasEditCapsules(
    actions: List<CanvasEditAction>,
    hoverIndex: Int = -1,
    actionContent: @Composable (CanvasEditAction, Boolean) -> Unit,
    centerContent: @Composable () -> Unit,
) {
    val offsets = remember(actions.size) { QuickMenuLayout.getSlotOffsets(actions.size) }
    Layout(
        content = {
            actions.forEachIndexed { index, action ->
                actionContent(action, hoverIndex == index)
            }
            centerContent()
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val width = ((constraints.maxWidth - 2 * gap) / 3).coerceAtLeast(1)
        val children = measurables.map { it.measure(Constraints.fixedWidth(width)) }
        val height = children.maxOf { it.height }
        val step = height + 10.dp.roundToPx()

        val centerX = constraints.maxWidth / 2f
        val centerY = step + height / 2f
        val dx = (width + gap).toFloat()
        val dy = step.toFloat()

        layout(constraints.maxWidth, height + 2 * step) {
            children.dropLast(1).forEachIndexed { index, child ->
                val offset = offsets.getOrElse(index) { QuickMenuSlotOffset(0f, 0f) }
                val targetCenterX = centerX + offset.xRatio * dx
                val targetCenterY = centerY + offset.yRatio * dy
                child.placeRelative(
                    (targetCenterX - child.width / 2f).roundToInt(),
                    (targetCenterY - child.height / 2f).roundToInt(),
                )
            }
            val center = children.last()
            center.placeRelative(
                (centerX - center.width / 2f).roundToInt(),
                (centerY - center.height / 2f).roundToInt(),
            )
        }
    }
}

@Composable
private fun CanvasEditActionButton(
    vm: PaintViewModel,
    action: CanvasEditAction,
    isHovered: Boolean,
    onDismiss: () -> Unit,
) {
    val clipboard = action as? CanvasEditAction.Clipboard
    val hoverScale by animateFloatAsState(
        targetValue = if (isHovered) 1.08f else 1.0f,
        animationSpec = Motion.springSpec(dampingRatio = 0.65f, stiffness = 500f),
        label = "capsuleHoverScale",
    )

    FilledTonalButton(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            },
        shape = RoundedCornerShape(50),
        border = if (isHovered) BorderStroke(2.dp, Morandi.accent) else null,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (isHovered) Morandi.accent else Morandi.panelHi.copy(alpha = 0.96f),
            contentColor = if (isHovered) Morandi.onAccent else Morandi.text,
            disabledContainerColor = Morandi.panelHi.copy(alpha = 0.9f),
            disabledContentColor = Morandi.subText.copy(alpha = 0.6f),
        ),
        enabled = clipboard == null ||
            (!vm.canvasEditBusy && vm.canvasEditCapabilities and clipboard.capability != 0),
        onClick = {
            vm.executeCanvasEditAction(action)
            onDismiss()
        },
    ) {
        Text(stringResource(action.titleRes), fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}
