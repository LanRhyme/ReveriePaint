// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.NudgeAcceleration
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.time.TimeSource

@Composable
fun PaintingTransformNudgeToggle(active: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    PaintingToolActionButton(
        icon = painterResource(Res.drawable.ic_move), label = stringResource(Res.string.transform_nudge),
        active = active, showLabel = !compact, onClick = onClick,
    )
}

/** A tap moves one document pixel. Holding an arrow accelerates within the same undo step. */
@Composable
fun PaintingTransformNudge(
    onPressStart: () -> Unit,
    onNudge: (dx: Float, dy: Float) -> Unit,
    onPressEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    @Composable
    fun Arrow(label: StringResource, rotation: Float, dx: Float, dy: Float) {
        val source = remember { MutableInteractionSource() }
        val scope = rememberCoroutineScope()
        val start by rememberUpdatedState(onPressStart)
        val step by rememberUpdatedState(onNudge)
        val finish by rememberUpdatedState(onPressEnd)
        val focused = LocalWindowInfo.current.isWindowFocused
        Box(
            Modifier.size(34.dp)
                .pressScale(source, pressedScale = 0.86f)
                .liquidLean(source, maxOffset = 3.dp)
                .clip(CircleShape)
                .background(RevoTheme.colors.panelHi)
                .liquidHighlight(source, Color.Unspecified, radius = 20.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick {
                        start()
                        step(dx, dy)
                        finish()
                        true
                    }
                }
                .pointerInput(focused) {
                    if (!focused) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) {
                            return@awaitEachGesture
                        }
                        down.consume()
                        val press = PressInteraction.Press(down.position)
                        source.tryEmit(press)
                        val mark = TimeSource.Monotonic.markNow()
                        start()
                        step(dx, dy)
                        val repeat = scope.launch {
                            delay(NudgeAcceleration.INITIAL_REPEAT_DELAY_MS)
                            while (true) {
                                val amount = NudgeAcceleration.stepPxForHoldMs(mark.elapsedNow().inWholeMilliseconds)
                                step(dx * amount, dy * amount)
                                delay(NudgeAcceleration.REPEAT_INTERVAL_MS)
                            }
                        }
                        var released = false
                        try {
                            val up = waitForUpOrCancellation()
                            up?.consume()
                            released = up != null
                        } finally {
                            repeat.cancel()
                            finish()
                            source.tryEmit(
                                if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press),
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(Res.drawable.ic_chevron), stringResource(label),
                Modifier.size(18.dp).rotate(rotation), tint = RevoTheme.colors.icon,
            )
        }
    }
    Column(
        modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Arrow(Res.string.transform_move_up, 270f, 0f, -1f)
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Arrow(Res.string.transform_move_left, 180f, -1f, 0f)
            Arrow(Res.string.transform_move_right, 0f, 1f, 0f)
        }
        Arrow(Res.string.transform_move_down, 90f, 0f, 1f)
    }
}
