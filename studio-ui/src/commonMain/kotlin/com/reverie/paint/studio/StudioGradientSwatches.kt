// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.reverie.paint.model.EditableGradient
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The mapping editor and the fill tool have separate libraries. Only applying a swatch changes a draft. */
class StudioGradientSwatches<A : StudioGradientSwatches.EditActions> {
    interface EditActions {
        fun save(name: String, stops: List<GradientColorStop>)
        fun delete(id: String)
    }

    interface Actions : EditActions {
        fun importFile(title: String, defaultName: String)
        fun exportFile(title: String, name: String, stops: List<GradientColorStop>)
    }

    var actions: A? = null
    var items by mutableStateOf(emptyList<GradientMapSwatch>())
    internal var notice by mutableStateOf<StringResource?>(null)
    internal var serial by mutableLongStateOf(0)

    fun clearNotice() { notice = null }

    fun report(message: StringResource) {
        notice = message
        serial++
    }
}

@Composable
internal fun StudioGradientMapEditor(
    state: StudioState,
    stops: List<GradientColorStop>,
    reverse: Boolean,
    update: (List<GradientColorStop>, Boolean) -> Unit,
) {
    var revision by remember { mutableIntStateOf(0) }
    var lastName by remember { mutableStateOf<String?>(null) }
    key(revision) {
        PaintingGradientMap(
            stops, reverse,
            picker = { color, apply, dismiss ->
                StudioColorPicker(
                    state, stringResource(Res.string.gradient_set_stop_color), color, apply, dismiss,
                    editOpacity = true,
                )
            },
            update = update,
        )
    }
    val library = state.gradientSwatches
    val actions = library.actions ?: return
    val read = stringResource(Res.string.gradient_map_swatch_import)
    val write = stringResource(Res.string.gradient_map_swatch_export)
    val defaultName = stringResource(Res.string.gradient_map_swatch_default_name, library.items.size + 1)
    val exportName = lastName ?: stringResource(Res.string.gradient_map_swatch_export_default)
    Box {
        PaintingGradientSwatches(
            library.items,
            onSave = { name ->
                lastName = name
                actions.save(name, stops)
            },
            onImport = { actions.importFile(read, defaultName) },
            onExport = { actions.exportFile(write, exportName, stops) },
            onApply = { swatch ->
                if (EditableGradient.validStops(swatch.stops)) {
                    lastName = swatch.name
                    revision++
                    update(swatch.stops, reverse)
                } else library.report(Res.string.gradient_map_swatch_import_failed)
            },
            onDelete = { actions.delete(it.id) },
        )
        PaintingActionToast(
            library.notice?.let { stringResource(it) }, Res.drawable.ic_layers, library.serial,
            onTimeout = { library.notice = null }, painter = { painterResource(it) },
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}
