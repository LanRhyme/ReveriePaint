// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun StudioStampButton(state: StudioState) {
    val stamp = state.stamps.custom.takeUnless { state.eraserActive }
    val title = stringResource(Res.string.stamps_title)
    RevoTextButton(
        { state.stamps.managing = true }, Modifier.fillMaxWidth().semantics { contentDescription = title },
        primary = stamp != null, enabled = !state.busy,
    ) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (stamp != null) StampPreview(stamp, Modifier.size(22.dp))
            Text(
                stamp?.name ?: title, Modifier.weight(1f), fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Rounded.Tune, null, Modifier.size(17.dp))
        }
    }
}

private enum class StampPage { Library, Rename, Delete, Spacing, Angle, Bundle, Remove }

@Composable
fun StudioStampDialog(
    state: StudioState,
    dismiss: () -> Unit,
    importFile: () -> Unit,
    exportFile: (StudioStamp) -> Unit,
    importPresets: (() -> Unit)? = null,
    importBundle: (() -> Unit)? = null,
    exportBundle: ((List<StudioStamp>) -> Unit)? = null,
    removeStamps: ((List<StudioStamp>) -> Unit)? = null,
    exportPipe: ((StudioStamp) -> Unit)? = null,
) {
    val library = state.stamps
    val stamp = library.custom
    var page by remember(library.selectedId) { mutableStateOf(StampPage.Library) }
    val scroll = rememberScrollState()
    val grid = rememberLazyGridState(library.items.indexOfFirst { it.id == library.selectedId }.coerceAtLeast(0))
    fun back() { page = StampPage.Library }
    if (stamp != null && (page == StampPage.Rename || page == StampPage.Spacing || page == StampPage.Angle)) {
        if (page == StampPage.Rename) {
            NameDialog(
                state, stringResource(Res.string.stamps_rename), stamp.name, ::back,
                { StudioStamps.validName(it) },
            ) { if (library.rename(it)) back() }
        } else {
            val spacing = page == StampPage.Spacing
            val value = if (spacing) stamp.spacing * 100 else stamp.angle
            val range = if (spacing) 5f..200f else StudioStamps.ANGLE
            val title = if (spacing) Res.string.stamps_spacing_input else Res.string.stamps_angle_input
            fun parse(input: String) = input.replace(',', '.').toFloatOrNull()?.takeIf { it in range }
            NameDialog(state, stringResource(title), value.display(), ::back, { parse(it) != null }) {
                val number = parse(it) ?: return@NameDialog
                if (spacing) library.setSpacing(number / 100) else library.setAngle(number)
                back()
            }
        }
        return
    }
    DisposableEffect(state) {
        state.editingText = true
        onDispose { state.editingText = false }
    }
    val batch = when (page) {
        StampPage.Bundle -> exportBundle
        StampPage.Remove -> removeStamps
        else -> null
    }
    if (batch != null && library.items.isNotEmpty()) {
        StudioStampBatch(state, ::back, removing = page == StampPage.Remove) { selected ->
            back()
            batch(selected)
        }
        return
    }
    if (stamp != null && page == StampPage.Delete) {
        val delete = stringResource(Res.string.stamps_delete)
        RevoConfirmDialog(
            delete, stringResource(Res.string.stamps_delete_question, stamp.name),
            delete, stringResource(Res.string.cancel), onConfirm = {
                if (!state.busy && library.current === stamp) {
                    if (removeStamps != null) removeStamps(listOf(stamp)) else library.delete()
                }
                back()
            },
            onDismissRequest = ::back, isDestructive = true,
        )
        return
    }
    RevoDialogSurface(dismiss, maxWidth = 596.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.stamps_title), Modifier.weight(1f), color = RevoTheme.colors.text,
                fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            StampBundleMenu(
                state, importBundle, exportBundle?.let { { page = StampPage.Bundle } },
                removeStamps?.let { { page = StampPage.Remove } },
            )
            RevoTextButton(dismiss, primary = true) { Text(stringResource(Res.string.stamps_done)) }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll).padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StampLibrary(state, grid, importFile, importPresets)
            if (stamp != null) {
                RevoDivider()
                StampSettings(library, stamp, { page = it }, exportPipe) { exportFile(stamp) }
            }
        }
    }
}

private fun Float.display(): String = ((this * 100).roundToInt() / 100f).toString().removeSuffix(".0")

@Composable
private fun StampLibrary(
    state: StudioState, grid: LazyGridState, importFile: () -> Unit, importPresets: (() -> Unit)?,
) {
    val library = state.stamps
    val full = library.items.size >= StudioStamps.MAX_STAMPS
    val hint = stringResource(Res.string.stamps_formats)
    @Composable
    fun Import() {
        RevoTextButton(importFile, primary = library.items.isEmpty() && importPresets == null, enabled = !full && !state.busy) {
            Text(stringResource(Res.string.stamps_import), fontSize = 13.sp)
        }
        if (importPresets != null) {
            RevoTextButton(importPresets, primary = library.items.isEmpty(), enabled = !full && !state.busy) {
                Text(stringResource(Res.string.abr_import_brushes), fontSize = 13.sp)
            }
        }
    }
    if (library.items.isEmpty()) {
        RevoEmptyState(
            stringResource(Res.string.stamps_empty), description = hint,
            icon = { Icon(Icons.Rounded.Brush, null) },
            action = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    Import()
                }
            },
        )
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        RevoTextButton(
            { state.chooseStamp(null) }, Modifier.semantics { selected = library.selectedId == null },
            primary = library.selectedId == null, enabled = !state.busy,
        ) { Text(stringResource(Res.string.stamps_builtin), fontSize = 13.sp) }
        Import()
    }
    if (full) Text(stringResource(Res.string.stamps_limit), color = RevoTheme.colors.warning, fontSize = 12.sp)
    Box(Modifier.fillMaxWidth().heightIn(max = 154.dp)) {
        LazyVerticalGrid(
            GridCells.Adaptive(98.dp), state = grid, contentPadding = PaddingValues(end = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(library.items, key = { it.id }) { item ->
                val active = library.customId == item.id
                RevoTooltip(item.name) {
                    RevoTextButton(
                        { state.chooseStamp(item.id) }, Modifier.fillMaxWidth().semantics { selected = active },
                        primary = active, enabled = !state.busy,
                    ) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            StampPreview(item, Modifier.size(38.dp))
                            Text(item.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        RevoTopRightScrollIndicator(grid, endPadding = 0.dp, alwaysVisible = true)
    }
    Text(hint, color = RevoTheme.colors.subText, fontSize = 12.sp)
}

@Composable
private fun StampSettings(
    library: StudioStamps,
    stamp: StudioStamp,
    edit: (StampPage) -> Unit,
    exportPipe: ((StudioStamp) -> Unit)?,
    export: () -> Unit,
) {
    val colors = RevoTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stamp.name, color = colors.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${stamp.width} × ${stamp.height} px", color = colors.subText, fontSize = 12.sp)
        }
        ActionIcon(Icons.Rounded.Edit, stringResource(Res.string.stamps_rename)) { edit(StampPage.Rename) }
        ActionIcon(Icons.Rounded.DeleteOutline, stringResource(Res.string.stamps_delete)) { edit(StampPage.Delete) }
    }
    val sample = stringResource(Res.string.stamps_sample)
    val stroke = stringResource(Res.string.stamps_stroke)
    val panel = Modifier.clip(RevoTheme.current.smoothCardShape).background(colors.panelHi)
    Row(Modifier.fillMaxWidth().height(74.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StampPreview(stamp, panel.size(74.dp).semantics { contentDescription = sample }.padding(4.dp))
        StampPreview(
            stamp, Modifier.weight(1f).fillMaxHeight().then(panel).semantics { contentDescription = stroke },
            stroke = true,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        @Composable
        fun Setting(spacing: Boolean) {
            val label = stringResource(if (spacing) Res.string.stamps_spacing else Res.string.stamps_angle)
            val text = if (spacing) "${(stamp.spacing * 100).display()}%" else "${stamp.angle.display()}°"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), color = colors.text, fontSize = 13.sp)
                RevoTextButton({ edit(if (spacing) StampPage.Spacing else StampPage.Angle) }) {
                    Text(text, fontSize = 12.sp)
                }
            }
            RevoSlider(
                if (spacing) stamp.spacing else stamp.angle,
                {
                    if (spacing) library.setSpacing((it * 100).roundToInt() / 100f)
                    else library.setAngle(it.roundToInt().toFloat())
                },
                Modifier.semantics { contentDescription = label },
                valueRange = if (spacing) StudioStamps.SPACING else StudioStamps.ANGLE,
            )
        }
        if (maxWidth >= 370.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f)) { Setting(true) }
                Column(Modifier.weight(1f)) { Setting(false) }
            }
        } else {
            Column { Setting(true); Setting(false) }
        }
    }
    val sequence = exportPipe?.takeIf { stamp.pipe != null }
    FlowRow(Modifier.fillMaxWidth()) {
        if (sequence != null) {
            RevoTextButton({ sequence(stamp) }) {
                Text(stringResource(Res.string.stamps_export_pipe), fontSize = 13.sp)
            }
        }
        RevoTextButton(export) { Text(stringResource(Res.string.stamps_export), fontSize = 13.sp) }
    }
    val help = if (sequence != null) Res.string.stamps_pipe_note else Res.string.stamps_grayscale
    Text(stringResource(help), color = colors.subText, fontSize = 12.sp)
}

/** The sample uses the thumbnail only. Neither document pixels nor a second painting engine are involved. */
@Composable
internal fun StampPreview(stamp: StudioStamp, modifier: Modifier, stroke: Boolean = false) {
    val tint = LocalContentColor.current
    val filter = remember(tint) { ColorFilter.tint(tint) }
    Canvas(modifier) {
        val edge = minOf(size.width, size.height)
        if (edge <= 0f) return@Canvas
        val diagonal = hypot(stamp.width.toFloat(), stamp.height.toFloat())
        // Keep the single tip unchanged. The stroke sample reserves room for the rotated dab and
        // its maximum offset. A fixed seed keeps the same dabs as spacing and scatter are edited.
        val span = if (stroke && stamp.scatter > 0f) {
            val radians = stamp.angle * PI / 180.0
            val c = abs(cos(radians)).toFloat()
            val s = abs(sin(radians)).toFloat()
            stamp.scatter * maxOf(c * stamp.width + s * stamp.height, s * stamp.width + c * stamp.height)
        } else 0f
        val scale = if (stroke) minOf(edge * .7f / diagonal, edge / (diagonal + 2f * span)) else edge / diagonal
        val random = if (span > 0f) Random(0) else null
        val width = (scale * stamp.width).roundToInt().coerceAtLeast(1)
        val height = (scale * stamp.height).roundToInt().coerceAtLeast(1)
        val bounds = IntSize(width, height)
        val step = scale * maxOf(stamp.width, stamp.height) * stamp.spacing
        val count = if (stroke) ((size.width - edge) / step).toInt().coerceIn(0, 512) else 0
        val start = center.x - count * step / 2f
        for (i in 0..count) {
            var x = start + i * step
            var y = center.y
            if (random != null) {
                val radius = span * scale * random.nextFloat()
                val offset = radius * (2f * random.nextFloat() - 1f)
                if (stamp.scatterBothAxes) {
                    x += offset
                    y += radius * (2f * random.nextFloat() - 1f)
                } else y += offset
            }
            val origin = IntOffset((x - width / 2f).roundToInt(), (y - height / 2f).roundToInt())
            rotate(stamp.angle, Offset(x, y)) {
                drawImage(stamp.preview, dstOffset = origin, dstSize = bounds, colorFilter = filter)
            }
        }
    }
}
