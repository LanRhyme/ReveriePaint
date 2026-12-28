// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioTextFontDialog(
    presets: List<StudioTextFont>,
    custom: List<StudioTextFont>,
    selected: String,
    host: StudioTextFonts?,
    onRefresh: (List<StudioTextFont>) -> Unit,
    onSelect: (String) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoTheme.corners.smoothShape(16.dp)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val selectLatest by rememberUpdatedState(onSelect)
    val scroll = rememberLazyListState()

    fun changeCatalog(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                operation()
            } finally {
                busy = false
            }
        }
    }

    BasicAlertDialog(
        onDismissRequest = dismiss,
        modifier = Modifier.fillMaxWidth(.92f).clip(shape).background(colors.panelHi)
            .border(1.dp, colors.hairline, shape),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(Res.drawable.ic_text), null, Modifier.size(20.dp), tint = colors.accent)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(Res.string.typography_font_picker_title), Modifier.weight(1f),
                    color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(colors.panel).clickable(onClick = dismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_x), stringResource(Res.string.common_close),
                        Modifier.size(16.dp), tint = colors.subText,
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp),
                state = scroll,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 4.dp),
            ) {
                item { FontCategory(stringResource(Res.string.typography_font_preset_category)) }
                items(presets, key = { it.id }) { font ->
                    FontCard(font, host, selected == font.id, !busy, { onSelect(font.id) })
                }
                item {
                    Spacer(Modifier.height(4.dp))
                    FontCategory(stringResource(Res.string.typography_font_custom_category))
                }
                if (custom.isEmpty()) {
                    item {
                        Box(
                            Modifier.fillMaxWidth().clip(RevoTheme.corners.smoothShape(8.dp))
                                .background(colors.panel.copy(alpha = .5f)).padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(Res.string.typography_font_empty_custom),
                                color = colors.subText, fontSize = 12.sp,
                            )
                        }
                    }
                } else {
                    items(custom, key = { it.id }) { font ->
                        FontCard(font, host, selected == font.id, !busy, { onSelect(font.id) }) {
                            if (host != null) changeCatalog {
                                if (host.delete(font.id)) {
                                    onRefresh(host.list())
                                    if (selected == font.id) selectLatest("system:default")
                                }
                            }
                        }
                    }
                }
            }
            if (host != null) {
                ImportFontButton(enabled = !busy) {
                    changeCatalog {
                        val imported = host.importFont() ?: return@changeCatalog
                        val latest = host.list()
                        onRefresh(latest)
                        selectLatest(imported.id)
                        val index = latest.indexOfFirst { it.id == imported.id }
                        if (index >= 0) scroll.scrollToItem(presets.size + 2 + index)
                    }
                }
            }
        }
    }
}

@Composable
private fun FontCategory(title: String) {
    Text(
        title, Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
        color = RevoTheme.colors.subText, fontSize = 11.sp, fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun ImportFontButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = RevoTheme.colors
    val shape = RevoTheme.corners.smoothShape(10.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape).background(colors.accent.copy(alpha = .12f))
            .border(1.dp, colors.accent.copy(alpha = .4f), shape)
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(Res.drawable.ic_folder_plus), null, Modifier.size(16.dp), tint = colors.accent)
            Text(
                stringResource(Res.string.typography_font_import_btn),
                color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
        }
    }
}

private fun systemPreview(id: String) = when (id) {
    "system:serif" -> FontFamily.Serif
    "system:monospace" -> FontFamily.Monospace
    "system:cursive" -> FontFamily.Cursive
    "system:sans" -> FontFamily.SansSerif
    else -> FontFamily.Default
}

@Composable
internal fun rememberTextPreviewFont(host: StudioTextFonts?, id: String): FontFamily {
    if (host == null) return systemPreview(id)
    return key(host, id) {
        val preview by produceState<FontFamily>(systemPreview(id)) {
            value = host.preview(id) ?: systemPreview(id)
        }
        preview
    }
}

@Composable
private fun FontCard(
    font: StudioTextFont,
    host: StudioTextFonts?,
    selected: Boolean,
    enabled: Boolean,
    select: () -> Unit,
    delete: (() -> Unit)? = null,
) {
    val colors = RevoTheme.colors
    val shape = RevoTheme.corners.smoothShape(8.dp)
    val border = if (selected) colors.accent else colors.hairline
    val preview = rememberTextPreviewFont(host, font.id)
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape)
            .background(if (selected) colors.accent.copy(alpha = .14f) else colors.panel)
            .border(1.dp, border, shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = select)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(16.dp).clip(CircleShape)
                .background(if (selected) colors.accent else Color.Transparent)
                .border(1.5.dp, border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(6.dp).clip(CircleShape).background(colors.onAccent))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                font.displayName, color = if (selected) colors.accent else colors.text,
                fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            Text(
                stringResource(Res.string.typography_font_preview_sample),
                color = colors.subText, fontSize = 11.sp, fontFamily = preview, maxLines = 1,
            )
        }
        if (delete != null) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).clickable(enabled = enabled, onClick = delete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(Res.drawable.ic_trash), stringResource(Res.string.typography_font_delete),
                    Modifier.size(15.dp), tint = colors.subText.copy(alpha = .7f),
                )
            }
        }
    }
}
