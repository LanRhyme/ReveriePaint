// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CustomToolIcon
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val quickTextSymbols = listOf(
    "🖌️", "✏️", "🖍️", "✒️", "🧽", "🎨",
    "💧", "🪣", "🌈", "✂️", "📐", "📏",
    "🔍", "✋", "✨", "⭐", "★", "✦",
    "◆", "●", "▲", "❖", "♡", "🌙",
)

/** Pending images stay in memory until Apply. Switching tabs preserves the other drafts. */
@Composable
fun <I : Any> PaintingToolIconEditor(
    label: String,
    existing: CustomToolIcon?,
    state: PaintingIconImport<I>,
    normalize: (String, Int) -> String,
    glyph: @Composable (CustomToolIcon?, Color, Dp) -> Unit,
    bitmap: (I) -> ImageBitmap,
    chooseImage: () -> Unit,
    save: suspend (CustomToolIcon?) -> Unit,
    saveImage: suspend (I, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val original = existing as? CustomToolIcon.Image
    var tab by remember {
        mutableIntStateOf(when (existing) {
            is CustomToolIcon.Builtin -> 1
            is CustomToolIcon.Image -> 2
            else -> 0
        })
    }
    var text by remember { mutableStateOf((existing as? CustomToolIcon.Text)?.glyph ?: normalize(label, 1)) }
    var builtin by remember {
        mutableStateOf((existing as? CustomToolIcon.Builtin)?.iconKey ?: paintingBuiltinIcons.keys.first())
    }
    var tint by remember { mutableStateOf(original?.tintWithTheme == true) }
    val image = if (tab == 2) state.preview else null
    val draft = when (tab) {
        0 -> normalize(text, 2).takeIf { it.isNotEmpty() }?.let { CustomToolIcon.Text(it) }
        1 -> CustomToolIcon.Builtin(builtin)
        else -> original?.copy(tintWithTheme = tint)
    }
    val colors = RevoTheme.colors
    val busy = state.loading || state.saving
    RevoDialogSurface(
        onDismissRequest = { if (!state.saving) onDismiss() },
        modifier = Modifier.heightIn(max = 560.dp),
        maxWidth = 440.dp,
        containerColor = colors.panel,
    ) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(Res.string.tool_icon_editor_title), fontSize = 17.sp,
                    color = colors.text, fontWeight = FontWeight.SemiBold,
                )
                Text(label, color = colors.subText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            for (color in listOf(colors.icon, colors.accent)) {
                if (image != null) PaintingIconImage(remember(image) { bitmap(image) }, tint, color, 28.dp)
                else glyph(draft, color, 28.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        RevoSegmentedBar(
            listOf(
                stringResource(Res.string.tool_icon_tab_text),
                stringResource(Res.string.tool_icon_tab_builtin),
                stringResource(Res.string.tool_icon_tab_image),
            ),
            tab, { if (!busy) tab = it },
        )
        val content = Modifier.fillMaxWidth().weight(1f, fill = false).padding(vertical = 12.dp)
        when (tab) {
            0 -> TextIconChoices(text, { text = normalize(it, 2) }, content)
            1 -> BuiltinIconChoices(builtin, { builtin = it }, content)
            else -> ImageIconChoices(
                original != null || image != null, busy, chooseImage, tint, { if (!busy) tint = it }, content,
            )
        }
        state.error?.let { Text(stringResource(it), color = colors.error, fontSize = 13.sp) }
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (existing != null) {
                RevoTextButton(
                    onClick = { state.save(onDismiss) { save(null) } }, enabled = !busy, modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(Res.string.tool_icon_restore_default))
                }
            }
            RevoTextButton(onClick = onDismiss, enabled = !state.saving) {
                Text(stringResource(Res.string.common_cancel))
            }
            RevoTextButton(
                onClick = {
                    val followTheme = tint
                    state.save(onDismiss) {
                        if (image != null) saveImage(image, followTheme) else save(draft)
                    }
                },
                enabled = !busy && (image != null || draft != null),
                primary = true,
            ) { Text(stringResource(Res.string.tool_icon_apply)) }
        }
    }
}

@Composable
private fun TextIconChoices(value: String, select: (String) -> Unit, modifier: Modifier) {
    val hint = stringResource(Res.string.tool_icon_text_hint)
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RevoTextInput(
            value = value, onValueChange = select,
            modifier = Modifier.semantics { contentDescription = hint }, placeholder = hint, maxLines = 1,
        )
        Text(stringResource(Res.string.tool_icon_quick_symbols), color = RevoTheme.colors.subText, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (symbol in quickTextSymbols) {
                RevoIconButton(symbol, { select(symbol) }, size = 38.dp, selected = value == symbol) { tint, _ ->
                    Text(symbol, color = tint, fontSize = 17.sp)
                }
            }
        }
    }
}

@Composable
private fun BuiltinIconChoices(selected: String, select: (String) -> Unit, modifier: Modifier) {
    val choices = remember { paintingBuiltinIcons.entries.toList() }
    LazyVerticalGrid(
        GridCells.Adaptive(40.dp), modifier.heightIn(max = 290.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(choices, key = { it.key }) { (name, drawable) ->
            RevoIconButton(name, { select(name) }, size = 40.dp, selected = selected == name) { tint, size ->
                Icon(painterResource(drawable), null, Modifier.size(size), tint)
            }
        }
    }
}

@Composable
private fun ImageIconChoices(
    hasImage: Boolean,
    loading: Boolean,
    choose: () -> Unit,
    tint: Boolean,
    onTint: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val colors = RevoTheme.colors
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RevoTextButton(onClick = choose, enabled = !loading, primary = true) {
            val label = when {
                loading -> Res.string.common_loading
                hasImage -> Res.string.tool_icon_replace_image
                else -> Res.string.tool_icon_pick_image
            }
            Text(stringResource(label))
        }
        Text(stringResource(Res.string.tool_icon_image_hint), color = colors.subText, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val caption = stringResource(Res.string.tool_icon_image_tint)
            Column(Modifier.weight(1f)) {
                Text(caption, color = colors.text, fontSize = 14.sp)
                Text(stringResource(Res.string.tool_icon_image_tint_sub), color = colors.subText, fontSize = 12.sp)
            }
            RevoSwitch(tint, onTint, Modifier.semantics { contentDescription = caption })
        }
    }
}
