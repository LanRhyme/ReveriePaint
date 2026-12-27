// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ShortcutPreset
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val ShortcutPreset.label: StringResource
    get() = when (this) {
        ShortcutPreset.DEFAULT -> Res.string.shortcut_preset_default
        ShortcutPreset.PHOTOSHOP -> Res.string.shortcut_preset_photoshop
        ShortcutPreset.CLIP_STUDIO -> Res.string.shortcut_preset_csp
        ShortcutPreset.ONE_HAND -> Res.string.shortcut_preset_one_hand
    }

@Composable
fun ShortcutSchemeRow(
    preset: ShortcutPreset?,
    onOpenPresets: () -> Unit,
    onOpenScheme: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(RevoTheme.corners.sm))
                .background(colors.panelHi.copy(alpha = 0.5f))
                .clickable { onOpenPresets() }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.shortcut_preset_label),
                color = colors.subText,
                fontSize = 11.sp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(preset?.label ?: Res.string.shortcut_preset_custom),
                color = colors.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.subText.copy(alpha = 0.5f),
                modifier = Modifier.size(13.dp),
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(RevoTheme.corners.sm))
                .background(colors.panelHi.copy(alpha = 0.5f))
                .clickable { onOpenScheme() }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = null,
                tint = colors.icon,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                stringResource(Res.string.shortcut_scheme_title),
                color = colors.text,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
fun ShortcutPresetDialog(
    activePreset: ShortcutPreset?,
    onDismiss: () -> Unit,
    onPick: (ShortcutPreset) -> Unit,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(Res.string.shortcut_preset_dialog_title), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(Res.string.shortcut_preset_hint), color = colors.subText, fontSize = 11.sp)
            ShortcutPreset.entries.forEach { preset ->
                RevoRadioRow(
                    title = stringResource(preset.label),
                    selected = preset == activePreset,
                    onClick = { onPick(preset) },
                )
            }
            RevoTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(Res.string.common_close))
            }
        }
    }
}

/** Reading the clipboard and applying a scheme both require a separate explicit action. */
@Suppress("DEPRECATION")
@Composable
fun ShortcutSchemeDialog(
    exported: String,
    onImport: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val clipboard = LocalClipboardManager.current
    var mode by remember { mutableIntStateOf(0) }
    var importText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<StringResource?>(null) }

    fun updateText(value: String) {
        val valid = value.length <= 256 * 1024
        status = if (valid) null else Res.string.shortcut_import_invalid
        importText = if (valid) value else ""
    }

    RevoDialogSurface(onDismissRequest = onDismiss, maxWidth = 360.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(Res.string.shortcut_scheme_title), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            RevoSegmentedBar(
                labels = listOf(
                    stringResource(Res.string.shortcut_scheme_export),
                    stringResource(Res.string.shortcut_scheme_import),
                ),
                selectedIndex = mode,
                onSelect = { mode = it; status = null },
            )
            Text(
                stringResource(
                    if (mode == 0) Res.string.shortcut_scheme_export_hint else Res.string.shortcut_scheme_import_hint
                ),
                color = colors.subText.copy(alpha = 0.85f),
                fontSize = 10.sp,
            )

            if (mode == 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .clip(RoundedCornerShape(RevoTheme.corners.md))
                        .background(colors.panelHi.copy(alpha = 0.32f))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(
                        exported.ifBlank { stringResource(Res.string.shortcut_none) },
                        color = colors.text,
                        fontSize = 10.sp,
                    )
                }
            } else {
                RevoTextInput(
                    value = importText,
                    onValueChange = { updateText(it) },
                    placeholder = stringResource(Res.string.shortcut_scheme_import_hint),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                )
            }

            status?.let { message ->
                val success = message == Res.string.shortcut_scheme_copied
                Text(stringResource(message), color = if (success) colors.accent else colors.error, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mode == 0) {
                    RevoTextButton(
                        onClick = {
                            status = if (runCatching { clipboard.setText(AnnotatedString(exported)) }.isSuccess) {
                                Res.string.shortcut_scheme_copied
                            } else Res.string.shortcut_clipboard_unavailable
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(Res.string.shortcut_scheme_copy), fontSize = 12.sp) }
                } else {
                    RevoTextButton(
                        onClick = {
                            val text = runCatching { clipboard.getText()?.text }.getOrNull()
                            if (text.isNullOrBlank()) status = Res.string.shortcut_scheme_clipboard_empty
                            else updateText(text)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(Res.string.shortcut_scheme_paste), fontSize = 12.sp) }
                    RevoTextButton(
                        onClick = {
                            if (onImport(importText)) onDismiss() else status = Res.string.shortcut_import_invalid
                        },
                        primary = true, modifier = Modifier.weight(1f),
                    ) { Text(stringResource(Res.string.common_confirm), fontSize = 12.sp) }
                }
            }
            RevoTextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(Res.string.common_close))
            }
        }
    }
}
