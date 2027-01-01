/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import com.reverie.paint.model.plugin.PluginPermission
import com.reverie.paint.model.plugin.PluginPermission.*

/** The keyboard catalog also accepts dynamic plugin entries. Never use it to authorize a script. */
internal object PluginShortcutPolicy {
    // Only explicitly audited actions are callable. Adding a built-in requires classifying it here.
    val permissions = buildMap<String, Set<PluginPermission>> {
        fun allow(vararg extra: PluginPermission, ids: List<String>) {
            val required = setOf(DOCUMENT_META, *extra)
            for (id in ids) check(put(id, required) == null) { "Duplicate shortcut policy: $id" }
        }
        allow(LAYER_WRITE, ids = listOf(
            "brush_size_inc", "brush_size_dec", "brush_opacity_inc", "brush_opacity_dec", "brush_flow_inc",
            "brush_flow_dec", "brush_prev_preset", "brush_next_preset", "undo", "redo", "paste", "layer_new",
            "layer_new_group", "layer_duplicate", "layer_delete", "layer_merge_down", "layer_clear", "layer_pick",
            "layer_toggle_vis", "layer_alpha_lock", "layer_lock", "layer_solo", "layer_prev", "layer_next",
            "layer_move_up", "layer_move_down", "layer_move_out", "layer_flatten_group", "layer_rasterize",
            "layer_stamp", "layer_add_mask", "layer_add_selection_mask", "layer_invert_mask", "layer_remove_mask",
            "layer_fill_fg", "filter_cat_color", "filter_cat_blur", "filter_cat_enhance", "filter_cat_map",
            "filter_cat_artistic", "filter_cat_distort", "filter_hsv", "filter_hsl", "filter_curves",
            "filter_levels", "filter_vibrance", "filter_exposure", "filter_desaturate", "filter_invert",
            "filter_threshold", "filter_blur", "filter_motion_blur", "filter_radial_blur", "filter_sharpen",
            "filter_emboss", "filter_sobel", "filter_gradient_map", "filter_lum_to_alpha", "filter_noise",
            "filter_posterize", "filter_mosaic", "filter_halftone", "filter_glitch", "filter_ripple",
            "filter_swirl", "anim_play_pause", "anim_loop", "anim_prev_frame", "anim_next_frame", "anim_onion",
            "filter_recent_edit", "filter_recent_apply", "filter_compare", "filter_reset", "filter_color_balance",
            "filter_temp_tint", "filter_shadow_highlight", "filter_surface_blur", "filter_defocus", "filter_bloom",
            "filter_drop_shadow", "filter_edge_glow", "filter_color_to_alpha", "filter_lum_to_opacity",
            "filter_oil", "filter_scanline", "brush_rotate_left", "brush_rotate_right", "brush_rotate_reset",
            "brush_opacity_full", "brush_opacity_half", "layer_clip", "layer_inherit", "layer_mask_apply",
            "layer_flip_h", "layer_flip_v", "layer_opacity_inc", "layer_opacity_dec", "guide_show",
            "guide_assist", "guide_symmetry", "guide_perspective",
            "anim_first", "anim_last", "anim_new", "anim_duplicate",
            "anim_copy", "anim_cut", "anim_paste", "anim_clear", "anim_delete", "anim_track_onion", "anim_all",
            "anim_none",
        ))
        allow(PALETTE_WRITE, ids = listOf(
            "swap_colors", "reset_colors",
        ))
        allow(ids = listOf(
            "tool_color", "toggle_eraser", "eraser_mode", "toggle_last_tool", "tool_brush", "tool_eraser",
            "tool_smudge", "tool_fill", "tool_enclose_fill", "tool_gradient", "tool_shapes", "tool_select_rect",
            "tool_select_ellipse", "tool_select_polygon", "tool_lasso", "tool_magicwand", "tool_select_similar",
            "tool_transform", "tool_picker", "tool_text", "tool_liquify", "tool_measure", "tool_pan",
            "tool_panel", "tool_zoom", "tool_drawing_guide", "zoom_in", "zoom_out", "zoom_100", "fit_canvas",
            "rotate_canvas", "rotate_canvas_ccw", "rotate_fine_cw", "rotate_fine_ccw", "rotate_reset",
            "flip_canvas", "flip_canvas_vertical", "toggle_view_lock", "toggle_pixel_grid", "toggle_zen_mode",
            "panel_brush", "panel_layers", "panel_color", "panel_settings", "panel_drawing_guide",
            "guide_close_panel",
            "toggle_quick_menu", "toggle_quick_actions", "toggle_quick_brush", "toggle_quick_color",
            "toggle_quick_oklch", "toggle_quick_layer", "toggle_mixing_palette", "toggle_ref_window",
            "anim_timeline",
        ))
        allow(STYLUS_WRITE, ids = listOf(
            "disable_touch",
        ))
        allow(SELECTION_WRITE, LAYER_WRITE, ids = listOf(
            "cut", "selection_erase", "selection_replace", "selection_add", "selection_sub",
            "selection_intersect", "selection_sample",
        ))
        allow(SELECTION_WRITE, ids = listOf(
            "copy", "deselect", "select_all", "select_all_canvas", "invert_selection", "layer_to_selection",
            "selection_expand", "selection_contract", "selection_feather", "selection_smooth", "selection_save",
            "selection_lasso_undo", "selection_lasso_finish", "selection_lasso_cancel",
        ))
        allow(EXPORT, ids = listOf(
            "save_document",
        ))
        allow(CANVAS_WRITE, ids = listOf(
            "canvas_adjust", "canvas_resize", "tool_crop",
        ))
        allow(BRUSH_WRITE, ids = listOf(
            "brush_fav",
        ))
    }

    val definitions = ALL_SHORTCUT_DEFINITIONS.associateBy { it.id }

    fun missing(id: String, granted: Set<PluginPermission>): PluginPermission? =
        permissions.getValue(id).firstOrNull { it !in granted }
}

/** Main-thread only. Each plugin has its own repeat clock, independent of physical keys. */
internal class PluginShortcutRepeats {
    private val last = mutableMapOf<String, MutableMap<String, Long>>()

    fun reject(
        pluginId: String,
        action: ShortcutDefinition,
        repeating: Boolean,
        enabled: Boolean,
        now: Long,
    ): String? {
        val interval = action.repeat.intervalMs
        if (repeating && (!enabled || interval == 0L)) return "repeat disabled"
        val prev = last[pluginId]?.get(action.id)
        if (repeating && prev != null && now - prev < interval) return "repeat throttled"
        if (interval > 0L) last.getOrPut(pluginId) { mutableMapOf() }[action.id] = now
        return null
    }

    fun clear() = last.clear()
}
