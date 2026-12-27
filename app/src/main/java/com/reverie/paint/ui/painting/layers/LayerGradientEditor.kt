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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.GradientMapSwatchStore
import com.reverie.paint.core.ImageImportHelper
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientGgrCodec
import com.reverie.paint.model.GradientPreset
import com.reverie.paint.studio.PaintingGradientMap
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.painting.TextInputGuard
import com.reverie.paint.ui.painting.panels.CompactColorPickerPopup
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.PaintRevoTheme
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoSectionTitle
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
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
    var showSaveSwatchDialog by remember { mutableStateOf(false) }
    var newSwatchName by remember { mutableStateOf("") }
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
    val persistSwatches: (List<GradientPreset>) -> Unit = { next ->
        swatches = next
        GradientMapSwatchStore.save(context, next)
    }
    val applySwatch: (GradientPreset) -> Unit = { swatch ->
        val next = swatch.stops.sortedBy { it.position }
        if (EditableGradient.validStops(next)) {
            replaceStops(next)
            lastAppliedSwatchName = swatch.nameStr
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
            swatches + GradientPreset(
                id = "swatch_${System.currentTimeMillis()}",
                nameStr = name,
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

        // ---- 我的色卡: 保存当前渐变 / 导入 .ggr / 导出 .ggr ----
        RevoSectionTitle(stringResource(R.string.gradient_map_swatches))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RevoTextButton(onClick = { showSaveSwatchDialog = true }, modifier = Modifier.weight(1f)) {
                Icon(painterResource(R.drawable.ic_save), null, Modifier.size(16.dp))
                Text(stringResource(R.string.gradient_map_swatch_save), fontSize = 11.sp)
            }
            RevoTextButton(onClick = { importSwatchLauncher.launch("*/*") }, modifier = Modifier.weight(1f)) {
                Icon(painterResource(R.drawable.ic_import), null, Modifier.size(16.dp))
                Text(stringResource(R.string.gradient_map_swatch_import), fontSize = 11.sp)
            }
            RevoTextButton(
                onClick = {
                    val name = lastAppliedSwatchName ?: exportDefaultName
                    exportSwatchLauncher.launch(ImageImportHelper.sanitizeFileName(name, "gradient") + ".ggr")
                },
                modifier = Modifier.weight(1f),
            ) {
                Icon(painterResource(R.drawable.ic_export), null, Modifier.size(16.dp))
                Text(stringResource(R.string.gradient_map_swatch_export), fontSize = 11.sp)
            }
        }

        if (swatches.isEmpty()) {
            Text(
                text = stringResource(R.string.gradient_map_swatch_empty),
                color = Morandi.subText,
                fontSize = 11.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                swatches.chunked(2).forEach { rowSwatches ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        rowSwatches.forEach { swatch ->
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(PaintCornerShape(Theme.corners.sm))
                                    .background(Morandi.panelHi)
                                    .noRippleClickable { applySwatch(swatch) }
                                    .padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp, 12.dp)
                                        .clip(PaintCornerShape(Theme.corners.xs))
                                        .background(
                                            Brush.horizontalGradient(swatch.stops.map { Color(it.colorArgb) }),
                                        ),
                                )
                                Text(
                                    text = swatch.nameStr.orEmpty(),
                                    color = Morandi.text,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                PaintingIconButton(
                                    icon = R.drawable.ic_trash,
                                    description = stringResource(R.string.gradient_map_swatch_delete),
                                    onClick = { persistSwatches(swatches.filterNot { it.id == swatch.id }) },
                                    size = 26.dp,
                                    iconSize = 13.dp,
                                    tint = RevoTheme.colors.subText,
                                )
                            }
                        }
                        if (rowSwatches.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        if (showSaveSwatchDialog) {
            vm?.let { TextInputGuard(it) }
            PaintInputDialog(
                onDismissRequest = { showSaveSwatchDialog = false },
                containerColor = RevoTheme.colors.panel,
                maxWidth = 360.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = stringResource(R.string.gradient_map_swatch_name_title),
                        color = Morandi.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(12.dp))
                    RevoTextInput(
                        value = newSwatchName,
                        onValueChange = { newSwatchName = it },
                        placeholder = stringResource(R.string.gradient_preset_name_hint),
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RevoTextButton(
                            onClick = { showSaveSwatchDialog = false },
                            contentColor = RevoTheme.colors.subText,
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                        Spacer(Modifier.width(8.dp))
                        RevoTextButton(
                            onClick = {
                                val payload = currentStops()
                                if (payload.size >= 2) {
                                    val name = newSwatchName.trim().ifEmpty { defaultSwatchName }
                                    persistSwatches(
                                        swatches + GradientPreset(
                                            id = "swatch_${System.currentTimeMillis()}",
                                            nameStr = name,
                                            stops = payload,
                                        ),
                                    )
                                    lastAppliedSwatchName = name
                                }
                                newSwatchName = ""
                                showSaveSwatchDialog = false
                            },
                            primary = true,
                        ) {
                            Text(stringResource(R.string.gradient_map_swatch_save), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
