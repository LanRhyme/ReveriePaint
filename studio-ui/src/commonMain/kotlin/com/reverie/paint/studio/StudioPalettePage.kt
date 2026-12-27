// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTheme

class PaletteHost(val extract: () -> Unit, val copy: (String) -> Unit)

val LocalPaletteHost = staticCompositionLocalOf<PaletteHost?> { null }

@Composable
internal fun StudioPalettePage(state: StudioState, selection: StudioColorSelection) {
    val primary = selection === state.brushColors
    val library = state.palettes
    val host = LocalPaletteHost.current
    val defaultName = stringResource(Res.string.palettes_default)
    val readonly = remember(defaultName) { StudioPalette("", defaultName, palette.map { it.paletteHex() }) }
    val suffix = " " + stringResource(Res.string.palettes_copy_suffix)
    val cards = if (library.current == null) listOf(readonly) + library.users else library.users
    var deleting by remember { mutableStateOf<String?>(null) }
    library.users.firstOrNull { it.id == deleting }?.let { target ->
        val label = stringResource(Res.string.palettes_delete)
        RevoConfirmDialog(
            label, stringResource(Res.string.palettes_delete_question, target.name),
            label, stringResource(Res.string.cancel),
            onConfirm = {
                deleting = null
                if (library.delete(target.id) && library.current == null) {
                    library.select(library.users.firstOrNull()?.id)
                }
            },
            onDismissRequest = { deleting = null },
            isDestructive = true,
        )
    }

    PaintingPalettePage(
        cards, library.selectedId.orEmpty(), selection.color.paletteHex(), true, ::paletteColor,
        actions = PaletteActions(
            select = { if (!state.busy) selection.selectColor(paletteColor(it)) },
            add = { library.add(selection.color, it.id) },
            remove = { item, index -> library.remove(index, item.id) },
            setDefault = { library.select(it.id) },
            copyCodes = host?.let { platform -> { platform.copy(it.colors.joinToString(", ")) } },
            duplicate = {
                val base = it.name.take(StudioPalettes.MAX_NAME_LENGTH - suffix.length)
                    .dropLastWhile { ch -> ch.isHighSurrogate() }
                library.create(base.trimEnd() + suffix, it.colors, select = false)
            },
            delete = { deleting = it.id },
            saveName = { target, title ->
                if (target == null) library.create(title, listOf(selection.color.paletteHex()), select = false)
                else library.rename(title, target.id)
            },
            extract = if (primary) host?.extract else null,
            manage = if (primary) ({ library.managing = true }) else null,
            editable = { it.id.isNotEmpty() },
            acceptColor = { it.colors.size < StudioPalettes.MAX_COLORS },
            acceptName = { StudioPalettes.validName(it) },
            canCreate = library.users.size < StudioPalettes.MAX_PALETTES,
        ),
    ) { dismiss, body ->
        DisposableEffect(state) {
            state.editingText = true
            onDispose { state.editingText = false }
        }
        RevoDialogSurface(dismiss, maxWidth = 360.dp, containerColor = RevoTheme.colors.panel) {
            Column(Modifier.verticalScroll(rememberScrollState()), content = body)
        }
    }
}
