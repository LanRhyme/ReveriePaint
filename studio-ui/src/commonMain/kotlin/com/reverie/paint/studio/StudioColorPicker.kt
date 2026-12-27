// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** One selection for the brush and a fresh one for each independent color dialog. */
@Stable
internal class StudioColorSelection(initial: Color = Color.Black) {
    var color by mutableStateOf(initial)
    var previousColor by mutableStateOf(Color.White)
    var colorTab by mutableStateOf(StudioColorTab.Wheel)
    var shadingSphere by mutableStateOf(false)
    var sphereBase by mutableStateOf<Color?>(null)
    var harmonyHue by mutableFloatStateOf(-1f)

    fun selectColor(next: Color) {
        if (next != color) {
            previousColor = color
            color = next.copy(alpha = 1f)
        }
    }
}

@Composable
internal fun StudioColorPicker(
    state: StudioState,
    title: String,
    initial: Color,
    onConfirm: (Color) -> Unit,
    onDismiss: () -> Unit,
) {
    val original = initial.copy(alpha = 1f)
    val draft = remember(state, initial) {
        StudioColorSelection(original).apply {
            colorTab = state.colorTab
            shadingSphere = state.shadingSphere
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            StudioColorEditor(state, draft) { editHex, page ->
                PaintingColorPickerCard(
                    title, original, draft.color, draft.colorTab.ordinal,
                    onOriginal = { draft.color = original }, onHex = editHex,
                    onConfirm = { onConfirm(draft.color.copy(alpha = initial.alpha)) }, onDismiss = onDismiss,
                    tabs = {
                        PaintingColorTabs(draft.colorTab.ordinal, { draft.colorTab = StudioColorTab.entries[it] })
                    },
                ) { page(it, true) }
            }
        }
    }
}
