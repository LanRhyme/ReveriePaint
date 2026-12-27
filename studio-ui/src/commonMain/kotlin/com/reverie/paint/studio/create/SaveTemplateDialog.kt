// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.TemplateCategories
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class TemplateDetails(val name: String, val category: String, val description: String)

@Composable
fun SaveTemplateDialog(
    initialName: String,
    width: Int,
    height: Int,
    dpi: Int,
    layers: Int,
    categories: List<String>,
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (TemplateDetails) -> Unit,
) {
    val colors = RevoTheme.colors
    val defaultName = initialName.ifBlank { stringResource(Res.string.template_default_name) }
    var name by remember { mutableStateOf(defaultName) }
    var selected by remember(categories) {
        mutableStateOf(TemplateCategories.ILLUSTRATION.takeIf { it in categories } ?: categories.firstOrNull())
    }
    var custom by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    val category = selected ?: custom.trim().ifEmpty { TemplateCategories.UNCATEGORIZED }

    RevoDialogSurface({ if (!saving) onDismiss() }, containerColor = colors.panel, maxWidth = 360.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                stringResource(Res.string.template_save_dialog_title),
                color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            )
            val nameLabel = stringResource(Res.string.template_save_name_label)
            RevoTextInput(name, { name = it }, nameLabel, label = nameLabel)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(Res.string.template_save_category_label), color = colors.subText, fontSize = 12.sp)
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories, key = { it }) { tag ->
                        RevoTextButton({ selected = tag }, primary = selected == tag) {
                            Text(templateCategoryLabel(tag), fontSize = 12.sp)
                        }
                    }
                    item {
                        RevoTextButton({ selected = null }, primary = selected == null) {
                            Text(stringResource(Res.string.export_custom_category), fontSize = 12.sp)
                        }
                    }
                }
                if (selected == null) RevoTextInput(
                    custom, { custom = it }, stringResource(Res.string.template_category_input_hint),
                )
            }
            val descLabel = stringResource(Res.string.template_save_desc_label)
            RevoTextInput(description, { description = it }, "", label = descLabel)
            Text(
                "$width × $height • $dpi DPI • " + pluralStringResource(Res.plurals.export_layer_count, layers, layers),
                color = colors.subText, fontSize = 11.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                RevoTextButton(onDismiss, enabled = !saving, contentColor = colors.subText) {
                    Text(stringResource(Res.string.common_cancel))
                }
                RevoTextButton(
                    onClick = { onConfirm(TemplateDetails(name.trim(), category, description.trim())) },
                    enabled = !saving && name.isNotBlank() && TemplateCategories.valid(category),
                    primary = true,
                ) {
                    Text(stringResource(Res.string.common_confirm), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
