/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.home.book3d

import com.reverie.paint.ui.components.NumberInputSpec
import com.reverie.paint.ui.components.PaintNumberField
import com.reverie.paint.ui.components.paintNumberPad
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.reverie.paint.R
import com.reverie.paint.model.Book3dLayout
import com.reverie.paint.model.Book3dSlot
import com.reverie.paint.model.Book3dSlotKind
import com.reverie.paint.model.Book3dTurnTransition
import com.reverie.paint.model.Project
import com.reverie.paint.model.bookSlots
import com.reverie.paint.ui.home.homeLiquidGlassSurface
import com.reverie.paint.ui.home.rememberThumbnail
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton

/**
 * 画集 3D 翻页浏览: 把画集里的作品当成一本实体画册, 单指拖拽翻页, 双指转视角, 捏合缩放, 点页面直接打开作品。
 */
@Composable
internal fun AlbumBook3dOverlay(
    albumName: String,
    projects: List<Project>,
    onClose: () -> Unit,
    onOpenProject: (Project) -> Unit,
) {
    val colors = Theme.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slots = remember(projects) { bookSlots(projects.size, withCover = true) }
    val layout = remember(slots) { Book3dLayout(slots.size) }
    val paperAspect = remember(projects) { Book3dLayout.paperAspect(projects.map { it.width to it.height }) }
    val surface = remember { Book3dSurfaceView(context) }
    val renderer = surface.renderer
    val session = remember(projects, slots, layout, paperAspect, surface) {
        Book3dSession(projects, slots, layout, paperAspect, surface, scope)
    }

    // 整理页序时书先收起来
    var arranging by remember { mutableStateOf(false) }

    // 书的背景跟随主题底色, 与画廊其余页面保持一致
    LaunchedEffect(renderer, colors.bg) {
        renderer.clearColor = floatArrayOf(colors.bg.red, colors.bg.green, colors.bg.blue)
        surface.requestRender()
    }

    DisposableEffect(surface, session) {
        surface.onSurfaceReady = { session.onSurfaceReady() }
        surface.onFailure = { session.onFailure(it) }
        onDispose {
            surface.onSurfaceReady = null
            surface.onFailure = null
            session.release()
            surface.shutdown()
        }
    }

    LaunchedEffect(session) { session.start() }

    LaunchedEffect(session.transition) {
        val transition = session.transition ?: return@LaunchedEffect
        var completed = false
        try {
            while (true) {
                withFrameNanos { }
                val now = System.nanoTime()
                session.applyTurn(transition.valueAt(now))
                // 兜底: 无论如何都不允许一次翻页悬在半空
                if (transition.isComplete(now) || now - transition.startedAtNanos > TURN_WATCHDOG_NANOS) {
                    completed = true
                    break
                }
            }
        } finally {
            session.finishTurn(if (completed) transition.destination else null)
        }
    }

    LaunchedEffect(session.autoPlay) {
        if (!session.autoPlay) return@LaunchedEffect
        while (session.autoPlay) {
            delay(AUTOPLAY_INTERVAL_MS)
            if (!session.autoPlay) break
            if (!session.jump(1)) session.autoPlay = false
        }
    }

    BackHandler(enabled = true, onBack = { if (arranging) arranging = false else onClose() })

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        if (projects.isEmpty()) {
            Book3dEmptyState(onClose = onClose)
            return@Box
        }

        AndroidView(
            factory = { surface },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(session) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var orbiting = false
                        var moved = false
                        var lastPosition = down.position
                        var orbitOrigin = Offset.Zero
                        var yawBase = 0f
                        var pitchBase = 0f
                        var zoomBase = 1f
                        var spanBase = 0f
                        var lastMoveX = down.position.x
                        var lastMoveAt = System.nanoTime()
                        var velocity = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                val centroid = pressed.fold(Offset.Zero) { acc, change -> acc + change.position } /
                                    pressed.size.toFloat()
                                val span = (pressed[0].position - pressed[1].position).getDistance()
                                if (!orbiting) {
                                    // 第二根手指加入: 放弃正在进行的翻页拖拽, 转入转视角
                                    orbiting = true
                                    session.cancelDrag()
                                    orbitOrigin = centroid
                                    yawBase = session.yaw
                                    pitchBase = session.pitch
                                    zoomBase = session.zoom
                                    spanBase = span
                                }
                                session.orbit(
                                    yaw = yawBase + (centroid.x - orbitOrigin.x) * ORBIT_SENSITIVITY,
                                    pitch = pitchBase + (centroid.y - orbitOrigin.y) * ORBIT_SENSITIVITY,
                                    zoom = if (spanBase > 0f) zoomBase * span / spanBase else zoomBase,
                                )
                                moved = true
                            } else if (!orbiting) {
                                val change = pressed[0]
                                lastPosition = change.position
                                if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    moved = true
                                }
                                if (moved) {
                                    val now = System.nanoTime()
                                    velocity = (change.position.x - lastMoveX) /
                                        max(1L, now - lastMoveAt).toFloat() * NANOS_PER_SECOND
                                    lastMoveX = change.position.x
                                    lastMoveAt = now
                                    session.drag(lastPosition.x - down.position.x, size.width, finished = false)
                                }
                            }
                            event.changes.forEach { it.consume() }
                        }
                        if (orbiting) return@awaitEachGesture
                        if (moved) {
                            // 松手前停顿过就当静止, 否则会把很久以前的速度算进来
                            val idle = (System.nanoTime() - lastMoveAt) / NANOS_PER_SECOND
                            session.drag(
                                lastPosition.x - down.position.x,
                                size.width,
                                finished = true,
                                velocityPxPerSecond = if (idle > IDLE_SECONDS) 0f else velocity,
                            )
                        } else {
                            val slot = session.pageAt(lastPosition.x, lastPosition.y, size.width, size.height)
                            session.projectAt(slot)?.let(onOpenProject)
                        }
                    }
                },
        )

        Book3dToolbar(
            albumName = albumName,
            opening = session.opening,
            openingCount = layout.openings.size,
            canTurn = { target -> session.canTurn(target) },
            isTurning = session.isTurning,
            loading = session.loading,
            autoPlay = session.autoPlay,
            gutter = session.gutter,
            grain = session.grain,
            onClose = onClose,
            onPrev = { session.jump(-1) },
            onNext = { session.jump(1) },
            onJump = { session.goTo(it) },
            onToggleAutoPlay = { session.autoPlay = !session.autoPlay },
            onResetView = { session.resetView() },
            onGutter = { session.setGutterCurvature(it) },
            onGrain = { session.applyGrain(it) },
            onArrange = {
                session.autoPlay = false
                arranging = true
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        Book3dCaption(
            leftName = session.labelAt(layout.face(session.opening, true)),
            rightName = session.labelAt(layout.face(session.opening, false)),
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        Book3dStatus(
            loading = session.loading,
            errorText = session.errorText,
            onRetry = { session.reload() },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        if (arranging) {
            Book3dArrangePanel(
                artworks = session.artworks(),
                onMove = { from, to -> session.reorder(from, to) },
                onDone = { arranging = false },
            )
        }
    }
}

@Composable
private fun Book3dToolbar(
    albumName: String,
    opening: Int,
    openingCount: Int,
    canTurn: (Int) -> Boolean,
    isTurning: Boolean,
    loading: Boolean,
    autoPlay: Boolean,
    gutter: Float,
    grain: Float,
    onClose: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onJump: (Int) -> Unit,
    onToggleAutoPlay: () -> Unit,
    onResetView: () -> Unit,
    onGutter: (Float) -> Unit,
    onGrain: (Float) -> Unit,
    onArrange: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val focusManager = LocalFocusManager.current
    val isWide = LocalConfiguration.current.screenWidthDp >= 600
    var pageInput by remember(opening) { mutableStateOf((opening + 1).toString()) }
    val closeDesc = stringResource(R.string.common_close)
    val prevDesc = stringResource(R.string.book3d_prev)
    val nextDesc = stringResource(R.string.book3d_next)
    val jumpDesc = stringResource(R.string.book3d_jump)
    val autoPlayDesc = stringResource(R.string.book3d_autoplay)
    val resetDesc = stringResource(R.string.book3d_reset_view)
    val gutterLabel = stringResource(R.string.book3d_gutter)
    val grainLabel = stringResource(R.string.book3d_grain)
    val arrangeDesc = stringResource(R.string.book3d_arrange)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .height(44.dp)
                .homeLiquidGlassSurface(colors = colors, shape = CircleShape)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PaintingIconButton(icon = R.drawable.ic_x, description = closeDesc, onClick = onClose)

            Text(
                text = albumName,
                color = colors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 6.dp),
            )

            PaintingIconButton(
                icon = R.drawable.ic_arrow_left,
                description = prevDesc,
                onClick = onPrev,
                enabled = !isTurning && !loading && canTurn(opening - 1),
            )

            Box(
                modifier = Modifier
                    .width(46.dp)
                    .height(28.dp)
                    .background(colors.panelHi, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (paintNumberPad != null) {
                    PaintNumberField(
                        NumberInputSpec(pageInput, 1.0..openingCount.coerceAtLeast(1).toDouble()),
                        Modifier.fillMaxWidth().height(28.dp),
                    ) { onJump(it.toInt() - 1) }
                } else BasicTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter(Char::isDigit).take(4) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            pageInput.toIntOrNull()?.let { onJump(it - 1) }
                            focusManager.clearFocus()
                        },
                    ),
                    textStyle = TextStyle(
                        color = colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        fontFeatureSettings = "tnum",
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                text = "/ $openingCount",
                color = colors.subText,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.padding(end = 2.dp),
            )

            PaintingIconButton(
                icon = R.drawable.ic_chevron,
                description = nextDesc,
                onClick = onNext,
                enabled = !isTurning && !loading && canTurn(opening + 1),
            )

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(colors.subText.copy(alpha = 0.28f)),
            )

            if (isWide) {
                Text(
                    text = gutterLabel,
                    color = colors.subText,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
                RevoSlider(
                    value = gutter,
                    onValueChange = onGutter,
                    valueRange = 0f..MAX_GUTTER,
                    modifier = Modifier.width(88.dp).height(20.dp),
                )
                Text(
                    text = grainLabel,
                    color = colors.subText,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
                RevoSlider(
                    value = grain,
                    onValueChange = onGrain,
                    valueRange = 0f..1f,
                    modifier = Modifier.width(88.dp).height(20.dp),
                )
            }

            PaintingIconButton(
                icon = if (autoPlay) R.drawable.ic_pause else R.drawable.ic_play,
                description = autoPlayDesc,
                onClick = onToggleAutoPlay,
                selected = autoPlay,
                enabled = openingCount > 1,
            )

            PaintingIconButton(icon = R.drawable.ic_rotate_ccw, description = resetDesc, onClick = onResetView)

            PaintingIconButton(
                icon = R.drawable.ic_move,
                description = arrangeDesc,
                onClick = onArrange,
                enabled = openingCount > 1,
            )
        }
    }
}

@Composable
private fun Book3dCaption(leftName: String, rightName: String, modifier: Modifier = Modifier) {
    val colors = Theme.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 32.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        listOf(leftName, rightName).forEach { name ->
            Text(
                text = name,
                color = colors.subText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Book3dStatus(
    loading: Boolean,
    errorText: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    if (!loading && errorText == null) return
    val loadingText = stringResource(R.string.book3d_loading)
    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 56.dp)
            .homeLiquidGlassSurface(colors = colors, shape = CircleShape)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = errorText ?: loadingText,
            color = if (errorText != null) colors.error else colors.subText,
            fontSize = 12.sp,
        )
        if (errorText != null) {
            RevoTextButton(onClick = onRetry) { Text(stringResource(R.string.book3d_retry), fontSize = 12.sp) }
        }
    }
}

@Composable
private fun Book3dEmptyState(onClose: () -> Unit) {
    val colors = Theme.current
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .homeLiquidGlassSurface(colors = colors, shape = CircleShape)
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.book3d_empty),
                color = colors.subText,
                fontSize = 13.sp,
            )
            RevoTextButton(onClick = onClose) { Text(stringResource(R.string.common_close), fontSize = 13.sp) }
        }
    }
}

/**
 * 整理页序与封面: 交互对齐图层面板 —— 长按把卡片拎起来跟随手指, 其余格子留在原位,
 * 落点用空位指示; 点按一格设为封面。只改 3D 翻页的排列, 不动画集里的真实文件。
 */
@Composable
private fun Book3dArrangePanel(
    artworks: List<Project>,
    onMove: (Int, Int) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Theme.current
    val density = LocalDensity.current
    val shape = RoundedCornerShape(Theme.corners.sm)
    val cellBounds = remember { mutableStateMapOf<String, Rect>() }
    var panelOrigin by remember { mutableStateOf(Offset.Zero) }
    var gridOrigin by remember { mutableStateOf(Offset.Zero) }
    var draggingPath by remember { mutableStateOf<String?>(null) }
    var dropSlot by remember { mutableIntStateOf(-1) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var grabOffset by remember { mutableStateOf(Offset.Zero) }
    var cellSize by remember { mutableStateOf(Size.Zero) }
    var tilt by remember { mutableFloatStateOf(0f) }
    var lastFingerX by remember { mutableFloatStateOf(0f) }
    val tiltAngle by animateFloatAsState(
        targetValue = tilt,
        animationSpec = Motion.springSpec(dampingRatio = 1f, stiffness = 900f),
        label = "book3dDragTilt",
    )

    // 手指停住后纸片回正 (与图层拖拽卡片一致的手感)
    LaunchedEffect(finger) {
        val dx = finger.x - lastFingerX
        lastFingerX = finger.x
        tilt = (dx * 0.18f).coerceIn(-4f, 4f)
        delay(55)
        tilt = 0f
    }

    // 被拎走的那格从网格里消失, 剩下的格子留在原位; 落点用空位表示
    val remaining = remember(artworks, draggingPath) {
        if (draggingPath == null) artworks else artworks.filter { it.filePath != draggingPath }
    }
    val displayList: List<Project?> = remember(remaining, dropSlot) {
        if (dropSlot < 0) {
            remaining
        } else {
            buildList<Project?> {
                remaining.forEachIndexed { index, item ->
                    if (index == dropSlot) add(null)
                    add(item)
                }
                if (dropSlot >= remaining.size) add(null)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .onGloballyPositioned { panelOrigin = it.boundsInRoot().topLeft },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.book3d_arrange),
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                RevoTextButton(onClick = onDone, primary = true) { Text(stringResource(R.string.common_done)) }
            }

            Text(
                text = stringResource(R.string.book3d_arrange_hint),
                color = colors.subText,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                userScrollEnabled = draggingPath == null,
                modifier = Modifier
                    .weight(1f)
                    .onGloballyPositioned { gridOrigin = it.boundsInRoot().topLeft }
                    .pointerInput(artworks) {
                        var draggedPath: String? = null
                        var draggedIndex = -1
                        detectDragGesturesAfterLongPress(
                            onDragStart = { offset ->
                                val point = gridOrigin + offset
                                val hit = cellBounds.entries.firstOrNull { it.value.contains(point) }
                                val path = hit?.key?.takeIf { it != PLACEHOLDER_KEY }
                                val index = path?.let { artworks.indexOfFirst { item -> item.filePath == it } } ?: -1
                                if (path == null || index < 0) return@detectDragGesturesAfterLongPress
                                draggedPath = path
                                draggedIndex = index
                                draggingPath = path
                                finger = point
                                grabOffset = point - hit!!.value.topLeft
                                cellSize = hit.value.size
                                dropSlot = index
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val path = draggedPath ?: return@detectDragGesturesAfterLongPress
                                finger = gridOrigin + change.position
                                val hit = cellBounds.entries.firstOrNull {
                                    it.key != path && it.value.contains(finger)
                                }
                                if (hit == null || hit.key == PLACEHOLDER_KEY) return@detectDragGesturesAfterLongPress
                                val index = artworks.indexOfFirst { it.filePath == hit.key }
                                if (index < 0) return@detectDragGesturesAfterLongPress
                                // 落点按"手指在格子里的左右半边"决定插到这一格之前还是之后
                                val fraction = (finger.x - hit.value.left) / hit.value.width.coerceAtLeast(1f)
                                val slot = if (fraction < 0.5f) index else index + 1
                                dropSlot = if (index > draggedIndex) slot - 1 else slot
                            },
                            onDragEnd = {
                                if (draggedIndex >= 0 && dropSlot >= 0) onMove(draggedIndex, dropSlot)
                                draggedPath = null
                                draggedIndex = -1
                                draggingPath = null
                                dropSlot = -1
                            },
                            onDragCancel = {
                                draggedPath = null
                                draggedIndex = -1
                                draggingPath = null
                                dropSlot = -1
                            },
                        )
                    },
            ) {
                itemsIndexed(
                    displayList,
                    key = { index, item -> item?.filePath ?: "$PLACEHOLDER_KEY$index" },
                ) { _, item ->
                    if (item == null) {
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .onGloballyPositioned { cellBounds[PLACEHOLDER_KEY] = it.boundsInRoot() }
                                .clip(shape)
                                .background(colors.accent.copy(alpha = 0.14f))
                                .border(2.dp, colors.accent, shape),
                        )
                    } else {
                        val thumb = rememberThumbnail(item.previewPath, item.lastModified)
                        val ordinal = remaining.indexOfFirst { it.filePath == item.filePath } + 1
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .onGloballyPositioned { cellBounds[item.filePath] = it.boundsInRoot() }
                                .clip(shape)
                                .background(colors.panelHi),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(5.dp)
                                    .background(colors.accent, CircleShape)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "$ordinal",
                                    color = colors.onAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 跟随手指的悬浮卡片
        val dragged = artworks.firstOrNull { it.filePath == draggingPath }
        if (dragged != null && cellSize != Size.Zero) {
            val thumb = rememberThumbnail(dragged.previewPath, dragged.lastModified)
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (finger.x - grabOffset.x - panelOrigin.x).roundToInt(),
                            (finger.y - grabOffset.y - panelOrigin.y).roundToInt(),
                        )
                    }
                    .size(
                        width = with(density) { cellSize.width.toDp() },
                        height = with(density) { cellSize.height.toDp() },
                    )
                    .graphicsLayer {
                        scaleX = 1.05f
                        scaleY = 1.05f
                        rotationZ = tiltAngle
                    }
                    .shadow(14.dp, shape)
                    .clip(shape)
                    .background(colors.panelHi),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * 一次浏览会话: 持有翻页状态、贴图缓存与加载调度。渲染参数直接写给渲染器, 界面只读这里的状态。
 */
@Stable
private class Book3dSession(
    projects: List<Project>,
    private val slots: List<Book3dSlot>,
    val layout: Book3dLayout,
    private val paperAspect: Float,
    private val surface: Book3dSurfaceView,
    private val scope: CoroutineScope,
) {
    private val renderer: Book3dRenderer get() = surface.renderer

    /** 当前页序 (只影响 3D 翻页的排列, 不动画集里的真实文件) */
    private var projects by mutableStateOf(projects)

    var opening by mutableIntStateOf(0)
        private set
    var isTurning by mutableStateOf(false)
        private set
    var loading by mutableStateOf(true)
        private set
    var errorText by mutableStateOf<String?>(null)
        private set
    var autoPlay by mutableStateOf(false)
    var gutter by mutableFloatStateOf(DEFAULT_GUTTER)
        private set
    var grain by mutableFloatStateOf(DEFAULT_GRAIN)
        private set
    var transition by mutableStateOf<Book3dTurnTransition?>(null)
        private set

    val yaw: Float get() = renderer.yaw
    val pitch: Float get() = renderer.pitch
    val zoom: Float get() = renderer.zoom

    private val loaded = mutableStateListOf<Int>()
    private val uploaded = HashSet<Int>()
    private val cache = Book3dPageCache()
    private var loadJob: Job? = null

    fun start() {
        renderer.layout = layout
        renderer.noneSlots = slots.mapIndexedNotNull { index, slot ->
            index.takeIf { slot.kind == Book3dSlotKind.NONE }
        }.toSet()
        renderer.paperAspect = paperAspect
        renderer.gutterCurvature = gutter
        renderer.grain = grain
        renderer.opening = opening
        renderer.turn = 0f
        surface.requestRender()
    }

    /** 这一格放的是哪幅作品; 空白页与"没有纸"的位置返回 null */
    fun projectAt(slot: Int): Project? {
        val current = slots.getOrNull(slot) ?: return null
        return if (current.kind == Book3dSlotKind.ARTWORK) projects.getOrNull(current.artworkIndex) else null
    }

    fun artworks(): List<Project> = projects

    /** 调整页序: 只改 3D 翻页的排列, 画集里的文件顺序不动; 排在最前面的那幅就是封面 */
    fun reorder(from: Int, to: Int) {
        if (from == to || from !in projects.indices || to !in projects.indices) return
        val reordered = projects.toMutableList()
        reordered.add(to, reordered.removeAt(from))
        projects = reordered
        // 页序变了, 每一格对应的贴图都要重新生成
        slots.forEachIndexed { index, slot ->
            if (slot.kind != Book3dSlotKind.ARTWORK) return@forEachIndexed
            if (cache.remove(index) != null) {
                postDelete(index)
                uploaded.remove(index)
                loaded.remove(index)
            }
        }
        reload()
    }

    fun labelAt(slot: Int): String =
        projectAt(slot)?.name.orEmpty()

    /** EGL 上下文就绪 (或重建): 旧的贴图句柄全部作废, 重新把缓存里的位图传上去 */
    fun onSurfaceReady() {
        loaded.clear()
        uploaded.clear()
        renderer.postClear()
        surface.requestRender()
        reload()
    }

    fun onFailure(reason: String) {
        errorText = reason
        loading = false
    }

    fun release() {
        loadJob?.cancel()
        loadJob = null
        cache.clear()
        loaded.clear()
        uploaded.clear()
    }

    fun canTurn(target: Int): Boolean {
        if (target !in layout.openings.indices) return false
        return layout.dependencies(opening).all { loaded.contains(it) } &&
            layout.dependencies(target).all { loaded.contains(it) }
    }

    fun jump(delta: Int): Boolean {
        val target = opening + delta
        if (isTurning || !canTurn(target)) return false
        animate(to = if (delta > 0) 1f else -1f, destination = target, fromRest = true)
        return true
    }

    fun goTo(index: Int) {
        val next = index.coerceIn(0, max(0, layout.openings.size - 1))
        if (next == opening || isTurning) return
        opening = next
        renderer.opening = next
        renderer.turn = 0f
        surface.requestRender()
        reload()
    }

    /** 向左拖 = 向后翻: 右页被拉向左边, 露出下一对开 */
    fun drag(distance: Float, viewWidth: Int, finished: Boolean, velocityPxPerSecond: Float = 0f) {
        if (isTurning) return
        val span = max(MIN_DRAG_WIDTH, viewWidth * DRAG_WIDTH_FRACTION)
        val progress = -distance / span
        val target = opening + if (progress > 0f) 1 else -1
        if (!canTurn(target)) {
            if (finished) cancelDrag() else {
                renderer.turn = 0f
                surface.requestRender()
            }
            return
        }
        renderer.turn = progress.coerceIn(-MAX_DRAG_TURN, MAX_DRAG_TURN)
        if (finished) {
            // 甩得够快就算没拖过阈值也翻过去, 慢速松手则从静止起步, 避免松手瞬间速度突变
            val velocity = -velocityPxPerSecond / span
            val flicked = abs(velocity) > FLICK_TURN_PER_SECOND
            val advance = abs(progress) > DRAG_COMMIT_THRESHOLD || flicked
            animate(
                to = if (!advance) 0f else if (progress > 0f) 1f else -1f,
                destination = if (advance) target else null,
                fromRest = !flicked,
            )
        }
        surface.requestRender()
    }

    fun cancelDrag() {
        if (isTurning || renderer.turn == 0f) return
        animate(to = 0f, destination = null, fromRest = true)
    }

    private fun animate(to: Float, destination: Int?, fromRest: Boolean) {
        if (isTurning) {
            Log.w(TAG, "翻页被忽略: 上一次翻页还没结束")
            return
        }
        transition = Book3dTurnTransition(renderer.turn, to, System.nanoTime(), destination, fromRest)
        isTurning = true
        Log.i(TAG, "翻页开始 from=${renderer.turn} to=$to dest=$destination fromRest=$fromRest")
    }

    fun applyTurn(value: Float) {
        renderer.turn = value
        surface.requestRender()
    }

    fun finishTurn(destination: Int?) {
        Log.i(TAG, "翻页结束 dest=$destination")
        renderer.turn = 0f
        transition = null
        isTurning = false
        if (destination != null) {
            opening = destination
            renderer.opening = destination
            reload()
        }
        surface.requestRender()
    }

    fun orbit(yaw: Float, pitch: Float, zoom: Float) {
        renderer.yaw = yaw.coerceIn(-MAX_YAW, MAX_YAW)
        renderer.pitch = pitch.coerceIn(-MAX_YAW, MAX_PITCH)
        renderer.zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        surface.requestRender()
    }

    fun resetView() {
        renderer.yaw = 0f
        renderer.pitch = Book3dRenderer.DEFAULT_PITCH
        renderer.zoom = 1f
        surface.requestRender()
    }

    fun setGutterCurvature(value: Float) {
        gutter = value.coerceIn(0f, MAX_GUTTER)
        renderer.gutterCurvature = gutter
        surface.requestRender()
    }

    /** 纸纹强度: 0 = 光滑铜版纸, 越大纸纤维越明显 */
    fun applyGrain(value: Float) {
        grain = value.coerceIn(0f, 1f)
        renderer.grain = grain
        surface.requestRender()
    }

    /** 屏幕坐标 → 当前对开里的页码 (点在书外返回 [Book3dLayout.BLANK]) */
    fun pageAt(x: Float, y: Float, width: Int, height: Int): Int {
        if (isTurning || width <= 0 || height <= 0) return Book3dLayout.BLANK
        val aspect = width.toFloat() / height.toFloat()
        val fit = min(0.82f * aspect, 1.65f / paperAspect) * renderer.zoom
        val ndcX = (x / width) * 2f - 1f
        val ndcY = 1f - (y / height) * 2f
        // 屏幕点是透视投影, 先按纸面深度迭代几次把透视收缩抵消掉, 再按相反的旋转还原回纸面坐标
        val cosYaw = cos(renderer.yaw)
        val cosPitch = cos(renderer.pitch)
        if (abs(cosYaw) < 1e-4f || abs(cosPitch) < 1e-4f) return Book3dLayout.BLANK
        var pageX = 0f
        var pageY = 0f
        var depth = 0f
        repeat(3) {
            val perspective = (PERSPECTIVE_DISTANCE - depth) / PERSPECTIVE_DISTANCE
            val bookX = ndcX * aspect / fit * perspective
            val bookY = ndcY / fit * perspective
            pageX = bookX / cosYaw
            pageY = (bookY - bookX * (sin(renderer.yaw) / cosYaw) * sin(renderer.pitch)) / cosPitch
            depth = pageY * sin(renderer.pitch) - pageX * sin(renderer.yaw) * cosPitch
        }
        if (abs(pageX) > 1f || abs(pageY) > 0.5f * paperAspect) return Book3dLayout.BLANK
        return layout.face(opening, left = pageX < 0f)
    }

    fun reload() {
        loadJob?.cancel()
        loadJob = scope.launch {
            loading = true
            errorText = null
            val lastOpening = layout.openings.size - 1
            if (lastOpening < 0) {
                loading = false
                return@launch
            }
            val nearOpenings = listOf(opening, opening + 1, opening - 1).filter { it in 0..lastOpening }
            val nearPages = nearOpenings.flatMap { layout.dependencies(it) }.toSet()
            val farPages = (max(0, opening - FAR_RANGE)..min(lastOpening, opening + FAR_RANGE))
                .flatMap { layout.dependencies(it) }
                .toSet() - nearPages
            cache.pinned = nearPages + farPages
            cache.evictOutside(nearPages + farPages) { page ->
                postDelete(page)
                uploaded.remove(page)
                loaded.remove(page)
            }
            try {
                nearPages.forEach { loadPage(it, Book3dPageLoader.NEAR_MAX_DIM) }
                loading = false
                farPages.forEach { loadPage(it, Book3dPageLoader.FAR_MAX_DIM) }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                errorText = t.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }

    private suspend fun loadPage(slot: Int, maxDim: Int) {
        val kind = slots.getOrNull(slot)?.kind ?: return
        // 空白页与"这里没有纸"都不需要贴图, 渲染层直接用白纸
        if (kind != Book3dSlotKind.ARTWORK) {
            if (!loaded.contains(slot)) loaded.add(slot)
            return
        }
        val cached = cache.get(slot)
        if (cached != null && cached.maxDim >= maxDim) {
            // 同一个 EGL 上下文里已经传过这张贴图就别重传, 否则每次翻页都会把整本书重传一遍
            if (uploaded.add(slot)) postUpload(slot, cached.bitmap)
            if (!loaded.contains(slot)) loaded.add(slot)
            return
        }
        val bitmap = withContext(Dispatchers.IO) {
            projects.getOrNull(slots[slot].artworkIndex)?.let { Book3dPageLoader.loadPage(it, paperAspect, maxDim) }
        }
        // 解码失败也要算就绪: 渲染层会退回成一张空白纸, 不能让一本坏图集翻不动
        if (bitmap == null) {
            if (!loaded.contains(slot)) loaded.add(slot)
            return
        }
        cache.put(slot, bitmap, maxDim) { evicted ->
            postDelete(evicted)
            uploaded.remove(evicted)
            loaded.remove(evicted)
        }
        uploaded.add(slot)
        postUpload(slot, bitmap)
        if (!loaded.contains(slot)) loaded.add(slot)
    }

    // 贴图命令进队列后必须主动要一帧, 否则渲染线程一直阻塞在等待里, 屏幕会停在旧画面
    private fun postUpload(page: Int, bitmap: Bitmap) {
        renderer.postUpload(page, bitmap)
        surface.requestRender()
    }

    private fun postDelete(page: Int) {
        renderer.postDelete(page)
        surface.requestRender()
    }
}

/**
 * 页面位图的 LRU 缓存: 只负责控制常驻内存, 淘汰时通知外部删掉对应的 GL 贴图。
 *
 * [pinned] 里的页码永远不会被预算淘汰 —— 否则刚加载好的当前对开会被后来居上的页面挤掉,
 * 表现就是"翻到某一页那页突然变空白, 翻页按钮全灰"。
 */
private class Book3dPageCache(private val budgetBytes: Int = 128 * 1024 * 1024) {

    class Entry(val bitmap: Bitmap, val maxDim: Int, val bytes: Int)

    private val entries = LinkedHashMap<Int, Entry>(32, 0.75f, true)
    private var usedBytes = 0

    /** 当前这一轮加载需要的页码 */
    var pinned: Set<Int> = emptySet()

    fun get(page: Int): Entry? = entries[page]

    fun remove(page: Int): Entry? {
        val entry = entries.remove(page) ?: return null
        usedBytes -= entry.bytes
        return entry
    }

    fun put(page: Int, bitmap: Bitmap, maxDim: Int, onEvict: (Int) -> Unit) {
        entries.remove(page)?.let { usedBytes -= it.bytes }
        val bytes = bitmap.width * bitmap.height * 4
        entries[page] = Entry(bitmap, maxDim, bytes)
        usedBytes += bytes
        val iterator = entries.entries.iterator()
        while (usedBytes > budgetBytes && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key in pinned) continue
            iterator.remove()
            usedBytes -= entry.value.bytes
            onEvict(entry.key)
        }
    }

    fun evictOutside(keep: Set<Int>, onEvict: (Int) -> Unit) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key in keep) continue
            iterator.remove()
            usedBytes -= entry.value.bytes
            onEvict(entry.key)
        }
    }

    fun clear() {
        entries.clear()
        usedBytes = 0
    }
}

private const val DEFAULT_GUTTER = 0.12f
private const val MAX_GUTTER = 0.4f
private const val DEFAULT_GRAIN = 0.1f
private const val PERSPECTIVE_DISTANCE = 4.2f
private const val FAR_RANGE = 6
private const val AUTOPLAY_INTERVAL_MS = 2600L
private const val ORBIT_SENSITIVITY = 0.005f
private const val MAX_YAW = 1.05f
private const val MAX_PITCH = 0.65f
private const val MIN_ZOOM = 0.4f
private const val MAX_ZOOM = 4f
private const val DRAG_WIDTH_FRACTION = 0.55f
private const val MIN_DRAG_WIDTH = 100f
private const val MAX_DRAG_TURN = 0.999f
private const val DRAG_COMMIT_THRESHOLD = 0.3f
private const val FLICK_TURN_PER_SECOND = 1.2f
private const val NANOS_PER_SECOND = 1_000_000_000f
private const val IDLE_SECONDS = 0.08f
private const val TURN_WATCHDOG_NANOS = 3_000_000_000L
private const val TAG = "ReverieBook3d"
private const val PLACEHOLDER_KEY = "\u0000book3d-placeholder"
