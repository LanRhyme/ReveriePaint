// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.CanvasUnit
import com.reverie.paint.model.formatUnitValue
import com.reverie.paint.model.pxToUnit
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun StudioCreateDialog(
    dismiss: () -> Unit,
    confirm: (area: CanvasArea, transparent: Boolean, dpi: Int) -> Unit,
) {
    val options = remember { CreateOptions() }
    val colors = RevoTheme.colors
    RevoDialogSurface(dismiss, maxWidth = 754.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(Icons.Rounded.Close, stringResource(Res.string.cancel), onClick = dismiss)
            Text(
                stringResource(Res.string.file_new), Modifier.weight(1f).padding(horizontal = 6.dp),
                fontSize = 17.sp, color = colors.text, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            RevoTextButton(
                {
                    val area = options.area
                    val dpi = options.dpi
                    if (area != null && dpi != null) confirm(area, options.transparent, dpi)
                },
                primary = true, enabled = options.area != null,
            ) { Text(stringResource(Res.string.create)) }
        }
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (maxWidth >= 558.dp) {
                Row(
                    Modifier.fillMaxWidth().height(maxHeight.coerceAtMost(274.dp)),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    CreatePreview(options, Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1.14f).verticalScroll(rememberScrollState())) { CreateFields(options) }
                }
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    CreateFields(options)
                    Spacer(Modifier.height(8.dp))
                    CreatePreview(options, Modifier.fillMaxWidth().height(168.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        CreateSummary(options)
    }
}

@Composable
internal fun CreatePreset.label(): String {
    val name = when (this) {
        CreatePreset.Drawing -> Res.string.create_drawing
        CreatePreset.Square -> Res.string.create_square
        CreatePreset.FullHD -> Res.string.create_hd
        CreatePreset.UHD -> Res.string.create_uhd
        CreatePreset.A4 -> Res.string.create_a4
        CreatePreset.Letter -> Res.string.create_letter
    }
    return stringResource(Res.string.create_preset, stringResource(name), width, height, unit.symbol.lowercase())
}

@Composable
private fun CreateFields(options: CreateOptions) {
    val colors = RevoTheme.colors
    val width = stringResource(Res.string.width)
    val height = stringResource(Res.string.height)
    val resolution = stringResource(Res.string.create_dpi)
    val integer = KeyboardOptions(keyboardType = KeyboardType.Number)
    val keyboard = if (options.unit == CanvasUnit.PX) integer else KeyboardOptions(keyboardType = KeyboardType.Decimal)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RevoSelect(
            CreatePreset.entries.map { it.label() }, options.preset?.ordinal ?: -1,
            { options.choose(CreatePreset.entries[it]) }, Modifier.fillMaxWidth(),
            placeholder = stringResource(Res.string.create_custom),
        )
        RevoSegmentedBar(
            listOf(
                stringResource(Res.string.create_px), stringResource(Res.string.create_mm),
                stringResource(Res.string.create_cm), stringResource(Res.string.create_in),
            ),
            options.unit.ordinal, { options.selectUnit(CanvasUnit.entries[it]) },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            RevoTextInput(
                options.width, options::editWidth, width,
                Modifier.weight(1f).semantics { contentDescription = width },
                keyboardOptions = keyboard, label = width,
            )
            ActionIcon(Icons.Rounded.SwapHoriz, stringResource(Res.string.swap_dimensions), onClick = options::swap)
            RevoTextInput(
                options.height, options::editHeight, height,
                Modifier.weight(1f).semantics { contentDescription = height },
                keyboardOptions = keyboard, label = height,
            )
        }
        RevoTextInput(
            options.dpiText, options::editDpi, resolution, Modifier.semantics { contentDescription = resolution },
            keyboardOptions = integer, label = resolution,
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 32.dp).toggleable(options.transparent, role = Role.Checkbox) {
                options.transparent = it
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoCheckbox(options.transparent, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.transparent), fontSize = 14.sp, color = colors.text)
        }
    }
}

@Composable
private fun CreatePreview(options: CreateOptions, modifier: Modifier) {
    val label = stringResource(Res.string.create_preview)
    val colors = RevoTheme.colors
    val area = options.dimensions
    BoxWithConstraints(
        modifier.clip(RevoTheme.current.smoothCardShape).background(colors.panelHi)
            .semantics { contentDescription = label }.padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (area == null) {
            Icon(Icons.Rounded.AspectRatio, null, Modifier.size(36.dp), colors.subText)
            return@BoxWithConstraints
        }
        val ratio = area.width.toFloat() / area.height
        val width = minOf(maxWidth, maxHeight * ratio).coerceAtLeast(1.dp)
        val height = minOf(maxHeight, maxWidth / ratio).coerceAtLeast(1.dp)
        val paper = if (options.transparent) rememberChecker() else SolidColor(Color.White)
        Box(
            Modifier.size(width, height).shadow(4.dp).background(paper)
                .border(1.dp, colors.hairline, RectangleShape),
        )
    }
}

@Composable
private fun CreateSummary(options: CreateOptions) {
    val colors = RevoTheme.colors
    val problem = when (options.problem) {
        CreateProblem.Density -> Res.string.create_dpi_error
        CreateProblem.Dimensions -> Res.string.create_size_error
        CreateProblem.Pixels -> Res.string.create_pixel_error
        null -> null
    }
    val area = options.dimensions
    if (area != null) {
        Text(
            stringResource(Res.string.create_pixels, area.width, area.height),
            color = colors.text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
        )
    }
    if (problem != null) {
        Text(
            stringResource(problem), color = colors.error, fontSize = 13.sp, lineHeight = 18.sp,
            minLines = if (area == null) 2 else 1,
        )
        return
    }
    if (area == null) return
    val dpi = options.dpi ?: return
    fun mm(px: Int) = formatUnitValue(pxToUnit(px.toDouble(), CanvasUnit.MM, dpi), CanvasUnit.MM)
    Text(
        stringResource(Res.string.create_print, mm(area.width), mm(area.height), dpi),
        color = colors.subText, fontSize = 13.sp, lineHeight = 18.sp,
    )
}
