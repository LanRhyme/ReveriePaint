// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.imageLayerPlacement
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun ImportLayerDialog(
    entry: RecentArtwork,
    document: StudioDocument,
    load: suspend (RecentArtwork) -> ArtworkPreview?,
    dismiss: () -> Unit,
    confirm: (fit: Boolean) -> Unit,
) {
    var fit by remember(entry) { mutableStateOf(true) }
    var preview by remember(entry) { mutableStateOf<ArtworkPreview?>(null) }
    var loading by remember(entry) { mutableStateOf(true) }
    LaunchedEffect(entry) {
        preview = load(entry)
        loading = false
    }
    RevoDialogSurface(dismiss, maxWidth = 460.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val colors = RevoTheme.colors
            Text(
                stringResource(Res.string.layer_import), color = colors.text,
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(entry.name, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val item = preview
            val image = item?.image
            if (image == null) {
                val message = if (loading) Res.string.working else Res.string.layer_import_error
                Text(stringResource(message), color = colors.subText)
            } else {
                Image(
                    image, null, Modifier.heightIn(max = 200.dp).fillMaxWidth(),
                    contentScale = ContentScale.Fit,
                )
                Text(
                    stringResource(Res.string.layer_import_dimensions, item.width, item.height,
                        document.width, document.height),
                    fontSize = 13.sp, color = colors.subText,
                )
                if (item.width > document.width || item.height > document.height) {
                    RevoSegmentedBar(
                        listOf(stringResource(Res.string.fit_canvas), stringResource(Res.string.layer_original_size)),
                        if (fit) 0 else 1, { fit = it == 0 },
                    )
                }
                val placement = imageLayerPlacement(document.width, document.height, item.width, item.height, fit)
                Text(
                    stringResource(
                        if (fit) Res.string.layer_center else Res.string.layer_clip,
                        minOf(placement.targetW, document.width), minOf(placement.targetH, document.height),
                    ),
                    fontSize = 13.sp, color = colors.subText,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton({ confirm(fit) }, enabled = image != null) { Text(stringResource(Res.string.confirm)) }
            }
        }
    }
}
