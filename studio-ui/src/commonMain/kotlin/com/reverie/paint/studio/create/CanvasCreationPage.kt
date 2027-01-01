// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.CanvasUnit
import com.reverie.paint.model.LargeBitmapTilingPolicy
import com.reverie.paint.model.formatUnitValue
import com.reverie.paint.model.pxToUnit
import com.reverie.paint.studio.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class CanvasCreationOptions(
    val transparent: Boolean = false,
    val animation: Boolean = false,
    val pigmentMixing: Boolean = false,
)

@Composable
fun CanvasCreationPage(
    state: StudioState, screenWidth: Int, screenHeight: Int,
    presets: List<CanvasPresetItem>, savePresets: (List<CanvasPresetItem>) -> Unit, maxPresets: Int,
    maxLayers: (Int, Int) -> Int,
    back: () -> Unit, importImage: (pigmentMixing: Boolean) -> Unit,
    templates: (@Composable (Modifier, Boolean) -> Unit)? = null,
    openTemplates: Boolean = false,
    targetFolder: String = "",
    onDetach: () -> Unit = {},
    ignoreLargeWarning: Boolean = false,
    onIgnoreWarning: () -> Unit = {},
    registerBack: ((() -> Unit)?) -> Unit = {},
    create: (CanvasArea, CanvasCreationOptions, Int) -> Unit,
) {
    val colors = RevoTheme.colors
    val system = systemCanvasPresets(screenWidth, screenHeight).filter {
        !it.isInfinite && maxLayers(it.width, it.height) > 0
    }
    val options = remember {
        CreateOptions(maxLayers).apply { system.firstOrNull()?.let(::choose) }
    }
    var section by remember {
        mutableStateOf(if (openTemplates && templates != null) CreateSection.Templates else CreateSection.System)
    }
    var lastPresetSection by remember { mutableStateOf(CreateSection.System) }
    var preferredPaper by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CanvasPresetItem?>(null) }
    val flags = options.flags
    val dimensions = options.dimensions
    val area = options.area
    val width = dimensions?.width ?: 0
    val height = dimensions?.height ?: 0
    val dpi = options.dpi ?: 300
    val layers = if (dimensions == null) 0 else maxLayers(width, height)
    val warning = when (options.problem) {
        CreateProblem.Density -> stringResource(Res.string.create_dpi_error)
        CreateProblem.Dimensions -> stringResource(Res.string.create_size_error)
        CreateProblem.Pixels -> stringResource(Res.string.create_pixel_error)
        null -> null
    }
    val systemList = rememberLazyListState()
    val savedList = rememberLazyListState()
    val scroll = rememberScrollState()
    val valid = area != null && layers > 0 && !state.busy
    val large = area != null && LargeBitmapTilingPolicy.isLargeCanvas(width, height)
    val layerMiB = LargeBitmapTilingPolicy.singleLayerMegabytes(width, height)
    var confirmLarge by remember { mutableStateOf(false) }
    val onCreate = {
        if (valid) {
            if (large && !ignoreLargeWarning) confirmLarge = true
            else create(area, flags, dpi)
        }
    }
    if (confirmLarge && area != null) {
        LargeCanvasDialog(width, height, layerMiB, onDismiss = { confirmLarge = false }) { dontRemind ->
            confirmLarge = false
            if (dontRemind) onIgnoreWarning()
            if (valid) create(area, flags, dpi)
        }
    }
    val canvasOptions: @Composable (Boolean) -> Unit = { compact ->
        CanvasOptions(
            flags.pigmentMixing, { options.flags = options.flags.copy(pigmentMixing = it) },
            flags.animation, { options.flags = options.flags.copy(animation = it) }, compact,
        )
        CanvasOption(
            stringResource(Res.string.transparent), "", flags.transparent,
            { options.flags = options.flags.copy(transparent = it) },
            compact, Modifier.fillMaxWidth(),
        )
    }
    if (saving && area != null) {
        SaveCanvasPresetDialog(
            width, height, dpi, infinite = false, onDismiss = { saving = false }, maxNameLength = 80,
        ) { item ->
            savePresets(listOf(item) + presets)
            preferredPaper = item.id
            saving = false
            lastPresetSection = CreateSection.Saved
            section = CreateSection.Saved
            savedList.requestScrollToItem(0)
        }
    }
    deleting?.let { item ->
        DeleteCanvasPresetDialog(item, onDismiss = { deleting = null }) {
            savePresets(presets.filterNot { it.id == item.id })
            if (preferredPaper == item.id) preferredPaper = null
            deleting = null
        }
    }
    CreationLayout {
        val wide = maxWidth >= 640.dp
        val current = if (wide && section == CreateSection.Custom) lastPresetSection else section
        val collection = if (lastPresetSection == CreateSection.Saved) presets else system
        val paper = collection.paperForPreview(preferredPaper, width, height, options.dpi ?: 0, false)
        val labels = maxWidth >= 1020.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (wide) 22.dp else 16.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val goBack = {
                if (current == CreateSection.Custom) section = lastPresetSection else back()
            }
            val overlays = remember { mutableListOf<() -> Unit>() }
            val handleBack by rememberUpdatedState<() -> Unit> {
                when {
                    saving -> saving = false
                    deleting != null -> deleting = null
                    confirmLarge -> confirmLarge = false
                    else -> (overlays.lastOrNull() ?: goBack).invoke()
                }
            }
            val bind by rememberUpdatedState(registerBack)
            DisposableEffect(Unit) {
                bind { handleBack() }
                onDispose { bind(null) }
            }
            CanvasCreateHeader(wide, labels, goBack, sectionBar = {
                CanvasCreationTabs(wide, current, it, templates != null) { destination ->
                    if (destination == CreateSection.System || destination == CreateSection.Saved) {
                        lastPresetSection = destination
                    }
                    section = destination
                }
            }) {
                CanvasImageAction(labels, { importImage(flags.pigmentMixing) }, enabled = !state.busy)
            }
            if (targetFolder.isNotBlank()) CanvasTargetFolder(targetFolder, onDetach)
            CanvasCreationBody(
                wide, current, lastPresetSection, scroll, hasSelectedPaper = paper != null,
                templates = { modifier ->
                    CompositionLocalProvider(LocalPageDismiss provides overlays) {
                        templates?.invoke(modifier, wide)
                    }
                },
                presets = { tab, paperModifier ->
                    val saved = tab == CreateSection.Saved
                    CanvasPresetList(
                        if (saved) presets else system, maxLayers, LargeBitmapTilingPolicy::isLargeCanvas,
                        if (saved) savedList else systemList, width, height, paper, paperModifier,
                        onSelect = {
                            preferredPaper = it.id
                            options.choose(it)
                        },
                        onDelete = { deleting = it }, modifier = Modifier.fillMaxSize(),
                    )
                },
                inspector = { paperModifier ->
                    if (dimensions != null) PaperCanvasPreview(
                        width, height, layers, { if (it != (width >= height)) options.swap() }, false,
                        canvasRatioLabel(width, height), lowLayerHint = Res.string.create_layer_budget_hint,
                        paperModifier = paperModifier,
                    )
                    fun mm(px: Int) = formatUnitValue(pxToUnit(px.toDouble(), CanvasUnit.MM, dpi), CanvasUnit.MM)
                    val convertedHint = when {
                        dimensions == null -> ""
                        options.unit == CanvasUnit.PX ->
                            stringResource(Res.string.create_print_size_format, "${mm(width)} × ${mm(height)} mm")
                        else -> stringResource(Res.string.create_pixel_size_format, width, height)
                    }
                    CompositionLocalProvider(LocalPageDismiss provides overlays) {
                        CanvasDimensionsCard(
                            options.unit, options::selectUnit, options.width, options::editWidth,
                            options.height, options::editHeight, options.dpiText, options::editDpi,
                            convertedHint, options::swap,
                        )
                    }
                    AnimatedVisibility(
                        visible = large,
                        enter = RevoTheme.motion.expandEnter(),
                        exit = RevoTheme.motion.collapseExit(),
                    ) {
                        if (area != null) CanvasPerformanceWarningBanner(layerMiB)
                    }
                    canvasOptions(false)
                },
                actions = {
                    if (warning != null) Text(warning, color = colors.warning)
                    CreateCanvasActions(
                        onSavePreset = { saving = true }, onCreate = onCreate,
                        enabled = valid, allowSave = presets.size < maxPresets,
                    )
                },
                compactActions = {
                    canvasOptions(true)
                    PresetActions(
                        width, height, dpi, layers, large, false,
                        options::swap, { section = CreateSection.Custom }, onCreate, valid, error = warning,
                    )
                },
            )
        }
    }
}

@Composable
private fun CreationLayout(content: @Composable BoxWithConstraintsScope.() -> Unit) {
    CompositionLocalProvider(LocalCreationLineHeight provides LocalTextStyle.current.lineHeight) {
        BoxWithConstraints(Modifier.fillMaxSize().background(RevoTheme.colors.bg), content = content)
    }
}
