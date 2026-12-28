// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Quick window tab 2. The full color panel and palette manager share this selection and history. */
@Composable
internal fun StudioQuickPalettes(state: StudioState) {
    val library = state.palettes
    val current = library.current
    val recent = remember(library.recent, library.showDefaultRecent) { library.quickRecent }
    val selected = state.color.paletteHex()
    val theme = RevoTheme.colors
    val haptic = LocalHapticFeedback.current
    val defaultName = stringResource(Res.string.palettes_default)
    val copyName = defaultName + " " + stringResource(Res.string.palettes_copy_suffix)
    val manage = stringResource(Res.string.palettes_title)
    val addLabel = stringResource(Res.string.quick_color_add_palette)
    val canAdd = !state.busy && library.colors.size < StudioPalettes.MAX_COLORS &&
        (current != null || library.users.size < StudioPalettes.MAX_PALETTES)

    fun add() {
        if (state.busy || current != library.current) return
        // Desktop also exposes a read-only Studio collection. Its first edit creates a selected copy.
        val saved = if (current != null) library.add(state.color, current.id)
        else library.create(copyName, library.colors + state.color.paletteHex())
        if (saved) state.actions.show(Res.string.color_pal_saved_cur_color, Res.drawable.ic_palette)
    }
    fun select(hex: String) {
        if (!state.busy) state.selectColor(paletteColor(hex))
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.color_recent_colors), Modifier.weight(1f), color = theme.text,
                fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (recent.isNotEmpty()) {
                Text(
                    stringResource(Res.string.clear),
                    Modifier.clip(RevoTheme.corners.smoothShape(4.dp)).clickable(enabled = !state.busy) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        library.clearRecent()
                    }.padding(horizontal = 4.dp, vertical = 1.dp),
                    color = theme.subText, fontSize = 10.sp, lineHeight = 12.sp,
                )
            }
        }
        PaintingSwatchGrid(recent, selected, ::paletteColor, ::select, enabled = !state.busy)

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 150.dp
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        current?.name ?: defaultName,
                        Modifier.weight(1f, fill = false).semantics { contentDescription = manage }
                            .clickable(enabled = !state.busy) { library.managing = true },
                        color = theme.text, fontSize = 11.sp, lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (library.users.isNotEmpty()) PaletteChooser(state, iconOnly = true)
                }
                val source = remember { MutableInteractionSource() }
                val tint = if (canAdd) theme.text else theme.subText
                Row(
                    Modifier.clip(RevoTheme.corners.smoothShape(5.dp)).background(theme.panelHi).pressScale(source)
                        .semantics { contentDescription = addLabel }
                        .clickable(interactionSource = source, indication = null, enabled = canAdd) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            add()
                        }.padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(10.dp), tint)
                    if (!compact) Text(addLabel, color = tint, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 1)
                }
            }
        }
        PaintingSwatchGrid(
            library.colors, selected, ::paletteColor, ::select,
            onLongPress = if (current == null) null else { index ->
                if (!state.busy && current == library.current && library.remove(index, current.id)) {
                    state.actions.show(Res.string.color_pal_removed_color, Res.drawable.ic_palette)
                }
            },
            onEmptySlotClick = if (canAdd) ::add else null,
            enabled = !state.busy, emptySlotLabel = stringResource(Res.string.palettes_add),
        )
    }
}
