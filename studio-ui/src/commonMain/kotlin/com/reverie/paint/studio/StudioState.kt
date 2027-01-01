// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.home.StudioAppearance
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.LayerMapping
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.LayerStroke
import com.reverie.paint.document.NodeAction
import com.reverie.paint.document.RasterLimits
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.model.*
import com.reverie.paint.model.plugin.ResourcePack
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.flow.MutableSharedFlow
import org.jetbrains.compose.resources.StringResource

enum class StudioTool(
    override val bindingId: String,
    override val title: StringResource,
    vararg keys: String,
) : StudioAction {
    Brush("tool_brush", Res.string.tool_brush),
    Eraser("tool_eraser", Res.string.tool_eraser),
    Smudge("tool_smudge", Res.string.tool_smudge),
    Fill("tool_fill", Res.string.tool_fill),
    EncloseFill("tool_enclose_fill", Res.string.tool_enclose_fill),
    LinearGradient("tool_gradient", Res.string.tool_linear_gradient),
    RadialGradient("tool_radial_gradient", Res.string.tool_radial_gradient),
    Text("tool_text", Res.string.tool_text),
    Picker("tool_picker", Res.string.tool_picker),
    Line("tool_line", Res.string.tool_line),
    Rectangle("tool_rectangle", Res.string.tool_rectangle),
    Ellipse("tool_ellipse", Res.string.tool_ellipse, "O"),
    RoundedRectangle("tool_rounded_rect", Res.string.shape_type_round_rect),
    RegularPolygon("tool_regular_polygon", Res.string.shape_type_regular_poly),
    Star("tool_star", Res.string.shape_type_star),
    Polyline("tool_polyline", Res.string.shape_type_polyline),
    Polygon("tool_polygon", Res.string.shape_type_polygon),
    Bezier("tool_bezier", Res.string.shape_type_bezier),
    Select("tool_select_rect", Res.string.tool_select),
    SelectEllipse("tool_select_ellipse", Res.string.tool_select_ellipse),
    SelectPolygon("tool_select_polygon", Res.string.tool_select_polygon),
    Lasso("tool_lasso", Res.string.tool_lasso),
    MagicWand("tool_magicwand", Res.string.tool_magicwand),
    SelectSimilar("tool_select_similar", Res.string.tool_select_similar),
    Move("tool_move", Res.string.tool_move),
    Liquify("tool_liquify", Res.string.tool_liquify),
    Hand("tool_pan", Res.string.tool_hand),
    Measure("tool_measure", Res.string.tool_measure),
    Zoom("tool_zoom", Res.string.tool_zoom),
    ;

    override val defaults = if (keys.isEmpty()) desktopToolKeys(bindingId) else keys.toList()
    val freehand get() = this == Brush || this == Eraser || this == Smudge
    val gradient get() = this == LinearGradient || this == RadialGradient
    val colorSelects get() = this == MagicWand || this == SelectSimilar
    val selects get() = this == Select || this == SelectEllipse || this == SelectPolygon ||
        this == Lasso || colorSelects
}

enum class BrushTip(val title: StringResource, val diameter: Float) {
    Round(Res.string.tip_round, 18f),
    Soft(Res.string.tip_soft, 88f),
    Pencil(Res.string.tip_pencil, 6f),
    Calligraphy(Res.string.tip_calligraphy, 28f),
    Spray(Res.string.tip_spray, 80f),
    Pigment(Res.string.tip_pigment, 48f),
    Krita(Res.string.tip_krita, 48f),
}

private val portableBrushes = BrushTip.entries.filterNot { it == BrushTip.Krita }

enum class KritaShape(val code: Int, val title: StringResource) {
    Circle(0, Res.string.tip_circle),
    Rectangle(1, Res.string.tip_rectangle),
    Gaussian(2, Res.string.tip_gaussian),
}

data class KritaTip(
    val shape: KritaShape = KritaShape.Circle,
    val ratio: Float = 1f,
    val hardness: Float = .8f,
    val spacing: Float = .05f,
    val angle: Float = 0f,
)

enum class Command(
    override val bindingId: String,
    override val title: StringResource,
    vararg keys: String,
    val filter: LayerAdjustment? = null,
    val category: String? = null,
) : StudioAction {
    New("new_document", Res.string.file_new, "Ctrl+N"),
    Open("open_document", Res.string.file_open, "Ctrl+O"),
    Properties("document_properties", Res.string.document_properties),
    Recent("open_recent", Res.string.open_recent, "Ctrl+Shift+O"),
    ImportLayer("layer_import", Res.string.layer_import),
    Reference("open_reference", Res.string.reference_open),
    Recovery("open_recovery", Res.string.recovery_open),
    Save("save_document", Res.string.file_save, "Ctrl+S"),
    SaveAs("save_document_as", Res.string.file_save_as, "Ctrl+Shift+S"),
    SaveTemplate("save_template", Res.string.template_save_as_template),
    Export("export_image", Res.string.file_export, "Ctrl+Shift+E"),
    Home("back_home", Res.string.back_home, "Ctrl+W"),
    Settings("open_settings", Res.string.settings_title),
    Close("close_window", Res.string.close_window, "Ctrl+Q"),
    Undo("undo", Res.string.undo, "Ctrl+Z"),
    Redo("redo", Res.string.redo, "Ctrl+Shift+Z", "Ctrl+Y"),
    AddLayer("layer_new", Res.string.add_layer, "Ctrl+Shift+N"),
    DeleteLayer("layer_delete", Res.string.shortcut_def_layer_delete, "Delete", "Backspace"),
    Clear("layer_clear", Res.string.clear_layer),
    SelectAll("select_all", Res.string.shortcut_def_select_all, "Ctrl+A"),
    SelectAllCanvas("select_all_canvas", Res.string.shortcut_def_select_all_canvas),
    PickLayer("layer_pick", Res.string.shortcut_def_layer_pick),
    QuickMenu("toggle_quick_menu", Res.string.stylus_action_quick_menu),
    DisableTouch("disable_touch", Res.string.shortcut_def_disable_touch),
    FillLayerForeground("layer_fill_fg", Res.string.shortcut_def_layer_fill_fg),
    LayerToSelection("layer_to_selection", Res.string.shortcut_def_layer_to_selection),
    ExpandSelection("selection_expand", Res.string.shortcut_def_selection_expand),
    ContractSelection("selection_contract", Res.string.shortcut_def_selection_contract),
    FeatherSelection("selection_feather", Res.string.shortcut_def_selection_feather),
    SmoothSelection("selection_smooth", Res.string.shortcut_def_selection_smooth),
    SaveSelection("selection_save", Res.string.shortcut_def_selection_save),
    AddSelectionMask("layer_add_selection_mask", Res.string.shortcut_def_layer_add_selection_mask),
    UndoLassoPoint("selection_lasso_undo", Res.string.shortcut_def_selection_lasso_undo),
    FinishLasso("selection_lasso_finish", Res.string.shortcut_def_selection_lasso_finish),
    CancelLasso("selection_lasso_cancel", Res.string.shortcut_def_selection_lasso_cancel),
    Deselect("deselect", Res.string.selection_none, "Ctrl+D"),
    InvertSelection("invert_selection", Res.string.selection_invert, "Ctrl+Shift+I"),
    EraseSelection("selection_erase", Res.string.shortcut_def_selection_erase),
    ReplaceSelection("selection_replace", Res.string.shortcut_def_selection_replace),
    AddSelection("selection_add", Res.string.shortcut_def_selection_add),
    SubtractSelection("selection_sub", Res.string.shortcut_def_selection_sub),
    IntersectSelection("selection_intersect", Res.string.shortcut_def_selection_intersect),
    CycleSelectionSample("selection_sample", Res.string.shortcut_def_selection_sample),
    CopySelectionNew("selection_copy_new", Res.string.selection_copy_new),
    CutSelectionNew("selection_cut_new", Res.string.selection_cut_new),
    CopySelectionHere("selection_copy_cur", Res.string.selection_copy_cur),
    CutSelectionHere("selection_cut_cur", Res.string.selection_cut_cur),
    Copy("copy", Res.string.copy, "Ctrl+C"),
    Cut("cut", Res.string.cut, "Ctrl+X"),
    Paste("paste", Res.string.paste, "Ctrl+V"),
    Duplicate("layer_duplicate", Res.string.layer_duplicate, "Ctrl+J"),
    MergeDown("layer_merge_down", Res.string.layer_merge_down, "Ctrl+E"),
    Rasterize("layer_rasterize", Res.string.shortcut_def_layer_rasterize),
    Transform("tool_transform", Res.string.transform_title),
    ClipLayer("layer_clip", Res.string.shortcut_def_layer_clip),
    InheritAlpha("layer_inherit", Res.string.shortcut_def_layer_inherit),
    NewGroup("layer_new_group", Res.string.shortcut_def_layer_new_group),
    PreviousLayer("layer_prev", Res.string.shortcut_def_layer_prev),
    NextLayer("layer_next", Res.string.shortcut_def_layer_next),
    MoveLayerUp("layer_move_up", Res.string.shortcut_def_layer_move_up),
    MoveLayerDown("layer_move_down", Res.string.shortcut_def_layer_move_down),
    MoveLayerOut("layer_move_out", Res.string.shortcut_def_layer_move_out),
    FlattenGroup("layer_flatten_group", Res.string.shortcut_def_layer_flatten),
    ToggleLayerVisibility("layer_toggle_vis", Res.string.shortcut_def_layer_toggle_vis, "Ctrl+H"),
    ToggleLayerLock("layer_lock", Res.string.shortcut_def_layer_lock),
    ToggleAlphaLock("layer_alpha_lock", Res.string.shortcut_def_layer_alpha_lock),
    SoloLayer("layer_solo", Res.string.shortcut_def_layer_solo),
    StampVisible("layer_stamp", Res.string.layer_stamp_visible),
    AddMask("layer_add_mask", Res.string.shortcut_def_layer_add_mask),
    InvertMask("layer_invert_mask", Res.string.shortcut_def_layer_invert_mask),
    RemoveMask("layer_remove_mask", Res.string.shortcut_def_layer_remove_mask),
    ApplyMask("layer_mask_apply", Res.string.shortcut_def_layer_mask_apply),
    IncreaseLayerOpacity("layer_opacity_inc", Res.string.shortcut_def_layer_opacity_inc),
    DecreaseLayerOpacity("layer_opacity_dec", Res.string.shortcut_def_layer_opacity_dec),
    FlipLayerH("layer_flip_h", Res.string.shortcut_def_layer_flip_h),
    FlipLayerV("layer_flip_v", Res.string.shortcut_def_layer_flip_v),
    Filters("filters", Res.string.canvas_action_filters),
    Tone("desktop_tone", Res.string.tones_title),
    FilterRecentEdit("filter_recent_edit", Res.string.shortcut_def_filter_recent_edit),
    FilterRecentApply("filter_recent_apply", Res.string.shortcut_def_filter_recent_apply),
    FilterCompare("filter_compare", Res.string.shortcut_def_filter_compare),
    FilterReset("filter_reset", Res.string.shortcut_def_filter_reset),
    FilterCategoryColor("filter_cat_color", Res.string.filter_cat_adjust_color, category = "color"),
    FilterCategoryBlur("filter_cat_blur", Res.string.filter_cat_blur_smooth, category = "blur"),
    FilterCategoryEnhance("filter_cat_enhance", Res.string.filter_cat_enhance, category = "enhance"),
    FilterCategoryMap("filter_cat_map", Res.string.filter_cat_map_channels, category = "map"),
    FilterCategoryArtistic("filter_cat_artistic", Res.string.filter_cat_artistic, category = "artistic"),
    FilterCategoryDistort("filter_cat_distort", Res.string.filter_cat_distort, category = "distort"),
    FilterHsv("filter_hsv", LayerAdjustment.Hsv, "Ctrl+U"),
    FilterHsl("filter_hsl", LayerAdjustment.Hsl),
    FilterCurves("filter_curves", LayerAdjustment.Curves, "Ctrl+M"),
    FilterLevels("filter_levels", LayerAdjustment.Levels),
    FilterVibrance("filter_vibrance", LayerAdjustment.Vibrance),
    FilterBalance("filter_color_balance", LayerAdjustment.Balance),
    FilterTemperature("filter_temp_tint", LayerAdjustment.Temperature),
    FilterShadows("filter_shadow_highlight", LayerAdjustment.Shadows),
    FilterExposure("filter_exposure", LayerAdjustment.Exposure),
    Grayscale("filter_desaturate", LayerAdjustment.Desaturate),
    Invert("filter_invert", LayerAdjustment.Invert),
    FilterThreshold("filter_threshold", LayerAdjustment.Threshold),
    Blur("filter_blur", LayerAdjustment.Gaussian),
    FilterMotionBlur("filter_motion_blur", LayerAdjustment.MotionBlur),
    FilterRadialBlur("filter_radial_blur", LayerAdjustment.RadialBlur),
    FilterSurfaceBlur("filter_surface_blur", LayerAdjustment.SurfaceBlur),
    FilterDefocus("filter_defocus", LayerAdjustment.Defocus),
    FilterBloom("filter_bloom", LayerAdjustment.Bloom),
    FilterSharpen("filter_sharpen", LayerAdjustment.Sharpen),
    FilterDropShadow("filter_drop_shadow", LayerAdjustment.DropShadow),
    FilterEdgeGlow("filter_edge_glow", LayerAdjustment.EdgeGlow),
    FilterEdges("filter_sobel", LayerAdjustment.Edges),
    FilterEmboss("filter_emboss", LayerAdjustment.Emboss),
    FilterGradientMap("filter_gradient_map", LayerAdjustment.GradientMap),
    FilterLineart("filter_lum_to_alpha", LayerAdjustment.Lineart),
    FilterColorToAlpha("filter_color_to_alpha", LayerAdjustment.ColorToAlpha),
    FilterLuminosity("filter_lum_to_opacity", LayerAdjustment.Luminosity),
    FilterNoise("filter_noise", LayerAdjustment.Noise),
    FilterOilPaint("filter_oil", LayerAdjustment.OilPaint),
    FilterPosterize("filter_posterize", LayerAdjustment.Posterize),
    FilterMosaic("filter_mosaic", LayerAdjustment.Mosaic),
    FilterHalftone("filter_halftone", LayerAdjustment.Halftone),
    FilterScanlines("filter_scanline", LayerAdjustment.Scanlines),
    FilterGlitch("filter_glitch", LayerAdjustment.Glitch),
    FilterRipple("filter_ripple", LayerAdjustment.Ripple),
    FilterTwirl("filter_swirl", LayerAdjustment.Twirl),
    CanvasCW("image_rotate_cw", Res.string.canvas_cw),
    CanvasCCW("image_rotate_ccw", Res.string.canvas_ccw),
    Crop("tool_crop", Res.string.canvas_crop),
    ResizeImage("canvas_resize", Res.string.resize_image),
    ResizeCanvas("canvas_adjust", Res.string.resize_canvas),
    ZoomIn("zoom_in", Res.string.zoom_in, "Ctrl+="),
    ZoomOut("zoom_out", Res.string.zoom_out, "Ctrl+-"),
    Fit("fit_canvas", Res.string.fit_canvas, "Ctrl+0"),
    ActualSize("zoom_100", Res.string.actual_size, "Ctrl+1"),
    RotateQuarterRight("rotate_canvas", Res.string.shortcut_def_rotate_canvas),
    RotateQuarterLeft(
        "rotate_canvas_ccw", Res.string.shortcut_def_rotate_ccw, desktopShortcut(ROTATE_CANVAS_CCW_SHORTCUT),
    ),
    RotateRight("rotate_fine_cw", Res.string.shortcut_def_rotate_fine_cw, "6"),
    RotateLeft("rotate_fine_ccw", Res.string.shortcut_def_rotate_fine_ccw, "4"),
    ResetRotation("rotate_reset", Res.string.shortcut_def_rotate_reset),
    Mirror("flip_canvas", Res.string.shortcut_def_flip_canvas),
    FlipVertical("flip_canvas_vertical", Res.string.shortcut_def_flip_canvas_vertical),
    LockView("toggle_view_lock", Res.string.lock_view),
    PixelGrid("toggle_pixel_grid", Res.string.shortcut_def_pixel_grid),
    Animation("layer_animation", Res.string.flipbook_open),
    PlayPause("anim_play_pause", Res.string.shortcut_def_anim_play_pause),
    CyclePlayback("anim_loop", Res.string.shortcut_def_anim_loop),
    FirstFrame("anim_first", Res.string.shortcut_def_anim_first),
    LastFrame("anim_last", Res.string.shortcut_def_anim_last),
    PreviousFrame("anim_prev_frame", Res.string.flipbook_back, ","),
    NextFrame("anim_next_frame", Res.string.flipbook_next, "."),
    OnionSkin("anim_onion", Res.string.onion_toggle),
    OnionSettings("onion_settings", Res.string.onion_settings),
    ComicPanels("tool_panel", Res.string.panel_tool_title),
    Guides("panel_drawing_guide", Res.string.guide_title),
    CloseGuidePanel("guide_close_panel", Res.string.shortcut_def_guide_close_panel),
    GuideLines("guide_show", Res.string.shortcut_def_guide_show),
    GuideAssist("guide_assist", Res.string.shortcut_def_guide_assist),
    SymmetryGuide("guide_symmetry", Res.string.shortcut_def_guide_symmetry),
    PerspectiveGuide("guide_perspective", Res.string.shortcut_def_guide_perspective),
    Navigator("navigator", Res.string.panel_navigator),
    ZenMode("toggle_zen_mode", Res.string.shortcut_def_zen_mode, "Tab"),
    FullScreen("fullscreen", Res.string.full_screen, "F11"),
    Layouts("workspace_layouts", Res.string.layout_presets),
    ResetLayout("reset_layout", Res.string.reset_layout),
    Shortcuts("shortcut_editor", Res.string.shortcuts, "F1"),
    ;

    constructor(bindingId: String, filter: LayerAdjustment, vararg keys: String) :
        this(bindingId, filterItems.getValue(filter.id).nameRes, *keys, filter = filter)

    val opensFilter get() = this == Filters || this == FilterRecentEdit || filter != null || category != null

    val targetsFilter get() = opensFilter || this == FilterRecentApply

    override val defaults = when {
        bindingId.startsWith("tool_") -> desktopToolKeys(bindingId)
        bindingId == "flip_canvas" -> listOf(desktopShortcut(MIRROR_CANVAS_SHORTCUT))
        else -> keys.toList()
    }
}

private val canvasGeometryCommands = setOf(
    Command.ResizeCanvas, Command.Crop, Command.ResizeImage, Command.CanvasCW, Command.CanvasCCW,
)

/** A nonuniform image resample would distort the retained brush tips and pressure widths. */
internal fun StudioDocument.blocksVectorGeometry(command: Command): Boolean =
    command == Command.ResizeImage && hasVectorLayers

typealias LayerMode = com.reverie.paint.document.LayerBlend

data class StudioLayer(
    val id: Long,
    val name: String,
    val visible: Boolean,
    val locked: Boolean,
    val opacity: Int,
    val blend: LayerMode = LayerMode.Normal,
    val alphaLocked: Boolean = false,
    val preview: androidx.compose.ui.graphics.ImageBitmap? = null,
    val node: LayerNode = LayerNode(),
    val maskPreview: androidx.compose.ui.graphics.ImageBitmap? = null,
    val isReference: Boolean = false,
    val isBackground: Boolean = false,
    val colorLabel: Int = 0,
    val backgroundColor: Int? = null,
    val paintedFillColor: Int? = null,
) {
    val supportsPaint get() = node.paint && !isBackground
    val targetsVector get() = node.vector && !node.maskSelected
    // A text layer may have an editable mask even when its own pixels cannot be changed directly.
    internal val supportsTransparencyMask get() = node.supportsTransparencyMask && !isBackground
    internal val supportsHostPixelActions get() = node.supportsPixelEdits && !isBackground && !node.hasText
    internal val supportsPixelActions get() = supportsHostPixelActions && !node.maskSelected
    val targetAlphaLocked get() = alphaLocked && !node.maskSelected
    val targetOpacity get() = if (node.maskSelected) node.maskOpacity else opacity
}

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
    val referenceLayer get() = layers.firstOrNull { it.isReference }
    val hasVectorLayers get() = layers.any { it.node.vector }
    val canDrawVector get() = current?.let { it.targetsVector && !it.isBackground && canEdit(active) } == true
    /** Direct pixel edits may target a vector layer's mask, never the saved line projection. */
    val editable get() = current?.let { layer ->
        val node = layer.node
        val target = if (node.maskSelected) {
            layer.supportsTransparencyMask && node.maskEnabled == true && !node.maskLocked
        } else layer.supportsPixelActions
        target && canEdit(active)
    } == true
    /** Clearing and flipping preserve editable lines. Only clearing can partition them at a selection. */
    val canClearTarget get() = current?.targetAlphaLocked == false && (editable || canDrawVector)
    val canFlipTarget get() = canClearTarget && (selection == null || current?.targetsVector != true)
    val canEraseSelection get() = selection != null && canClearTarget && current?.let {
        !it.node.maskSelected && (it.supportsPaint || it.targetsVector)
    } == true
    internal val rasterPlanes get() = layers.size + layers.count { it.node.hasMask }
    val structured get() = layers.any { !it.node.paint || it.node.hasMask }
    val independentFrames get() = layers.all { it.node.independent }
}

sealed interface LayerEdit {
    val index: Int
    data class Node(
        override val index: Int, val action: NodeAction, val value: Int = 0, val name: String = "",
        val mapping: LayerMapping? = null,
    ) : LayerEdit
    data class Composition(override val index: Int, val change: CompEdit) : LayerEdit
    data class Pattern(override val index: Int, val layerId: Long, val tile: ImageBitmap) : LayerEdit
    data class Branches(
        override val index: Int, val indices: List<Int>, val action: NodeAction,
        val aboveGroup: Boolean = false, val name: String = "",
    ) : LayerEdit
    /** A layer detail action may refer to the only editable child of an active group. */
    data class Action(override val index: Int, val layerId: Long, val command: Command) : LayerEdit {
        init {
            require(command == Command.Clear || command == Command.Duplicate || command == Command.MergeDown ||
                command == Command.FlipLayerH || command == Command.FlipLayerV)
        }
    }
    data class Select(override val index: Int) : LayerEdit
    data class Reference(override val index: Int, val enabled: Boolean) : LayerEdit
    data class ColorLabel(override val index: Int, val label: Int) : LayerEdit
    data class FromLayer(
        override val index: Int, val mode: Int = 0, val showResult: Boolean = true,
    ) : LayerEdit
    data class Show(override val index: Int, val visible: Boolean) : LayerEdit
    data class Lock(override val index: Int, val locked: Boolean) : LayerEdit
    data class Blend(override val index: Int, val mode: LayerMode) : LayerEdit
    data class AlphaLock(override val index: Int, val locked: Boolean) : LayerEdit
    sealed interface Preview : LayerEdit
    data class Opacity(override val index: Int, val value: Int, val mask: Boolean = false) : Preview
    data class Stroke(override val index: Int, val layerId: Long, val style: LayerStroke) : Preview
    data class Rename(override val index: Int, val name: String) : LayerEdit
    data class Move(override val index: Int, val to: Int) : LayerEdit
    data class Remove(override val index: Int) : LayerEdit
}

/** A host replaces the whole document snapshot only after the engine has accepted an edit. */
@Stable
class StudioState(internal val rasterLimits: RasterLimits? = null) {
    var layerComps by mutableStateOf(LayerComps())
    var layerCompPreview: ((LayerComp, Int, (ImageBitmap?) -> Unit) -> Unit)? = null
    var exportLayerComps: ((LayerComp?) -> Unit)? = null
    var layerCompProgress by mutableStateOf<Pair<Int, Int>?>(null)
    var cancelLayerCompExport: (() -> Unit)? = null
    var layerCompExported by mutableStateOf(false)
    var markedLayerIds by mutableStateOf(emptySet<Long>())
    // Retain absent IDs until the next document so undoing a group deletion restores its fold.
    var collapsedGroupIds by mutableStateOf(emptySet<Long>())
        internal set
    private var snapshot by mutableStateOf(StudioDocument(0, 0, emptyList(), -1, false, false, false))
    var document: StudioDocument
        get() = snapshot
        set(value) {
            if (markedLayerIds.isNotEmpty() && !snapshot.sameLayerMembership(value)) markedLayerIds = emptySet()
            if (snapshot !== value) {
                animation.pendingDeletion = null
                pendingVectorRasterization = null
                layerHit.dismiss()
                canvasMenu.dismissAll()
            }
            if (snapshot.current?.id != value.current?.id) {
                animation.clearSelection()
                revealSelectedLayer(value)
            }
            if (value.width <= 0) {
                zenMode = false
                collapsedGroupIds = emptySet()
            }
            snapshot = value
            typography.syncLayer()
        }
    val typography = StudioTypography(this)
    val actions = StudioActions()
    val history = StudioHistory(actions)
    val layerFlash = StudioLayerFlash()
    val layerHit = StudioLayerHit()
    val canvasMenu = StudioCanvasMenu()
    val vectorGesture = StudioVectorGesture()
    var vectorInkMode by mutableStateOf(StudioVectorInkMode.Draw)
    internal var pendingVectorRasterization by mutableStateOf<VectorRasterization?>(null)

    /** Also used by the rasterize shortcut when no layer panel is visible. */
    fun requestVectorRasterization() {
        if (pendingVectorRasterization == null && document.current?.targetsVector == true &&
            available(Command.Rasterize)
        ) pendingVectorRasterization = VectorRasterization(document, animation.timeline)
    }

    // An eraser preset is still the brush tool with its own tip, flow, diameter and pressure response.
    internal var brushEraseOverride by mutableStateOf<Boolean?>(null)
    val brushEraseMode: Boolean get() = tool == StudioTool.Brush &&
        (brushEraseOverride ?: (stamps.current?.preset?.eraser == true))

    fun toggleBrushEraseMode() {
        if (typography.locked) {
            actions.show(Res.string.canvas_toast_text_tool_locked, Res.drawable.ic_text)
            return
        }
        if (tool != StudioTool.Brush) {
            actions.show(Res.string.toast_eraser_mode_require_brush, Res.drawable.ic_brush)
            return
        }
        brushEraseOverride = !brushEraseMode
        actions.show(
            if (brushEraseMode) Res.string.toast_eraser_mode_on else Res.string.toast_eraser_mode_off,
            Res.drawable.ic_eraser_mode,
        )
    }

    var touchDisabled by mutableStateOf(false)
        private set

    fun toggleTouch() {
        keyboard.multiTap.cancel()
        touchDisabled = !touchDisabled
        actions.show(
            if (touchDisabled) Res.string.toast_canvas_touch_disabled else Res.string.toast_canvas_touch_enabled,
            Res.drawable.ic_touch_off,
        )
    }

    fun noLayerAtPoint() = actions.show(Res.string.canvas_toast_no_layer_content, Res.drawable.ic_layers)
    val layerSliders = StudioLayerSliders(this)
    val layerOpacity = StudioLayerOpacity(this)
    val panelEvasion = StudioPanelEvasion(this)
    internal var windows by mutableStateOf(WorkspaceWindows())
    var workspace: Workspace
        get() = windows.layout
        set(value) { windows = windows.withLayout(value) }
    // Both rail layouts share this window across documents, independently of the professional dock and held Q.
    val quickColorPlacement = QuickColorPlacement()
    var railQuickColorOpen: Boolean
        get() = windows.visible(DockItem.QUICK_COLOR, studio = false)
        set(value) { windows = windows.restoreLegacy(DockItem.QUICK_COLOR, value) }
    var layerHeaderInheritAlpha by mutableStateOf(false)
    var style by mutableStateOf(StudioLayoutStyle())
        private set
    val onboarding = StudioOnboarding()
    // Like PaintingPage, expose the three canvas rails for the duration of the walkthrough.
    // Transient canvas presentation. Neither the saved workspace nor the OS window is changed.
    var zenMode by mutableStateOf(false)
        private set

    fun toggleZenMode() {
        if (!available(Command.ZenMode)) return
        zenMode = !zenMode
        if (zenMode) {
            panelEvasion.cancel()
            actions.show(Res.string.gesture_action_fullscreen, Res.drawable.ic_focus_view)
        } else if (actions.message == Res.string.gesture_action_fullscreen) actions.message = null
    }

    val studio get() = style.mode == WorkspaceMode.STUDIO && !onboarding.active
    internal val railQuickColorVisible get() = !studio && !onboarding.active && railQuickColorOpen
    var overlay by mutableStateOf<DockItem?>(null)
        private set
    internal var pinnedPanels by mutableStateOf(emptyList<DockItem>())
        private set
    internal var cancelPanelDrag: (() -> Unit)? = null
    internal val brushColors = StudioColorSelection()
    var colorTab by brushColors::colorTab
    var quickColorTab by mutableIntStateOf(0)
    var quickColorFollowsStylus by mutableStateOf(true)
    var quickColorAutoHideOnStroke by mutableStateOf(false)

    fun applyStyle(next: StudioLayoutStyle) {
        if (next.mode != style.mode) windows = windows.dismissTemporaryColor()
        if (next.mode != style.mode || next.panelPinning != style.panelPinning) clearOverlayPanels()
        style = next
    }

    fun panelVisible(item: DockItem) = when {
        studio -> workspace.visible(item)
        item == DockItem.QUICK_COLOR -> railQuickColorVisible
        onboarding.active -> item in pinnedPanels || (item == DockItem.LAYERS && onboarding.showLayers)
        else -> overlay == item || item in pinnedPanels
    }

    fun startOnboarding() {
        zenMode = false
        cancelOverlayDrag()
        cancelShortcutInput()
        overlay = null
        guidePanelOpen = false
        onboarding.start()
    }

    fun openEditor(item: DockItem) = showPanel(item, studio || !panelVisible(item))

    fun showPanel(item: DockItem, open: Boolean = true) {
        if (item == DockItem.QUICK_COLOR) {
            windows = windows.dismissTemporaryColor()
            if (!studio) {
                if (!onboarding.active) railQuickColorOpen = open
                return
            }
        }
        if (studio) workspace = if (open) workspace.focus(item) else workspace.hide(item)
        else if (!open) {
            if (overlay == item) overlay = null
            if (item in pinnedPanels) pinnedPanels = pinnedPanels - item
        } else if (item in pinnedPanels) {
            pinnedPanels = (pinnedPanels - item) + item
        } else if (!item.toolbar && item != DockItem.CANVAS && item in studioPanels) overlay = item
    }

    internal fun togglePanelPin(item: DockItem) {
        if (studio || !style.panelPinning || item.paintingPopup == null) return
        if (item in pinnedPanels) {
            pinnedPanels = pinnedPanels - item
            overlay = item
        } else if (overlay == item) {
            overlay = null
            pinnedPanels = pinnedPanels + item
        }
    }

    fun cancelOverlayDrag(): Boolean {
        val cancel = cancelPanelDrag ?: return false
        cancel()
        return true
    }

    fun dismissOverlayPanel(): Boolean {
        if (cancelOverlayDrag()) return true
        val panel = overlay ?: pinnedPanels.lastOrNull()
            ?: DockItem.QUICK_COLOR.takeIf { railQuickColorVisible } ?: return false
        showPanel(panel, false)
        return true
    }

    fun clearOverlayPanels() {
        panelEvasion.cancel()
        cancelPanelDrag?.invoke()
        cancelPanelDrag = null
        overlay = null
        pinnedPanels = emptyList()
    }

    fun resetLayout() {
        if (!studio) clearOverlayPanels()
        when (style.mode) {
            WorkspaceMode.STUDIO -> if (!workspace.locked) workspace = Workspace.default()
            WorkspaceMode.FLOATING -> applyStyle(style.resetFloating())
            WorkspaceMode.ATTACHED -> applyStyle(style.copy(leftHand = false))
        }
    }

    var dark by mutableStateOf(true)
    var homeEntry by mutableIntStateOf(0)
    var promptSaveOnExit by mutableStateOf(true)
    var authorProfiles by mutableStateOf(AuthorProfiles.restore())
    var appLanguage by mutableStateOf("")
    var changeLanguage: ((String) -> Unit)? = null
    internal var reopenGeneralSettings = false
    var performanceHudEnabled by mutableStateOf(false)
    var renderScheduleMode by mutableStateOf(RenderScheduleMode.DEFAULT)
    var maxUndoSteps by mutableIntStateOf(UndoLimits.DEFAULT)
    var autoSaveEnabled by mutableStateOf(true)
    var autoSaveIntervalMinutes by mutableIntStateOf(5)
    var autoSaveMaxSnapshots by mutableIntStateOf(SnapshotLimits.DEFAULT)
    var autoSaveToastEnabled by mutableStateOf(true)
    internal val autoSaveNotices = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun checkpointSaved(periodic: Boolean = true) {
        hasCheckpoint = true
        if (periodic && autoSaveToastEnabled) autoSaveNotices.tryEmit(Unit)
    }

    var accent by mutableStateOf(paletteColor(DEFAULT_ACCENT_HEX))
    val appearance = StudioAppearance()
    var shortcuts by mutableStateOf(StudioShortcuts.Default)
    var shortcutBehavior by mutableStateOf(com.reverie.paint.model.ShortcutBehavior())
    var shortcutDrags by mutableStateOf<Map<String, DragAction>>(emptyMap())
    internal val keyboard = StudioKeyboard(this)
    var toolIcons: StudioToolIcons? = null
    val awaitingPick get() = keyboard.pendingPress != null
    internal val toolPreview = StudioToolPreview()
    var resourcePacks by mutableStateOf<List<ResourcePack>>(emptyList())
    var gradient by mutableStateOf(StudioGradient())
    val gradientSwatches = StudioGradientSwatches<StudioGradientSwatches.Actions>()
    val fillPresets = StudioGradientSwatches<StudioGradientSwatches.EditActions>()
    var editingGradient by mutableStateOf(false)
    private var selectedTool by mutableStateOf(StudioTool.Brush)
    internal var lastTool = StudioTool.Brush
        private set
    internal var previousZoomTool = StudioTool.Brush
        private set
    /** Hosts can restore a transient transform mask when a selection tool is activated. */
    var onToolActivated: (StudioTool) -> Unit = {}
    var tool: StudioTool
        get() = when {
            !selectedTool.gradient -> selectedTool
            gradient.kind == 1 -> StudioTool.RadialGradient
            else -> StudioTool.LinearGradient
        }
        set(value) {
            if (value == StudioTool.Picker && value != selectedTool) sampling.previousTool = tool
            if (value == StudioTool.Zoom && value != selectedTool) previousZoomTool = tool
            restoreTool(value)
            if (value.gradient) gradient = gradient.copy(kind = if (value == StudioTool.RadialGradient) 1 else 0)
        }

    /** Return from a temporary tool without treating an angular, symmetric or diamond ramp as a linear choice. */
    internal fun restoreTool(value: StudioTool) {
        if (value == selectedTool) {
            // Reselecting the brush restores the tip's default operation.
            if (value == StudioTool.Brush) brushEraseOverride = null
            // Redo can hide a transformed mask while the selection tool remains active.
            if (value.selects) onToolActivated(value)
            return
        }
        if (!typography.allow(value)) return
        if (typography.active && value != StudioTool.Text) {
            typography.finish(true) { if (!typography.locked) restoreTool(value) }
            return
        }
        if (shape.active && value.shapeType == null) {
            commitShape()
            if (shape.active) return
        }
        value.shapeType?.let { if (shape.type != it) shape.switchType(it) }
        if (!value.gradient) commitGradient()
        if (quickShape.active) quickShape.keepFreehand()
        toolPreview.clear()
        lasso.clear()
        brushEraseOverride = null
        // All shape subtypes share a single tool in the painting toolbar.
        if (tool.shapeType == null || value.shapeType == null) lastTool = tool
        selectedTool = value
        onToolActivated(value)
        if (value == StudioTool.Smudge && kritaAvailable && smudgePreset == null && !busy) {
            preferredSmudgePreset()?.let { presets.select(it) }
        }
    }

    /** A delayed sample must not undo a manual tool change. Continuing with the picker is a new selection. */
    fun finishPicker(origin: StudioTool, target: StudioTool?) {
        if (target == null || target == origin || tool != origin) return
        if (target.gradient) restoreTool(target) else tool = target
    }

    var wheelShape by mutableStateOf("SQUARE")
    var colorModel by mutableStateOf("hsv")
    var harmonyMode by mutableStateOf(com.reverie.paint.model.ColorHarmonyMode.COMPLEMENTARY)
    var shadingSphere by brushColors::shadingSphere
    var sphereBase by brushColors::sphereBase
    var harmonyHue by brushColors::harmonyHue
    var tip by mutableStateOf(BrushTip.Round)
    var layerBlendModes by mutableStateOf(LayerMode.portable)
    var kritaAvailable by mutableStateOf(false)
    var autoTip by mutableStateOf(KritaTip())
    var rasterSurface by mutableStateOf(RasterSurface())
    /** Resolve on use so a temporarily missing PNG survives a library save and can be restored. */
    val brushRasterSurface: RasterSurface get() {
        val stamp = stamps.current?.preset
        val surface = stamp?.surface?.withAvailableAssets(
            presets.patterns, presets.maskTips, presets.customPatterns.keys, presets.customMaskTips.keys,
        ) ?: rasterSurface
        return if (stamp?.smudge != null && surface.masking) surface.copy(masking = false) else surface
    }
    val eraser = StudioEraser()
    val eraserActive get() = tool == StudioTool.Eraser
    var activeRasterSurface: RasterSurface
        get() = if (eraserActive) eraser.surface else brushRasterSurface
        set(value) {
            if (eraserActive) {
                eraser.surface = value
                return
            }
            val stamp = stamps.current
            if (stamp?.preset == null) rasterSurface = value
            else stamps.editPreset(stamp.id) { it.copy(surface = value) }
        }
    val brushTips get() = if (kritaAvailable) BrushTip.entries else portableBrushes
    var liquify by mutableStateOf(LiquifyOptions())
    val shape = PaintingShapeState()
    var shapeOptions: ShapeOptions
        get() = shape.options
        set(value) { shape.options = value }
    var onShapeCommit: (duplicate: Boolean) -> Unit = { if (!it) shape.clear() }

    fun commitShape() {
        if (shape.active) onShapeCommit(false)
    }

    fun duplicateShape() {
        if (shape.active) onShapeCommit(true)
    }

    fun cancelShape() {
        if (!shape.active) return
        shape.clear()
        actions.show(Res.string.toast_cancelled, Res.drawable.ic_x)
    }

    fun undoShapeNode() {
        if (shape.active && shape.undoNode()) actions.show(Res.string.toast_undo_vertex, Res.drawable.ic_undo)
    }

    internal var shapeOffset by mutableStateOf(Offset.Zero)
    var smoothing by mutableStateOf(BrushSmoothing())
    var penOnlyMode by mutableStateOf(false)
    var penModeSingleFingerPanEnabled by mutableStateOf(true)
    var penModeStylusEyedropperEnabled by mutableStateOf(false)
    val pressureCurve = com.reverie.paint.studio.home.PressureCurveSettings()
    var pressureSmoothing by mutableFloatStateOf(0f)
    var speedPressure by mutableStateOf(false)
    val speedPressureSource = SpeedPressureSource()
    var speedPressureFingerOnly by mutableStateOf(true)
    var speedPressureInfluence by mutableFloatStateOf(.7f)
    var brushSizeScalesWithCanvas by mutableStateOf(true)
    var requestedBrushDiameter by mutableFloatStateOf(BrushTip.Round.diameter)
        private set

    /** A small document may temporarily cap the tip. Preserve the chosen size across presets and restarts. */
    fun restoreBrushDiameter(value: Float) {
        if (value.isFinite()) requestedBrushDiameter = value.coerceIn(1f, MAX_PRESET_DIAMETER.toFloat())
    }

    // The regular brush, built-in blender and loaded smudge preset must survive a temporary tool switch.
    val smudgeActive get() = tool == StudioTool.Smudge
    var smudgeDiameter by mutableFloatStateOf(48f)
    var smudgeOpacity by mutableFloatStateOf(1f)
    var smudgeFlow by mutableFloatStateOf(1f)
    var smudgeCategory by mutableStateOf(BrushGroupIds.BLEND)
    var smudgePresetId by mutableStateOf<String?>(null)
    var smudgeSettings by mutableStateOf<StudioPresetSettings?>(null)
        private set
    val smudgePreset get() = smudgeSettings?.preset
    var smudgeDefaults by mutableStateOf<StudioPresetSettings?>(null)
        private set

    /** A null id requests the default blender. An empty id is an explicit choice of the built-in tool. */
    fun preferredSmudgePreset(names: List<String> = presets.names): String? {
        val id = smudgePresetId
        if (id == "") return null
        if (id != null) return id.takeIf { presets.catalog.source(it) in names }
        return names.firstOrNull { it.substringBeforeLast('.') == "k)_Blender_Basic" }
            ?: names.firstOrNull { presets.catalog.group(it) == BrushGroupIds.BLEND }
    }

    fun smudgeUseBuiltin() {
        rememberPresetEdits()
        smudgePresetId = ""
        smudgeSettings = null
        smudgeDefaults = null
    }

    fun smudgeUsePreset(id: String, preset: StudioPreset, defaults: StudioPresetSettings) {
        if (id != preset.filename || id != defaults.filename) return
        rememberPresetEdits()
        smudgePresetId = id
        smudgeDefaults = defaults
        smudgeSettings = presets.settingsFor(StudioTool.Smudge, preset, defaults)
    }

    internal fun resetSmudgePreset() {
        smudgeSettings = smudgeDefaults
    }

    internal var activeCategory: String
        get() = when (tool) {
            StudioTool.Eraser -> eraser.category
            StudioTool.Smudge -> smudgeCategory
            else -> presets.category
        }
        set(value) {
            when (tool) {
                StudioTool.Eraser -> eraser.category = value
                StudioTool.Smudge -> smudgeCategory = value
                else -> presets.category = value
            }
        }
    internal val activeDefaults get() = when (tool) {
        StudioTool.Eraser -> eraser.defaults
        StudioTool.Smudge -> smudgeDefaults
        else -> presets.defaults
    }
    private fun requestedSize(input: StudioTool) = when (input) {
        StudioTool.Eraser -> eraser.requestedDiameter
        StudioTool.Smudge -> smudgeSettings?.size ?: smudgeDiameter
        else -> requestedBrushDiameter
    }
    val requestedDiameter get() = requestedSize(tool)

    internal fun restoreActiveDiameter(value: Float) {
        if (!value.isFinite()) return
        val size = value.coerceIn(1f, MAX_PRESET_DIAMETER.toFloat())
        val settings = smudgeSettings
        when {
            eraserActive -> {
                val current = eraser.settings
                if (current != null) eraser.settings = current.copy(size = size) else eraser.diameter = size
            }
            !smudgeActive -> restoreBrushDiameter(size)
            settings != null -> smudgeSettings = settings.copy(size = size)
            else -> smudgeDiameter = size
        }
    }

    /** Stylus eraser and drag overrides do not change the selected toolbar tool. */
    fun diameterFor(input: StudioTool): Float = limitedDiameter(requestedSize(input), input)

    var diameter: Float
        get() = diameterFor(tool)
        set(value) {
            if (value.isFinite()) restoreActiveDiameter(limitedDiameter(value))
        }
    var brushOpacity by mutableFloatStateOf(1f)
    fun opacityFor(input: StudioTool) = when (input) {
        StudioTool.Eraser -> eraser.effectiveOpacity
        StudioTool.Smudge -> smudgeSettings?.opacity ?: smudgeOpacity
        else -> brushOpacity
    }
    var opacity: Float
        get() = opacityFor(tool)
        set(value) {
            if (!value.isFinite()) return
            val next = value.coerceIn(0f, 1f)
            val settings = smudgeSettings
            when {
                eraserActive -> {
                    val current = eraser.settings
                    if (current != null) eraser.settings = current.copy(opacity = next) else eraser.opacity = next
                }
                !smudgeActive -> brushOpacity = next
                settings != null -> smudgeSettings = settings.copy(opacity = next)
                else -> smudgeOpacity = next
            }
        }
    var quickSliderMode by mutableIntStateOf(0)
    private var portableFlow by mutableFloatStateOf(1f)
    var portableBrushFlow: Float
        get() = portableFlow
        set(value) {
            if (value.isFinite()) portableFlow = value.coerceIn(0f, 1f)
        }

    fun builtinFlowFor(input: StudioTool) = when (input) {
        StudioTool.Eraser -> eraser.flow
        StudioTool.Smudge -> smudgeFlow
        else -> portableBrushFlow
    }

    /** Preset edits stay with their paintop, independently of the portable brushes and stamps. */
    var brushFlow: Float
        get() = activePreset?.flow ?: builtinFlowFor(tool)
        set(value) {
            if (!value.isFinite()) return
            val current = activePreset
            val flow = value.coerceIn(0f, 1f)
            when {
                current != null -> activePreset = current.copy(flow = flow)
                eraserActive -> eraser.flow = flow
                smudgeActive -> smudgeFlow = flow
                else -> portableBrushFlow = flow
            }
        }

    var color by brushColors::color
    /** Stable background ink for gradients and brush mixing, independent of the comparison swatch. */
    var secondaryColor by mutableStateOf(Color.White)
    var previousColor by brushColors::previousColor
    var fadeToTransparent by mutableStateOf(false)
    val gradientDraft = StudioGradientDraft(this)
    var onGradientFinish: (Boolean) -> Unit = { gradientDraft.clear() }
    var onGradientStyleChanged: () -> Unit = {}

    fun commitGradient() {
        if (gradientDraft.active) onGradientFinish(true)
    }

    fun cancelGradient() {
        if (gradientDraft.active) onGradientFinish(false)
    }

    var busy by mutableStateOf(false)
    private var editorActive by mutableStateOf(false)
    internal var inputDialogCount by mutableIntStateOf(0)
    var editingText: Boolean
        get() = editorActive || inputDialogCount > 0
        set(value) { editorActive = value }
    internal val toolPopupCount = mutableIntStateOf(0)
    val toolPopupOpen get() = toolPopupCount.intValue > 0
    var backKeyAction by mutableStateOf(BackKeyAction.NONE)
    internal var openWorkspaceMenu: (() -> Unit)? = null
    var workspaceMenuOpen = false
        internal set

    val lasso = LassoDraft()
    val measure = StudioMeasure()
    val quickShape = StudioQuickShape()
    val savedSelections = StudioSavedSelections()
    // A hidden transform mask can be dismissed but must not enable edits or draw an outline.
    var transformSelectionPending by mutableStateOf(false)
    var selectionMode by mutableIntStateOf(0)
    var selectionPropsOpen by mutableStateOf(false)
    val sampling = StudioSampling()
    var selectionOptions: SelectionOptions
        get() = sampling.selection
        set(value) { sampling.selection = value }
    private val canChangeSelectionOptions
        get() = !busy && !editingText && !lasso.drawing && document.width > 0 && document.height > 0

    /** Change the next selection operation without replacing the mask or committing a polygon draft. */
    fun applySelectionShortcut(command: Command): Boolean {
        if (!canChangeSelectionOptions) return false
        when (command) {
            Command.ReplaceSelection -> selectionMode = 0
            Command.AddSelection -> selectionMode = 1
            Command.SubtractSelection -> selectionMode = 2
            Command.IntersectSelection -> selectionMode = 3
            Command.CycleSelectionSample -> sampling.cycleSelectionSource()
            else -> return false
        }
        return true
    }

    internal val toleranceDrag = SelectionToleranceDrag()
    fun cancelSelectionTolerance() = toleranceDrag.cancel(this)
    // Display-only alpha images. The editable selection remains owned by the document engine.
    var selectionMaskImage by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var selectionPreviewMask by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var selectionPreview by mutableStateOf<CanvasArea?>(null)
    // An empty subtract/intersect preview must also hide the previously committed outline.
    var colorPreviewVisible by mutableStateOf(false)
    var hasCheckpoint by mutableStateOf(false)
    val handHeld get() = keyboard.drag.action == DragAction.PAN || keyboard.drag.action == DragAction.ZOOM
    val viewport = StudioViewport()
    var quickShapeOptions by mutableStateOf(QuickShapeOptions())
    var guidePanelOpen by mutableStateOf(false)
    internal var guidePanelRequest by mutableIntStateOf(0)
    var guides by mutableStateOf(StudioGuides())
    val palettes = StudioPalettes()
    val presets = StudioPresets()
    val stamps = StudioStamps(presets.raster)
    var globalSliderSlots by mutableStateOf<Map<PresetSlider, List<Double?>>>(emptyMap())
    fun presetFor(input: StudioTool): StudioPreset? = when {
        input == StudioTool.Eraser -> eraser.preset
        input == StudioTool.Smudge -> smudgePreset
        stamps.selectedId == null -> presets.active
        else -> null
    }
    var activePreset: StudioPreset?
        get() = presetFor(tool)
        internal set(value) {
            if (eraserActive && value?.filename != eraser.presetId) return
            if (smudgeActive && value?.filename != smudgePresetId) return
            if (!eraserActive && !smudgeActive) presets.active = value
            if (value == null) return
            // Workbench edits belong to the preset. Each open tool retains its own flow.
            if (eraserActive || smudgeActive) {
                presets.active?.takeIf { it.filename == value.filename }?.let { presets.active = value.copy(flow = it.flow) }
            }
            eraser.settings?.takeIf { it.filename == value.filename }?.let {
                eraser.settings = it.copy(preset = if (eraserActive) value else value.copy(flow = it.preset.flow))
            }
            smudgeSettings?.takeIf { it.filename == value.filename }?.let {
                smudgeSettings = it.copy(preset = if (smudgeActive) value else value.copy(flow = it.preset.flow))
            }
        }
    val flipbook = FlipbookOptions()
    val animation = StudioAnimationState()

    /** Additional plain paint layers. Hosts without a fixed raster budget leave this unspecified. */
    val remainingPaintLayers: Int? by derivedStateOf {
        rasterLimits?.let {
            val doc = document
            (it.planeLimit(doc.width, doc.height, animation.timeline) - doc.rasterPlanes).coerceAtLeast(0)
        }
    }
    internal val hasLayerRoom get() = remainingPaintLayers != 0
    val timelapse = StudioTimelapseState()
    var reference by mutableStateOf(ReferenceState())
        private set
    var showNavigator by mutableStateOf(false)
    var referenceShowViewport by mutableStateOf(true)
    private var allowReferenceRotation by mutableStateOf(true)
    var referenceAllowRotation: Boolean
        get() = allowReferenceRotation
        set(value) {
            if (!value) reference.resetRotation()
            allowReferenceRotation = value
        }

    var referenceCanvasColorAt: (Int, Int) -> Color? = { _, _ -> null }

    /** Also invalidates pending reference loads when two documents have the same dimensions. */
    fun resetReferenceWindow() {
        reference = ReferenceState()
        showNavigator = false
    }

    val mixing = StudioMixingState()
    var pigmentMixing by mutableStateOf(false)
    var updatePigmentMixing: (Boolean) -> Unit = {}

    val ink: Int get() = color.copy(alpha = opacity).toArgb()
    val diameterText: String
        get() {
            val limits = brushLimits
            return brushPixelNumber(diameter, limits.minimum.toFloat(), brushMaximum(limits).toFloat()) + " px"
        }
    val cursorDiameter: Float get() = if (tool == StudioTool.Liquify) liquify.size else diameter

    internal fun resizeTip(factor: Float) {
        if (tool == StudioTool.Liquify) {
            liquify = liquify.copy(size = (liquify.size * factor).coerceIn(LiquifyOptions.MIN, LiquifyOptions.MAX))
        } else if (tool.shapeType != null) {
            shapeOptions = shapeOptions.copy(strokeWidth = (shapeOptions.strokeWidth * factor).coerceIn(1f, 100f))
        } else diameter *= factor
    }

    fun selectColor(next: Color) = brushColors.selectColor(next)

    fun swapColors() {
        val foreground = color
        previousColor = foreground
        color = secondaryColor
        secondaryColor = foreground
    }

    internal fun resetColors() {
        previousColor = color
        color = Color.Black
        secondaryColor = Color.White
        actions.show(Res.string.shortcut_toast_colors_reset, Res.drawable.ic_palette)
    }

    fun available(command: Command): Boolean = !busy && when (command) {
        Command.GuideAssist -> guides.config.supportsAssist()
        Command.Fit, Command.ActualSize, Command.ZoomIn, Command.ZoomOut, Command.RotateLeft,
        Command.RotateRight -> document.width > 0 && !viewport.locked
        Command.RotateQuarterLeft, Command.RotateQuarterRight, Command.ResetRotation,
        Command.Mirror, Command.FlipVertical -> document.width > 0
        Command.ZenMode -> document.width > 0 && !onboarding.active
        Command.ResetLayout -> !studio || !workspace.locked
        Command.Undo -> shape.active || typography.active || gradientDraft.active || document.canUndo || lasso.count > 0 || quickShape.active
        Command.Redo -> !shape.active && !typography.active && !gradientDraft.active && document.canRedo
        Command.PickLayer, Command.QuickMenu -> document.layers.isNotEmpty() && !typography.active && !gradientDraft.active &&
            !quickShape.active && !shape.active && !lasso.active
        Command.Transform -> transformTargets().isNotEmpty()
        Command.PreviousLayer, Command.NextLayer ->
            layerShortcutReady() && !layerSliders.dragging && document.adjacentLayer(command) != null
        in layerEditCommands -> layerShortcutEdit(command) != null
        Command.SoloLayer -> layerShortcutReady() && document.canSolo(document.active, flipbook.display)
        Command.FillLayerForeground -> layerShortcutReady() && document.canFillLayerForeground()
        Command.IncreaseLayerOpacity, Command.DecreaseLayerOpacity ->
            layerShortcutReady() && !layerSliders.dragging && document.canStepLayerOpacity()
        Command.FlipLayerH, Command.FlipLayerV -> layerShortcutReady() && document.canFlipTarget
        Command.Clear -> layerShortcutReady() && document.canClearTarget
        in canvasGeometryCommands -> document.width > 0 && !document.blocksVectorGeometry(command) &&
            (command == Command.ResizeCanvas || command == Command.Crop || document.layers.none { it.node.hasText })
        Command.DeleteLayer -> layerShortcutReady() && when {
            animation.timeline == null || document.current?.node?.maskSelected == true ->
                document.canDeleteCurrentTarget()
            else -> canRemoveLayer(document.active)
        }
        Command.Cut -> document.editable && document.current?.targetAlphaLocked == false
        Command.Tone -> document.editable
        Command.ComicPanels -> document.layers.isNotEmpty() && !onboarding.active
        Command.AddLayer, Command.ImportLayer -> hasLayerRoom && document.canInsertAt(document.active)
        Command.Paste -> document.current != null && (hasLayerRoom || document.canPasteInPlace)
        Command.Duplicate -> canDuplicateLayer(document.active)
        Command.Copy -> document.current?.node?.hasClipboardTarget == true
        Command.OnionSettings, Command.OnionSkin -> if (animation.timeline != null) {
            timelineReady() && animation.onOnionChange != null
        } else document.independentFrames && document.layers.any { it.visible }
        Command.Animation, Command.CyclePlayback -> if (animation.timeline != null) timelineReady()
            else document.independentFrames && document.layers.any { it.visible }
        Command.PlayPause -> animation.timeline?.let { timelineReady() && it.playbackCount > 1 }
            ?: (FrameSequence.from(document, flipbook.pin).layers.size > 1)
        Command.FirstFrame, Command.LastFrame, Command.PreviousFrame, Command.NextFrame ->
            if (animation.timeline != null) timelineReady() && animation.destination(command) != null
            else flipbook.display.destination(document, command) != null
        Command.SelectAll, Command.LayerToSelection -> document.current?.node?.adjustment == false
        Command.ReplaceSelection, Command.AddSelection, Command.SubtractSelection, Command.IntersectSelection,
        Command.CycleSelectionSample -> canChangeSelectionOptions
        Command.UndoLassoPoint, Command.CancelLasso -> lasso.active
        Command.FinishLasso -> lasso.count > 0 && !lasso.drawing
        Command.ExpandSelection, Command.ContractSelection, Command.FeatherSelection, Command.SmoothSelection ->
            document.selection != null && !lasso.active
        Command.SaveSelection -> document.selection != null && !lasso.active && hasSelectionRoom
        Command.AddSelectionMask -> layerShortcutReady() && !lasso.active && !layerSliders.dragging &&
            document.selection != null && canAttachSelection()
        Command.InvertSelection -> document.width > 0 && !lasso.active
        Command.Deselect -> document.selection != null || transformSelectionPending
        Command.EraseSelection -> document.canEraseSelection
        Command.CopySelectionNew -> hasLayerRoom && document.canCopySelectionToNewLayer()
        Command.CutSelectionNew -> hasLayerRoom && document.selection != null && document.canClearTarget &&
            document.current?.node?.maskSelected == false
        Command.CopySelectionHere, Command.CutSelectionHere ->
            document.selection != null && document.editable && document.current?.node?.maskSelected == false &&
                document.current?.targetAlphaLocked == false
        Command.SaveTemplate -> animation.timeline == null && document.layers.isNotEmpty()
        Command.Rasterize -> document.canRasterize(document.active, animation.timeline)
        Command.MergeDown -> document.canMergeDown(animation.timeline)
        Command.New, Command.Open, Command.Close, Command.Shortcuts, Command.Recovery, Command.Layouts,
        Command.Settings -> true
        Command.FilterCompare, Command.FilterReset -> false
        else -> if (command.targetsFilter) filterTargets().isNotEmpty() else document.width > 0
    }
}

/** All dimensions and pointer positions here are canvas-local physical pixels. */
@Stable
class StudioViewport {
    private val transform = CanvasViewTransform()
    // Buttons and reference panes must not replace a held keyboard shortcut's anchor.
    private val buttonZoom = ShortcutZoom()
    internal val shortcutZoom = ShortcutZoom()
    private val wheel = CanvasScrollZoom()
    private val scratch = FloatArray(2)
    internal var docWidth = 0
        private set
    internal var docHeight = 0
        private set
    internal var width by mutableIntStateOf(0)
        private set
    internal var height by mutableIntStateOf(0)
        private set
    var view by mutableStateOf(CanvasViewportTransform(1f, 0f, 0f, 0f))
        private set
    var mirrored by mutableStateOf(false)
        private set
    var flippedY by mutableStateOf(false)
        private set
    var locked by mutableStateOf(false)
    private var fit by mutableFloatStateOf(1f)
    val scale get() = view.zoom * fit

    fun resize(w: Int, h: Int, documentWidth: Int, documentHeight: Int, fitToEdges: Boolean = false) {
        val next = CanvasFit.scale(w, h, documentWidth, documentHeight, fitToEdges) ?: return
        if (width != w || height != h || docWidth != documentWidth || docHeight != documentHeight) {
            shortcutZoom.reset()
        }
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

    internal fun snapshotTransform() = CanvasViewTransform().also { refresh(it) }

    private fun refresh(target: CanvasViewTransform = transform) {
        target.update(
            width, height, view.panX, view.panY, view.zoom, fit, view.rotation,
            docWidth, docHeight, docWidth, docHeight, flipX = mirrored, flipY = flippedY,
        )
    }

    internal fun docToScreen(point: Offset): Offset {
        transform.docToScreen(point.x, point.y, scratch)
        return Offset(scratch[0], scratch[1])
    }

    fun screenToDoc(x: Float, y: Float, out: FloatArray) = transform.screenToDoc(x, y, out)
    internal fun docToScreen(x: Float, y: Float, out: FloatArray) = transform.docToScreen(x, y, out)

    fun pan(dx: Float, dy: Float) {
        if (!locked) panGesture(dx, dy)
    }

    // Two-finger navigation may pan even when the zoom and rotation are locked.
    internal fun panGesture(dx: Float, dy: Float) {
        if (!dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) return
        view = view.copy(panX = view.panX + dx, panY = view.panY + dy)
        refresh()
    }

    internal fun scroll(delta: Float, sensitivity: Int, x: Float = width / 2f, y: Float = height / 2f) {
        if (locked || width <= 0 || height <= 0) return
        applyGesture(wheel.step(view, delta, sensitivity, x - width / 2f, y - height / 2f) ?: return)
    }

    // The shape editor keeps two-finger pan available when zoom is locked, as on Android.
    internal fun applyShapeGesture(pinch: com.reverie.paint.model.QuickShapeViewportGesture) {
        view = view.copy(zoom = if (locked) view.zoom else pinch.zoom, panX = pinch.panX, panY = pinch.panY)
        refresh()
    }

    internal fun applyGesture(next: CanvasViewportTransform) {
        if (locked || view == next) return
        view = next
        refresh()
    }

    fun zoom(increase: Boolean, x: Float = width / 2f, y: Float = height / 2f) {
        buttonZoom.point(x, y, width, height)
        stepZoom(buttonZoom, increase, now = 0, repeat = false)
    }

    internal fun stepZoom(anchor: ShortcutZoom, increase: Boolean, now: Long, repeat: Boolean) {
        if (locked) return
        view = anchor.step(
            view.zoom, view.rotation, view.panX, view.panY, width, height, now, increase, repeat,
        ) ?: return
        refresh()
    }

    /** User view controls keep both mirror axes. Loading a document resets them even when locked. */
    fun fitCanvas() = applyGesture(CanvasViewportTransform(1f, 0f, 0f, 0f))

    fun actualSize() = applyGesture(view.copy(zoom = 1f / fit))

    fun reset(actual: Boolean = false, orientation: CanvasOrientation? = null) {
        shortcutZoom.reset()
        view = CanvasViewportTransform(if (actual) 1f / fit else 1f, orientation?.rotationDegrees ?: 0f, 0f, 0f)
        mirrored = false
        flippedY = false
        refresh()
    }

    fun rotate(clockwise: Boolean) {
        if (locked) return
        val step = if (clockwise) CanvasViewportStep.ROTATE_CW else CanvasViewportStep.ROTATE_CCW
        view = step.apply(view.zoom, view.rotation, view.panX, view.panY, false) ?: return
        refresh()
    }

    // Android's explicit quarter turns and reset keep the pan vector and work with navigation locked.
    fun rotateQuarter(clockwise: Boolean) {
        val angle = if (clockwise) view.rotation + 90f else view.rotation - 90f + 360f
        view = view.copy(rotation = angle % 360f)
        refresh()
    }

    fun resetRotation() {
        view = view.copy(rotation = 0f)
        refresh()
    }

    /** The pixels have already moved. Keep the pan and the other view axis unchanged. */
    fun clearMirror(horizontal: Boolean) {
        if (horizontal) mirrored = false else flippedY = false
        refresh()
    }

    // As on Android, locking navigation still allows explicit flips around the view center.
    fun mirror(vertical: Boolean = false) {
        viewFlipMirroredPan(view.panX, view.panY, view.rotation, !vertical, vertical, scratch)
        view = view.copy(panX = scratch[0], panY = scratch[1])
        if (vertical) flippedY = !flippedY else mirrored = !mirrored
        refresh()
    }
}
