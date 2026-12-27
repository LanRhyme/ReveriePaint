// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.model.CanvasUnit
import com.reverie.paint.model.formatUnitValue
import com.reverie.paint.model.pxToUnit
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun StudioPropertiesDialog(
    document: StudioDocument,
    metadata: RasterMetadata,
    created: String?,
    dismiss: () -> Unit,
) {
    RevoDialogSurface(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(Res.string.document_properties),
                color = RevoTheme.colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            )
            val pixels = stringResource(Res.string.create_pixels, document.width, document.height)
            Property(Res.string.properties_pixels, pixels)
            metadata.dpi?.let { dpi ->
                fun mm(size: Int) = formatUnitValue(pxToUnit(size.toDouble(), CanvasUnit.MM, dpi), CanvasUnit.MM)
                Property(
                    Res.string.properties_print,
                    stringResource(Res.string.create_print, mm(document.width), mm(document.height), dpi),
                )
            }
            Property(Res.string.properties_layers, document.layers.size.toString())
            if (created != null) Property(Res.string.properties_created, created)
            metadata.author?.let { author ->
                @Composable
                fun credit(label: StringResource, value: String) {
                    if (value.isNotBlank()) Property(label, value)
                }
                credit(Res.string.author_field_full_name, author.name)
                credit(Res.string.author_field_nickname, author.nickname)
                credit(Res.string.author_field_organization, author.organization)
                credit(Res.string.author_field_email, author.email)
                credit(Res.string.author_field_website, author.website)
                credit(Res.string.author_field_copyright, author.copyright)
            }
            metadata.strokeCount?.let { Property(Res.string.properties_strokes, it.toString()) }
            metadata.elapsedSeconds?.let { Property(Res.string.properties_active, formatActiveTime(it)) }
            Text(
                stringResource(Res.string.properties_activity_hint),
                color = RevoTheme.colors.subText, fontSize = 12.sp,
            )
            RevoButton(dismiss, modifier = Modifier.align(Alignment.End)) { Text(stringResource(Res.string.confirm)) }
        }
    }
}

@Composable
private fun Property(label: StringResource, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), modifier = Modifier.weight(1f), color = RevoTheme.colors.subText, fontSize = 14.sp)
        Text(value, modifier = Modifier.weight(2f), color = RevoTheme.colors.text, fontSize = 14.sp)
    }
}

internal fun formatActiveTime(seconds: Long): String {
    val minutes = (seconds / 60 % 60).toString().padStart(2, '0')
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return "${seconds / 3600}:$minutes:$remainder"
}
