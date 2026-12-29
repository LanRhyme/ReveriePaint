// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.math.roundToInt

/** Keep the token through cancellation so a late move or release cannot start another edit. */
internal class StudioOpacityControl(
    private val state: StudioState,
    private val index: Int,
    private val layer: StudioLayer,
    private val inline: Boolean,
    private val edit: (LayerEdit) -> Unit,
) {
    private val document = state.document
    private var drag by mutableStateOf<StudioLayerOpacity.Drag?>(null)
    val value get() = drag?.value ?: layer.targetOpacity
    private fun contact(): StudioLayerOpacity.Drag? {
        if (state.document !== document || state.busy) return null
        return drag ?: state.layerOpacity.begin(index, layer.id, inline).also { drag = it }
    }

    fun change(fraction: Float) {
        if (fraction.isFinite()) contact()?.change((fraction * 255).roundToInt())
    }

    fun finish() {
        drag?.finish(edit)
        drag = null
    }

    fun cancel() {
        drag?.cancel()
    }

    private fun discard() {
        cancel()
        drag = null
    }

    val scrub = LayerOpacityScrub(
        onChange = { contact()?.changePercent(it) },
        onEnd = { _, _ -> finish() },
        onCancel = ::discard,
    )

    // Keep cancellation separate from pointer release. RevoSlider only reports successful
    // finishes, so observe the final pass to discard interrupted drags without consuming input.
    val contactModifier = Modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            contact()
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    if (event.changes.size > 1) cancel()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                } while (change.pressed)
            } finally {
                discard()
            }
        }
    }
}

@Composable
internal fun LayerOpacityControl(
    state: StudioState, index: Int, layer: StudioLayer, edit: (LayerEdit) -> Unit,
    inline: Boolean = false, enabled: Boolean = true, content: @Composable (StudioOpacityControl) -> Unit,
) {
    val currentEdit by rememberUpdatedState(edit)
    val control = remember(state, state.document, index, inline) {
        StudioOpacityControl(state, index, layer, inline) { currentEdit(it) }
    }
    // Read focus here, inside the popup when applicable. Opening one can unfocus the main window.
    val focused = LocalWindowInfo.current.isWindowFocused
    DisposableEffect(control, focused, enabled, state.busy) {
        onDispose { control.cancel() }
    }
    key(control) { content(control) }
}
