/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.home.stylus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.stylus.StylusBrand
import com.reverie.paint.core.VolumeKeyController
import com.reverie.paint.model.BUTTON_DOUBLE_MS
import com.reverie.paint.model.ButtonMapping
import com.reverie.paint.model.GenericButtonKind
import com.reverie.paint.ui.components.reDialogSurface
import com.reverie.paint.ui.theme.Theme

@Composable
private fun ButtonDiagram(selected: Int, volume: Boolean) {
    val colors = Theme.current
    Canvas(Modifier.fillMaxWidth().height(74.dp).padding(horizontal = 12.dp)) {
        val ink = colors.subText.copy(alpha = .78f)
        val fill = colors.accent.copy(alpha = .19f)
        val line = Stroke(1.dp.toPx())
        val w = size.width
        val y = size.height * .5f
        fun button(i: Int, x: Float, width: Float, center: Float = y) {
            val h = (if (volume) 9 else 13).dp.toPx()
            val start = Offset(x * w, center - h / 2)
            val shape = Size(width * w, h)
            val corners = CornerRadius(h * .5f)
            if (selected == i) drawRoundRect(colors.accent, start, shape, corners)
            else drawRoundRect(ink, start, shape, corners, line)
        }
        if (volume) {
            val h = 28.dp.toPx()
            val r = CornerRadius(12.dp.toPx())
            drawRoundRect(fill, Offset(.04f * w, y), Size(.92f * w, h), r)
            drawRoundRect(ink, Offset(.04f * w, y), Size(.92f * w, h), r, line)
            drawRect(colors.panel, Offset(.04f * w - 1f, y + h / 2), Size(.92f * w + 2f, h / 2 + 2))
            drawCircle(ink, 2.dp.toPx(), Offset(w * .5f, y + h / 4))
            repeat(2) { i ->
                button(i, .13f + .18f * i, .15f, y - 5.dp.toPx())
                val center = Offset(w * (.205f + .18f * i), y - 20.dp.toPx())
                val d = Offset(4.dp.toPx(), 0f)
                val c = if (selected == i) colors.accent else ink
                drawLine(c, center - d, center + d, 1.5.dp.toPx())
                if (i == 0) drawLine(c, center - Offset(0f, d.x), center + Offset(0f, d.x), 1.5.dp.toPx())
            }
        } else {
            val h = 12.dp.toPx()
            val pen = Path().apply {
                moveTo(0f, y)
                lineTo(.14f * w, y - h)
                lineTo(w - h, y - h)
                quadraticTo(w, y - h, w, y)
                quadraticTo(w, y + h, w - h, y + h)
                lineTo(.14f * w, y + h)
                close()
            }
            drawPath(pen, fill)
            drawPath(pen, ink, style = line)
            drawLine(ink, Offset(w * .14f, y - h), Offset(w * .14f, y + h), line.width)
            drawLine(ink, Offset(w * .9f, y - h), Offset(w * .9f, y + h), line.width)
            button(0, .21f, .12f)
            button(1, .35f, .12f)
            button(2, .92f, .06f)
        }
    }
}

@Composable
private fun temporaryTools() = listOf(
    ActionOption("none", stringResource(R.string.stylus_action_none)),
    ActionOption("erase", stringResource(R.string.tool_eraser)),
    ActionOption("pan", stringResource(R.string.stylus_action_pan)),
    ActionOption("picker", stringResource(R.string.stylus_action_eyedropper)),
)

@Composable
internal fun BrandHoldRow(
    vm: PaintViewModel,
    brand: StylusBrand,
    title: Int = R.string.button_contact,
    secondary: Boolean = false,
) {
    val mapping = vm.physicalButtons.brandMapping(brand, secondary)
    ButtonActionRow(title, mapping.hold, temporaryTools(), R.string.button_contact_desc) {
        vm.physicalButtons.updateBrandHold(brand, secondary, it)
    }
}

@Composable
internal fun PenButtonPanel(vm: PaintViewModel) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val kind = GenericButtonKind.entries[index]
    val binding = vm.physicalButtons.pen(kind)
    fun save(value: ButtonMapping) = vm.physicalButtons.update(kind, value)
    ButtonTabs(listOf(R.string.button_first, R.string.button_second, R.string.button_tail), index) { index = it }
    ButtonDiagram(index, volume = false)
    StylusDialogCard {
        StylusActionRow(vm, R.string.button_click, binding.click, allowHold = true) { save(binding.copy(click = it)) }
        StylusDialogDivider()
        StylusActionRow(vm, R.string.button_double, binding.doubleClick, delayMs = BUTTON_DOUBLE_MS) {
            save(binding.copy(doubleClick = it))
        }
        StylusDialogDivider()
        ButtonActionRow(
            R.string.button_contact, binding.hold,
            temporaryTools(),
            hint = R.string.button_contact_desc,
        ) { save(binding.copy(hold = it)) }
        StylusDialogDivider()
        ButtonActionRow(R.string.button_hover, binding.hover, buttonActions(vm), R.string.button_hover_desc) {
            save(binding.copy(hover = it))
        }
    }
}

@Composable
internal fun VolumeButtonPanel(vm: PaintViewModel) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val up = index == 0
    val binding = vm.physicalButtons.volume(up)
    fun save(value: ButtonMapping) = vm.physicalButtons.updateVolume(up, value)
    ButtonTabs(listOf(R.string.button_up, R.string.button_down), index) { index = it }
    ButtonDiagram(index, volume = true)
    StylusDialogCard {
        StylusDialogSwitchItem(
            title = stringResource(R.string.button_customize),
            summary = stringResource(R.string.button_customize_desc),
            checked = binding.enabled,
            onCheckedChange = { save(binding.copy(enabled = it)) },
        )
    }
    if (!binding.enabled) return
    val actions = buttonActions(vm, plugins = false)
    val shortcut = vm.physicalButtons.shortcut(up)
    val inherited = shortcut?.takeUnless { it.holdAction }?.let {
        val name = it.dynamicLabel ?: stringResource(it.nameRes)
        ActionOption("inherit", stringResource(R.string.button_shortcut, name))
    }
    Spacer(Modifier.height(12.dp))
    StylusDialogCard {
        val click = if (binding.click == "inherit" && inherited == null) "none" else binding.click
        ButtonActionRow(R.string.button_click, click, listOfNotNull(inherited) + actions) {
            save(binding.copy(click = it))
        }
        StylusDialogDivider()
        ButtonActionRow(R.string.button_double, binding.doubleClick, actions) { save(binding.copy(doubleClick = it)) }
        if (binding.doubleClick != "none") DoubleClickNote(BUTTON_DOUBLE_MS)
        StylusDialogDivider()
        val repeats = actions.filter { it.id == "none" || it.id in VolumeKeyController.continuous }
        ButtonActionRow(R.string.button_repeat, binding.hold, repeats, R.string.button_repeat_desc) {
            save(binding.copy(hold = it))
        }
    }
    if (shortcut != null && (binding.click != "inherit" || shortcut.holdAction)) {
        Text(
            stringResource(R.string.button_override, shortcut.dynamicLabel ?: stringResource(shortcut.nameRes)),
            Modifier.padding(top = 12.dp), color = Theme.current.subText, fontSize = 12.sp, lineHeight = 17.sp,
        )
    }
}

@Composable
internal fun VolumeKeysDialog(vm: PaintViewModel, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(horizontal = 20.dp).widthIn(max = 440.dp).fillMaxWidth()
                .reDialogSurface(containerColor = Theme.current.panel)
                .verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            StylusDialogHeader(
                iconRes = R.drawable.ic_pen_volume,
                title = stringResource(R.string.volume_keys),
                onClose = onDismiss,
            )
            Spacer(Modifier.height(14.dp))
            VolumeButtonPanel(vm)
            Spacer(Modifier.height(18.dp))
            StylusDialogDoneButton(onDismiss)
        }
    }
}
