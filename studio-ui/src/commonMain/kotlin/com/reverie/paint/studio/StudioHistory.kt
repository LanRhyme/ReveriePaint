// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.history.HistorySessionState
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.round
import kotlin.math.roundToInt

/** All canvas actions share one transient message, including when the same action is repeated. */
class StudioActions {
    private var label by mutableStateOf<StringResource?>(null)
    internal var argument by mutableStateOf<Any?>(null)
        private set
    var message: StringResource?
        get() = label
        internal set(value) {
            label = value
            argument = null
        }
    var icon by mutableStateOf<DrawableResource?>(null)
        private set
    internal var revision by mutableLongStateOf(0L)
        private set

    internal fun show(text: StringResource, drawable: DrawableResource, argument: Any? = null) {
        label = text
        this.argument = argument
        icon = drawable
        revision++
    }

    internal fun brushSize(size: Double, liquify: Boolean) {
        val pixels = if (liquify) size.roundToInt().toString() else PresetSlider.SIZE.formatSlot(size)
        show(Res.string.toast_brush_size, Res.drawable.ic_brush, pixels)
    }

    internal fun brushOpacity(opacity: Double) {
        show(Res.string.toast_brush_opacity, Res.drawable.ic_droplet, round(opacity * 100).toInt())
    }

    fun brushSelected(name: String) = show(Res.string.brush_selection_notice, Res.drawable.ic_brush, name)

    fun vectorInkFailed() = show(Res.string.vector_ink_failed, Res.drawable.ic_shape_bezier)

    fun vectorInkMiss(join: Boolean = false) = show(
        if (join) Res.string.vector_ink_join_hint else Res.string.vector_ink_miss, Res.drawable.ic_shape_bezier,
    )

    fun vectorInkRasterize(all: Boolean = false) = show(
        if (all) Res.string.vector_ink_rasterize_all else Res.string.vector_ink_rasterize, Res.drawable.ic_rasterize,
    )

    fun layerCleared(mask: Boolean = false) = show(
        if (mask) Res.string.layer_mask_toast_cleared else Res.string.layer_toast_cleared,
        Res.drawable.ic_clear_layer,
    )

    fun selectedFromLayer(mode: Int, hasSelection: Boolean) = show(
        if (hasSelection) selectionResultMessage(mode, Res.string.toast_selection_from_layer_success)
        else Res.string.toast_selection_layer_empty,
        Res.drawable.ic_select,
    )

    fun emptySelection() = show(Res.string.toast_selection_empty_pixels, Res.drawable.ic_lasso)

    fun emptyEraseSelection() = show(Res.string.toast_selection_empty_pixels, Res.drawable.ic_erase)

    fun copyOverlaps() = show(Res.string.toast_transform_copy_overlaps, Res.drawable.ic_copy)

    fun clipboard(command: Command, success: Boolean, newLayer: Boolean = false) {
        val label = when {
            !success -> Res.string.canvas_edit_failed
            command == Command.Copy -> Res.string.canvas_edit_copied
            command == Command.Cut -> Res.string.canvas_edit_cut_done
            newLayer -> Res.string.canvas_edit_pasted
            else -> Res.string.paste
        }
        show(label, Res.drawable.ic_copy)
    }

    fun clonePixelsImported() = show(Res.string.tree_clone_imported, Res.drawable.ic_copy)

    fun infiniteCopyImported(clones: Boolean) {
        val detail = if (clones) Res.string.tree_clone_imported else null
        show(Res.string.tree_infinite_copy, Res.drawable.ic_copy, detail)
    }

    fun revpSaved(clones: Boolean, localSelections: Boolean, maskDefaults: Boolean = false) {
        val links = when {
            clones && localSelections -> Res.string.tree_links_saved
            clones -> Res.string.tree_clone_saved
            localSelections -> Res.string.tree_local_saved
            else -> null
        }
        when {
            maskDefaults -> show(Res.string.tree_mask_defaults_saved, Res.drawable.ic_save, links)
            links != null -> show(links, Res.drawable.ic_save)
        }
    }

    fun templateSaved() = show(Res.string.template_save_success, Res.drawable.ic_save)

    fun noRecentFilter() = show(Res.string.shortcut_no_recent, Res.drawable.ic_image_adjust)

    fun viewFlip(horizontal: Boolean, active: Boolean) {
        val text = when {
            horizontal && active -> Res.string.toast_view_flip_h_on
            horizontal -> Res.string.toast_view_flip_h_off
            active -> Res.string.toast_view_flip_v_on
            else -> Res.string.toast_view_flip_v_off
        }
        show(text, if (horizontal) Res.drawable.ic_flip_horizontal else Res.drawable.ic_flip_vertical)
    }

    fun colorPicked() = show(Res.string.canvas_toast_color_picked, Res.drawable.ic_picker)

    fun shapeCreated(duplicate: Boolean = false) {
        if (duplicate) show(Res.string.shape_duplicated, Res.drawable.ic_copy)
        else show(Res.string.toast_shape_created, Res.drawable.ic_check)
    }

    fun canvasFlip(horizontal: Boolean) {
        show(
            if (horizontal) Res.string.toast_canvas_flip_h_done else Res.string.toast_canvas_flip_v_done,
            if (horizontal) Res.drawable.ic_flip_horizontal else Res.drawable.ic_flip_vertical,
        )
    }
}

/** UI-only mirrors. The engine owns history entries and both stack depths. */
class StudioHistory(private val actions: StudioActions = StudioActions()) {
    var session by mutableStateOf(HistorySessionState())
        private set
    var barEnabled by mutableStateOf(true)
    var toastEnabled by mutableStateOf(true)
    var scrubTo: ((Int) -> Unit)? = null
    var activity: () -> Unit = {}

    fun updateBarEnabled(enabled: Boolean) {
        barEnabled = enabled
        if (!enabled) session.hide()
    }

    fun notifyAction(redo: Boolean) {
        if (!toastEnabled) return
        actions.show(
            if (redo) Res.string.toast_redo else Res.string.toast_undo,
            if (redo) Res.drawable.ic_redo else Res.drawable.ic_undo,
        )
    }

    fun dismiss() {
        session.hide()
        actions.message = null
    }

    fun reset() {
        dismiss()
        session = HistorySessionState()
    }
}

/** While a path owns Undo, a slider step must not replace its document with a different snapshot. */
val StudioState.canShowUndoBar: Boolean get() = history.barEnabled && !lasso.active

/** A sibling of the canvas intercepts slider drags without resizing or covering the docked panels. */
@Composable
internal fun BoxScope.StudioHistoryHud(state: StudioState) {
    val history = state.history
    val session = history.session
    StudioActionToast(state)
    if (state.canShowUndoBar) {
        PaintingUndoScrubBar(
            session,
            scrubTo = { if (session === history.session) history.scrubTo?.invoke(it) },
            onActivity = { if (session === history.session) history.activity() },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
            surface = Modifier.background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity)),
        )
    }
}

@Composable
internal fun BoxScope.StudioActionToast(state: StudioState) {
    val actions = state.actions
    val historyIcon = actions.icon == Res.drawable.ic_undo || actions.icon == Res.drawable.ic_redo
    val message = actions.message?.let {
        when (val argument = actions.argument) {
            null -> stringResource(it)
            is StringResource -> stringResource(it) + "\n" + stringResource(argument)
            else -> stringResource(it, argument)
        }
    }
    PaintingActionToast(
        message, actions.icon, actions.revision,
        onTimeout = { actions.message = null }, painter = { painterResource(it) },
        modifier = Modifier.align(Alignment.TopCenter).padding(top = if (state.studio) 8.dp else 56.dp),
        enabled = state.history.toastEnabled || !historyIcon,
    )
}
