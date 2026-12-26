// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.*
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import kotlin.math.roundToInt

enum class StudioTool(val title: StringResource, val key: String) {
    Brush(Res.string.tool_brush, "B"),
    Eraser(Res.string.tool_eraser, "E"),
    Fill(Res.string.tool_fill, "F"),
    Picker(Res.string.tool_picker, "I"),
    Line(Res.string.tool_line, "L"),
    Rectangle(Res.string.tool_rectangle, "R"),
    Ellipse(Res.string.tool_ellipse, "O"),
    Select(Res.string.tool_select, "S"),
    Move(Res.string.tool_move, "V"),
    Hand(Res.string.tool_hand, "H"),
}

enum class BrushTip(val title: StringResource, val diameter: Float) {
    Round(Res.string.tip_round, 18f),
    Soft(Res.string.tip_soft, 88f),
    Pencil(Res.string.tip_pencil, 6f),
    Calligraphy(Res.string.tip_calligraphy, 28f),
    Spray(Res.string.tip_spray, 80f),
    Pigment(Res.string.tip_pigment, 48f),
}

enum class Command(val title: StringResource, val shortcut: String = "") {
    New(Res.string.file_new, "Ctrl+N"),
    Open(Res.string.file_open, "Ctrl+O"),
    Recent(Res.string.open_recent),
    Reference(Res.string.reference_open),
    Recovery(Res.string.recovery_open),
    Save(Res.string.file_save, "Ctrl+S"),
    SaveAs(Res.string.file_save_as, "Ctrl+Shift+S"),
    Export(Res.string.file_export, "Ctrl+Shift+E"),
    Close(Res.string.close_window, "Ctrl+Q"),
    Undo(Res.string.undo, "Ctrl+Z"),
    Redo(Res.string.redo, "Ctrl+Shift+Z"),
    AddLayer(Res.string.add_layer, "Ctrl+Shift+N"),
    Clear(Res.string.clear_layer, "Del"),
    SelectAll(Res.string.selection_all, "Ctrl+A"),
    Deselect(Res.string.selection_none, "Ctrl+D"),
    Copy(Res.string.copy, "Ctrl+C"),
    Cut(Res.string.cut, "Ctrl+X"),
    Paste(Res.string.paste, "Ctrl+V"),
    Duplicate(Res.string.layer_duplicate, "Ctrl+J"),
    MergeDown(Res.string.layer_merge_down, "Ctrl+E"),
    FlipLayerH(Res.string.layer_flip_h),
    FlipLayerV(Res.string.layer_flip_v),
    Invert(Res.string.filter_invert, "Ctrl+I"),
    Grayscale(Res.string.filter_gray),
    Blur(Res.string.filter_blur),
    CanvasCW(Res.string.canvas_cw),
    CanvasCCW(Res.string.canvas_ccw),
    Crop(Res.string.canvas_crop),
    ZoomIn(Res.string.zoom_in, "Ctrl++"),
    ZoomOut(Res.string.zoom_out, "Ctrl+-"),
    Fit(Res.string.fit_canvas, "Ctrl+0"),
    ActualSize(Res.string.actual_size, "Ctrl+1"),
    RotateLeft(Res.string.rotate_left, "4"),
    RotateRight(Res.string.rotate_right, "6"),
    Mirror(Res.string.mirror, "M"),
    FullScreen(Res.string.full_screen, "F11"),
    Layouts(Res.string.layout_presets),
    ResetLayout(Res.string.reset_layout),
    Shortcuts(Res.string.shortcuts, "F1"),
}

enum class LayerMode(val id: String, val title: StringResource) {
    Normal("normal", Res.string.mode_normal),
    Darken("darken", Res.string.mode_darken),
    Multiply("multiply", Res.string.mode_multiply),
    Lighten("lighten", Res.string.mode_lighten),
    Screen("screen", Res.string.mode_screen),
    Overlay("overlay", Res.string.mode_overlay),
    HardLight("hard_light", Res.string.mode_hard_light),
    Difference("diff", Res.string.mode_diff),
    Exclusion("exclusion", Res.string.mode_exclusion),
}

data class StudioLayer(
    val id: Long,
    val name: String,
    val visible: Boolean,
    val locked: Boolean,
    val opacity: Int,
    val blend: LayerMode = LayerMode.Normal,
    val alphaLocked: Boolean = false,
    val preview: androidx.compose.ui.graphics.ImageBitmap? = null,
)

data class StudioDocument(
    val width: Int,
    val height: Int,
    val layers: List<StudioLayer>,
    val active: Int,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val modified: Boolean,
    val selection: CanvasArea? = null,
) {
    val current get() = layers.getOrNull(active)
    val editable get() = current?.run { visible && !locked } == true
}

sealed interface LayerEdit {
    val index: Int
    data class Select(override val index: Int) : LayerEdit
    data class Show(override val index: Int, val visible: Boolean) : LayerEdit
    data class Lock(override val index: Int, val locked: Boolean) : LayerEdit
    data class Blend(override val index: Int, val mode: LayerMode) : LayerEdit
    data class AlphaLock(override val index: Int, val locked: Boolean) : LayerEdit
    data class Opacity(override val index: Int, val value: Int) : LayerEdit
    data class Rename(override val index: Int, val name: String) : LayerEdit
    data class Move(override val index: Int, val to: Int) : LayerEdit
    data class Remove(override val index: Int) : LayerEdit
}

/** A host replaces the whole document snapshot only after the engine has accepted an edit. */
@Stable
class StudioState {
    var document by mutableStateOf(StudioDocument(0, 0, emptyList(), -1, false, false, false))
    var workspace by mutableStateOf(Workspace.default())
    var dark by mutableStateOf(true)
    var tool by mutableStateOf(StudioTool.Brush)
    var tip by mutableStateOf(BrushTip.Round)
    var smoothing by mutableStateOf(BrushSmoothing(mode = BrushSmoothing.OFF, strength = .5))
    var pressureSmoothing by mutableFloatStateOf(0f)
    var diameter by mutableFloatStateOf(BrushTip.Round.diameter)
    var opacity by mutableFloatStateOf(1f)
    var color by mutableStateOf(Color(0xFF344D80))
    var previousColor by mutableStateOf(Color.White)
    var busy by mutableStateOf(false)
    var editingText by mutableStateOf(false)
    var selectionPreview by mutableStateOf<CanvasArea?>(null)
    var hasCheckpoint by mutableStateOf(false)
    var handHeld by mutableStateOf(false)
    val viewport = StudioViewport()
    val reference = ReferenceState()

    val ink: Int get() = color.copy(alpha = opacity).toArgb()
    val diameterText: String get() = diameter.roundToInt().toString() + " px"

    fun selectColor(next: Color) {
        if (next != color) {
            previousColor = color
            color = next.copy(alpha = 1f)
        }
    }

    fun available(command: Command): Boolean = !busy && when (command) {
        Command.Undo -> document.canUndo
        Command.Redo -> document.canRedo
        Command.Clear, Command.FlipLayerH, Command.FlipLayerV, Command.Cut ->
            document.editable && document.current?.alphaLocked == false
        Command.Invert, Command.Grayscale, Command.Blur, Command.Paste -> document.editable
        Command.Deselect -> document.selection != null
        Command.MergeDown -> document.editable &&
            listOf(document.current, document.layers.getOrNull(document.active - 1)).all {
                it != null && it.visible && !it.locked && !it.alphaLocked && it.blend == LayerMode.Normal
            }
        Command.New, Command.Open, Command.Close, Command.Shortcuts -> true
        else -> document.width > 0
    }
}

/** All dimensions and pointer positions here are canvas-local physical pixels. */
@Stable
class StudioViewport {
    private val transform = CanvasViewTransform()
    private val anchor = ShortcutZoom()
    private val scratch = FloatArray(2)
    private var docWidth = 0
    private var docHeight = 0
    private var width = 0
    private var height = 0
    var view by mutableStateOf(CanvasViewportTransform(1f, 0f, 0f, 0f))
        private set
    var mirrored by mutableStateOf(false)
        private set
    private var fit by mutableFloatStateOf(1f)
    val scale get() = view.zoom * fit

    fun resize(w: Int, h: Int, documentWidth: Int, documentHeight: Int) {
        val next = CanvasFit.scale(w, h, documentWidth, documentHeight, false) ?: return
        if (docWidth == documentWidth && docHeight == documentHeight && fit != next) {
            view = view.copy(panX = view.panX * next / fit, panY = view.panY * next / fit)
        }
        width = w
        height = h
        docWidth = documentWidth
        docHeight = documentHeight
        fit = next
        refresh()
    }

    private fun refresh() {
        transform.update(
            width, height, view.panX, view.panY, view.zoom, fit, view.rotation,
            docWidth, docHeight, docWidth, docHeight, flipX = mirrored,
        )
    }

    fun screenToDoc(x: Float, y: Float, out: FloatArray) = transform.screenToDoc(x, y, out)

    fun pan(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite()) return
        view = view.copy(panX = view.panX + dx, panY = view.panY + dy)
        refresh()
    }

    fun zoom(increase: Boolean, x: Float = width / 2f, y: Float = height / 2f) {
        anchor.point(x, y, width, height)
        view = anchor.step(
            view.zoom, view.rotation, view.panX, view.panY, width, height,
            now = 0, increase = increase, repeat = false,
        ) ?: return
        refresh()
    }

    fun reset(actual: Boolean = false) {
        view = CanvasViewportTransform(if (actual) 1f / fit else 1f, 0f, 0f, 0f)
        mirrored = false
        refresh()
    }

    fun rotate(clockwise: Boolean) {
        val step = if (clockwise) CanvasViewportStep.ROTATE_CW else CanvasViewportStep.ROTATE_CCW
        view = step.apply(view.zoom, view.rotation, view.panX, view.panY, false) ?: return
        refresh()
    }

    fun mirror() {
        viewFlipMirroredPan(view.panX, view.panY, view.rotation, true, false, scratch)
        view = view.copy(panX = scratch[0], panY = scratch[1])
        mirrored = !mirrored
        refresh()
    }
}
