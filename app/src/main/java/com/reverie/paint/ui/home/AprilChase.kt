// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.home

import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.CreationStatsManager
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.canPlayAprilChase
import com.reverie.paint.core.startAprilChase
import com.reverie.paint.model.AprilChaseMotion
import com.reverie.paint.model.StudioHoliday
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.AppColors
import com.reverie.paint.ui.theme.Motion
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoTextButton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

@Composable
internal fun rememberAprilChase(vm: PaintViewModel, day: String, scene: HolidayScene?): AprilChase? {
    if (scene?.day != StudioHoliday.APRIL || Motion.currentSpeed == UiAnimationSpeed.OFF) return null
    val context = LocalContext.current
    val access = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    if (access?.isTouchExplorationEnabled == true || !vm.isAppContextReady()) return null
    fun newChase() = AprilChase(scene) {
        access?.isTouchExplorationEnabled != true && vm.startAprilChase(day)
    }
    var chase by remember(vm, scene, access) {
        mutableStateOf(if (vm.canPlayAprilChase(day)) newChase() else null)
    }
    val current = chase?.takeUnless { it.finished }
    val window = LocalWindowInfo.current.containerDpSize
    if (current?.active != true && (window.width < 240.dp || window.height < 280.dp)) return null
    if (current == null) {
        // The gift menu can start a fresh game without rearming the once-a-year dock prank.
        DisposableEffect(scene, vm, access) {
            scene.onReplayChase = {
                if (access?.isTouchExplorationEnabled != true && CreationStatsManager.getTodayString() == day) {
                    chase = newChase().apply { active = true }
                }
            }
            onDispose { scene.onReplayChase = null }
        }
    }
    return current
}

internal class AprilChase(val scene: HolidayScene, val start: () -> Boolean) {
    var dock = Rect.Zero
    var bounds by mutableStateOf(Rect.Zero)
    var active by mutableStateOf(false)
    var finished by mutableStateOf(false)
    var caught by mutableStateOf(false)
        private set
    var tracking by mutableStateOf(false)
        private set
    var moving by mutableStateOf(false)
        private set
    var center by mutableStateOf(Offset.Zero)
        private set
    var velocity by mutableStateOf(Offset.Zero)
        private set
    var heldFraction by mutableFloatStateOf(0f)
        private set

    private var motion: AprilChaseMotion? = null
    private var density = 1f
    private var finger: Offset? = null
    private var launchOffset = 0f

    fun layout(area: Rect, newDensity: Float) {
        if (area.isEmpty || (bounds == area && density == newDensity)) return
        val shift = (bounds.topLeft - area.topLeft) / newDensity
        val scale = density / newDensity
        bounds = area
        density = newDensity
        val width = area.width / density
        val height = area.height / density
        motion?.let { current ->
            current.resize(width, height, scale, shift.x, shift.y)
            sync(current)
            return
        }
        val now = SystemClock.uptimeMillis()
        val origin = (dock.center - area.topLeft) / density
        val current = AprilChaseMotion(width, height, origin.x, origin.y, now)
        val dx = launchOffset / density
        current.launch(if (abs(dx) > 3f) dx / 18f else Random.nextFloat() * 2f - 1f)
        motion = current
        finger?.let { follow(it, now) }
        sync(current)
    }

    fun launch(point: Offset) {
        finger = point
        launchOffset = dock.center.x - point.x
        active = true
    }

    fun follow(point: Offset, time: Long) {
        finger = point
        val current = motion ?: return
        val local = (point - bounds.topLeft) / density
        current.point(local.x, local.y, time)
        sync(current)
    }

    fun release() {
        finger = null
        val current = motion ?: return
        current.lift()
        sync(current)
    }

    fun step(now: Long) {
        val current = motion ?: return
        current.advance(now)
        sync(current)
    }

    private fun sync(current: AprilChaseMotion) {
        center = Offset(current.x, current.y) * density
        velocity = Offset(current.vx, current.vy)
        heldFraction = current.fraction
        caught = current.caught
        tracking = current.tracking
        moving = current.moving
    }
}

/** Track the whole stroke on the node where it began, including moves outside the 48 dp dock slot. */
private fun Modifier.trackChase(chase: AprilChase, launch: ((Offset) -> Unit)? = null): Modifier =
    pointerInput(chase) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            down.consume()
            if (launch != null) {
                launch(chase.dock.topLeft + down.position)
                if (!chase.active) return@awaitEachGesture
            } else {
                chase.follow(chase.bounds.topLeft + down.position, down.uptimeMillis)
            }
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val origin = if (launch != null) chase.dock.topLeft else chase.bounds.topLeft
                    if (!change.pressed) {
                        // A regular lift may land between frames. A cancelled gesture never wins.
                        if (!change.isConsumed) chase.follow(origin + change.position, change.uptimeMillis)
                        break
                    }
                    change.consume()
                    chase.follow(origin + change.position, change.uptimeMillis)
                }
            } finally {
                chase.release()
            }
        }
    }

@Composable
internal fun AprilCreateButton(chase: AprilChase, colors: AppColors, onCreate: () -> Unit) {
    CreateButtonFace(
        colors,
        Modifier.size(HOME_DOCK_HEIGHT)
            .onGloballyPositioned { chase.dock = it.boundsInRoot() }
            .trackChase(chase) { point ->
                if (chase.start()) chase.launch(point) else onCreate()
            }
            .externalShadow(CircleShape, 15.dp, colors.accent.copy(alpha = 0.24f)),
        // Keyboard and accessibility activation bypass the touch game.
        action = Modifier.clickable(role = Role.Button) {
            if (!chase.active) onCreate()
        },
    )
}

@Composable
internal fun AprilChaseOverlay(chase: AprilChase, colors: AppColors, onCreate: () -> Unit) {
    BackHandler { chase.finished = true }
    val density = LocalDensity.current.density
    val haptic = LocalHapticFeedback.current
    val pop = remember(chase) { Animatable(0f) }
    val create by rememberUpdatedState(onCreate)
    val caught = chase.caught
    val fast = Motion.currentSpeed == UiAnimationSpeed.FAST
    LaunchedEffect(chase) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    LaunchedEffect(chase, chase.moving) {
        while (chase.moving) {
            withFrameMillis { chase.step(SystemClock.uptimeMillis()) }
        }
    }
    LaunchedEffect(chase, caught) {
        if (!caught) return@LaunchedEffect
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        pop.animateTo(1f, tween(if (fast) 100 else 460))
        delay(200)
        if (!chase.finished) {
            chase.finished = true
            create()
        }
    }

    Box(
        Modifier.fillMaxSize().safeDrawingPadding()
            .onGloballyPositioned { chase.layout(it.boundsInRoot(), density) },
    ) {
        // Swallow missed taps here so they never open the artwork under the moving button.
        Box(Modifier.matchParentSize().trackChase(chase))
        if (!chase.bounds.isEmpty) {
            ChaseRing(chase, pop, Modifier.matchParentSize())
            CreateButtonFace(
                colors,
                Modifier.size(HOME_DOCK_HEIGHT).graphicsLayer {
                    translationX = chase.center.x - size.width / 2
                    translationY = chase.center.y - size.height / 2
                    val tilt = if (caught) 0f else (chase.velocity.x / 480f).coerceIn(-1f, 1f)
                    val bounce = sin(PI.toFloat() * pop.value)
                    scaleX = 1.14f + abs(tilt) * 0.12f + bounce * 0.16f
                    scaleY = 1.14f - abs(tilt) * 0.06f + bounce * 0.16f
                    rotationZ = tilt * 18f
                }.externalShadow(CircleShape, 15.dp, colors.accent.copy(alpha = 0.5f)),
            )
        }
        val message = if (caught) R.string.holiday_chase_caught else R.string.holiday_chase_start
        Row(
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(12.dp)
                .width(260.dp)
                .externalShadow(CircleShape, 18.dp, colors.canvasShadow)
                .background(colors.panel, CircleShape)
                .border(1.dp, colors.hairline, CircleShape)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(message),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 9.dp),
                color = colors.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                textAlign = TextAlign.Center, maxLines = 2,
            )
            if (!caught) {
                VerticalDivider(modifier = Modifier.height(18.dp), color = colors.hairline)
                RevoTextButton(
                    modifier = Modifier.widthIn(min = 88.dp),
                    containerColor = Color.Transparent, contentColor = colors.text,
                    onClick = {
                        chase.finished = true
                        onCreate()
                    },
                ) {
                    Icon(Icons.Rounded.Flag, null, Modifier.size(16.dp))
                    Text(stringResource(R.string.holiday_chase_skip), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ChaseRing(
    chase: AprilChase,
    pop: Animatable<Float, *>,
    modifier: Modifier,
) {
    val inks = chase.scene.inks
    val density = LocalDensity.current.density
    val edge = remember(density) { Stroke(1.5f * density) }
    val meter = remember(density) { Stroke(4f * density, cap = StrokeCap.Round) }
    Canvas(modifier) {
        val center = chase.center
        if (chase.caught) {
            val t = pop.value
            drawCircle(inks[5], (36f + t * 38f) * density, center, 1f - t, style = meter)
        } else if (chase.tracking) {
            val radius = 37.dp.toPx()
            drawCircle(inks[1], radius, center, 0.8f, style = meter)
            drawArc(
                color = inks[5], startAngle = -90f, sweepAngle = 360f * chase.heldFraction,
                useCenter = false, topLeft = center - Offset(radius, radius),
                size = Size(radius * 2f, radius * 2f), style = meter,
            )
        } else {
            drawCircle(inks[5], 33.dp.toPx(), center, 0.9f, style = edge)
        }
    }
}
