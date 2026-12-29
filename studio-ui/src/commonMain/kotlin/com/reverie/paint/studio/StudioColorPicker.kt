// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.opacity
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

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
    editOpacity: Boolean = false,
) {
    StudioInputDialogEffect(state)
    var alpha by remember(state, initial) { mutableFloatStateOf(initial.alpha) }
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
                    onOriginal = { draft.color = original; alpha = initial.alpha }, onHex = editHex,
                    onConfirm = { onConfirm(draft.color.copy(alpha = alpha)) }, onDismiss = onDismiss,
                    tabs = {
                        if (editOpacity) StopOpacity(alpha) { alpha = it }
                        PaintingColorTabs(draft.colorTab.ordinal, { draft.colorTab = StudioColorTab.entries[it] })
                    },
                ) { page(it, true) }
            }
        }
    }
}

@Composable
private fun StopOpacity(alpha: Float, update: (Float) -> Unit) {
    val label = stringResource(Res.string.opacity)
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$label  ${(alpha * 100).roundToInt()}%", color = RevoTheme.colors.subText, fontSize = 12.sp)
        RevoSlider(alpha, update, Modifier.weight(1f).semantics { contentDescription = label })
    }
}
