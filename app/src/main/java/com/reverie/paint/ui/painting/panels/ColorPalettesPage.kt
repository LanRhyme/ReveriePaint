/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.reverie.paint.studio.PaletteActions
import com.reverie.paint.studio.PaintingPalettePage
import com.reverie.paint.studio.StudioPalette
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.painting.TextInputGuard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.ImageImportHelper
import com.reverie.paint.core.PaintViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.core.setDefaultPalette
import com.reverie.paint.core.addColorToPalette
import com.reverie.paint.core.createNewPalette
import com.reverie.paint.core.deletePalette
import com.reverie.paint.core.duplicatePalette
import com.reverie.paint.core.importPaletteFromBitmap
import com.reverie.paint.core.removeColorFromPalette
import com.reverie.paint.core.renamePalette
import com.reverie.paint.core.defaultPalette

internal inline fun launchPaletteSource(launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/**
 * Tab 2: Palettes Page with:
 * - Full palette management (create, duplicate, rename, delete)
 * - Intelligent palette extraction from photo / camera
 * - Compact square swatches grid with active color indicator
 * - Complete Morandi theme styling
 */
@Composable
fun PalettesPage(
    vm: PaintViewModel,
    onColorSelected: (String) -> Unit,
    currentColorHex: String = vm.brushColor,
    embedded: Boolean = false,
) {
    val context = LocalContext.current
    val importScope = rememberCoroutineScope()
    val cameraUnavailable = stringResource(R.string.color_pal_camera_unavailable)
    val importFailed = stringResource(R.string.color_pal_extract_failed)

    // Image Picker Launcher for palette extraction
    val importPaletteImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            importScope.launch {
                val bitmap = try {
                    withContext(Dispatchers.IO) {
                        ImageImportHelper.decodeUriSafely(context, uri, maxDimension = 768)
                    }
                } catch (_: Throwable) {
                    null
                }
                if (bitmap != null) {
                    try {
                        vm.importPaletteFromBitmap(bitmap, context.getString(R.string.color_pal_image_default_name))
                        Toast.makeText(context, context.getString(R.string.color_pal_extract_success), Toast.LENGTH_SHORT).show()
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                } else {
                    Toast.makeText(context, context.getString(R.string.color_pal_extract_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Camera Capture Launcher for instant real-world palette extraction
    val takeCameraPreviewLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap: Bitmap? ->
        if (bitmap != null) {
            try {
                vm.importPaletteFromBitmap(bitmap, context.getString(R.string.color_pal_camera_default_name))
                Toast.makeText(context, context.getString(R.string.color_pal_extract_camera_success), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, context.getString(R.string.color_pal_extract_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val palettes = remember(vm.userPalettes) { vm.userPalettes.map { StudioPalette(it.id, it.name, it.colors) } }
    val added = stringResource(R.string.color_pal_saved_cur_color)
    val removed = stringResource(R.string.color_pal_removed_color)
    val selected = stringResource(R.string.color_pal_set_default_toast)
    val copied = stringResource(R.string.color_pal_duplicated_toast)
    val deleted = stringResource(R.string.color_pal_deleted_toast)
    val codes = stringResource(R.string.color_pal_export_copied)
    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    PaintingPalettePage(
        palettes, vm.defaultPalette?.id, currentColorHex, embedded, ::swatchColor,
        actions = PaletteActions(
            select = onColorSelected,
            add = { vm.addColorToPalette(it.id, currentColorHex); toast(added) },
            remove = { palette, index -> vm.removeColorFromPalette(palette.id, index); toast(removed) },
            setDefault = { vm.setDefaultPalette(it.id); toast(selected) },
            copyCodes = {
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                val text = it.colors.joinToString(", ")
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("palette", text))
                toast(codes.format(it.name))
            },
            duplicate = { vm.duplicatePalette(it.id); toast(copied) },
            delete = { vm.deletePalette(it.id); toast(deleted) },
            saveName = { palette, name ->
                if (palette == null) vm.createNewPalette(name, listOf(currentColorHex))
                else vm.renamePalette(palette.id, name)
            },
            extract = {
                if (!launchPaletteSource { importPaletteImageLauncher.launch("image/*") }) toast(importFailed)
            },
            camera = {
                if (!launchPaletteSource { takeCameraPreviewLauncher.launch(null) }) toast(cameraUnavailable)
            },
        ),
    ) { dismiss, body ->
        TextInputGuard(vm)
        PaintInputDialog(dismiss, maxWidth = 360.dp, containerColor = Morandi.panel, scrollable = true, content = body)
    }
}
