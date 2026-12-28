// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.home.SettingsSubPage
import top.reverienook.revo.ui.*

/** Only completion persists. A walkthrough never rewrites the user's dock tree or pins. */
class StudioOnboarding {
    var completed by mutableStateOf(false)
    var step by mutableIntStateOf(-1)
        private set
    val active get() = step >= 0
    internal val showTools get() = step == 2
    internal val showLayers get() = step == 4
    private val bounds = mutableStateMapOf<Int, Rect>()

    internal fun start() {
        bounds.clear()
        step = 0
    }

    internal fun move(next: Int) {
        if (!active || next !in 0 until PAINTING_ONBOARDING_STEPS) return
        if (step != next) {
            if (showTools || showLayers) bounds.remove(step)
            step = next
        }
    }

    internal fun finish() {
        if (!active) return
        completed = true
        step = -1
        bounds.clear()
    }

    internal fun measure(index: Int, rect: Rect) {
        if (active && rect.isFinite && !rect.isEmpty) bounds[index] = rect
    }

    internal fun target(origin: Offset): Rect? = bounds[if (step == 6) 3 else step]?.translate(-origin)

    fun key(event: KeyEvent): Boolean {
        if (!active) return false
        if (event.type == KeyEventType.KeyDown) {
            when (event.key) {
                Key.Escape -> finish()
                Key.DirectionLeft -> move(step - 1)
                Key.DirectionRight, Key.Enter, Key.NumPadEnter -> {
                    if (step == PAINTING_ONBOARDING_STEPS - 1) finish() else move(step + 1)
                }
            }
        }
        return true
    }
}

internal fun Modifier.tourTarget(tour: StudioOnboarding, panel: DockItem): Modifier {
    if (!tour.active) return this
    val index = when (panel) {
        DockItem.TOOLS -> 0
        DockItem.SLIDERS -> 1
        DockItem.TOP -> 3
        DockItem.LAYERS -> 4
        else -> return this
    }
    return onGloballyPositioned { tour.measure(index, it.boundsInRoot()) }
}

internal fun Modifier.tourViewGroup(tour: StudioOnboarding): Modifier =
    if (tour.showTools) onGloballyPositioned { tour.measure(2, it.boundsInRoot()) } else this

@Composable
internal fun StudioOnboardingOverlay(state: StudioState) {
    val tour = state.onboarding
    if (!tour.active) return
    val host = LocalStudioGear.current
    val motion = RevoTheme.motion
    val panels = state.appearance.panels
    var origin by remember { mutableStateOf(Offset.Unspecified) }
    Box(Modifier.fillMaxSize().zIndex(750f).onGloballyPositioned { origin = it.positionInRoot() }) {
        if (tour.showTools) {
            // Place the real view section under the scrim, never in a separate interactive popup window.
            StudioAllTools(state, state.style.tools, {}, {}, {})
        }
        AnimatedVisibility(
            visible = origin != Offset.Unspecified,
            enter = if (motion == RevoMotion.Off) EnterTransition.None else fadeIn(motion.enterSpring()),
            exit = if (motion == RevoMotion.Off) ExitTransition.None else fadeOut(motion.exitTween(180)),
        ) {
            PaintingOnboardingSpotlight(
                step = tour.step, target = tour.target(origin), leftHand = state.style.leftHand,
                layerCount = state.document.layers.size, layerRowHeightDp = state.appearance.layerHeight,
                sliderHeight = panels.sliderHeight,
                onSliderHeight = { state.appearance.panels = state.appearance.panels.copy(sliderHeight = it) },
                sliderStyle = panels.sliderStyle,
                onSliderStyle = { state.appearance.panels = state.appearance.panels.copy(sliderStyle = it) },
                onStep = tour::move, onDismiss = tour::finish,
                onOpenLayout = { host?.settings?.invoke(SettingsSubPage.LAYOUT) },
            )
        }
    }
}
