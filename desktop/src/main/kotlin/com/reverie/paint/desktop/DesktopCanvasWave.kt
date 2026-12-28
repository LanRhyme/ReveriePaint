// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.WaveLoadingHint
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.project_loading_progress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoWaveReveal

internal fun StudioState.canvasWaveEnabled() = appearance.canvasOpenWaveEnabled &&
    appearance.speed != UiAnimationSpeed.OFF && renderScheduleMode != RenderScheduleMode.POWER_SAVER

internal fun Rect.inViewport(size: IntSize): Boolean = isFinite && !isEmpty &&
    left >= -24f && top >= -24f && right <= size.width + 24f && bottom <= size.height + 24f

/** RevoUI switches scenes after capturing the old one. Keep the document alive until then. */
@Composable
internal fun DesktopCanvasStage(
    controller: DesktopController,
    background: @Composable (returning: Boolean, covered: Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val state = controller.state
    var leaving by remember { mutableStateOf(false) }
    DisposableEffect(controller) {
        controller.requestCanvasReturn = {
            if (state.canvasWaveEnabled()) {
                state.busy = true
                leaving = true
            } else {
                controller.session.returnHome()
            }
        }
        onDispose { controller.requestCanvasReturn = null }
    }
    var mounted by remember { mutableStateOf(false) }
    if (leaving && !mounted) {
        LaunchedEffect(Unit) {
            state.busy = false
            controller.session.returnHome()
            snapshotFlow { state.busy }.first { !it }
            leaving = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        DesktopCanvasReveal(
            state, controller.painting && !leaving, controller.session.canvasCard,
            retainBackground = true,
            background = {
                // Keep only the gallery grid warm, including the folder's independent scroll position.
                if (!mounted || controller.homeTab == 1) background(leaving, mounted)
            },
        ) {
            DisposableEffect(Unit) {
                mounted = true
                onDispose { mounted = false }
            }
            content()
        }
        CanvasLoadingHint(!controller.painting && controller.session.loadingProject)
    }
}

@Composable
internal fun BoxScope.CanvasLoadingHint(waiting: Boolean) {
    var slow by remember { mutableStateOf(false) }
    if (waiting) {
        Box(Modifier.matchParentSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        })
    }
    LaunchedEffect(waiting) {
        if (waiting) delay(600L)
        slow = waiting
    }
    val colors = RevoTheme.colors
    WaveLoadingHint(slow, colors.panelHi, colors.accent, colors.text) {
        stringResource(Res.string.project_loading_progress)
    }
}

/** Only reset the reveal on a disabled page switch. Changing a preference must not recreate settings. */
private class RevealIdentity {
    private var identity = Any()

    fun switch(animate: Boolean): Any {
        if (!animate) identity = Any()
        return identity
    }
}

@Composable
internal fun DesktopCanvasReveal(
    state: StudioState, visible: Boolean, card: Rect?, retainBackground: Boolean = false,
    background: @Composable () -> Unit, content: @Composable () -> Unit,
) {
    val identity = remember { RevealIdentity() }
    val scene = remember(visible) { identity.switch(state.canvasWaveEnabled()) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    key(scene) {
        RevoWaveReveal(
            visible = visible, retainBackground = retainBackground,
            modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it },
            sourceBounds = card?.takeIf { it.inViewport(viewport) },
            cornerRadius = 36.dp * state.appearance.cornerScale,
            background = { background() },
            content = { content() },
        )
    }
}
