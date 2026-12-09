/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.model.WindowOrigin
import com.reverie.paint.model.captureEdgeAnchor
import com.reverie.paint.ui.painting.FloatingEdgeAnchorRebaseEffect
import com.reverie.paint.ui.painting.clampFloatingDragOffset
import com.reverie.paint.ui.painting.computeFloatingRestOrigin
import com.reverie.paint.ui.painting.topCenteredPillGrip
import com.reverie.paint.ui.components.DragPillHandle
import com.reverie.paint.ui.components.PanelCloseButton
import com.reverie.paint.ui.components.PinButton
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.components.evadablePanelContent
import com.reverie.paint.ui.components.evadablePanelSurface
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.systemHoverIcon
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import com.reverie.paint.ui.theme.glassBorder
import kotlin.math.roundToInt

/**
 * Main Color Panel container:
 * - Header: Drag handle (supports moving the panel freely across screen), Title, Pin toggle, Foreground/Secondary swap, ColorDrop target, and Close button when pinned
 * - Body: 5 animated tabs (0: Wheel, 1: Square, 2: Harmony, 3: Palettes, 4: Sliders)
 * - Pinned Mode: Non-blocking backdrop allows drawing directly on the canvas while panel is open
 * - Footer: Bottom 5 navigation tabs with Morandi styling
 */
@Composable
fun ColorPanel(
    vm: PaintViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    opacity: Float = 0.96f,
    hazeState: HazeState? = null,
    onColorDropStart: ((Offset) -> Unit)? = null,
    onColorDropMove: ((Offset) -> Unit)? = null,
    onColorDropEnd: ((Offset) -> Unit)? = null,
    onColorDropCancel: (() -> Unit)? = null,
) {
    val initialHsv = remember(vm.colorModel) {
        try {
            val c = android.graphics.Color.parseColor(vm.brushColor)
            rgbToHsvModel(c, vm.colorModel)
        } catch (_: Exception) {
            floatArrayOf(0f, 1f, 1f)
        }
    }
    var hue by remember(vm.colorModel) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(vm.colorModel) { mutableFloatStateOf(initialHsv[1]) }
    var valB by remember(vm.colorModel) { mutableFloatStateOf(initialHsv[2]) }
    var isInteracting by remember { mutableStateOf(false) }

    val context = LocalContext.current

    var lastSelfUpdatedHex by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        vm.commitColorCompareBaseline()
    }

    // Sync from vm.brushColor & vm.colorModel (supports canvas eyedropper in any color model)
    LaunchedEffect(vm.brushColor, vm.colorModel) {
        if (!isInteracting && !vm.brushColor.equals(lastSelfUpdatedHex, ignoreCase = true)) {
            try {
                val c = android.graphics.Color.parseColor(vm.brushColor)
                val modelHsv = rgbToHsvModel(c, vm.colorModel)
                hue = modelHsv[0]
                sat = modelHsv[1]
                valB = modelHsv[2]
            } catch (_: Exception) { }
            lastSelfUpdatedHex = ""
        }
    }

    val updateColorHsv = { h: Float, s: Float, v: Float ->
        hue = h
        sat = s
        valB = v
        val rgb = hsvModelToRgb(h, s, v, vm.colorModel)
        val hex = "#%06X".format(rgb and 0xFFFFFF)
        lastSelfUpdatedHex = hex
        vm.updateBrushColor(hex, commitBaseline = false)
    }

    val density = LocalDensity.current
    val baseStartOffsetPx = remember(density) { with(density) { 44.dp.roundToPx() } }
    val baseBottomOffsetPx = remember(density) { with(density) { (-16).dp.roundToPx() } }
    val panelShape = Theme.cornerShape(16.dp)
    var panelW by remember { mutableFloatStateOf(0f) }
    var panelH by remember { mutableFloatStateOf(0f) }
    var restX by remember { mutableFloatStateOf(0f) }
    var restY by remember { mutableFloatStateOf(0f) }
    var hasRestOrigin by remember { mutableStateOf(false) }
    var isDraggingPanel by remember { mutableStateOf(false) }
    val panelClampOut = remember { WindowOrigin() }
    val pillGripRect = remember { FloatArray(4) }

    val cardContent: @Composable (Modifier) -> Unit = { cardModifier ->
        Column(
            modifier = cardModifier
                .systemHoverIcon(context)
                .width(280.dp)
                .clip(panelShape)
                .evadablePanelSurface(
                    vm = vm,
                    slot = UiPanelSlot.PINNED_COLOR_PANEL,
                    shape = panelShape,
                    baseOpacity = opacity,
                    hazeState = hazeState,
                    drawBorder = vm.panelPinningEnabled && vm.isColorPanelPinned,
                )
                .evadablePanelContent(vm, UiPanelSlot.PINNED_COLOR_PANEL)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(12.dp)
        ) {
            val config = androidx.compose.ui.platform.LocalConfiguration.current
            val hostW = if (vm.floatingHostWidthPx > 0f) {
                vm.floatingHostWidthPx
            } else {
                with(density) { config.screenWidthDp.dp.toPx() }
            }
            val hostH = if (vm.floatingHostHeightPx > 0f) {
                vm.floatingHostHeightPx
            } else {
                with(density) { config.screenHeightDp.dp.toPx() }
            }
            val keepInside = 48f * density.density

            // 1. Header: Drag handle pill + Title + Pin button + Color Preview Swatches
            ColorPanelHeader(
                activeTab = vm.colorPanelTab,
                brushColor = vm.brushColor,
                secondaryColor = vm.brushSecondaryColor,
                pinningEnabled = vm.panelPinningEnabled,
                isPinned = vm.panelPinningEnabled && vm.isColorPanelPinned,
                onTogglePin = {
                    vm.isColorPanelPinned = !vm.isColorPanelPinned
                    if (!vm.isColorPanelPinned) {
                        vm.colorPanelOffset = androidx.compose.ui.geometry.Offset.Zero
                    }
                    Toast.makeText(
                        context,
                        if (vm.isColorPanelPinned) context.getString(R.string.color_pin_hint) else context.getString(R.string.color_unpin_hint),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onClose = onClose,
                onSwapColors = {
                    try {
                        val c = android.graphics.Color.parseColor(vm.brushSecondaryColor)
                        val modelHsv = rgbToHsvModel(c, vm.colorModel)
                        hue = modelHsv[0]
                        sat = modelHsv[1]
                        valB = modelHsv[2]
                    } catch (_: Exception) {}
                    lastSelfUpdatedHex = ""
                    vm.swapColors()
                },
                onDragHandleStart = { isDraggingPanel = true },
                onDragHandle = { dragAmount ->
                    topCenteredPillGrip(panelW, panelH, density.density, pillGripRect)
                    val nextOffset = clampFloatingDragOffset(
                        restX = restX,
                        restY = restY,
                        currentOffset = vm.colorPanelOffset,
                        dragAmount = dragAmount,
                        hostW = hostW,
                        hostH = hostH,
                        panelW = panelW,
                        panelH = panelH,
                        gripLeft = pillGripRect[0],
                        gripTop = pillGripRect[1],
                        gripW = pillGripRect[2],
                        gripH = pillGripRect[3],
                        keepInsidePx = keepInside,
                        out = panelClampOut,
                    )
                    vm.setColorPanelOffsetResolved(nextOffset)
                },
                onDragHandleEnd = {
                    isDraggingPanel = false
                    if (hostW > 0f && hostH > 0f && panelW > 0f && panelH > 0f) {
                        captureEdgeAnchor(
                            restX + vm.colorPanelOffset.x,
                            restY + vm.colorPanelOffset.y,
                            panelW,
                            panelH,
                            hostW,
                            hostH,
                        )?.let { vm.colorPanelAnchors.setForOrientation(vm.isLandscapeMode, it) }
                    }
                },
                onColorDropStart = onColorDropStart,
                onColorDropMove = onColorDropMove,
                onColorDropEnd = onColorDropEnd,
                onColorDropCancel = onColorDropCancel,
            )

            Spacer(Modifier.height(8.dp))

            // 2. Dynamic Content Body (Snappy transition across 5 tabs)
            Box(modifier = Modifier.fillMaxWidth()) {
                AnimatedContent(
                    targetState = vm.colorPanelTab,
                    transitionSpec = {
                        (fadeIn(Motion.exitTween(110)) togetherWith
                            fadeOut(Motion.exitTween(70))) using SizeTransform(clip = false)
                    },
                    label = "ColorPanelTabAnimation"
                ) { tab ->
                    when (tab) {
                        0 -> WheelColorPage(
                            vm = vm,
                            hue = hue,
                            sat = sat,
                            valB = valB,
                            onHue = { hue = it; updateColorHsv(it, sat, valB) },
                            onSatVal = { s, v -> sat = s; valB = v; updateColorHsv(hue, s, v) },
                            onSat = { sat = it; updateColorHsv(hue, it, valB) },
                            onVal = { valB = it; updateColorHsv(hue, sat, it) },
                            onInteractionStart = { isInteracting = true },
                            onInteractionEnd = { isInteracting = false }
                        )
                        1 -> SquareHsbColorPage(
                            vm = vm,
                            hue = hue,
                            sat = sat,
                            valB = valB,
                            onHue = { hue = it; updateColorHsv(it, sat, valB) },
                            onSatVal = { s, v -> sat = s; valB = v; updateColorHsv(hue, s, v) },
                            onInteractionStart = { isInteracting = true },
                            onInteractionEnd = { isInteracting = false }
                        )
                        2 -> ColorHarmonyPage(
                            vm = vm,
                            hue = hue,
                            sat = sat,
                            valB = valB,
                            onHue = { hue = it; updateColorHsv(it, sat, valB) },
                            onSatVal = { s, v -> sat = s; valB = v; updateColorHsv(hue, s, v) },
                            onSat = { sat = it; updateColorHsv(hue, it, valB) },
                            onVal = { valB = it; updateColorHsv(hue, sat, it) },
                            onInteractionStart = { isInteracting = true },
                            onInteractionEnd = { isInteracting = false }
                        )
                        3 -> PalettesPage(
                            vm = vm,
                            onColorSelected = { hex ->
                                vm.updateBrushColor(hex)
                            }
                        )
                        4 -> SlidersNumericPage(
                            vm = vm,
                            hue = hue,
                            sat = sat,
                            valB = valB,
                            onHsvChange = { h, s, v ->
                                hue = h; sat = s; valB = v
                                updateColorHsv(h, s, v)
                            },
                            onInteractionStart = { isInteracting = true },
                            onInteractionEnd = { isInteracting = false }
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 3. Bottom 5 Navigation Tabs (Wheel, Square, Harmony, Palettes, Sliders)
            ColorPanelBottomTabs(
                selectedTab = vm.colorPanelTab,
                onTabSelect = { newTab ->
                    if (newTab == 2 && vm.colorPanelTab != 2) {
                        vm.updateColorSphereBaseHex(vm.brushColor)
                    }
                    vm.updateColorPanelTab(newTab)
                }
            )
        }
    }

    val isPinned = vm.panelPinningEnabled && vm.isColorPanelPinned
    val offsetX = if (vm.panelPinningEnabled) vm.colorPanelOffset.x else 0f
    val offsetY = if (vm.panelPinningEnabled) vm.colorPanelOffset.y else 0f

    if (panelW > 0f && panelH > 0f) {
        topCenteredPillGrip(panelW, panelH, density.density, pillGripRect)
    }
    FloatingEdgeAnchorRebaseEffect(
        enabled = vm.panelPinningEnabled,
        isDragging = isDraggingPanel,
        anchor = vm.colorPanelAnchors.active,
        hostW = vm.floatingHostWidthPx,
        hostH = vm.floatingHostHeightPx,
        isLandscape = vm.isLandscapeMode,
        restX = restX,
        restY = restY,
        hasRestOrigin = hasRestOrigin,
        panelW = panelW,
        panelH = panelH,
        gripLeft = pillGripRect[0],
        gripTop = pillGripRect[1],
        gripW = pillGripRect[2],
        gripH = pillGripRect[3],
        keepInsidePx = 48f * density.density,
        currentOffset = vm.colorPanelOffset,
        out = panelClampOut,
        onApplyOffset = { vm.setColorPanelOffsetResolved(it) },
    )

    val (baseAlign, basePaddingModifier) = if (vm.floatingUiConfig.enabled) {
        val hostPos = vm.floatingUiConfig.sliderRailPosition
        val mDp = vm.floatingUiConfig.popupInwardMarginDp(hostPos).dp
        when (hostPos.edge) {
            com.reverie.paint.model.PanelEdge.LEFT -> {
                when (hostPos.alignment) {
                    com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = mDp, top = 16.dp)
                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterStart to Modifier.padding(start = mDp)
                    com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomStart to Modifier.padding(start = mDp, bottom = 16.dp)
                }
            }
            com.reverie.paint.model.PanelEdge.RIGHT -> {
                when (hostPos.alignment) {
                    com.reverie.paint.model.PanelAlignment.START -> Alignment.TopEnd to Modifier.padding(end = mDp, top = 16.dp)
                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.CenterEnd to Modifier.padding(end = mDp)
                    com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = mDp, bottom = 16.dp)
                }
            }
            com.reverie.paint.model.PanelEdge.TOP -> {
                when (hostPos.alignment) {
                    com.reverie.paint.model.PanelAlignment.START -> Alignment.TopStart to Modifier.padding(start = 16.dp, top = mDp)
                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.TopCenter to Modifier.padding(top = mDp)
                    com.reverie.paint.model.PanelAlignment.END -> Alignment.TopEnd to Modifier.padding(end = 16.dp, top = mDp)
                }
            }
            com.reverie.paint.model.PanelEdge.BOTTOM -> {
                when (hostPos.alignment) {
                    com.reverie.paint.model.PanelAlignment.START -> Alignment.BottomStart to Modifier.padding(start = 16.dp, bottom = mDp)
                    com.reverie.paint.model.PanelAlignment.CENTER -> Alignment.BottomCenter to Modifier.padding(bottom = mDp)
                    com.reverie.paint.model.PanelAlignment.END -> Alignment.BottomEnd to Modifier.padding(end = 16.dp, bottom = mDp)
                }
            }
        }
    } else {
        (if (vm.leftHandMode) Alignment.BottomEnd else Alignment.BottomStart) to
            (if (vm.leftHandMode) Modifier.padding(end = 44.dp, bottom = 16.dp) else Modifier.padding(start = 44.dp, bottom = 16.dp))
    }

    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        if (!isPinned) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
                    .noRippleClickable(onClose)
                    .systemHoverIcon(context),
            )
        }

        cardContent(
            Modifier
                .align(baseAlign)
                .then(basePaddingModifier)
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .onSizeChanged { size ->
                    panelW = size.width.toFloat()
                    panelH = size.height.toFloat()
                }
                .onGloballyPositioned { coords ->
                    val rest = computeFloatingRestOrigin(
                        coords.positionInRoot(),
                        Offset(offsetX, offsetY),
                    )
                    restX = rest.x
                    restY = rest.y
                    hasRestOrigin = true
                }
                .then(
                    if (isPinned) Modifier.reportUiSlot(vm, UiPanelSlot.PINNED_COLOR_PANEL) else Modifier
                )
        )
    }
}

@Composable
private fun ColorPanelHeader(
    activeTab: Int,
    brushColor: String,
    secondaryColor: String,
    pinningEnabled: Boolean = false,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    onClose: () -> Unit,
    onSwapColors: () -> Unit,
    onDragHandle: (Offset) -> Unit,
    onDragHandleStart: () -> Unit = {},
    onDragHandleEnd: () -> Unit = {},
    onColorDropStart: ((Offset) -> Unit)? = null,
    onColorDropMove: ((Offset) -> Unit)? = null,
    onColorDropEnd: ((Offset) -> Unit)? = null,
    onColorDropCancel: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (pinningEnabled) {
            // Drag Handle Pill (supports dragging to move panel freely)
            DragPillHandle(
                onDrag = onDragHandle,
                onDragStart = onDragHandleStart,
                onDragEnd = onDragHandleEnd,
            )
            Spacer(Modifier.height(2.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Title + Pin toggle button
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (activeTab) {
                        0 -> stringResource(R.string.color_tab_wheel)
                        1 -> stringResource(R.string.color_tab_square)
                        2 -> stringResource(R.string.color_tab_harmony)
                        3 -> stringResource(R.string.color_tab_palette)
                        else -> stringResource(R.string.color_tab_slider)
                    },
                    color = Morandi.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )

                if (pinningEnabled) {
                    // Pin toggle icon button
                    PinButton(
                        isPinned = isPinned,
                        onClick = onTogglePin,
                    )
                }
            }

            // Right controls: Foreground / Background Colors Swap Box & Optional Close Button when Pinned
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp, 24.dp)
                        .tapOrDragGesture(
                            onTap = onSwapColors,
                            onDragStart = onColorDropStart,
                            onDragMove = onColorDropMove,
                            onDragEnd = onColorDropEnd,
                            onDragCancel = onColorDropCancel,
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    // Background Color Box (bottom right)
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .align(Alignment.BottomEnd)
                            .clip(Theme.cornerShape(4.dp))
                            .background(Color(android.graphics.Color.parseColor(secondaryColor)))
                    )
                    // Foreground Color Box (top left)
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .align(Alignment.TopStart)
                            .clip(Theme.cornerShape(4.dp))
                            .background(Color(android.graphics.Color.parseColor(brushColor)))
                    )
                }

                if (isPinned) {
                    PanelCloseButton(onClose = onClose)
                }
            }
        }
    }
}

/**
 * Bottom 5 Navigation Tabs (0: Wheel, 1: Square, 2: Harmony, 3: Palettes, 4: Sliders)
 */
@Composable
internal fun ColorPanelBottomTabs(
    selectedTab: Int,
    onTabSelect: (Int) -> Unit
) {
    com.reverie.paint.ui.components.LiquidSegmentedBar(
        count = 5,
        selectedIndex = selectedTab,
        onSelect = onTabSelect,
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp),
        trackColor = Morandi.panelHi,
        pillColor = Morandi.accent.copy(alpha = 0.25f),
        trackCornerRadius = Theme.corners.md,
        pillCornerRadius = Theme.corners.sm,
        trackPadding = 3.dp,
    ) { index, isActive ->
        val tint = if (isActive) Morandi.accent else Morandi.icon
        when (index) {
            0 -> Icon(
                painter = painterResource(R.drawable.ic_tabler_color_wheel),
                contentDescription = stringResource(R.string.color_tab_wheel),
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            1 -> Icon(
                painter = painterResource(R.drawable.ic_tabler_color_square),
                contentDescription = stringResource(R.string.color_tab_square),
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            2 -> Canvas(modifier = Modifier.size(17.dp)) {
                val r = size.minDimension / 2f
                drawCircle(tint, radius = r, style = Stroke(1.8.dp.toPx()))
                val cx = size.width / 2f
                val cy = size.height / 2f
                val innerR = r * 0.52f
                val p1 = Offset(cx, cy - innerR)
                val p2 = Offset(cx + innerR * 0.866f, cy + innerR * 0.5f)
                val p3 = Offset(cx - innerR * 0.866f, cy + innerR * 0.5f)
                val path = Path().apply {
                    moveTo(p1.x, p1.y)
                    lineTo(p2.x, p2.y)
                    lineTo(p3.x, p3.y)
                    close()
                }
                drawPath(path, color = tint.copy(alpha = 0.35f))
                drawPath(path, color = tint, style = Stroke(1.2.dp.toPx()))
                drawCircle(tint, radius = 1.8.dp.toPx(), center = p1)
                drawCircle(tint, radius = 1.8.dp.toPx(), center = p2)
                drawCircle(tint, radius = 1.8.dp.toPx(), center = p3)
            }
            3 -> Icon(
                painter = painterResource(R.drawable.ic_grid),
                contentDescription = stringResource(R.string.color_tab_palette),
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
            else -> Icon(
                painter = painterResource(R.drawable.ic_sliders),
                contentDescription = stringResource(R.string.color_tab_slider),
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
