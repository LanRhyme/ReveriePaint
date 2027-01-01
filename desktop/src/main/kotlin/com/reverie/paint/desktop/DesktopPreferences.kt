// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BackKeyAction
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.gallery_index_unavailable
import com.reverie.paint.studio.resources.gallery_recent_only
import com.reverie.paint.studio.resources.gradient_map_swatch_import_failed
import com.reverie.paint.studio.resources.gradient_preset_read_error
import com.reverie.paint.studio.home.GalleryFolders
import com.reverie.paint.studio.home.TabletProtocol
import com.reverie.paint.studio.home.TabletSettings
import com.reverie.paint.studio.home.GalleryPreferences
import com.reverie.paint.studio.create.CanvasPresetItem
import com.reverie.paint.studio.KritaTip
import com.reverie.paint.studio.PresetDynamics
import com.reverie.paint.studio.home.autoSaveMinutes
import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.brushScrollSnapshot
import com.reverie.paint.studio.rememberPresetEdits
import com.reverie.paint.studio.restoreBrushScroll
import com.reverie.paint.studio.KritaShape
import com.reverie.paint.studio.shapeType
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.ShapePivot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.reverie.paint.desktop.files.atomicWrite
import com.reverie.paint.model.CanvasEditAction
import com.reverie.paint.model.AuthorProfilePreset
import com.reverie.paint.model.AuthorProfiles
import com.reverie.paint.model.HomeCardId
import com.reverie.paint.model.HomeCardKey
import com.reverie.paint.model.HomeCardLayoutConfig
import com.reverie.paint.model.RenderScheduleMode
import com.reverie.paint.model.SnapshotLimits
import com.reverie.paint.model.UndoLimits
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.BrushInputProfile
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.model.ColorHarmonyMode
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.DragKey
import com.reverie.paint.model.FloatingEdgeAnchor
import com.reverie.paint.model.OnionDecayMode
import com.reverie.paint.model.StrokeFilterOptions
import com.reverie.paint.model.toProfileJson
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.studio.studioPanels
import com.reverie.paint.model.workspace.WorkspaceCodec
import com.reverie.paint.studio.BrushTip
import com.reverie.paint.studio.CanvasDoubleTap
import com.reverie.paint.studio.CanvasLongPress
import com.reverie.paint.studio.FrameDisplay
import com.reverie.paint.studio.OnionSettings
import com.reverie.paint.studio.LiquifyOptions
import com.reverie.paint.studio.WarpMode
import com.reverie.paint.studio.StudioColorTab
import com.reverie.paint.model.ShortcutBehavior
import com.reverie.paint.studio.StudioShortcuts
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.EyedropperOffsetDirection
import com.reverie.paint.model.GestureConfig
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.EncloseFillRegionMode
import com.reverie.paint.studio.EncloseFillOptions
import com.reverie.paint.studio.FillOptions
import com.reverie.paint.studio.SelectionOptions
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.snapshotPresetEdits
import com.reverie.paint.studio.snapshotPresetParameters
import com.reverie.paint.studio.TimelapseSettings
import com.reverie.paint.studio.StudioTool
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.util.Properties
import org.jetbrains.compose.resources.StringResource

private const val MAX_SETTINGS_BYTES = 128 * 1024
private const val ONBOARDING_COMPLETED = "onboarding_completed_v1"
private const val QUICK_SLIDER_MODE = "quick_slider"
private const val QUICK_SLIDER_SLOTS = "quick_slider_slots"
internal const val QUICK_COLOR_OPEN = "quick_color_open"
internal const val QUICK_COLOR_COLLAPSED = "quick_color_collapsed"
internal const val QUICK_COLOR_ANCHOR_LAND = "quick_color_anchor_land"
internal const val QUICK_COLOR_ANCHOR_PORT = "quick_color_anchor_port"
internal const val QUICK_COLOR_TAB = "quick_color_tab"
internal const val QUICK_COLOR_FOLLOWS_STYLUS = "quick_color_follows_stylus"
internal const val QUICK_COLOR_AUTO_HIDE_ON_STROKE = "quick_color_auto_hide_on_stroke"
internal const val CANVAS_LONG_PRESS_ACTION = "canvas_long_press_action"
internal const val CANVAS_DOUBLE_TAP_ACTION = "canvas_double_tap_action"
internal const val CANVAS_MULTI_FINGER_ACTIONS = "canvas_multi_finger_actions"
internal const val BRUSH_SLIDE_ADJUST_ENABLED = "brush_slide_adjust_enabled"
private const val BACK_KEY_ACTION = "back_key_action"
private const val GESTURE_CONTINUOUS_UNDO = "gesture_continuous_undo"
private const val SHORTCUTS = "shortcuts_v3"
private const val SHORTCUT_DRAG_ACTIONS = "shortcut_drag_actions"
private val dragSlots = DragKey.entries.flatMap {
    listOf(it.slot("global"), it.slot("brush"), it.slot("eraser"))
}.toSet()
private val desktopPanels get() = studioPanels

/** Remove unsupported mobile panes, including the references left in saved restore positions. */
internal fun Workspace.forDesktop(): Workspace {
    var layout = if (locked) copy(locked = false) else this
    for (item in items) {
        if (item !in desktopPanels) layout = layout.hide(item)
    }
    val slots = layout.hidden.filter { it.item in desktopPanels }.map { slot ->
        slot.copy(
            neighbours = slot.neighbours.filter { it in desktopPanels },
            index = slot.neighbours.take(slot.index).count { it in desktopPanels },
        )
    }
    return layout.copy(locked = locked, hidden = slots)
}

private fun configHome(): File {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val variable = if (windows) "APPDATA" else "XDG_CONFIG_HOME"
    val fallback = if (windows) "AppData/Roaming" else ".config"
    val root = System.getenv(variable)?.let(::File)?.takeIf { it.isAbsolute }
        ?: File(System.getProperty("user.home"), fallback)
    return root.resolve("ReveriePaint")
}

/** Persistent editor and window preferences. Document state and active gestures are never saved. */
internal class DesktopPreferences(
    configDirectory: File = configHome(), windows: Boolean = System.getProperty("os.name").startsWith("Windows"),
) {
    val tablet = TabletSettings(supportsProtocolChoice = windows)
    private val file = configDirectory.resolve("settings.properties")
    private var loadedSettings: Properties? = null
    private var restoredBrush: DesktopBrushSnapshot? = null
    private var unknownDrags = emptyList<String>()
    val recordingDirectory = configDirectory.resolve("timelapse")
    val references = DesktopReferenceStore(configDirectory)
    val wallpaper = DesktopWallpaper(configDirectory)
    val backupPlanStore = DesktopBackupPlanStore(configDirectory)
    val paletteStore = DesktopPaletteStore(configDirectory)
    val gradientMapStore = DesktopGradientMapStore(configDirectory)
    val fillPresetStore = DesktopGradientMapStore(configDirectory, DesktopGradientMapStore.Library.FILL)
    val resourcePacks = DesktopResourcePacks(configDirectory)
    var resourcePackLoadError by mutableStateOf(false)
        private set
    private val brushStore = DesktopBrushStore(configDirectory)
    val fonts = DesktopFontStore(configDirectory)
    val stampStore = DesktopStampStore(configDirectory)
    val brushAssets = DesktopBrushAssets(configDirectory)
    val toolIcons = DesktopToolIconStore(configDirectory)
    val templateStore = DesktopTemplateStore(configDirectory)
    val news by lazy { DesktopNewsStore(configDirectory, enabled = desktopNewsEnabled) }
    val dailyQuotes = DesktopDailyQuotes(configDirectory).actions
    val creationStats by lazy { DesktopCreationStats(configDirectory, gallery) }
    private var recentFiles by mutableStateOf(emptyList<File>())
    var recent: List<File>
        get() = recentFiles
        set(files) {
            recentFiles = files.asSequence().map { it.absoluteFile.normalize() }.distinct().take(MAX_RECENT).toList()
        }
    var initialBrushPending = !file.exists()
        private set

    var workspaceSetupCompleted by mutableStateOf(false)
    var ignoreLargeCanvasWarning by mutableStateOf(false)
    private val galleryStore = DesktopGalleryStore(configDirectory)
    var galleryNotice by mutableStateOf<StringResource?>(null)
        private set
    fun dismissGalleryNotice() {
        galleryNotice = null
    }

    val galleryFolders = GalleryFolders()
    var gallery by mutableStateOf<List<File>>(emptyList())
        private set
    var galleryOptions = GalleryPreferences()
        private set
    var canvasPresets by mutableStateOf<List<CanvasPresetItem>>(emptyList())
    var homeLayout by mutableStateOf(HomeCardLayoutConfig())
    var homePaletteMode by androidx.compose.runtime.mutableIntStateOf(0)

    fun rememberProject(file: File) = rememberProject(file, galleryFolders.current)

    fun rememberProject(file: File, folder: String) {
        val path = file.absoluteFile.normalize()
        // On Windows another casing can designate the same file. Keep the key used by its covers.
        val existing = gallery.firstOrNull { it == path }
        val entry = existing ?: path
        when {
            existing != null -> if (gallery.first() != entry) gallery = listOf(entry) + (gallery - entry)
            gallerySpace > 0 -> {
                galleryFolders.add(entry.path, folder)
                gallery = listOf(entry) + gallery
            }
            entry !in recent && !galleryStore.unavailable -> galleryNotice = Res.string.gallery_recent_only
        }
        recent = listOf(entry) + recent
        directory = entry.parentFile
    }

    val gallerySpace get() = MAX_GALLERY - gallery.size

    /** A gallery import indexes paths, without opening them or evicting older work and stack covers. */
    fun addGalleryFiles(files: List<File>, folder: String): List<File> {
        if (folder.isNotEmpty() && folder !in galleryFolders.folders) return emptyList()
        val seen = gallery.toHashSet()
        val added = files.asSequence().map { it.absoluteFile.normalize() }.filter(seen::add).take(gallerySpace).toList()
        if (added.isEmpty()) return emptyList()
        galleryFolders.addAll(added.map { it.path }, folder)
        gallery = added + gallery
        directory = added.first().parentFile
        return added
    }

    /** Copies, unlike imports, also become recent. Keep both lists in the original selection order. */
    fun rememberCopies(files: List<File>, folder: String): List<File> {
        val added = addGalleryFiles(files, folder)
        if (added.isNotEmpty()) recent = added + recent
        return added
    }

    fun renamedGalleryFile(old: File, new: File) {
        if (old !in gallery || (old != new && new in gallery)) return
        galleryFolders.replaceArtwork(old.path, new.path)
        gallery = gallery.map { if (it == old) new else it }.distinct()
        recent = recent.map { if (it == old) new else it }
    }

    fun forgetProjects(paths: Set<String>) {
        gallery = gallery.filterNot { it.path in paths }
        galleryFolders.retain(gallery.mapTo(mutableSetOf()) { it.path })
        recent = recent.filterNot { it.path in paths }
    }

    var directory: File? = null
    var windowWidth = 1280
    var windowHeight = 830
    var maximized = false

    /** One Android StringSet entry per line. Keep unrecognized bindings out of the editor but round-trip them. */
    private fun restoreDrags(raw: String?): Map<String, DragAction> {
        val unknown = mutableListOf<String>()
        val result = mutableMapOf<String, DragAction>()
        for (entry in raw.orEmpty().lineSequence()) {
            if (entry.isBlank()) continue
            val slot = entry.substringBeforeLast(':', "")
            val name = entry.substringAfterLast(':')
            val action = DragAction.entries.find { it.name == name }
            if (slot in dragSlots && action != null) result[slot] = action else unknown += entry
        }
        unknownDrags = unknown
        return result
    }

    fun restore(state: StudioState) {
        paletteStore.restore(state.palettes)
        try {
            state.gradientSwatches.items = gradientMapStore.read()
        } catch (_: IOException) {
            // A later update must re-read the file under the lock before replacing it.
            state.gradientSwatches.report(Res.string.gradient_map_swatch_import_failed)
        }
        try {
            state.fillPresets.items = fillPresetStore.read()
        } catch (_: IOException) {
            state.fillPresets.report(Res.string.gradient_preset_read_error)
        }
        try {
            state.resourcePacks = resourcePacks.restore()
            resourcePackLoadError = false
        } catch (_: Exception) {
            // Never overwrite a damaged or unreadable catalog with an empty one.
            resourcePackLoadError = true
        }
        brushStore.restore(state.presets)
        state.presets.acceptsImportedBrushes = { catalog, edits, imported ->
            brushStore.canStore(
                state.snapshotPresetEdits() + edits, catalog, state.snapshotPresetParameters(),
                state.presets.importedDefaults + imported, state.presets.raster.edits,
            )
        }
        stampStore.restore(state.stamps)
        loadedSettings = Properties()
        val values = try {
            readSettings()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        val catalog = galleryStore.restore(values)
        gallery = catalog.files
        recent = catalog.recent
        catalog.restore(galleryFolders)
        galleryNotice = Res.string.gallery_index_unavailable.takeIf { galleryStore.unavailable }
        if (values == null) {
            if (brushStore.legacyParameters) state.migratePresetParameters()
            restoredBrush = captureBrush(state)
            return
        }
        loadedSettings = values
        fun read(key: String) = values.getProperty(key)
        fun path(key: String): File? = try {
            read(key)?.let(::File)?.toPath()?.takeIf { it.isAbsolute }?.normalize()?.toFile()
        } catch (_: InvalidPathException) {
            null
        }
        // Existing desktop installs already have a layout. Do not reset it on upgrade.
        workspaceSetupCompleted = read("workspace_setup_completed_v2")?.toBooleanStrictOrNull() ?: true
        state.onboarding.completed = read(ONBOARDING_COMPLETED)?.toBooleanStrictOrNull() ?: workspaceSetupCompleted
        ignoreLargeCanvasWarning = read("ignore_large_canvas_warning")?.toBooleanStrictOrNull() ?: false
        tablet.select(TabletProtocol.fromKey(read("tablet_protocol")))
        state.promptSaveOnExit = read("prompt_save_on_exit")?.toBooleanStrictOrNull() ?: true
        state.appLanguage = read("app_language").orEmpty()
        state.authorProfiles = AuthorProfiles.restore(
            AuthorProfilePreset.listFromJson(read("author_profile_presets_json")), read("active_author_profile_id"),
        )
        state.viewport.locked = read("is_view_transform_locked")?.toBooleanStrictOrNull() ?: false
        state.applyStyle(values.restoreLayoutStyle())
        state.quickSliderMode = read(QUICK_SLIDER_MODE)?.toIntOrNull()?.takeIf { it in 0..1 } ?: 0
        state.globalSliderSlots = read(QUICK_SLIDER_SLOTS)?.let { BrushInputProfile.decode(it).banks }.orEmpty()
        state.referenceAllowRotation = read("ref_allow_rotation")?.toBooleanStrictOrNull() ?: true
        state.referenceShowViewport = read("ref_show_viewport")?.toBooleanStrictOrNull() ?: true
        state.history.barEnabled = read("undo_bar")?.toBooleanStrictOrNull() ?: true
        state.history.toastEnabled = read("undo_toast")?.toBooleanStrictOrNull() ?: true
        state.layerFlash.enabled = read("layer_flash_enabled")?.toBooleanStrictOrNull() ?: false
        state.layerHeaderInheritAlpha = read("layer_header_inherit_alpha")?.toBooleanStrictOrNull() ?: false
        state.wheelShape = read("wheel_shape")?.takeIf { it in setOf("SQUARE", "TRIANGLE", "CIRCLE") } ?: "SQUARE"
        state.colorModel = read("color_model")?.takeIf {
            state.wheelShape == "SQUARE" && it in setOf("hsv", "v-hsv", "hsl", "hsy")
        } ?: "hsv"
        state.harmonyMode = ColorHarmonyMode.entries.find { it.name == read("color_harmony_mode") }
            ?: ColorHarmonyMode.COMPLEMENTARY
        state.shadingSphere = read("color_shading_sphere")?.toBooleanStrictOrNull() ?: false
        state.sphereBase = read("color_sphere_base")?.toIntOrNull()?.let { Color(it).copy(alpha = 1f) }
        state.harmonyHue = read("color_harmony_hue")?.toFloatOrNull()?.takeIf { it in 0f..360f } ?: -1f
        state.colorTab = StudioColorTab.entries.find { it.name == read("color_panel_tab") } ?: StudioColorTab.Wheel
        state.railQuickColorOpen = read(QUICK_COLOR_OPEN)?.toBooleanStrictOrNull() ?: false
        state.quickColorPlacement.restore(
            collapsed = read(QUICK_COLOR_COLLAPSED)?.toBooleanStrictOrNull() ?: false,
            landscape = FloatingEdgeAnchor.decode(read(QUICK_COLOR_ANCHOR_LAND)),
            portrait = FloatingEdgeAnchor.decode(read(QUICK_COLOR_ANCHOR_PORT)),
        )
        state.quickColorTab = read(QUICK_COLOR_TAB)?.toIntOrNull()?.takeIf { it in 0..3 } ?: 0
        state.quickColorFollowsStylus = read(QUICK_COLOR_FOLLOWS_STYLUS)?.toBooleanStrictOrNull() ?: true
        state.quickColorAutoHideOnStroke = read(QUICK_COLOR_AUTO_HIDE_ON_STROKE)?.toBooleanStrictOrNull() ?: false
        state.guides = values.restoreGuides()
        state.quickShapeOptions = restoreQuickShapeOptions(read("quick_shape_options"))
        state.stamps.select(read("stamp_id"))
        state.rasterSurface = values.readRasterSurface()
        state.workspace = WorkspaceCodec.decode(read("workspace"))?.forDesktop() ?: Workspace.default()
        val shortcuts = read(SHORTCUTS)
        val previousShortcuts = read("shortcuts_v2")
        // The old default Delete erased pixels. Never upgrade an existing profile to deleting layers silently.
        state.shortcuts = StudioShortcuts.decode(
            shortcuts ?: previousShortcuts ?: read("shortcuts"),
            legacyDesktop = shortcuts == null && previousShortcuts == null,
            legacyLayerKeys = shortcuts == null,
        )
        state.shortcutDrags = restoreDrags(read(SHORTCUT_DRAG_ACTIONS))
        val behavior = ShortcutBehavior()
        state.shortcutBehavior = ShortcutBehavior(
            autoRepeat = read("shortcut_auto_repeat")?.toBooleanStrictOrNull() ?: behavior.autoRepeat,
            holdTemporary = read("shortcut_hold_temporary")?.toBooleanStrictOrNull() ?: behavior.holdTemporary,
            threshold = read("shortcut_hold_ms")?.toIntOrNull()?.coerceIn(ShortcutBehavior.holdRange)
                ?: behavior.threshold,
        )
        state.palettes.restore(
            state.palettes.users, read("palette_id"),
            read("recent_colors").orEmpty().split(',').take(16),
        )
        state.palettes.showDefaultRecent = read("recent_defaults")?.toBooleanStrictOrNull()
            ?: (read("recent_colors") == null)
        state.fadeToTransparent = read("gradient_fade")?.toBooleanStrictOrNull() ?: false
        state.flipbook.display = FrameDisplay(
            pin = read("frames_background")?.toBooleanStrictOrNull() ?: false,
            onion = values.restoreOnion(),
        )
        state.animation.manualKeyframes = read("manual_keyframes")?.toBooleanStrictOrNull() ?: false
        state.animation.onionSettings = values.restoreOnion("timeline_")
        val recording = TimelapseSettings()
        state.timelapse.settings = recording.copy(
            enabled = read("timelapse_recording")?.toBooleanStrictOrNull() ?: false,
            intervalMillis = read("timelapse_min_interval_ms")?.toLongOrNull() ?: recording.intervalMillis,
            maxFrames = read("timelapse_max_frames")?.toIntOrNull() ?: recording.maxFrames,
            resolution = read("timelapse_resolution")?.toIntOrNull() ?: recording.resolution,
            quality = read("timelapse_quality")?.toIntOrNull() ?: recording.quality,
        ).normalized()
        state.flipbook.setSpeed(read("frames_fps")?.toIntOrNull() ?: 12)
        state.flipbook.mode = com.reverie.paint.model.AnimationPlaybackMode.entries
            .firstOrNull { it.name == read("frames_mode") } ?: state.flipbook.mode
        state.mixing.pigment = read("mixing_pigment")?.toBooleanStrictOrNull() ?: true
        state.mixing.radius = read("mixing_radius")?.toFloatOrNull()?.takeIf { it in 3f..56f } ?: 24f
        state.dark = read("dark")?.toBooleanStrictOrNull() ?: state.dark
        values.restoreAppearance(state.appearance)
        fun unit(key: String, default: Double) = read(key)?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: default
        val distance = read("smoothing_distance")?.toDoubleOrNull()?.takeIf { it in 1.0..300.0 } ?: 30.0
        state.measure.width = read("measure_stroke_w")?.toFloatOrNull()?.takeIf { it in 1f..8f } ?: 2.5f
        val mode = read("liquify_mode")?.toIntOrNull()
        val warpSize = read("liquify_size")?.toFloatOrNull()
        state.liquify = LiquifyOptions(
            mode = WarpMode.entries.firstOrNull { it.id == mode } ?: WarpMode.Push,
            size = warpSize?.takeIf { it in LiquifyOptions.MIN..LiquifyOptions.MAX } ?: 128f,
            strength = unit("liquify_strength", .9).toFloat().coerceAtLeast(.05f),
            hardness = unit("liquify_hardness", .5).toFloat(),
        )
        // Before complete profiles were available these seven preferences were stored individually.
        state.smoothing = decodeBrushSmoothing(read("smoothing_profile")) ?: BrushSmoothing(
            mode = read("smoothing_mode")?.toIntOrNull()?.takeIf { it in BrushSmoothing.OFF..BrushSmoothing.PIXEL }
                ?: BrushSmoothing.BASIC,
            strength = unit("smoothing_strength", 0.0),
            minDistance = distance,
            maxDistance = distance,
            options = StrokeFilterOptions(
                mass = unit("smoothing_mass", .01),
                drag = unit("smoothing_drag", .98),
                samples = read("smoothing_samples")?.toIntOrNull()?.takeIf { it in 1..300 } ?: 20,
                finishCurve = read("smoothing_finish")?.toBooleanStrictOrNull() ?: true,
            ),
        )
        fun penFlag(key: String, androidKey: String, fallback: Boolean) =
            read(key)?.toBooleanStrictOrNull() ?: read(androidKey)?.toBooleanStrictOrNull() ?: fallback
        state.penOnlyMode = penFlag("pen_only_mode", "penOnlyMode", false)
        state.penModeSingleFingerPanEnabled =
            penFlag("pen_mode_single_finger_pan_enabled", "penModeSingleFingerPanEnabled", true)
        state.penModeStylusEyedropperEnabled =
            penFlag("pen_mode_stylus_eyedropper_enabled", "penModeStylusEyedropperEnabled", false)
        state.speedPressureFingerOnly = penFlag("speed_pressure_finger_only", "speedPressureFingerOnly", true)
        state.speedPressure = read("speed_pressure")?.toBooleanStrictOrNull() ?: false
        state.speedPressureInfluence = read("speed_pressure_influence")?.toFloatOrNull()?.takeIf { it in .05f..1f }
            ?: .7f
        state.pressureSmoothing = unit("pressure_smoothing", 0.0).toFloat()
        state.pressureCurve.restore(read("pressure_curve"))
        state.selectionMode = read("sel_mode")?.toIntOrNull()?.takeIf { it in 0..3 } ?: 0
        val defaults = SelectionOptions()
        state.selectionOptions = SelectionOptions(
            tolerance = read("sel_tol")?.toIntOrNull() ?: defaults.tolerance,
            sampleLayers = read("sel_sample")?.toIntOrNull() ?: defaults.sampleLayers,
            closeGap = read("sel_close_gap")?.toIntOrNull() ?: defaults.closeGap,
            expand = read("sel_expand")?.toIntOrNull() ?: defaults.expand,
            smooth = read("sel_smooth")?.toIntOrNull() ?: defaults.smooth,
            feather = read("sel_feather")?.toIntOrNull() ?: defaults.feather,
        ).normalized()
        val fill = FillOptions()
        state.sampling.fill = FillOptions(
            tolerance = read("fill_tol")?.toIntOrNull() ?: fill.tolerance,
            sampleLayers = read("fill_sample")?.toIntOrNull() ?: fill.sampleLayers,
            expand = read("fill_expand")?.toIntOrNull() ?: fill.expand,
            feather = read("fill_feather")?.toIntOrNull() ?: fill.feather,
            closeGap = read("fill_close_gap")?.toIntOrNull() ?: fill.closeGap,
            opacity = unit("fill_op", fill.opacity),
            composite = read("fill_cop") ?: fill.composite,
        ).normalized(allowReference = false)
        val enc = EncloseFillOptions()
        state.sampling.enclose = EncloseFillOptions(
            tolerance = read("enc_tol")?.toIntOrNull() ?: enc.tolerance,
            sampleLayers = read("enc_sample")?.toIntOrNull() ?: enc.sampleLayers,
            expand = read("enc_expand")?.toIntOrNull() ?: enc.expand,
            feather = read("enc_feather")?.toIntOrNull() ?: enc.feather,
            closeGap = read("enc_close_gap")?.toIntOrNull() ?: enc.closeGap,
            regionMode = EncloseFillRegionMode.fromId(read("enc_mode")?.toIntOrNull() ?: enc.regionMode.id),
            specificColor = read("enc_color")?.toIntOrNull() ?: enc.specificColor,
            includeContour = read("enc_inc_contour")?.toBooleanStrictOrNull() ?: enc.includeContour,
            erase = read("enc_erase")?.toBooleanStrictOrNull() ?: enc.erase,
        ).normalized(allowReference = false)
        state.sampling.picker = read("picker_sample")?.toIntOrNull()?.takeIf { it in 0..1 } ?: 1
        state.sampling.after = PickerAfterAction.fromId(read("picker_after_action"))
        val legacyPicker = read("long_press_eyedropper_enabled")?.toBooleanStrictOrNull()
        state.sampling.longPressAction = CanvasLongPress.fromId(read(CANVAS_LONG_PRESS_ACTION))
            ?: if (legacyPicker == false) CanvasLongPress.None else CanvasLongPress.Eyedropper
        state.canvasMenu.restore(read(CanvasEditAction.PREFERENCE_KEY))
        state.sampling.doubleTapAction = CanvasDoubleTap.fromId(read(CANVAS_DOUBLE_TAP_ACTION))
            ?: CanvasDoubleTap.SelectLayer
        val bindings = GestureConfig.desktopBindings(read(CANVAS_MULTI_FINGER_ACTIONS))
        state.sampling.multiFinger = GestureConfig(GestureConfig.DEFAULT_TRIGGER_MAPPINGS + bindings)
        state.backKeyAction = BackKeyAction.fromId(read(BACK_KEY_ACTION) ?: read("backKeyAction"))
        state.sampling.continuousUndo = read(GESTURE_CONTINUOUS_UNDO)?.toBooleanStrictOrNull()
            ?: read("gestureContinuousUndo")?.toBooleanStrictOrNull() ?: true
        state.sampling.brushSlideAdjustEnabled = read(BRUSH_SLIDE_ADJUST_ENABLED)?.toBooleanStrictOrNull() ?: true
        state.sampling.sensitivity = read("eyedropper_sensitivity")?.toIntOrNull() ?: 3
        state.sampling.loupe = EyedropperLoupeStyle.fromId(read("eyedropper_loupe_style"))
        state.sampling.offset = EyedropperOffsetDirection.fromId(read("eyedropper_offset_direction"))
        state.lasso.mode = read("lasso_sub_mode")?.toIntOrNull() ?: 0
        state.tool = StudioTool.entries.find { it.name == read("tool") } ?: state.tool
        state.gradient = values.restoreGradient(state.tool)
        state.shapeOptions = values.restoreShapeOptions()
        state.shape.pivot = ShapePivot.entries.firstOrNull { it.name == read("shape_pivot") } ?: ShapePivot.AUTO
        if (state.tool.shapeType == null) {
            ShapeType.entries.firstOrNull { it.name == read("shape_type") }?.let(state.shape::switchType)
        }
        val defaultTip = KritaTip()
        fun number(key: String, range: ClosedFloatingPointRange<Float>, fallback: Float) =
            read(key)?.toFloatOrNull()?.takeIf { it in range } ?: fallback
        state.portableBrushFlow = number(PORTABLE_BRUSH_FLOW, 0f..1f, 1f)
        state.smudgeDiameter = number("smudge_diameter", BrushSizeLimits.DIAMETERS, state.smudgeDiameter)
        state.smudgeOpacity = number("smudge_opacity", 0f..1f, state.smudgeOpacity)
        state.smudgeFlow = number("smudge_flow", 0f..1f, state.smudgeFlow)
        state.smudgePresetId = read("smudge_preset")
        read("smudge_category")?.let { state.smudgeCategory = it }
        fun isPreset(name: String) = name.endsWith(".kpp") || name.endsWith(".myb")
        if (state.stamps.customId == null) {
            state.presets.raster.pendingId = read(PORTABLE_PRESET)?.takeIf(::isPreset)
        }
        with(state.eraser) {
            diameter = number("eraser_diameter", BrushSizeLimits.DIAMETERS, diameter)
            opacity = number("eraser_opacity", 0f..1f, opacity)
            flow = number("eraser_flow", 0f..1f, flow)
            // Missing selects the default preset, while an empty id explicitly selects the built-in eraser.
            presetId = read("eraser_preset")?.takeIf { it.isEmpty() || isPreset(it) }
            read("eraser_category")?.takeIf { it.isNotBlank() }?.let { category = it }
            surface = values.readRasterSurface(ERASER_SURFACE_PREFIX)
        }
        if (brushStore.legacyParameters) state.migratePresetParameters()
        read("preset_category")?.let { state.presets.category = it }
        state.presets.mode = BrushPanelViewMode.fromPrefs(read("brush_panel_view_mode"), false)
        state.presets.restoreBrushScroll(values.readBrushScroll())
        state.presets.favorites = read("preset_favorites")?.lines()?.filter(::isPreset)?.toSet().orEmpty()
        state.presets.recent = read("preset_recent")?.lines()?.filter(::isPreset)?.distinct()?.take(20).orEmpty()
        state.presets.active = read("preset_name")?.takeIf(::isPreset)?.let {
            StudioPreset(
                it, number("preset_flow", 0f..1f, 1f), number("preset_angle", -180f..180f, 0f),
                number("preset_spacing", 0f..3f, 0f),
                dynamics = PresetDynamics.restore(read("preset_dynamics")),
                streamline = number("preset_streamline", 0f..1f, 0f),
                taper = number("preset_taper", 0f..1f, 0f),
                smoothing = decodeBrushSmoothing(read("preset_smoothing")),
                pressure = (state.presets.edits[it] ?: state.presets.importedDefaults[it])?.preset?.pressure,
            )
        }
        state.autoTip = KritaTip(
            shape = KritaShape.entries.find { it.name == read("krita_shape") } ?: defaultTip.shape,
            ratio = number("krita_ratio", .08f..1f, defaultTip.ratio),
            hardness = number("krita_hardness", .01f..1f, defaultTip.hardness),
            spacing = number("krita_spacing", .05f..2f, defaultTip.spacing),
            angle = number("krita_angle", -180f..180f, defaultTip.angle),
        )
        initialBrushPending = read("tip") == null && read("diameter") == null && state.presets.active == null
        state.tip = BrushTip.entries.find { it.name == read("tip") } ?: state.tip
        state.brushSizeScalesWithCanvas = read("brush_size_scales_with_canvas")?.toBooleanStrictOrNull() ?: true
        val savedDiameter = read("diameter")?.toFloatOrNull()?.takeIf { it in BrushSizeLimits.DIAMETERS }
        state.restoreBrushDiameter(savedDiameter ?: state.tip.diameter)
        state.brushOpacity = number("opacity", 0f..1f, state.brushOpacity)
        read("color")?.toIntOrNull()?.let { state.color = Color(it) }
        val previous = read("previous_color") ?: read("previousColor")
        previous?.toIntOrNull()?.let { state.previousColor = Color(it) }
        // Older desktop profiles used the comparison color as the secondary brush color too.
        (read("secondary_color") ?: previous)?.toIntOrNull()?.let { state.secondaryColor = Color(it) }
        windowWidth = read("width")?.toIntOrNull()?.takeIf { it in 320..32768 } ?: windowWidth
        windowHeight = read("height")?.toIntOrNull()?.takeIf { it in 240..32768 } ?: windowHeight
        maximized = read("maximized")?.toBooleanStrictOrNull() ?: maximized
        galleryOptions = GalleryPreferences(
            read("gallery_order").orEmpty(), read("gallery_size").orEmpty(),
            read("gallery_metadata")?.toBooleanStrictOrNull() ?: true,
        )
        canvasPresets = values.loadCanvasPresets()
        state.performanceHudEnabled = read("performance_hud_enabled")?.toBooleanStrictOrNull() ?: false
        state.renderScheduleMode = RenderScheduleMode.fromId(
            read("render_schedule_mode")?.toIntOrNull() ?: RenderScheduleMode.DEFAULT.id,
        )
        state.maxUndoSteps = UndoLimits.normalize(read("max_undo_steps")?.toIntOrNull())
        state.autoSaveEnabled = read("auto_save_enabled")?.toBooleanStrictOrNull() ?: true
        state.autoSaveIntervalMinutes = read("auto_save_interval_minutes")?.toIntOrNull()
            ?.takeIf { it in autoSaveMinutes } ?: 1
        state.autoSaveMaxSnapshots = read("auto_save_max_snapshots")?.toIntOrNull()
            ?.takeIf { it in SnapshotLimits.choices } ?: SnapshotLimits.DEFAULT
        state.autoSaveToastEnabled = read("auto_save_toast_enabled")?.toBooleanStrictOrNull() ?: true
        state.homeEntry = read("home_entry")?.toIntOrNull()?.takeIf { it in 0..2 } ?: 0
        read("accent")?.toIntOrNull()?.let { state.accent = Color(it).copy(alpha = 1f) }
        homeLayout = read("home_card_layout")?.let(HomeCardLayoutConfig::fromJson)
            ?: legacyHomeLayout(read("home_cards"))
        homePaletteMode = read("home_palette_mode")?.toIntOrNull()?.coerceIn(0, 1) ?: 0
        directory = path("directory")
        restoredBrush = captureBrush(state)
    }

    private fun readSettings(): Properties? {
        val bytes = try {
            Files.newInputStream(file.toPath(), NOFOLLOW_LINKS).use { it.readNBytes(MAX_SETTINGS_BYTES + 1) }
        } catch (_: NoSuchFileException) {
            return null
        }
        if (bytes.size > MAX_SETTINGS_BYTES) throw IOException("Desktop settings exceed the size limit")
        val values = Properties()
        try {
            bytes.decodeToString(throwOnInvalidSequence = true).reader().use { values.load(it) }
        } catch (error: IllegalArgumentException) {
            throw IOException("Cannot replace unreadable desktop settings", error)
        }
        if (values.getProperty("version") != "1") throw IOException("Unknown desktop settings version")
        return values
    }

    /** The serial writer checkpoints brush settings and edits to existing tips only. */
    @Throws(IOException::class)
    internal fun saveBrush(snapshot: DesktopBrushSnapshot) {
        try {
            Files.createDirectories(file.toPath().parent)
            persistBrush(snapshot, null)
        } catch (error: SecurityException) {
            throw IOException(error)
        }
    }

    private fun persistBrush(snapshot: DesktopBrushSnapshot, full: Properties?) {
        val local = snapshot.settings()
        val baseline = restoredBrush?.settings()
        brushStore.withBrushLock {
            val disk = readSettings()
            val before = loadedSettings
            // Old files omit defaults. Treat unmodified disk keys as the values restored in
            // this window, even if a newer writer has since made other defaults explicit.
            val remote = local.keys.associateWith { key ->
                val value = disk?.getProperty(key)
                if (before != null && value == before.getProperty(key)) baseline?.get(key) else value
            }
            // Never combine a preset name from one window and the dynamics from another.
            val remoteChanged = baseline != null && remote != baseline
            val keepRemote = remoteChanged && local == baseline
            if (remoteChanged && !keepRemote && local != remote) throw IOException("Brush changed in a different window")

            val values = full ?: Properties().apply {
                if (disk != null) putAll(disk) else {
                    setProperty("version", "1")
                    setProperty("workspace_setup_completed_v2", snapshot.workspaceSetupCompleted.toString())
                    setProperty(ONBOARDING_COMPLETED, snapshot.onboardingCompleted.toString())
                }
            }
            for ((key, value) in local) {
                val selected = if (keepRemote) disk?.getProperty(key) else value
                if (selected == null) values.remove(key) else values.setProperty(key, selected)
            }
            val publishGallery = full?.let {
                galleryStore.stageLocked(disk, it, GalleryIndex(gallery, recent, galleryFolders))
            }
            // Check the size and conflicts before replacing any file. The library itself
            // merges independent per-preset edits against the last version this window wrote.
            val bytes = if (values == disk) null else ByteArrayOutputStream().also { output ->
                output.writer(Charsets.UTF_8).use { values.writeSettings(it) }
                if (output.size() > MAX_SETTINGS_BYTES) throw IOException("Desktop settings exceed the size limit")
            }
            if (full == null && !stampStore.saveEdits(snapshot.stampEdits)) return@withBrushLock
            brushStore.saveLocked(
                snapshot.edits, snapshot.catalog, snapshot.parameters, snapshot.importedDefaults, snapshot.rasterEdits,
            )
            publishGallery?.invoke()
            if (bytes != null) atomicWrite(file) { bytes.writeTo(it) }
            if (!keepRemote) {
                loadedSettings = values
                restoredBrush = snapshot
            }
        }
    }

    @Throws(IOException::class)
    fun save(state: StudioState) {
        val drags = state.shortcutDrags
        val retained = unknownDrags.filterNot { it.substringBeforeLast(':') in drags }
        val values = Properties().apply {
            setProperty("version", "1")
            setProperty("workspace_setup_completed_v2", workspaceSetupCompleted.toString())
            setProperty(ONBOARDING_COMPLETED, state.onboarding.completed.toString())
            setProperty("ignore_large_canvas_warning", ignoreLargeCanvasWarning.toString())
            if (tablet.supportsProtocolChoice) setProperty("tablet_protocol", tablet.protocol.key)
            setProperty("prompt_save_on_exit", state.promptSaveOnExit.toString())
            setProperty("app_language", state.appLanguage)
            setProperty("author_profile_presets_json", AuthorProfilePreset.listToJson(state.authorProfiles.presets))
            setProperty("active_author_profile_id", state.authorProfiles.activeId)
            storeGuides(state.guides)
            setProperty("quick_shape_options", state.quickShapeOptions.encodePreferences())
            storeGradient(state.gradient)
            storeShapeOptions(state.shapeOptions)
            setProperty("shape_type", state.shape.type.name)
            setProperty("shape_pivot", state.shape.pivot.name)
            setProperty("is_view_transform_locked", state.viewport.locked.toString())
            storeLayoutStyle(state.style)
            setProperty(QUICK_SLIDER_MODE, state.quickSliderMode.toString())
            if (state.globalSliderSlots.isNotEmpty()) {
                setProperty(QUICK_SLIDER_SLOTS, BrushInputProfile(banks = state.globalSliderSlots).encode())
            }
            setProperty("ref_allow_rotation", state.referenceAllowRotation.toString())
            setProperty("ref_show_viewport", state.referenceShowViewport.toString())
            setProperty("undo_bar", state.history.barEnabled.toString())
            setProperty("undo_toast", state.history.toastEnabled.toString())
            setProperty("layer_flash_enabled", state.layerFlash.enabled.toString())
            setProperty("layer_header_inherit_alpha", state.layerHeaderInheritAlpha.toString())
            setProperty("color_panel_tab", state.colorTab.name)
            setProperty(QUICK_COLOR_OPEN, state.railQuickColorOpen.toString())
            setProperty(QUICK_COLOR_COLLAPSED, state.quickColorPlacement.collapsed.toString())
            state.quickColorPlacement.anchor(landscape = true)?.let {
                setProperty(QUICK_COLOR_ANCHOR_LAND, it.encode())
            }
            state.quickColorPlacement.anchor(landscape = false)?.let {
                setProperty(QUICK_COLOR_ANCHOR_PORT, it.encode())
            }
            setProperty(QUICK_COLOR_TAB, state.quickColorTab.toString())
            setProperty(QUICK_COLOR_FOLLOWS_STYLUS, state.quickColorFollowsStylus.toString())
            setProperty(QUICK_COLOR_AUTO_HIDE_ON_STROKE, state.quickColorAutoHideOnStroke.toString())
            setProperty("wheel_shape", state.wheelShape)
            setProperty("color_model", state.colorModel)
            setProperty("color_harmony_mode", state.harmonyMode.name)
            setProperty("color_shading_sphere", state.shadingSphere.toString())
            state.sphereBase?.let { setProperty("color_sphere_base", it.toArgb().toString()) }
            setProperty("color_harmony_hue", state.harmonyHue.toString())
            setProperty("workspace", WorkspaceCodec.encode(state.workspace.forDesktop()))
            setProperty("dark", state.dark.toString())
            storeAppearance(state.appearance)
            setProperty("gallery_order", galleryOptions.sort)
            setProperty("gallery_size", galleryOptions.cardSize)
            setProperty("gallery_metadata", galleryOptions.showMeta.toString())
            storeCanvasPresets(canvasPresets)
            setProperty("performance_hud_enabled", state.performanceHudEnabled.toString())
            setProperty("render_schedule_mode", state.renderScheduleMode.id.toString())
            setProperty("max_undo_steps", state.maxUndoSteps.toString())
            setProperty("auto_save_enabled", state.autoSaveEnabled.toString())
            setProperty("auto_save_interval_minutes", state.autoSaveIntervalMinutes.toString())
            setProperty("auto_save_max_snapshots", state.autoSaveMaxSnapshots.toString())
            setProperty("auto_save_toast_enabled", state.autoSaveToastEnabled.toString())
            setProperty("home_entry", state.homeEntry.toString())
            setProperty("home_card_layout", homeLayout.toJson())
            setProperty("home_palette_mode", homePaletteMode.toString())
            setProperty("accent", state.accent.toArgb().toString())
            setProperty("tool", state.tool.name)
            setProperty("sel_mode", state.selectionMode.toString())
            with(state.selectionOptions) {
                setProperty("sel_tol", tolerance.toString())
                setProperty("sel_sample", state.sampling.selectionBase.toString())
                setProperty("sel_close_gap", closeGap.toString())
                setProperty("sel_expand", expand.toString())
                setProperty("sel_smooth", smooth.toString())
                setProperty("sel_feather", feather.toString())
            }
            with(state.sampling.fill) {
                setProperty("fill_tol", tolerance.toString())
                setProperty("fill_sample", state.sampling.fillBase.toString())
                setProperty("fill_expand", expand.toString())
                setProperty("fill_feather", feather.toString())
                setProperty("fill_close_gap", closeGap.toString())
                setProperty("fill_op", opacity.toString())
                setProperty("fill_cop", composite)
            }
            with(state.sampling.enclose) {
                setProperty("enc_tol", tolerance.toString())
                setProperty("enc_sample", state.sampling.encloseBase.toString())
                setProperty("enc_expand", expand.toString())
                setProperty("enc_feather", feather.toString())
                setProperty("enc_close_gap", closeGap.toString())
                setProperty("enc_mode", regionMode.id.toString())
                setProperty("enc_color", specificColor.toString())
                setProperty("enc_inc_contour", includeContour.toString())
                setProperty("enc_erase", erase.toString())
            }
            setProperty("picker_sample", state.sampling.pickerBase.toString())
            setProperty(CANVAS_LONG_PRESS_ACTION, state.sampling.longPressAction.id)
            setProperty(CanvasEditAction.PREFERENCE_KEY, state.canvasMenu.encode())
            setProperty(CANVAS_DOUBLE_TAP_ACTION, state.sampling.doubleTapAction.id)
            setProperty(CANVAS_MULTI_FINGER_ACTIONS, state.sampling.multiFinger.serializeDesktopBindings())
            setProperty(BACK_KEY_ACTION, state.backKeyAction.id)
            setProperty(GESTURE_CONTINUOUS_UNDO, state.sampling.continuousUndo.toString())
            setProperty(BRUSH_SLIDE_ADJUST_ENABLED, state.sampling.brushSlideAdjustEnabled.toString())
            setProperty("long_press_eyedropper_enabled", state.sampling.longPressEnabled.toString())
            setProperty("eyedropper_sensitivity", state.sampling.sensitivity.toString())
            setProperty("eyedropper_loupe_style", state.sampling.loupe.id)
            setProperty("eyedropper_offset_direction", state.sampling.offset.id)
            state.sampling.after?.let { setProperty("picker_after_action", it.id) }
            setProperty("lasso_sub_mode", state.lasso.mode.toString())
            setProperty(SHORTCUTS, state.shortcuts.encode())
            val overrides = drags.toSortedMap().map { (slot, action) -> "$slot:${action.name}" }
            setProperty(SHORTCUT_DRAG_ACTIONS, (overrides + retained).joinToString("\n"))
            setProperty("shortcut_auto_repeat", state.shortcutBehavior.autoRepeat.toString())
            setProperty("shortcut_hold_temporary", state.shortcutBehavior.holdTemporary.toString())
            setProperty("shortcut_hold_ms", state.shortcutBehavior.threshold.toString())
            setProperty("recent_defaults", state.palettes.showDefaultRecent.toString())
            setProperty("recent_colors", state.palettes.recent.joinToString(","))
            setProperty("gradient_fade", state.fadeToTransparent.toString())
            setProperty("frames_background", state.flipbook.pin.toString())
            storeOnion(state.flipbook.display.onion)
            setProperty("manual_keyframes", state.animation.manualKeyframes.toString())
            storeOnion(state.animation.onionSettings, "timeline_")
            val recording = state.timelapse.settings.normalized()
            setProperty("timelapse_recording", recording.enabled.toString())
            setProperty("timelapse_min_interval_ms", recording.intervalMillis.toString())
            setProperty("timelapse_max_frames", recording.maxFrames.toString())
            setProperty("timelapse_resolution", recording.resolution.toString())
            setProperty("timelapse_quality", recording.quality.toString())
            setProperty("frames_fps", state.flipbook.fps.toString())
            setProperty("frames_mode", state.flipbook.mode.name)
            setProperty("mixing_pigment", state.mixing.pigment.toString())
            setProperty("mixing_radius", state.mixing.radius.toString())
            setProperty("brush_size_scales_with_canvas", state.brushSizeScalesWithCanvas.toString())
            setProperty("brush_panel_view_mode", state.presets.mode.prefValue)
            storeBrushScroll(state.presets.brushScrollSnapshot())
            setProperty("preset_category", state.presets.category)
            setProperty("preset_recent", state.presets.recent.joinToString("\n"))
            setProperty("preset_favorites", state.presets.favorites.joinToString("\n"))
            setProperty("measure_stroke_w", state.measure.width.toString())
            with(state.liquify) {
                setProperty("liquify_mode", mode.id.toString())
                setProperty("liquify_size", size.toString())
                setProperty("liquify_strength", strength.toString())
                setProperty("liquify_hardness", hardness.toString())
            }
            setProperty("smoothing_profile", state.smoothing.toProfileJson().toString())
            setProperty("pressure_smoothing", state.pressureSmoothing.toString())
            setProperty("pressure_curve", state.pressureCurve.encode())
            setProperty("pen_only_mode", state.penOnlyMode.toString())
            setProperty("pen_mode_single_finger_pan_enabled", state.penModeSingleFingerPanEnabled.toString())
            setProperty("pen_mode_stylus_eyedropper_enabled", state.penModeStylusEyedropperEnabled.toString())
            setProperty("speed_pressure_finger_only", state.speedPressureFingerOnly.toString())
            setProperty("speed_pressure", state.speedPressure.toString())
            setProperty("speed_pressure_influence", state.speedPressureInfluence.toString())
            setProperty("smudge_category", state.smudgeCategory)
            setProperty("color", state.color.toArgb().toString())
            setProperty("secondary_color", state.secondaryColor.toArgb().toString())
            setProperty("previous_color", state.previousColor.toArgb().toString())
            setProperty("width", windowWidth.toString())
            setProperty("height", windowHeight.toString())
            setProperty("maximized", maximized.toString())
            directory?.let { setProperty("directory", it.absolutePath) }
        }
        try {
            Files.createDirectories(file.toPath().parent)
            state.rememberPresetEdits()
            paletteStore.save(state.palettes)
            stampStore.save(state.stamps)
            state.palettes.selectedId?.let { values.setProperty("palette_id", it) }
            persistBrush(captureBrush(state), values)
            unknownDrags = retained
        } catch (error: SecurityException) {
            throw IOException(error)
        }
    }
}

// Keep the tuning across launches, but always open a new document showing all layers.
private fun Properties.restoreOnion(prefix: String = ""): OnionSettings {
    val defaults = OnionSettings()
    fun value(key: String, max: Int, fallback: Int) =
        getProperty(key)?.toIntOrNull()?.takeIf { it in 0..max } ?: fallback
    return OnionSettings(
        previous = value("${prefix}onion_previous", OnionSettings.MAX_NEIGHBORS, defaults.previous),
        next = value("${prefix}onion_next", OnionSettings.MAX_NEIGHBORS, defaults.next),
        opacity = value("${prefix}onion_opacity", 255, defaults.opacity),
        tint = value("${prefix}onion_tint", 100, defaults.tint),
        decay = OnionDecayMode.entries.firstOrNull { it.name == getProperty("${prefix}onion_decay") } ?: defaults.decay,
        keyframesOnly = getProperty("${prefix}onion_keyframes")?.toBooleanStrictOrNull() ?: defaults.keyframesOnly,
    )
}

private fun Properties.storeOnion(settings: OnionSettings, prefix: String = "") {
    setProperty("${prefix}onion_previous", settings.previous.toString())
    setProperty("${prefix}onion_next", settings.next.toString())
    setProperty("${prefix}onion_opacity", settings.opacity.toString())
    setProperty("${prefix}onion_tint", settings.tint.toString())
    setProperty("${prefix}onion_decay", settings.decay.name)
    setProperty("${prefix}onion_keyframes", settings.keyframesOnly.toString())
}

// Early desktop builds stored only the visible built-ins, in order.
internal fun legacyHomeLayout(keys: String?): HomeCardLayoutConfig {
    val cards = keys.orEmpty().split(',').mapNotNull(HomeCardId::fromKey).distinct().map(HomeCardKey::Builtin)
    if (cards.isEmpty()) return HomeCardLayoutConfig()
    return HomeCardLayoutConfig(cards, HomeCardLayoutConfig().order.toSet() - cards.toSet()).normalized()
}
