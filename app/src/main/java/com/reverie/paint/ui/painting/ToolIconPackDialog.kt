// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.previewToolIconPack
import com.reverie.paint.core.saveToolIconImages
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.studio.PaintingToolIconPackDialog
import com.reverie.paint.studio.rememberPaintingIconImport
import com.reverie.paint.ui.painting.panels.displayName
import com.reverie.paint.ui.painting.panels.toolIcon

@Composable
internal fun ToolIconPackDialog(vm: PaintViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state = rememberPaintingIconImport<ToolIconPack.Preview<Bitmap>>()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) state.read { vm.previewToolIconPack(uri) }
    }
    PaintingToolIconPackDialog(
        catalog = Tool.toolbarEntries,
        id = Tool::id,
        label = { it.displayName },
        defaultIcon = { tool, tint ->
            Icon(painterResource(toolIcon(tool)), null, Modifier.size(22.dp), tint)
        },
        bitmap = { it.asImageBitmap() },
        state = state,
        chooseZip = {
            try {
                picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            } catch (_: ActivityNotFoundException) {
                state.pickerFailed()
            }
        },
        apply = { preview, tint -> vm.saveToolIconImages(preview.matches.associate { it.id to it.image }, tint) },
        onDismiss = onDismiss,
        onApplied = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
    )
}
