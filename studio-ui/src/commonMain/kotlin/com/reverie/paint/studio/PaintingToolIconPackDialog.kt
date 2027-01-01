// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ToolIconPack
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
fun <T : Any, I : Any> PaintingToolIconPackDialog(
    catalog: List<T>,
    id: (T) -> String,
    label: @Composable (T) -> String,
    defaultIcon: @Composable (T, Color) -> Unit,
    bitmap: (I) -> ImageBitmap,
    state: PaintingIconImport<ToolIconPack.Preview<I>>,
    chooseZip: () -> Unit,
    apply: suspend (ToolIconPack.Preview<I>, Boolean) -> Unit,
    onDismiss: () -> Unit,
    onApplied: (String) -> Unit = {},
) {
    var tint by remember { mutableStateOf(false) }
    val tools = remember(catalog) { catalog.associateBy(id) }
    val saving = state.saving
    val loading = state.loading
    val pack = state.preview
    val ready = pack?.takeIf { it.matches.isNotEmpty() }
    val applied = stringResource(Res.string.tool_icon_pack_applied, ready?.matches?.size ?: 0)
    val colors = RevoTheme.colors
    RevoDialogSurface(
        onDismissRequest = { if (!saving) onDismiss() },
        modifier = Modifier.heightIn(max = 600.dp),
        maxWidth = 460.dp,
        containerColor = colors.panel,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.tool_icon_pack_import),
                modifier = Modifier.weight(1f),
                color = colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (ready != null) {
                RevoTextButton(onClick = chooseZip, enabled = !saving) {
                    Text(stringResource(Res.string.tool_icon_pack_change))
                }
            }
        }
        state.error?.let { error ->
            Text(stringResource(error), color = colors.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (loading) {
            Text(stringResource(Res.string.common_loading), Modifier.padding(vertical = 18.dp), color = colors.subText)
        } else {
            key(pack) {
                IconPackContents(
                    tools, pack, bitmap, tint, { if (!saving) tint = it }, Modifier.weight(1f, fill = false),
                ) { tool, path, image ->
                    IconPackRow(label(tool), path, image, tint) { defaultIcon(tool, it) }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            RevoTextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(Res.string.common_cancel))
            }
            if (ready == null) {
                RevoTextButton(onClick = chooseZip, primary = true, enabled = !loading) {
                    Text(stringResource(Res.string.tool_icon_pack_choose))
                }
            } else {
                RevoTextButton(
                    primary = true,
                    enabled = !saving,
                    onClick = {
                        state.save(complete = {
                            onApplied(applied)
                            onDismiss()
                        }) { apply(ready, tint) }
                    },
                ) {
                    Text(stringResource(if (saving) Res.string.common_loading else Res.string.common_apply))
                }
            }
        }
    }
}

@Composable
private fun <T : Any, I : Any> IconPackContents(
    tools: Map<String, T>,
    pack: ToolIconPack.Preview<I>?,
    bitmap: (I) -> ImageBitmap,
    tint: Boolean,
    onTint: (Boolean) -> Unit,
    modifier: Modifier,
    row: @Composable (T, String, ImageBitmap?) -> Unit,
) {
    val colors = RevoTheme.colors
    LazyColumn(modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (pack == null) {
            item { Text(stringResource(Res.string.tool_icon_pack_guide), color = colors.subText, fontSize = 13.sp) }
            item { PackHeading(stringResource(Res.string.tool_icon_pack_names)) }
            items(tools.entries.toList()) { (id, tool) -> row(tool, ToolIconPack.filename(id), null) }
        } else {
            if (pack.matches.isEmpty()) {
                item { Text(stringResource(Res.string.tool_icon_pack_empty), color = colors.text, fontSize = 14.sp) }
            } else {
                item {
                    PackHeading(stringResource(Res.string.tool_icon_pack_matches, pack.matches.size, pack.skipped.size))
                    Text(stringResource(Res.string.tool_icon_pack_unchanged), color = colors.subText, fontSize = 13.sp)
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val caption = stringResource(Res.string.tool_icon_image_tint)
                        Text(caption, Modifier.weight(1f), color = colors.text, fontSize = 14.sp)
                        RevoSwitch(tint, onTint, Modifier.semantics { contentDescription = caption })
                    }
                }
                items(pack.matches) { match ->
                    tools[match.id]?.let { row(it, match.path, remember(match.image) { bitmap(match.image) }) }
                }
            }
            if (pack.skipped.isNotEmpty()) {
                item { PackHeading(stringResource(Res.string.tool_icon_pack_skipped, pack.skipped.size)) }
                items(pack.skipped) { file ->
                    val reason = when (file.reason) {
                        ToolIconPack.Reason.UNKNOWN -> Res.string.tool_icon_pack_unknown
                        ToolIconPack.Reason.DUPLICATE -> Res.string.tool_icon_pack_duplicate
                        ToolIconPack.Reason.INVALID -> Res.string.tool_icon_pack_invalid
                        ToolIconPack.Reason.TOO_LARGE -> Res.string.tool_icon_pack_large_image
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
private fun IconPackRow(
    label: String,
    path: String,
    image: ImageBitmap?,
    tint: Boolean,
    defaultIcon: @Composable (Color) -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (image == null) {
            defaultIcon(colors.subText)
        } else {
            PaintingIconImage(image, tint, colors.accent, 32.dp)
        }
        Text(label, Modifier.weight(1f), color = colors.text, fontSize = 14.sp)
        if (image == null) {
            Text(path, Modifier.weight(1.4f), color = colors.subText, fontSize = 13.sp)
        } else {
            IconFileLabel(path, colors.subText, Modifier.weight(1.4f))
        }
    }
}
