// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

data class StudioToolIconSet(
    val values: Map<String, CustomToolIcon> = emptyMap(),
    val images: Map<String, ImageBitmap> = emptyMap(),
)

interface StudioToolIcons {
    val icons: StudioToolIconSet
    fun normalize(text: String, clusters: Int): String
    fun chooseImage(title: String, state: PaintingIconImport<ImageBitmap>)
    fun choosePack(title: String, pack: ToolIconPack, state: PaintingIconImport<ToolIconPack.Preview<ImageBitmap>>)
    suspend fun set(id: String, icon: CustomToolIcon?)
    suspend fun setImages(images: Map<String, ImageBitmap>, tint: Boolean)
    fun reset()
}

@Composable
internal fun StudioToolbarEntry.Glyph(
    host: StudioToolIcons?,
    tint: Color,
    size: Dp,
    description: String? = null,
    custom: CustomToolIcon? = host?.icons?.values?.get(id),
) {
    if (host == null || custom == null) {
        Icon(icon, description, Modifier.size(size), tint)
        return
    }
    PaintingToolIconGlyph(
        custom, tint, size, description, host::normalize, image = { host.icons.images[it] },
    ) { Icon(icon, description, Modifier.size(size), tint) }
}

@Composable
internal fun StudioToolCustomizer(
    state: StudioState,
    catalog: List<StudioToolbarEntry>,
    pinned: List<StudioToolbarEntry>,
    onSave: (List<StudioToolbarEntry>) -> Unit,
) {
    val host = state.toolIcons
    var editing by remember { mutableStateOf<StudioToolbarEntry?>(null) }
    var importPack by remember { mutableStateOf(false) }
    StudioInputDialogEffect(state)
    PaintingToolbarCustomizer(
        catalog = catalog, pinned = pinned, defaults = StudioLayoutStyle().tools,
        key = { it.id }, label = { stringResource(it.label) },
        icon = { entry, tint -> entry.Glyph(host, tint, 20.dp) },
        custom = { host?.icons?.values?.containsKey(it.id) == true },
        onEditIcon = if (host == null) null else ({ editing = it }),
        onImportIcons = if (host == null) null else ({ importPack = true }),
        onResetIcons = if (host == null || host.icons.values.isEmpty()) null else host::reset,
        onSave = onSave,
    )
    if (host == null) return
    editing?.let { entry ->
        key(entry.id) {
            val existing = remember { host.icons.values[entry.id] }
            val picker = rememberPaintingIconImport<ImageBitmap>(Res.string.tool_icon_image_failed)
            val title = stringResource(Res.string.tool_icon_pick_image)
            PaintingToolIconEditor(
                label = stringResource(entry.label),
                existing = existing,
                state = picker,
                normalize = host::normalize,
                glyph = { draft, tint, size -> entry.Glyph(host, tint, size, custom = draft) },
                bitmap = { it },
                chooseImage = { host.chooseImage(title, picker) },
                save = { host.set(entry.id, it) },
                saveImage = { image, tint -> host.setImages(mapOf(entry.id to image), tint) },
                onDismiss = { editing = null },
            )
        }
    }
    if (importPack) {
        val picker = rememberPaintingIconImport<ToolIconPack.Preview<ImageBitmap>>()
        val pack = remember(catalog) { ToolIconPack(catalog.map { it.id }) }
        val title = stringResource(Res.string.tool_icon_pack_choose)
        PaintingToolIconPackDialog(
            catalog, StudioToolbarEntry::id, { stringResource(it.label) },
            defaultIcon = { entry, tint -> Icon(entry.icon, null, Modifier.size(22.dp), tint) },
            bitmap = { it },
            state = picker,
            chooseZip = { host.choosePack(title, pack, picker) },
            apply = { preview, tint -> host.setImages(preview.matches.associate { it.id to it.image }, tint) },
            onDismiss = { importPack = false },
            onApplied = {
                val count = picker.preview?.matches?.size ?: 0
                state.actions.show(Res.string.tool_icon_pack_applied, Res.drawable.ic_check, count)
            },
        )
    }
}
