// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.PaletteAnchor
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.quick_color
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** The rail window opens at the pointer. The professional workspace owns its own dock and transient panel. */
@Composable
internal fun QuickColorWindow(state: StudioState, pointer: PaletteAnchor?, placement: QuickColorPlacement) {
    val collapsed = placement.collapsed
    val cursor = rememberStudioHsv(state.brushColors, state.colorModel)
    val label = stringResource(Res.string.quick_color)
    val motion = RevoTheme.motion
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(25f)) {
        val host = IntSize(constraints.maxWidth, constraints.maxHeight)
        val density = LocalDensity.current
        val scale = density.density
        var size by remember { mutableStateOf(IntSize.Zero) }
        LaunchedEffect(size, host, collapsed, scale) {
            val target = with(density) {
                val width = if (collapsed) 46.dp.roundToPx() else 212.dp.roundToPx()
                val height = if (collapsed) 46.dp.roundToPx() else 272.dp.roundToPx() + 15.dp.roundToPx()
                IntSize(minOf(host.width, width), minOf(host.height, height))
            }
            if (size == target) placement.settle(host, size, scale, pointer)
        }
        val onDrag: (Offset) -> Unit = { placement.move(it, host, size, scale, pointer) }
        Column(
            Modifier.offset { placement.position(host, size, scale, pointer) }
                .onSizeChanged { size = it }
                .fadeDuringStroke(state, eligible = true),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val grip: @Composable () -> Unit = {
                QuickColorGrip(label, onDrag) { placement.collapsed = true }
            }
            if (motion == RevoMotion.Off) {
                if (!collapsed) grip()
            } else {
                AnimatedVisibility(
                    visible = !collapsed,
                    enter = fadeIn(motion.enterSpring()) +
                        expandIn(motion.enterSpring(), expandFrom = Alignment.TopCenter),
                    exit = fadeOut(motion.exitTween(120)) +
                        shrinkOut(motion.exitTween(120), shrinkTowards = Alignment.TopCenter),
                ) { grip() }
            }
            // Keep the outgoing panel rectangular while its bounds shrink to the 46 dp color ball.
            val shape = RevoSmoothCornerShape(if (collapsed) 23.dp else RevoTheme.corners.panel)
            RevoPanelTransition(
                collapsed = collapsed,
                modifier = Modifier.clip(shape)
                    .background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity))
                    .blockPainting(state.panelEvasion),
                collapsedContent = {
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        Modifier.size(46.dp).colorGrip(label, interaction, onDrag) { placement.collapsed = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(34.dp).background(state.color, CircleShape)
                                .border(1.5.dp, Color.White.copy(alpha = .5f), CircleShape),
                        )
                    }
                },
            ) {
                Box(Modifier.size(212.dp, 272.dp)) { StudioQuickColorContent(state, cursor) }
            }
        }
    }
}

@Composable
private fun QuickColorGrip(label: String, onDrag: (Offset) -> Unit, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .92f else 1f, RevoTheme.motion.snapBouncy, label = "quickColorGrip")
    val width = 212.dp * .26f
    Box(
        Modifier.size(width + 24.dp, 15.dp).colorGrip(label, interaction, onDrag, onClick),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier.padding(bottom = 3.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                .size(width, 4.dp)
                .background(RevoTheme.colors.icon.copy(alpha = if (pressed) .85f else .68f), CircleShape),
        )
    }
}

@Composable
private fun Modifier.colorGrip(
    label: String, interaction: MutableInteractionSource, onDrag: (Offset) -> Unit, onClick: () -> Unit,
): Modifier {
    val drag by rememberUpdatedState(onDrag)
    return semantics { contentDescription = label }.pointerHoverIcon(PointerIcon.Hand)
        .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
        .pointerInput(Unit) { detectDragGestures { change, delta -> change.consume(); drag(delta) } }
}
