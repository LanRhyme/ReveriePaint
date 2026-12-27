// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CanvasUnit
import com.reverie.paint.model.formatUnitValue
import com.reverie.paint.model.pxToUnit
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun CanvasCreationPage(
    state: StudioState, screenWidth: Int, screenHeight: Int,
    presets: List<CanvasPresetItem>, savePresets: (List<CanvasPresetItem>) -> Unit, maxPresets: Int,
    maxLayers: (Int, Int) -> Int,
    back: () -> Unit, importImage: () -> Unit, create: (CanvasArea, Boolean, Int) -> Unit,
) {
    val colors = RevoTheme.colors
    val system = systemCanvasPresets(screenWidth, screenHeight).filter {
        !it.isInfinite && maxLayers(it.width, it.height) > 0
    }
    val options = remember { CreateOptions().apply { system.firstOrNull()?.let(::choose) } }
    var custom by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CanvasPresetItem?>(null) }
    val dimensions = options.dimensions
    val area = options.area
    val width = dimensions?.width ?: 0
    val height = dimensions?.height ?: 0
    val dpi = options.dpi ?: 300
    val layers = maxLayers(width, height)
    val systemList = rememberLazyListState()
    val savedList = rememberLazyListState()
    val scroll = rememberScrollState()
    val preset = (if (saved) presets else system).firstOrNull { it.matches(width, height, dpi, false) }
    val valid = area != null && layers > 0 && !state.busy
    val onCreate = { if (valid) create(area, options.transparent, dpi) }
    if (saving && area != null) {
        NameDialog(
            state, stringResource(Res.string.create_save_preset_btn), "$width × $height", { saving = false },
            { it.isNotBlank() && it.length <= 80 },
        ) {
            val item = CanvasPresetItem(
                name = it.trim(), width = width, height = height, defaultPpi = dpi, isCustom = true,
            )
            savePresets(listOf(item) + presets)
            saving = false
            saved = true
            custom = false
            savedList.requestScrollToItem(0)
        }
    }
    deleting?.let { item ->
        val title = stringResource(Res.string.create_preset_delete_title)
        RevoConfirmDialog(
            title, item.name, title, stringResource(Res.string.cancel),
            onConfirm = { savePresets(presets.filterNot { it.id == item.id }); deleting = null },
            onDismissRequest = { deleting = null }, isDestructive = true,
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg)) {
        val wide = maxWidth >= 640.dp
        val inspect = wide || custom
        val labels = maxWidth >= 1020.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (wide) 22.dp else 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CanvasCreateHeader(wide, labels, back, sectionBar = {
                val tabs = buildList {
                    add(stringResource(Res.string.create_tab_system_presets))
                    add(stringResource(Res.string.create_tab_my_presets))
                    if (!wide) add(stringResource(Res.string.create_custom_badge))
                }
                SegmentedTabSwitcher(
                    tabs, if (custom && !wide) 2 else if (saved) 1 else 0,
                    { index ->
                        custom = index == 2
                        if (!custom) saved = index == 1
                    }, it,
                )
            }) {
                RevoTextButton(importImage, contentColor = colors.text) {
                    val title = stringResource(Res.string.create_from_image)
                    Icon(painterResource(Res.drawable.ic_image), if (labels) null else title, Modifier.size(17.dp))
                    if (labels) Text(title)
                }
            }
            CanvasCreationBody(
                wide, inspect, scroll,
                presets = { listModifier ->
                    CanvasPresetList(
                        if (saved) presets else system, maxLayers, { w, h -> maxLayers(w, h) < 10 },
                        if (saved) savedList else systemList, width, height, dpi, false, options::choose,
                        { deleting = it }, listModifier,
                    )
                },
                inspector = {
                    PaperCanvasPreview(
                        width, height, layers, { if (it != (width >= height)) options.swap() }, false,
                        preset?.name ?: stringResource(Res.string.create_custom_badge),
                    )
                    fun mm(px: Int) = formatUnitValue(pxToUnit(px.toDouble(), CanvasUnit.MM, dpi), CanvasUnit.MM)
                    CanvasDimensionsCard(
                        options.unit, options::selectUnit, options.width, options::editWidth,
                        options.height, options::editHeight, options.dpiText, options::editDpi,
                        if (options.unit == CanvasUnit.PX) "${mm(width)} × ${mm(height)} mm"
                        else "$width × $height px", options::swap,
                    )
                    RevoSettingGroup {
                        item {
                            RevoSettingSwitch(
                                title = stringResource(Res.string.transparent), checked = options.transparent,
                                onCheckedChange = { options.transparent = it },
                            )
                        }
                    }
                    val warning = when (options.problem) {
                        CreateProblem.Density -> Res.string.create_dpi_error
                        CreateProblem.Dimensions -> Res.string.create_size_error
                        CreateProblem.Pixels -> Res.string.create_pixel_error
                        null -> null
                    }
                    if (warning != null) Text(stringResource(warning), color = colors.warning)
                },
                actions = {
                    CreateCanvasActions(
                        onSavePreset = { saving = true }, onCreate = onCreate,
                        enabled = valid, allowSave = presets.size < maxPresets,
                    )
                },
            )
            if (!inspect) {
                PresetActions(
                    width, height, dpi, layers, layers < 10, false,
                    options::swap, { custom = true }, onCreate, valid,
                )
            }
        }
    }
}
