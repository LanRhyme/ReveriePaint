/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.dialog

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.studio.home.ExternalBrushImportContent
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.BrushImportConfirmation
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.brushstore.BrushFileFormat
import com.reverie.paint.core.canonicalBrushGroupId
import com.reverie.paint.core.importBrushesFromUris
import com.reverie.paint.core.queryFileName
import com.reverie.paint.ui.painting.brush.brushCategoryDisplayName
import top.reverienook.revo.ui.RevoConfirmDialog
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun BrushCompatibilityDialog(request: BrushImportConfirmation) {
    val labels = request.formats.mapNotNull { format ->
        stringResource(
            when (format) {
                BrushFileFormat.PHOTOSHOP -> R.string.brush_format_photoshop
                BrushFileFormat.GIMP -> R.string.brush_format_gimp
                BrushFileFormat.GIMP_PIPE -> R.string.brush_format_gimp_pipe
                BrushFileFormat.PNG -> R.string.brush_format_png
                BrushFileFormat.ZIP -> R.string.brush_format_zip
                BrushFileFormat.PRESET, BrushFileFormat.BUNDLE, BrushFileFormat.UNKNOWN -> return@mapNotNull null
            },
        )
    }
    RevoConfirmDialog(
        icon = {
            Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp))
        },
        title = stringResource(R.string.brush_compatibility_title),
        message = stringResource(R.string.brush_compatibility_message, labels.joinToString("\n")),
        cancelText = stringResource(R.string.common_cancel),
        confirmText = stringResource(R.string.brush_compatibility_continue),
        onConfirm = { request.decision.complete(true) },
        onDismissRequest = { request.decision.complete(false) },
    )
}

@Composable
fun ExternalBrushImportDialog(
    uris: List<Uri>,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    if (uris.isEmpty()) {
        onDismiss()
        return
    }

    val context = LocalContext.current
    val isSingle = uris.size == 1

    val fileNames = remember(uris) {
        uris.map { uri ->
            queryFileName(context, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "brush_preset"
        }
    }

    val defaultImportGroup = BrushGroupIds.IMPORTED

    val recommendedGroup = remember(fileNames) {
        if (isSingle) {
            val name = fileNames.first()
            if (BrushFileFormat.of(name) in listOf(BrushFileFormat.BUNDLE, BrushFileFormat.ZIP)) {
                name.substringBeforeLast('.')
                    .removeSuffix(".bundle")
                    .removeSuffix(".zip")
                    .trim()
                    .let { if (it.isBlank()) defaultImportGroup else canonicalBrushGroupId(it) }
            } else {
                defaultImportGroup
            }
        } else {
            defaultImportGroup
        }
    }

    val tabAll = stringResource(R.string.brush_tab_all)
    val tabFav = stringResource(R.string.brush_tab_fav)
    val tabRecent = stringResource(R.string.brush_tab_recent)
    val excludedGroups = remember(tabAll, tabFav, tabRecent) {
        BrushGroupIds.PINNED + setOf(tabAll, tabFav, tabRecent)
    }

    val existingGroups = remember(vm.brushPresets, vm.customBrushGroups, recommendedGroup, excludedGroups) {
        val list = mutableListOf<String>()
        if (recommendedGroup.isNotBlank() && recommendedGroup !in excludedGroups) list.add(recommendedGroup)
        if (defaultImportGroup !in list) list.add(defaultImportGroup)

        val userGroups = vm.customBrushGroups + vm.brushPresets.map { it.group }
        for (g in userGroups) {
            val trimmed = canonicalBrushGroupId(g.trim())
            if (trimmed.isNotEmpty() && trimmed !in excludedGroups && trimmed !in list) {
                list.add(trimmed)
            }
        }
        list
    }

    val singleSuccess = stringResource(
        R.string.toast_brush_import_success_single, fileNames.first().substringBeforeLast('.'),
    )
    val multipleSuccess = stringResource(R.string.toast_brush_import_success_multiple)
    val failureMessage = stringResource(R.string.brush_studio_toast_import_failed)
    PaintInputDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.panel,
        maxWidth = 360.dp,
    ) {
        ExternalBrushImportContent(
            fileNames, existingGroups, recommendedGroup, onDismiss,
            groupLabel = { brushCategoryDisplayName(it) },
        ) { targetGroup ->
            onDismiss()
            vm.importBrushesFromUris(uris, targetGroup = targetGroup) { success, count ->
                val message = when {
                    !success -> failureMessage
                    isSingle -> singleSuccess
                    else -> multipleSuccess.format(count)
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
