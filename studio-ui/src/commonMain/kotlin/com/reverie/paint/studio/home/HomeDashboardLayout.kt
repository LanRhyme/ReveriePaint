// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** Shared card positions and drag hit testing, including Android plugin cards. */
@Composable
fun <K : Any> HomeDashboardLayout(
    colors: HomePalette,
    visibleCards: List<K>,
    heroCardKey: K,
    isEditingLayout: Boolean,
    onStartEditing: () -> Unit,
    onMove: (K, K) -> Unit,
    onHide: (K) -> Unit,
    header: @Composable (isPhone: Boolean) -> Unit,
    renderCardBody: @Composable (K) -> Unit,
    modifier: Modifier = Modifier,
    statusTop: Dp = 0.dp,
    navBottom: Dp = 0.dp,
    onViewport: (Offset, IntSize) -> Unit = { _, _ -> },
    onBounds: (K, Rect) -> Unit = { _, _ -> },
    footer: @Composable () -> Unit = {},
    decoration: @Composable () -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val timer = remember { TimeSource.Monotonic.markNow() }
    val latestMove by rememberUpdatedState(onMove)
    val latestVisibleCards by rememberUpdatedState(visibleCards)
    var rootContainerOffset by remember { mutableStateOf(Offset.Zero) }
    val cardBoundsMap = remember { mutableStateMapOf<K, Rect>() }
    val dragHandleBoundsMap = remember { mutableStateMapOf<K, Rect>() }
    val hideButtonBoundsMap = remember { mutableStateMapOf<K, Rect>() }
    var draggingCardId by remember { mutableStateOf<K?>(null) }
    var dragOriginRect by remember { mutableStateOf<Rect?>(null) }
    var dragStartPointerRoot by remember { mutableStateOf(Offset.Zero) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var lastSwapTimeMs by remember { mutableLongStateOf(0L) }
    var lastSwappedWith by remember { mutableStateOf<K?>(null) }


    LaunchedEffect(visibleCards) {
        val visible = visibleCards.toSet()
        cardBoundsMap.keys.retainAll(visible)
        dragHandleBoundsMap.keys.retainAll(visible)
        hideButtonBoundsMap.keys.retainAll(visible)
    }

    val startCardDrag: (K, Offset, Boolean) -> Unit = { cardId, pointerRoot, enterEdit ->
        if (enterEdit) {
            onStartEditing()
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        } else {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        draggingCardId = cardId
        dragOriginRect = cardBoundsMap[cardId]
        dragStartPointerRoot = pointerRoot
        dragDelta = Offset.Zero
        lastSwappedWith = null
        lastSwapTimeMs = timer.elapsedNow().inWholeMilliseconds
    }

    val stepCardDrag: (Offset) -> Unit = { delta ->
        val activeId = draggingCardId
        if (activeId != null) {
            dragDelta += delta
            val pointerRoot = dragStartPointerRoot + dragDelta
            val now = timer.elapsedNow().inWholeMilliseconds
            if (now - lastSwapTimeMs > 240L) {
                val target = latestVisibleCards.firstOrNull { candidate ->
                    candidate != activeId && cardBoundsMap[candidate]?.contains(pointerRoot) == true
                }
                if (target != null && (target != lastSwappedWith || now - lastSwapTimeMs > 550L)) {
                    lastSwapTimeMs = now
                    lastSwappedWith = target
                    latestMove(activeId, target)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    }

    val endCardDrag: () -> Unit = {
        draggingCardId = null
        dragDelta = Offset.Zero
        dragOriginRect = null
        lastSwappedWith = null
    }

    LaunchedEffect(isEditingLayout) {
        if (!isEditingLayout) endCardDrag()
    }

    val renderDraggableModule: @Composable (K, Modifier) -> Unit = { cardKey, mod ->
        key(cardKey) {
            val isBeingDragged = draggingCardId == cardKey
            EditableCardSlot(
                cardKey = cardKey,
                isEditing = isEditingLayout,
                isBeingDragged = isBeingDragged,
                canHide = visibleCards.size > 1,
                colors = colors,
                onBoundsChanged = { rect ->
                    cardBoundsMap[cardKey] = rect
                    onBounds(cardKey, rect)
                },
                onHandleBoundsChanged = { rect -> dragHandleBoundsMap[cardKey] = rect },
                onHideBoundsChanged = { rect -> hideButtonBoundsMap[cardKey] = rect },
                onHide = { onHide(cardKey) },
                modifier = mod,
            ) {
                renderCardBody(cardKey)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                rootContainerOffset = coords.positionInRoot()
                onViewport(rootContainerOffset, coords.size)
            }
            .pointerInput(isEditingLayout) {
                if (isEditingLayout) {
                    awaitEachGesture {
                        val down = awaitFirstDown(
                            requireUnconsumed = false,
                            pass = PointerEventPass.Initial,
                        )
                        val downRoot = rootContainerOffset + down.position
                        val hitId = latestVisibleCards.firstOrNull { id ->
                            cardBoundsMap[id]?.contains(downRoot) == true
                        } ?: return@awaitEachGesture

                        if (hideButtonBoundsMap[hitId]?.contains(downRoot) == true) {
                            return@awaitEachGesture
                        }

                        val grabbedHandle = dragHandleBoundsMap[hitId]?.contains(downRoot) == true
                        val slop = viewConfiguration.touchSlop
                        var activeDrag = false
                        var lastPos = down.position

                        try {
                            if (grabbedHandle) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) break
                                    val moved = change.position - down.position
                                    if (!activeDrag) {
                                        if (moved.getDistance() > slop * 0.4f) {
                                            activeDrag = true
                                            change.consume()
                                            startCardDrag(hitId, downRoot, false)
                                            stepCardDrag(moved)
                                        }
                                    } else {
                                        change.consume()
                                        stepCardDrag(change.position - lastPos)
                                    }
                                    lastPos = change.position
                                }
                            } else {
                                // 按住卡片非把手区域 200ms 进入拖拽；若先大幅滑动则让给页面滚动
                                val holdTimedOut = withTimeoutOrNull(200L) {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (change == null || !change.pressed) return@withTimeoutOrNull false
                                        if ((change.position - down.position).getDistance() > slop) {
                                            return@withTimeoutOrNull false
                                        }
                                    }
                                    @Suppress("UNREACHABLE_CODE")
                                    false
                                }
                                if (holdTimedOut != null) {
                                    return@awaitEachGesture
                                }
                                activeDrag = true
                                startCardDrag(hitId, downRoot, false)
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) break
                                    change.consume()
                                    stepCardDrag(change.position - lastPos)
                                    lastPos = change.position
                                }
                            }
                        } finally {
                            if (activeDrag) endCardDrag()
                        }
                    }
                } else {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { localOffset ->
                            val downRoot = rootContainerOffset + localOffset
                            val hitId = latestVisibleCards.firstOrNull { id ->
                                cardBoundsMap[id]?.contains(downRoot) == true
                            } ?: return@detectDragGesturesAfterLongPress
                            startCardDrag(hitId, downRoot, true)
                        },
                        onDrag = { change, dragAmount ->
                            if (draggingCardId != null) {
                                change.consume()
                                stepCardDrag(dragAmount)
                            }
                        },
                        onDragEnd = { endCardDrag() },
                        onDragCancel = { endCardDrag() },
                    )
                }
            },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val viewportHeight = maxHeight
            val isLandscapeSplit = maxWidth >= 840.dp && maxWidth > maxHeight
            val isTabletPortrait = !isLandscapeSplit && maxWidth >= 600.dp
            val isPhone = maxWidth < 600.dp

            val horizontalPad = when {
                isLandscapeSplit -> 48.dp
                isTabletPortrait -> 34.dp
                else -> 18.dp
            }
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState, enabled = draggingCardId == null),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = viewportHeight)
                        .padding(
                            start = horizontalPad,
                            end = horizontalPad,
                            top = statusTop + if (isPhone) 18.dp else 30.dp,
                            bottom = navBottom + if (isPhone) 98.dp else 112.dp,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = if (isLandscapeSplit) Arrangement.Center else Arrangement.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(
                                max = when {
                                    isLandscapeSplit -> 960.dp
                                    isTabletPortrait -> 720.dp
                                    else -> 560.dp
                                },
                            )
                            .then(
                                if (RevoTheme.motion == RevoMotion.Off) Modifier
                                else Modifier.animateContentSize(),
                            ),
                        verticalArrangement = Arrangement.spacedBy(if (isPhone) 14.dp else 20.dp),
                    ) {
                        header(isPhone)
                        when {
                            isLandscapeSplit -> {
                                val leftCount = if (heroCardKey in visibleCards) {
                                    (visibleCards.size / 3).coerceIn(1, 2)
                                } else {
                                    (visibleCards.size + 1) / 2
                                }
                                val leftCards = visibleCards.take(leftCount)
                                val rightCards = visibleCards.drop(leftCount)

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(if (heroCardKey in leftCards) 1.12f else 1f),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        for (cardKey in leftCards) {
                                            renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                        }
                                    }
                                    if (rightCards.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier.weight(if (heroCardKey in leftCards) 0.95f else 1f),
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            for (cardKey in rightCards) {
                                                renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                            }
                                        }
                                    }
                                }
                            }

                            isTabletPortrait -> {
                                val heroFirst = visibleCards.firstOrNull() == heroCardKey
                                val topHero = if (heroFirst) heroCardKey else null
                                val rest = if (heroFirst) visibleCards.drop(1) else visibleCards

                                if (topHero != null) {
                                    renderDraggableModule(topHero, Modifier.fillMaxWidth())
                                }
                                if (rest.isNotEmpty()) {
                                    val colA = rest.filterIndexed { idx, _ -> idx % 2 == 0 }
                                    val colB = rest.filterIndexed { idx, _ -> idx % 2 == 1 }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            for (cardKey in colA) {
                                                renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                            }
                                        }
                                        if (colB.isNotEmpty()) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                            ) {
                                                for (cardKey in colB) {
                                                    renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            else -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    for (cardKey in visibleCards) {
                                        renderDraggableModule(cardKey, Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }

                        footer()
                    }
                }
            }
        }

        if (draggingCardId == null) decoration()

        // 自由拖拽浮层代理：跨列跟随手指丝滑移动
        val activeDragId = draggingCardId
        val origin = dragOriginRect
        if (activeDragId != null && origin != null) {
            val widthDp = with(density) { origin.width.toDp() }
            val offsetX = (origin.left - rootContainerOffset.x + dragDelta.x).roundToInt()
            val offsetY = (origin.top - rootContainerOffset.y + dragDelta.y).roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(offsetX, offsetY) }
                    .width(widthDp)
                    .graphicsLayer {
                        scaleX = 1.03f
                        scaleY = 1.03f
                        alpha = 0.94f
                    }
                    .shadow(22.dp, RevoSmoothCornerShape(RevoTheme.corners.panel)),
            ) {
                renderCardBody(activeDragId)
            }
        }
    }
}

@Composable
private fun <K : Any> EditableCardSlot(
    cardKey: K,
    isEditing: Boolean,
    isBeingDragged: Boolean,
    canHide: Boolean,
    colors: HomePalette,
    onBoundsChanged: (Rect) -> Unit,
    onHandleBoundsChanged: (Rect) -> Unit,
    onHideBoundsChanged: (Rect) -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (isEditing && !isBeingDragged) 0.988f else 1f,
        animationSpec = if (RevoTheme.motion == RevoMotion.Off) androidx.compose.animation.core.snap()
        else spring(dampingRatio = 0.8f, stiffness = 420f),
        label = "EditCardScale_$cardKey",
    )

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                onBoundsChanged(coords.boundsInRoot())
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(modifier = Modifier.alpha(if (isBeingDragged) 0.18f else 1f)) {
            content()
        }

        if (isEditing) {
            val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(
                        width = if (isBeingDragged) 2.dp else 1.25.dp,
                        color = colors.accent.copy(alpha = if (isBeingDragged) 0.85f else 0.55f),
                        shape = shape,
                    ),
            )

            if (!isBeingDragged) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(colors.panel.copy(alpha = 0.92f))
                        .border(0.75.dp, colors.accent.copy(alpha = 0.40f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                onHandleBoundsChanged(coords.boundsInRoot())
                            }
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragIndicator,
                            contentDescription = null,
                            tint = colors.subText,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    if (canHide) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .onGloballyPositioned { coords ->
                                    onHideBoundsChanged(coords.boundsInRoot())
                                }
                                .clip(CircleShape)
                                .clickable(onClick = onHide),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(Res.string.home_edit_hide_card),
                                tint = RevoTheme.colors.error,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <K : Any> HiddenCardsTray(
    hiddenCards: List<K>,
    title: @Composable (K) -> String,
    colors: HomePalette,
    backdrop: Modifier?,
    onRestoreCard: (K) -> Unit,
) {
    HomeCardSurface(
        colors = colors,
        backdrop = backdrop,
        shape = RevoSmoothCornerShape(RevoTheme.corners.panel),
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(Res.string.home_edit_hidden_tray),
                color = colors.subText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (cardKey in hiddenCards) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.14f))
                            .border(0.75.dp, colors.accent.copy(alpha = 0.35f), CircleShape)
                            .clickable { onRestoreCard(cardKey) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = title(cardKey),
                            color = colors.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
