// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingBrushMetadataField(
    label: String, value: String, limit: Int, lines: Int = 1, onChange: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = RevoTheme.colors.subText, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("${value.length}/$limit", color = RevoTheme.colors.subText, fontSize = 11.sp)
    }
    RevoTextInput(
        value = value,
        onValueChange = { if (it.length <= limit) onChange(it) },
        modifier = Modifier.semantics { contentDescription = label },
        placeholder = "",
        maxLines = lines,
    )
}

@Composable
fun PaintingBrushExportDialog(
    details: BrushBundleDetails,
    count: Int,
    single: Boolean,
    exporting: Boolean,
    onChange: (BrushBundleDetails) -> Unit,
    dismiss: () -> Unit,
    save: () -> Unit,
    share: (() -> Unit)? = null,
    native: Boolean = true,
    onFormat: ((Boolean) -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismissRequest = { if (!exporting) dismiss() }) {
        Text(
            if (single) stringResource(Res.string.brush_export_single, details.title)
            else stringResource(Res.string.brush_bundle_title, count),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
        )
        if (exporting) {
            Text(
                stringResource(Res.string.brush_bundle_exporting), color = colors.accent,
                modifier = Modifier.padding(top = 16.dp),
            )
            return@RevoDialogSurface
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onFormat != null) {
                RevoSegmentedBar(
                    2, if (native) 0 else 1, { onFormat(it == 0) }, Modifier.fillMaxWidth().height(36.dp),
                ) { index, selected ->
                    Text(
                        stringResource(
                            if (index == 0) Res.string.brush_export_native else Res.string.brush_export_krita,
                        ),
                        color = if (selected) colors.onAccent else colors.subText, fontSize = 13.sp,
                    )
                }
            }
            val hint = when {
                onFormat == null -> Res.string.brush_native_desktop_hint
                native -> Res.string.brush_native_hint
                else -> Res.string.brush_krita_hint
            }
            Text(stringResource(hint), fontSize = 12.sp, color = colors.subText)
            if (single) return@Column
            Text(stringResource(Res.string.brush_bundle_hint), fontSize = 12.sp, color = colors.subText)
            PaintingBrushMetadataField(stringResource(Res.string.brush_bundle_name), details.title, 80) {
                onChange(details.copy(title = it))
            }
            PaintingBrushMetadataField(
                stringResource(Res.string.brush_bundle_author), details.author, BrushCredits.AUTHOR_LIMIT,
            ) { onChange(details.copy(author = it)) }
            PaintingBrushMetadataField(
                stringResource(Res.string.brush_bundle_description), details.description,
                BrushCredits.DESCRIPTION_LIMIT, lines = 3,
            ) { onChange(details.copy(description = it)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            RevoTextButton(onClick = dismiss, contentColor = colors.subText) {
                Text(stringResource(Res.string.common_cancel))
            }
            if (share != null) RevoTextButton(enabled = details.title.isNotBlank(), onClick = share) {
                Text(stringResource(Res.string.common_share))
            }
            RevoTextButton(primary = true, enabled = details.title.isNotBlank() && count > 0, onClick = save) {
                Text(stringResource(Res.string.common_save))
            }
        }
    }
}
