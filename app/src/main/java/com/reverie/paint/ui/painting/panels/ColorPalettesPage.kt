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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.painting.TextInputGuard
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.ImageImportHelper
import com.reverie.paint.core.PaintViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.core.setDefaultPalette
import com.reverie.paint.core.addColorToPalette
import com.reverie.paint.core.createNewPalette
import com.reverie.paint.core.deletePalette
import com.reverie.paint.core.duplicatePalette
import com.reverie.paint.core.importPaletteFromBitmap
import com.reverie.paint.core.removeColorFromPalette
import com.reverie.paint.core.renamePalette
import com.reverie.paint.core.allPalettes
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTextButton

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
    val scrollState = rememberScrollState()
    val importScope = rememberCoroutineScope()
    val cameraUnavailable = stringResource(R.string.color_pal_camera_unavailable)
    val importFailed = stringResource(R.string.color_pal_extract_failed)

    var showCreatePaletteDialog by remember { mutableStateOf(false) }
    var newPaletteName by remember { mutableStateOf("") }
    var showRenameDialog by remember { mutableStateOf<PaintViewModel.ColorPaletteItem?>(null) }
    var renamePaletteText by remember { mutableStateOf("") }
    var showAddColorPalettePicker by remember { mutableStateOf(false) }
    var showTopPlusMenu by remember { mutableStateOf(false) }
    var activeMenuPalette by remember { mutableStateOf<PaintViewModel.ColorPaletteItem?>(null) }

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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (embedded) Modifier.fillMaxHeight() else Modifier.heightIn(max = 340.dp))
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Top Action Bar on Palettes Page: [💧+ Add Color to Palette] and [+ Create / Import]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // [💧+] Button: Add color to chosen palette
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable { showAddColorPalettePicker = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bookmark_plus),
                    contentDescription = stringResource(R.string.color_palette_add_color),
                    tint = Morandi.icon,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(Modifier.width(4.dp))

            // [+] Button: Create / Import Palette
            Box {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { showTopPlusMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_plus),
                        contentDescription = stringResource(R.string.color_pal_create_title),
                        tint = Morandi.icon,
                        modifier = Modifier.size(16.dp),
                    )
                }

                RevoDropdownMenu(
                    expanded = showTopPlusMenu,
                    onDismissRequest = { showTopPlusMenu = false },
                ) {
                    RevoDropdownMenuItem(
                        text = stringResource(R.string.color_pal_create_title),
                        leadingIcon = { PaintingMenuIcon(R.drawable.ic_folder_plus) },
                        onClick = {
                            showTopPlusMenu = false
                            newPaletteName = ""
                            showCreatePaletteDialog = true
                        },
                    )
                    RevoDropdownMenuItem(
                        text = stringResource(R.string.color_pal_from_image),
                        leadingIcon = { PaintingMenuIcon(R.drawable.ic_bookmark_plus) },
                        onClick = {
                            showTopPlusMenu = false
                            if (!launchPaletteSource { importPaletteImageLauncher.launch("image/*") }) {
                                Toast.makeText(context, importFailed, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    RevoDropdownMenuItem(
                        text = stringResource(R.string.color_pal_from_camera),
                        leadingIcon = { PaintingMenuIcon(R.drawable.ic_camera) },
                        onClick = {
                            showTopPlusMenu = false
                            if (!launchPaletteSource { takeCameraPreviewLauncher.launch(null) }) {
                                Toast.makeText(context, cameraUnavailable, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Morandi.hairline)
        )

        // Palette List (Scrollable)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scrollState)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (vm.allPalettes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stringResource(R.string.color_pal_empty_hint), color = Morandi.subText, fontSize = 12.sp)
                }
            }

            for (palette in vm.allPalettes) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Header: Palette Name + [默认] Badge + [⋯] menu
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = palette.name,
                                color = Morandi.text,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )

                            if (palette.id == vm.defaultPaletteId) {
                                Box(
                                    modifier = Modifier
                                        .clip(Theme.cornerShape(3.dp))
                                        .background(Morandi.accent.copy(alpha = 0.15f))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.color_pal_default_tag),
                                        color = Morandi.accent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Box {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { activeMenuPalette = palette },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_dots_vertical),
                                    contentDescription = stringResource(R.string.common_more),
                                    tint = Morandi.subText,
                                    modifier = Modifier.size(16.dp),
                                )
                            }

                            RevoDropdownMenu(
                                expanded = activeMenuPalette?.id == palette.id,
                                onDismissRequest = { activeMenuPalette = null }
                            ) {
                                if (palette.id != vm.defaultPaletteId) {
                                    RevoDropdownMenuItem(
                                        text = stringResource(R.string.color_pal_set_default),
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_bookmark_plus),
                                                contentDescription = null,
                                                tint = Morandi.accent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        onClick = {
                                            vm.setDefaultPalette(palette.id)
                                            activeMenuPalette = null
                                            Toast.makeText(context, context.getString(R.string.color_pal_set_default_toast), Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                                RevoDropdownMenuItem(
                                    text = stringResource(R.string.color_pal_export_code),
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_copy),
                                            contentDescription = null,
                                            tint = Morandi.icon,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    onClick = {
                                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        val hexList = palette.colors.joinToString(", ")
                                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("palette", hexList))
                                        activeMenuPalette = null
                                        Toast.makeText(context, context.getString(R.string.color_pal_export_copied, palette.name), Toast.LENGTH_SHORT).show()
                                    }
                                )
                                RevoDropdownMenuItem(
                                    text = stringResource(R.string.color_pal_duplicate),
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_copy),
                                            contentDescription = null,
                                            tint = Morandi.icon,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    onClick = {
                                        vm.duplicatePalette(palette.id)
                                        activeMenuPalette = null
                                        Toast.makeText(context, context.getString(R.string.color_pal_duplicated_toast), Toast.LENGTH_SHORT).show()
                                    }
                                )
                                RevoDropdownMenuItem(
                                    text = stringResource(R.string.color_pal_rename),
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_brush),
                                            contentDescription = null,
                                            tint = Morandi.icon,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    onClick = {
                                        renamePaletteText = palette.name
                                        showRenameDialog = palette
                                        activeMenuPalette = null
                                    }
                                )
                                RevoDropdownMenuItem(
                                    text = stringResource(R.string.color_pal_delete),
                                    isDestructive = true,
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_erase),
                                            contentDescription = null,
                                            tint = Morandi.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    onClick = {
                                        vm.deletePalette(palette.id)
                                        activeMenuPalette = null
                                        Toast.makeText(context, context.getString(R.string.color_pal_deleted_toast), Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        }
                    }

                    // Dynamic row count Grid with Compact Square Swatches & quick slot add
                    SquarePaletteSwatchesGrid(
                        colors = palette.colors,
                        selectedColor = currentColorHex,
                        onColorSelect = onColorSelected,
                        onColorLongPress = { colorIdx ->
                            vm.removeColorFromPalette(palette.id, colorIdx)
                            Toast.makeText(context, context.getString(R.string.color_pal_removed_color), Toast.LENGTH_SHORT).show()
                        },
                        onEmptySlotClick = {
                            vm.addColorToPalette(palette.id, currentColorHex)
                            Toast.makeText(context, context.getString(R.string.color_pal_saved_cur_color), Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
    }

    // Dialog: Add Current Color to Palette Picker
    if (showAddColorPalettePicker) {
        RevoDialogSurface(
            onDismissRequest = { showAddColorPalettePicker = false },
            containerColor = Morandi.panel,
            maxWidth = 360.dp,
        ) {
            Text(
                text = stringResource(R.string.color_pal_add_title),
                color = Morandi.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (pal in vm.allPalettes) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Theme.cornerShape(6.dp))
                            .background(Morandi.panelHi)
                            .clickable {
                                vm.addColorToPalette(pal.id, currentColorHex)
                                showAddColorPalettePicker = false
                                Toast.makeText(context, context.getString(R.string.color_pal_save_to, pal.name), Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = pal.name, color = Morandi.text, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = { showAddColorPalettePicker = false }, contentColor = Morandi.subText) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        }
    }

    // Dialog: Create New Palette
    if (showCreatePaletteDialog) {
        TextInputGuard(vm)
        PaintInputDialog(
            onDismissRequest = { showCreatePaletteDialog = false },
            containerColor = Morandi.panel,
            maxWidth = 360.dp,
            scrollable = true,
        ) {
            Text(
                text = stringResource(R.string.color_pal_create_title),
                color = Morandi.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = newPaletteName,
                onValueChange = { newPaletteName = it },
                placeholder = { Text(stringResource(R.string.color_pal_name_hint), color = Morandi.subText, fontSize = 13.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Morandi.text,
                    unfocusedTextColor = Morandi.text,
                    focusedBorderColor = Morandi.accent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Morandi.panelHi,
                    unfocusedContainerColor = Morandi.panelHi,
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = { showCreatePaletteDialog = false }, contentColor = Morandi.subText) {
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        if (newPaletteName.isNotBlank()) {
                            vm.createNewPalette(newPaletteName.trim(), listOf(currentColorHex))
                            showCreatePaletteDialog = false
                        }
                    },
                    primary = true,
                ) {
                    Text(stringResource(R.string.color_pal_create_btn), fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Dialog: Rename Palette
    if (showRenameDialog != null) {
        TextInputGuard(vm)
        val palToRename = showRenameDialog!!
        PaintInputDialog(
            onDismissRequest = { showRenameDialog = null },
            containerColor = Morandi.panel,
            maxWidth = 360.dp,
            scrollable = true,
        ) {
            Text(
                text = stringResource(R.string.color_pal_rename_title),
                color = Morandi.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = renamePaletteText,
                onValueChange = { renamePaletteText = it },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Morandi.text,
                    unfocusedTextColor = Morandi.text,
                    focusedBorderColor = Morandi.accent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Morandi.panelHi,
                    unfocusedContainerColor = Morandi.panelHi,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = { showRenameDialog = null }, contentColor = Morandi.subText) {
                    Text(stringResource(R.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        if (renamePaletteText.isNotBlank()) {
                            vm.renamePalette(palToRename.id, renamePaletteText.trim())
                            showRenameDialog = null
                        }
                    },
                    primary = true,
                ) {
                    Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
