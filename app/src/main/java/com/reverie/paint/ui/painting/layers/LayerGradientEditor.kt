// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.layers

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.GradientMapSwatchStore
import com.reverie.paint.core.ImageImportHelper
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientGgrCodec
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.studio.PaintingGradientMap
import com.reverie.paint.studio.PaintingGradientSwatches
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.theme.PaintRevoTheme
import top.reverienook.revo.ui.RevoTheme

class CustomGradStop(
    val id: Long,
    initialPos: Float,
    initialColor: Color
) {
    var pos by mutableFloatStateOf(initialPos)
    var color by mutableStateOf(initialColor)
}

private const val MAX_GGR_BYTES = 256 * 1024

/** 渐变导出: SAF 建档合约 (.ggr 没有注册 MIME, 用 octet-stream + 带扩展名的标题)。 */
private class CreateGradientDocument : ActivityResultContract<String, Uri?>() {
    override fun createIntent(context: Context, input: String): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, input)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent.takeIf { resultCode == Activity.RESULT_OK }?.data
}

@Deprecated(
    "Use CompactColorPickerPopup instead",
    ReplaceWith("CompactColorPickerPopup(title, initialColor, onColorSelected, onDismiss)"),
)
@Composable
fun CompactColorPickerDialog(
    title: String = stringResource(R.string.gradient_pick_color),
    initialColor: Color,
    onColorSelected: (Color) -> Unit,
    onDismiss: () -> Unit,
) {
    CompactColorPickerPopup(
        title = title,
        initialColor = initialColor,
        onColorSelected = onColorSelected,
        onDismiss = onDismiss,
    )
}

internal fun generateGradientLUTFromStops(stops: List<CustomGradStop>, reverse: Boolean): IntArray =
    com.reverie.paint.studio.generateGradientLUTFromStops(stops, reverse, { it.pos }, { it.color })

@Composable
internal fun CustomGradientEditor(
    stops: MutableList<CustomGradStop>,
    reverse: Boolean,
    onReverseToggle: () -> Unit,
    onGradientChanged: () -> Unit,
    vm: PaintViewModel? = null,
) = PaintRevoTheme {
    var swatchRevision by remember { mutableIntStateOf(0) }

    fun replaceStops(next: List<GradientColorStop>) {
        if (stops.size == next.size) {
            next.forEachIndexed { index, stop ->
                stops[index].pos = stop.position
                stops[index].color = Color(stop.colorArgb)
            }
        } else {
            stops.clear()
            stops.addAll(next.mapIndexed { index, stop ->
                CustomGradStop(index.toLong() + 1, stop.position, Color(stop.colorArgb))
            })
        }
    }

    // ---- 渐变映射色卡库 (独立于填充渐变工具的预设): 保存当前 / 导入 / 导出 .ggr ----
    val context = LocalContext.current
    var swatches by remember { mutableStateOf(GradientMapSwatchStore.load(context)) }
    var lastAppliedSwatchName by remember { mutableStateOf<String?>(null) }

    // Composable 内一律用 stringResource 取文案 (lint: LocalContextGetResourceValueCall),
    // 启动器/按钮回调不是 Composable 作用域, 直接引用这里解析好的值
    val importFailedMsg = stringResource(R.string.gradient_map_swatch_import_failed)
    val importOkMsg = stringResource(R.string.gradient_map_swatch_import_ok)
    val exportOkMsg = stringResource(R.string.gradient_map_swatch_export_ok)
    val exportFailedMsg = stringResource(R.string.gradient_map_swatch_export_failed)
    val exportDefaultName = stringResource(R.string.gradient_map_swatch_export_default)
    val defaultSwatchName = stringResource(R.string.gradient_map_swatch_default_name, swatches.size + 1)

    val currentStops: () -> List<GradientColorStop> = {
        stops.map { GradientColorStop(it.pos, it.color.toArgb()) }.sortedBy { it.position }
    }
    val persistSwatches: (List<GradientMapSwatch>) -> Unit = { next ->
        swatches = next
        GradientMapSwatchStore.save(context, next)
    }
    val applySwatch: (GradientMapSwatch) -> Unit = { swatch ->
        val next = swatch.stops.sortedBy { it.position }
        if (EditableGradient.validStops(next)) {
            replaceStops(next)
            lastAppliedSwatchName = swatch.name
            swatchRevision++
            onGradientChanged()
        } else {
            Toast.makeText(context, importFailedMsg, Toast.LENGTH_SHORT).show()
        }
    }

    val importSwatchLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            ImageImportHelper.openInputStreamWithFallback(context, uri)?.use { stream ->
                val buf = ByteArray(MAX_GGR_BYTES)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                String(buf, 0, total, Charsets.UTF_8)
            }
        }.getOrNull()
        val decoded = text?.let { runCatching { GradientGgrCodec.decode(it) }.getOrNull() }
        if (decoded == null || !EditableGradient.validStops(decoded.stops)) {
            Toast.makeText(context, importFailedMsg, Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        val fileStem = ImageImportHelper.getFileName(context, uri)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
        val name = decoded.name.ifBlank { fileStem ?: defaultSwatchName }
        persistSwatches(
            swatches + GradientMapSwatch(
                id = "swatch_${System.currentTimeMillis()}",
                name = name,
                stops = decoded.stops,
            ),
        )
        Toast.makeText(context, importOkMsg, Toast.LENGTH_SHORT).show()
    }

    val exportSwatchLauncher = rememberLauncherForActivityResult(CreateGradientDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = lastAppliedSwatchName ?: exportDefaultName
        val payload = currentStops()
        val ok = payload.size >= 2 && runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(GradientGgrCodec.encode(name, payload).toByteArray())
            } != null
        }.getOrDefault(false)
        Toast.makeText(context, if (ok) exportOkMsg else exportFailedMsg, Toast.LENGTH_SHORT).show()
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        key(swatchRevision) {
            val current = currentStops()
            PaintingGradientMap(
                current, reverse,
                picker = { color, apply, dismiss ->
                    CompactColorPickerPopup(
                        title = stringResource(R.string.gradient_set_stop_color),
                        initialColor = color,
                        onColorSelected = apply,
                        onDismiss = dismiss,
                        vm = vm,
                    )
                },
            ) { next, reversed ->
                if (next != current) replaceStops(next)
                if (reversed != reverse) onReverseToggle() else onGradientChanged()
            }
        }

        PaintingGradientSwatches(
            swatches = swatches,
            onSave = { name ->
                val payload = currentStops()
                if (payload.size >= 2) {
                    persistSwatches(
                        swatches + GradientMapSwatch(
                            id = "swatch_${System.currentTimeMillis()}",
                            name = name,
                            stops = payload,
                        ),
                    )
                    lastAppliedSwatchName = name
                }
            },
            onImport = { importSwatchLauncher.launch("*/*") },
            onExport = {
                val name = lastAppliedSwatchName ?: exportDefaultName
                exportSwatchLauncher.launch(ImageImportHelper.sanitizeFileName(name, "gradient") + ".ggr")
            },
            onApply = applySwatch,
            onDelete = { swatch -> persistSwatches(swatches.filterNot { it.id == swatch.id }) },
            dialog = { dismiss, content ->
                vm?.let { TextInputGuard(it) }
                PaintInputDialog(dismiss, maxWidth = 360.dp, containerColor = RevoTheme.colors.panel) { content() }
            },
        )
    }
}
