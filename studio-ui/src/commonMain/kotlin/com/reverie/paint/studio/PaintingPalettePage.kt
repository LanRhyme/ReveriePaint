// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Operations always name their target. Editing a different card must not change the default palette. */
class PaletteActions(
    val select: (String) -> Unit,
    val add: (StudioPalette) -> Unit,
    val remove: (StudioPalette, Int) -> Unit,
    val setDefault: (StudioPalette) -> Unit,
    val copyCodes: ((StudioPalette) -> Unit)?,
    val duplicate: (StudioPalette) -> Unit,
    val delete: (StudioPalette) -> Unit,
    val saveName: (StudioPalette?, String) -> Unit,
    val extract: (() -> Unit)? = null,
    val camera: (() -> Unit)? = null,
    val manage: (() -> Unit)? = null,
    val editable: (StudioPalette) -> Boolean = { true },
    val acceptColor: (StudioPalette) -> Boolean = { true },
    val acceptName: (String) -> Boolean = { it.isNotBlank() },
    val canCreate: Boolean = true,
)

@Composable
private fun PaletteButton(icon: DrawableResource, label: StringResource, enabled: Boolean, click: () -> Unit) {
    val description = stringResource(label)
    Box(
        Modifier.size(36.dp).clip(CircleShape).semantics { contentDescription = description }
            .clickable(enabled = enabled, onClick = click),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(16.dp),
            tint = if (enabled) RevoTheme.colors.icon else RevoTheme.colors.subText.copy(alpha = .35f))
    }
}

@Composable
private fun PaletteAction(
    title: StringResource, icon: DrawableResource, enabled: Boolean = true, destructive: Boolean = false,
    action: () -> Unit,
) {
    RevoDropdownMenuItem(
        text = stringResource(title), enabled = enabled, isDestructive = destructive,
        leadingIcon = {
            Icon(painterResource(icon), null, Modifier.size(16.dp),
                tint = if (destructive) RevoTheme.colors.error else RevoTheme.colors.icon)
        },
        onClick = action,
    )
}

@Composable
private fun PaletteHeading(
    palette: StudioPalette, default: Boolean, actions: PaletteActions, rename: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = RevoTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                palette.name, Modifier.weight(1f, fill = false), colors.text, fontSize = 12.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (default) {
                Text(
                    stringResource(Res.string.color_pal_default_tag),
                    Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                        .background(colors.accent.copy(alpha = .15f)).padding(horizontal = 4.dp, vertical = 1.dp),
                    colors.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Box {
            PaletteButton(Res.drawable.ic_dots_vertical, Res.string.common_more, true) { open = true }
            RevoDropdownMenu(open, { open = false }) {
                if (!default) {
                    PaletteAction(Res.string.color_pal_set_default, Res.drawable.ic_bookmark_plus) {
                        open = false
                        actions.setDefault(palette)
                    }
                }
                actions.copyCodes?.let { copy ->
                    PaletteAction(Res.string.color_pal_export_code, Res.drawable.ic_copy, palette.colors.isNotEmpty()) {
                        open = false
                        copy(palette)
                    }
                }
                PaletteAction(Res.string.color_pal_duplicate, Res.drawable.ic_copy, actions.canCreate) {
                    open = false
                    actions.duplicate(palette)
                }
                if (actions.editable(palette)) {
                    PaletteAction(Res.string.color_pal_rename, Res.drawable.ic_brush) {
                        open = false
                        rename()
                    }
                    PaletteAction(Res.string.color_pal_delete, Res.drawable.ic_erase, destructive = true) {
                        open = false
                        actions.delete(palette)
                    }
                }
            }
        }
    }
}

@Composable
fun PaintingPalettePage(
    palettes: List<StudioPalette>,
    defaultId: String?,
    selected: String,
    embedded: Boolean,
    resolve: (String) -> Color,
    actions: PaletteActions,
    dialog: @Composable (dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) -> Unit,
) {
    val colors = RevoTheme.colors
    var plus by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<String?>(null) }
    val writable = palettes.filter { actions.editable(it) && actions.acceptColor(it) }
    Column(
        Modifier.fillMaxWidth().then(if (embedded) Modifier.fillMaxHeight() else Modifier.heightIn(max = 340.dp))
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions.manage?.let { PaletteButton(Res.drawable.ic_settings, Res.string.palettes_title, true, it) }
            PaletteButton(Res.drawable.ic_bookmark_plus, Res.string.color_palette_add_color, writable.isNotEmpty()) {
                choosing = true
            }
            Box {
                PaletteButton(Res.drawable.ic_plus, Res.string.color_pal_create_title, actions.canCreate) {
                    plus = true
                }
                RevoDropdownMenu(plus, { plus = false }) {
                    PaletteAction(Res.string.color_pal_create_title, Res.drawable.ic_folder_plus) {
                        plus = false
                        creating = true
                    }
                    actions.extract?.let {
                        PaletteAction(Res.string.color_pal_from_image, Res.drawable.ic_bookmark_plus) {
                            plus = false
                            it()
                        }
                    }
                    actions.camera?.let {
                        PaletteAction(Res.string.color_pal_from_camera, Res.drawable.ic_camera) {
                            plus = false
                            it()
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.hairline))
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (palettes.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(Res.string.color_pal_empty_hint), color = colors.subText, fontSize = 12.sp)
                }
            }
            items(palettes, key = { it.id }) { palette ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PaletteHeading(palette, palette.id == defaultId, actions) { rename = palette.id }
                    PaintingSwatchGrid(
                        palette.colors, selected, resolve, actions.select,
                        onLongPress = if (actions.editable(palette)) ({ actions.remove(palette, it) }) else null,
                        onEmptySlotClick = if (palette in writable) ({ actions.add(palette) }) else null,
                    )
                }
            }
        }
    }
    if (choosing) {
        RevoDialogSurface(onDismissRequest = { choosing = false }, containerColor = colors.panel, maxWidth = 360.dp) {
            PaletteDialogTitle(Res.string.color_pal_add_title)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (palette in writable) {
                    Text(
                        palette.name,
                        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                            .background(colors.panelHi).clickable {
                                actions.add(palette)
                                choosing = false
                            }.padding(horizontal = 10.dp, vertical = 8.dp),
                        colors.text, fontSize = 13.sp,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton({ choosing = false }, contentColor = colors.subText) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
    val target = palettes.firstOrNull { it.id == rename }
    if (creating || target != null) {
        val dismiss = { creating = false; rename = null }
        dialog(dismiss) {
            var value by remember(target?.id) { mutableStateOf(target?.name.orEmpty()) }
            PaletteDialogTitle(if (creating) Res.string.color_pal_create_title else Res.string.color_pal_rename_title)
            OutlinedTextField(
                value, { value = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    if (creating) {
                        Text(stringResource(Res.string.color_pal_name_hint), color = colors.subText, fontSize = 13.sp)
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.text, unfocusedTextColor = colors.text,
                    focusedBorderColor = colors.accent, unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = colors.panelHi, unfocusedContainerColor = colors.panelHi,
                ),
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss, contentColor = colors.subText) { Text(stringResource(Res.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    { actions.saveName(target, value.trim()); dismiss() },
                    enabled = actions.acceptName(value.trim()), primary = true,
                ) {
                    Text(stringResource(if (creating) Res.string.color_pal_create_btn else Res.string.confirm),
                        fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PaletteDialogTitle(title: StringResource) {
    Text(stringResource(title), color = RevoTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(12.dp))
}
