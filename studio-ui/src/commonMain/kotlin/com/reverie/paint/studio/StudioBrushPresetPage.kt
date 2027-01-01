// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun rememberBrushManager(state: StudioState, id: String?): StudioBrushLibrary {
    val manager = remember(state, id) { StudioBrushLibrary(state) }
    if (manager.prompt != null) {
        val all = state.presets.catalog.entries(state.presets.names)
        manager.Dialogs(state, all, all, emptyMap())
    }
    return manager
}

@Composable
internal fun StudioPresets.rememberThumbnail(id: String): ImageBitmap? {
    val icon = catalog.icons[id]
    return key(id, icon) {
        produceState<ImageBitmap?>(null) {
            value = icon?.let { customThumbnail(it) } ?: thumbnail(id)
        }.value
    }
}

@Composable
internal fun StudioBrushLibrary.duplicateAction(id: String): () -> Unit {
    val suffix = stringResource(Res.string.common_copy_suffix, "")
    val creator = stringResource(Res.string.brush_author_krita_copy)
    return { duplicateCurrent(id, suffix, creator) }
}

@Composable
internal fun StudioBrushLibrary.thumbnailAction(id: String?): (() -> Unit)? {
    val open = library.importThumbnail ?: return null
    if (id == null) return null
    val title = stringResource(Res.string.brush_studio_import_thumbnail)
    return { open(title) { digest -> setIcon(id, digest) } }
}

class BrushIconActions internal constructor(val capture: (() -> Unit)?, val importImage: (() -> Unit)?)

@Composable
fun scratchpadIconActions(state: StudioState, image: () -> ImageBitmap?): BrushIconActions {
    val id = state.libraryBrushId ?: return BrushIconActions(null, null)
    val manager = remember(state, id) { StudioBrushLibrary(state) }
    val save = state.presets.captureThumbnail
    val capture: (() -> Unit)? = if (save == null) null else {
        {
            val source = image()
            val ink = state.color
            val size = state.diameter
            val opacity = state.opacity
            save({ brushScratchpadIcon(source, ink, size, opacity) }) { manager.setIcon(id, it) }
        }
    }
    return BrushIconActions(capture, manager.thumbnailAction(id))
}

@Composable
internal fun StudioBrushLimits(state: StudioState, id: String) {
    val manager = remember(state) { StudioBrushLibrary(state) }
    val limits = state.brushLimits
    PaintingBrushSizeLimits(
        minimum = BrushValue(limits.minimum) { manager.setSizeLimits(id, minimum = it) },
        maximum = BrushValue(state.brushMaximum(limits)) { manager.setSizeLimits(id, maximum = it) },
        ceiling = MAX_PRESET_DIAMETER,
        canEditMaximum = !state.brushSizeScalesWithCanvas,
        note = {
            if (state.brushSizeScalesWithCanvas) {
                Text(
                    stringResource(Res.string.brush_studio_engine_max_size_by_canvas),
                    color = RevoTheme.colors.subText, fontSize = 10.sp,
                )
            }
        },
    ) { title, binding, min, max, enabled ->
        BrushParameter(state, title, binding.value.toFloat(), min.toFloat()..max.toFloat(), " px", enabled = enabled) {
            binding.change(it.toDouble())
        }
    }
}

@Composable
internal fun StudioBrushPresetPage(state: StudioState, engine: @Composable () -> Unit) {
    val id = state.libraryBrushId ?: return
    val manager = rememberBrushManager(state, id)
    val library = state.presets
    val catalog = library.catalog
    val builtIn = id !in catalog.copies
    val name = catalog.displayName(id)
    val group = catalog.group(id)
    val groupTitle = catalog.folders[group] ?: brushGroupLabel(group)
    val thumbnail = manager.thumbnailAction(id)
    if (thumbnail != null) PaintingBrushThumbnail(name, library.rememberThumbnail(id), thumbnail)
    engine()
    StudioBrushLimits(state, id)
    PaintingBrushOperations(
        builtIn,
        onDuplicate = manager.duplicateAction(id),
        onRename = { manager.prompt = BrushPrompt.Name(id) },
        onReset = { manager.prompt = BrushPrompt.Reset(id) },
        onDelete = { manager.prompt = BrushPrompt.Delete(setOf(id)) },
        canDuplicate = !state.busy && catalog.copies.size < BrushCatalog.MAX_COPIES,
        canReset = !state.busy && state.hasBrushDefaults(id),
    )
    val credits = if (builtIn) factoryBrushCredits else {
        catalog.copies[id]?.credits ?: BrushCredits(stringResource(Res.string.brush_author_original), "1.0", "", false)
    }
    var editing by remember(id) { mutableStateOf(false) }
    PaintingBrushMetadataCard(
        name, groupTitle, builtIn, credits,
        onEdit = if (builtIn) null else { { editing = true } },
        onExportGroup = library.exportBrushes?.let { { manager.exportGroup(group, groupTitle) } },
    )
    if (editing && !builtIn) {
        val dismiss = { editing = false }
        var failed by remember { mutableStateOf(false) }
        RevoDialogSurface(onDismissRequest = dismiss) {
            PaintingBrushMetadataFields(name, credits, dismiss) {
                if (manager.saveCredits(id, it)) dismiss() else failed = true
            }
            if (failed) Text(stringResource(Res.string.brush_metadata_save_failed), color = RevoTheme.colors.error)
        }
    }
}
