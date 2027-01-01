/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.previewToolIcon
import com.reverie.paint.core.resolveCustomToolIconFile
import com.reverie.paint.core.saveToolIconImages
import com.reverie.paint.core.setCustomIconForKey
import com.reverie.paint.model.CustomToolIconCodec
import com.reverie.paint.model.Tool
import com.reverie.paint.studio.PaintingToolIconEditor
import com.reverie.paint.studio.rememberPaintingIconImport
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.tool_icon_image_failed
import com.reverie.paint.ui.painting.panels.CustomIconGlyph
import com.reverie.paint.ui.painting.panels.displayName
import com.reverie.paint.ui.painting.panels.toolIcon

@Composable
fun ToolIconEditorDialog(
    tool: Tool,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    CustomIconEditorDialog(
        targetKey = tool.id,
        targetLabel = tool.displayName,
        defaultIconRes = toolIcon(tool),
        vm = vm,
        onDismiss = onDismiss,
    )
}

@Composable
fun CustomIconEditorDialog(
    targetKey: String,
    targetLabel: String,
    defaultIconRes: Int?,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    TextInputGuard(vm)
    key(targetKey) {
        val existing = remember { vm.customToolIcons[targetKey] }
        val state = rememberPaintingIconImport<Bitmap>(Res.string.tool_icon_image_failed)
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) state.read { vm.previewToolIcon(uri) }
        }
        PaintingToolIconEditor(
            label = targetLabel,
            existing = existing,
            state = state,
            normalize = CustomToolIconCodec::normalizeGlyph,
            glyph = { draft, tint, size ->
                CustomIconGlyph(
                    defaultIconRes, targetLabel, draft, tint, size, targetLabel, vm::resolveCustomToolIconFile,
                )
            },
            bitmap = { it.asImageBitmap() },
            chooseImage = {
                try {
                    picker.launch("image/*")
                } catch (_: ActivityNotFoundException) {
                    state.pickerFailed()
                }
            },
            save = { vm.setCustomIconForKey(targetKey, it) },
            saveImage = { bitmap, tint -> vm.saveToolIconImages(mapOf(targetKey to bitmap), tint) },
            onDismiss = onDismiss,
        )
    }
}
