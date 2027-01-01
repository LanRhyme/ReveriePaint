/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.applyToolIconPack
import com.reverie.paint.core.previewToolIconPack
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.ui.painting.panels.displayName
import com.reverie.paint.ui.painting.panels.toolIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun ToolIconPackDialog(vm: PaintViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<ToolIconPack.Preview<Bitmap>?>(null) }
    var tint by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            error = 0
            preview = null
            try {
                preview = vm.previewToolIconPack(uri)
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: ToolIconPack.TooLarge) {
                error = R.string.tool_icon_pack_limit
            } catch (_: Exception) {
                error = R.string.tool_icon_pack_read_failed
            } finally {
                loading = false
            }
        }
    }
    fun chooseZip() {
        try {
            picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        } catch (_: ActivityNotFoundException) {
            error = R.string.tool_icon_pack_read_failed
        }
    }

    val pack = preview
    val ready = pack?.takeIf { it.matches.isNotEmpty() }
    val applied = stringResource(R.string.tool_icon_pack_applied, ready?.matches?.size ?: 0)
    val colors = RevoTheme.colors
    RevoDialogSurface(
        onDismissRequest = { if (!saving) onDismiss() },
        modifier = Modifier.heightIn(max = 600.dp),
        maxWidth = 460.dp,
        containerColor = colors.panel,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.tool_icon_pack_import),
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (ready != null) {
                RevoTextButton(onClick = ::chooseZip, enabled = !saving) {
                    Text(stringResource(R.string.tool_icon_pack_change))
                }
            }
        }
        if (error != 0) {
            Text(stringResource(error), color = colors.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (loading) {
            Text(stringResource(R.string.common_loading), Modifier.padding(vertical = 18.dp), color = colors.subText)
        } else {
            key(pack) {
                IconPackContents(pack, tint, { if (!saving) tint = it }, Modifier.weight(1f, fill = false))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            RevoTextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.common_cancel))
            }
            if (ready == null) {
                RevoTextButton(onClick = ::chooseZip, primary = true, enabled = !loading) {
                    Text(stringResource(R.string.tool_icon_pack_choose))
                }
            } else {
                RevoTextButton(
                    primary = true,
                    enabled = !saving,
                    onClick = {
                        if (saving) return@RevoTextButton
                        saving = true
                        error = 0
                        scope.launch {
                            try {
                                vm.applyToolIconPack(ready, tint)
                                Toast.makeText(context, applied, Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (_: Exception) {
                                error = R.string.tool_icon_pack_write_failed
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(if (saving) R.string.common_loading else R.string.common_apply))
                }
            }
        }
    }
}

@Composable
private fun IconPackContents(
    pack: ToolIconPack.Preview<Bitmap>?,
    tint: Boolean,
    onTint: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val colors = RevoTheme.colors
    LazyColumn(modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (pack == null) {
            item { Text(stringResource(R.string.tool_icon_pack_guide), color = colors.subText, fontSize = 13.sp) }
            item { PackHeading(stringResource(R.string.tool_icon_pack_names)) }
            items(Tool.toolbarEntries) { tool -> IconPackRow(tool, ToolIconPack.filename(tool)) }
        } else {
            if (pack.matches.isEmpty()) {
                item { Text(stringResource(R.string.tool_icon_pack_empty), color = colors.text, fontSize = 14.sp) }
            } else {
                item {
                    PackHeading(stringResource(R.string.tool_icon_pack_matches, pack.matches.size, pack.skipped.size))
                    Text(stringResource(R.string.tool_icon_pack_unchanged), color = colors.subText, fontSize = 13.sp)
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.tool_icon_image_tint), Modifier.weight(1f),
                            color = colors.text, fontSize = 14.sp,
                        )
                        RevoSwitch(checked = tint, onCheckedChange = onTint)
                    }
                }
                items(pack.matches) { match -> IconPackRow(match.tool, match.path, match.image, tint) }
            }
            if (pack.skipped.isNotEmpty()) {
                item { PackHeading(stringResource(R.string.tool_icon_pack_skipped, pack.skipped.size)) }
                items(pack.skipped) { file ->
                    val reason = when (file.reason) {
                        ToolIconPack.Reason.UNKNOWN -> R.string.tool_icon_pack_unknown
                        ToolIconPack.Reason.DUPLICATE -> R.string.tool_icon_pack_duplicate
                        ToolIconPack.Reason.INVALID -> R.string.tool_icon_pack_invalid
                        ToolIconPack.Reason.TOO_LARGE -> R.string.tool_icon_pack_large_image
                    }
                    Column {
                        IconFileLabel(file.path, colors.text)
                        Text(stringResource(reason), color = colors.subText, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PackHeading(text: String) {
    Text(text, color = RevoTheme.colors.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
}

@Composable
private fun IconFileLabel(path: String, color: Color, modifier: Modifier = Modifier) {
    // Keep the filename visible and bound text layout for long folder names.
    Text(
        path.takeLast(256),
        modifier = modifier,
        color = color,
        fontSize = 13.sp,
        maxLines = 1,
        overflow = TextOverflow.StartEllipsis,
    )
}

@Composable
private fun IconPackRow(tool: Tool, path: String, image: Bitmap? = null, tint: Boolean = false) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (image == null) {
            Icon(painterResource(toolIcon(tool)), null, Modifier.size(22.dp), tint = colors.subText)
        } else {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(RevoTheme.corners.sm)),
                colorFilter = if (tint) ColorFilter.tint(colors.accent) else null,
            )
        }
        Text(tool.displayName, Modifier.weight(1f), color = colors.text, fontSize = 14.sp)
        if (image == null) {
            Text(path, Modifier.weight(1.4f), color = colors.subText, fontSize = 13.sp)
        } else {
            IconFileLabel(path, colors.subText, Modifier.weight(1.4f))
        }
    }
}
