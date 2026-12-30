// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTheme

/** Matches reverie::ink::Action. Erasing is a temporary tool override, never a stored edit mode. */
enum class StudioVectorInkMode(val id: Int) {
    Draw(0), Trim(1), Join(2), Widen(3), Narrow(4);

    /** Document pixels shared by the edit cursor and the native hit test. Trim has a 10 dp screen radius. */
    fun radius(diameter: Float, density: Float, scale: Float): Float {
        if (this != Trim) return if (diameter.isFinite()) diameter.coerceIn(.1f, 2048f) * .5f else .05f
        val zoom = if (scale.isFinite()) scale.coerceAtLeast(.001f) else 1f
        val dp = if (density.isFinite() && density > 0f) density else 1f
        return (10f * dp / zoom).coerceIn(.1f, 10_000f)
    }
}

private val StudioVectorInkMode.label get() = when (this) {
    StudioVectorInkMode.Draw -> Res.string.vector_ink_draw
    StudioVectorInkMode.Trim -> Res.string.vector_ink_trim
    StudioVectorInkMode.Join -> Res.string.vector_ink_join
    StudioVectorInkMode.Widen -> Res.string.vector_ink_widen
    StudioVectorInkMode.Narrow -> Res.string.vector_ink_narrow
}

internal val StudioTool?.supportsVectorInk get() = this == StudioTool.Brush || this == StudioTool.Eraser

internal val StudioState.showVectorInkPanel get() = tool.supportsVectorInk && document.current?.targetsVector == true

internal fun StudioState.canStartVectorInk(tool: StudioTool?, erase: Boolean): Boolean {
    when {
        !tool.supportsVectorInk -> actions.vectorInkRasterize()
        document.selection != null && !erase && tool != StudioTool.Eraser && !brushEraseMode &&
            vectorInkMode != StudioVectorInkMode.Draw ->
            actions.show(Res.string.vector_ink_selection, Res.drawable.ic_select)
        else -> return true
    }
    return false
}

@Composable
internal fun StudioVectorInkPanel(state: StudioState) {
    val layerId = state.document.current?.id ?: return
    var expanded by remember(layerId) { mutableStateOf(true) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val erasing = state.tool == StudioTool.Eraser || state.brushEraseMode
    val modes = StudioVectorInkMode.entries
    val first = StudioVectorInkMode.Draw
    val current = if (erasing) first else state.vectorInkMode
    StudioToolPanel(state, { offset }, { offset = it }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (expanded) {
                RevoSegmentedBar(
                    count = modes.size,
                    selectedIndex = current.ordinal,
                    onSelect = { index ->
                        val mode = modes[index]
                        if ((!erasing || mode != first) && state.showVectorInkPanel &&
                            state.document.current?.id == layerId
                        ) {
                            state.vectorInkMode = mode
                            // Reselecting Brush also exits the temporary brush eraser mode.
                            if (erasing) state.tool = StudioTool.Brush
                        }
                    },
                    modifier = Modifier.widthIn(max = 360.dp).weight(1f, fill = false).fillMaxWidth().height(36.dp),
                ) { index, selected ->
                    val mode = modes[index]
                    Text(
                        stringResource(if (erasing && mode == first) Res.string.tool_eraser else mode.label),
                        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (selected) RevoTheme.colors.onAccent else RevoTheme.colors.text,
                    )
                }
            }
            PaintingLayerButton(
                painterResource(if (expanded) Res.drawable.ic_chevron_down else Res.drawable.ic_shape_bezier),
                stringResource(if (expanded) Res.string.collapse else Res.string.layer_type_vector),
            ) { expanded = !expanded }
        }
    }
}

/** A late confirmation must not bake a different layer or a different frame. */
internal class VectorRasterization(private val document: StudioDocument, private val timeline: RasterTimeline?) {
    fun valid(state: StudioState): Boolean = state.pendingVectorRasterization === this &&
        document === state.document && timeline === state.animation.timeline &&
        document.current?.targetsVector == true && state.available(Command.Rasterize)

    fun dismiss(state: StudioState) {
        if (state.pendingVectorRasterization === this) state.pendingVectorRasterization = null
    }

    fun confirm(state: StudioState, edit: (LayerEdit) -> Unit) {
        val accepted = valid(state)
        dismiss(state)
        if (accepted) edit(LayerEdit.Node(document.active, NodeAction.Rasterize))
    }
}

@Composable
internal fun VectorRasterizationDialog(state: StudioState, edit: (LayerEdit) -> Unit) {
    val request = state.pendingVectorRasterization ?: return
    if (!request.valid(state)) {
        SideEffect { request.dismiss(state) }
        return
    }
    RevoConfirmDialog(
        title = stringResource(Res.string.layer_vector_rasterize),
        message = stringResource(Res.string.layer_vector_rasterize_desc),
        confirmText = stringResource(Res.string.layer_rasterize_confirm),
        cancelText = stringResource(Res.string.common_cancel),
        onConfirm = { request.confirm(state, edit) },
        onDismissRequest = { request.dismiss(state) },
    )
}
