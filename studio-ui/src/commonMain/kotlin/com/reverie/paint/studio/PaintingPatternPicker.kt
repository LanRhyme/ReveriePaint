// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

data class BrushPatternItem(
    val filename: String,
    val name: String = filename.substringBeforeLast('.').replace('_', ' '),
    val isCustom: Boolean = false,
) {
    @Composable
    fun displayName(): String =
        if (isCustom) stringResource(Res.string.brush_studio_asset_custom_prefix, name) else name
}

@Composable
internal fun StudioPatternPicker(
    library: StudioPresets,
    selected: String,
    onSelect: (String) -> Unit,
    dismiss: () -> Unit,
) {
    val label = stringResource(Res.string.brush_studio_pattern_import)
    val items = remember(library.patterns, library.customPatterns) {
        brushPatternItems(library.patterns, library.customPatterns)
    }
    val importer = rememberPickerImport(library, pattern = true)
    PaintingPatternPicker(
        items, selected, onSelect, importer.onDismiss(dismiss), importer.action(label, onSelect),
        feedback = { importer.Notice(Modifier.align(Alignment.TopCenter)) },
    ) {
        StudioPatternThumb(library, it.filename)
    }
}

@Composable
internal fun rememberPickerImport(library: StudioPresets, pattern: Boolean): StudioPickerImport {
    val importer = remember(library, pattern) { StudioPickerImport(library, pattern) }
    DisposableEffect(importer) {
        onDispose { importer.invalidate() }
    }
    return importer
}

/** Keep the result inside the picker dialog, including imports that reselect the same asset. */
internal class StudioPickerImport(private val library: StudioPresets, private val pattern: Boolean) {
    private var revision by mutableLongStateOf(0L)
    private var succeeded by mutableStateOf<Boolean?>(null)
    private var name by mutableStateOf("")

    // The host still saves the asset. Only a live dialog may apply it to the current brush.
    private var request = 0L
    private var ignoredThrough = 0L

    fun invalidate() {
        ignoredThrough = request
    }

    fun onDismiss(dismiss: () -> Unit): () -> Unit = {
        // Tile selection closes the picker too. Invalidate before the next recomposition.
        invalidate()
        dismiss()
    }

    fun action(label: String, onSelect: (String) -> Unit): (() -> Unit)? {
        val choose = (if (pattern) library.importPattern else library.importMaskTip) ?: return null
        return {
            val pending = ++request
            choose(label) result@{ filename ->
                // A second click while the host is busy can return without invoking the callback.
                if (pending <= ignoredThrough) return@result
                ignoredThrough = pending
                if (filename != null) {
                    if (pattern) {
                        name = library.customPatterns[filename]?.let { "$it.${filename.substringAfterLast('.')}" }
                            ?: filename
                    }
                    onSelect(filename)
                }
                succeeded = filename != null
                revision++
            }
        }
    }

    @Composable
    fun Notice(modifier: Modifier) {
        val message = when (succeeded) {
            null -> null
            true -> if (pattern) stringResource(Res.string.brush_studio_pattern_toast_imported, name)
            else stringResource(Res.string.brush_studio_toast_tip_imported)
            false -> stringResource(
                if (pattern) Res.string.brush_studio_pattern_toast_failed
                else Res.string.brush_studio_toast_tip_import_failed,
            )
        }
        PaintingActionToast(
            message, if (succeeded == false) Res.drawable.ic_alert_triangle else Res.drawable.ic_check,
            revision, onTimeout = { succeeded = null }, painter = { painterResource(it) },
            modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
internal fun StudioPatternThumb(library: StudioPresets, filename: String) {
    PaintingPatternThumbnail(filename, library.patternItem(filename).displayName(), library.patternPreviews)
}

internal fun StudioPresets.patternItem(filename: String) =
    customPatterns[filename]?.let { BrushPatternItem(filename, it, isCustom = true) } ?: BrushPatternItem(filename)

/** Both hosts show imported files first and keep a single selection key per resource. */
fun brushPatternItems(builtins: List<String>, custom: Map<String, String>): List<BrushPatternItem> = buildList {
    val seen = mutableSetOf<String>()
    fun supported(name: String) = name.substringAfterLast('.').lowercase() in listOf("pat", "png", "jpg", "jpeg")
    custom.forEach { (file, label) ->
        if (supported(file) && seen.add(file)) add(BrushPatternItem(file, label, isCustom = true))
    }
    for (file in builtins.sorted()) {
        if (supported(file) && seen.add(file)) add(BrushPatternItem(file))
    }
}

/** Keep black ink and white cutouts visible on transparent tips in both themes. */
@Composable
internal fun BrushAssetCheckerboard(modifier: Modifier, tip: Boolean = true) {
    val colors = RevoTheme.colors
    if (tip) {
        PaintingCheckerboard(
            modifier, colors.text.copy(alpha = .36f).compositeOver(colors.panel),
            colors.text.copy(alpha = .46f).compositeOver(colors.panel),
        )
    } else {
        PaintingCheckerboard(modifier, colors.panel, colors.panelHi)
    }
}

@Composable
fun PaintingPatternThumbnail(
    filename: String,
    description: String?,
    thumbnail: suspend (String) -> ImageBitmap?,
) {
    AssetThumbnail(filename, description, null) { readBrushPreview(it, thumbnail) }
}

@Composable
internal fun PaintingPatternThumbnail(filename: String, description: String?, previews: BrushAssetPreviews) {
    AssetThumbnail(filename, description, previews, load = previews::load)
}

@Composable
fun PaintingTipThumbnail(
    filename: String,
    description: String?,
    thumbnail: suspend (String) -> ImageBitmap?,
) {
    AssetThumbnail(filename, description, null, tip = true) { readBrushPreview(it, thumbnail) }
}

@Composable
internal fun PaintingTipThumbnail(filename: String, description: String?, previews: BrushAssetPreviews) {
    AssetThumbnail(filename, description, previews, tip = true, load = previews::load)
}

@Composable
private fun AssetThumbnail(
    filename: String,
    description: String?,
    previews: BrushAssetPreviews?,
    tip: Boolean = false,
    load: suspend (String) -> ImageBitmap?,
) {
    key(filename, previews) {
        val hit = remember { previews?.peek(filename) }
        val image = hit ?: produceState<ImageBitmap?>(null) {
            if (filename.isNotBlank()) value = load(filename)
        }.value
        if (image != null) {
            Image(image, description, Modifier.fillMaxSize().padding(2.dp))
        } else if (tip) {
            Box(Modifier.size(24.dp).background(Color.White, CircleShape))
        } else {
            Box(
                Modifier.size(24.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
                    .background(RevoTheme.colors.panel),
            )
        }
    }
}

@Composable
fun PaintingPatternPicker(
    patterns: List<BrushPatternItem>,
    selected: String,
    onSelect: (String) -> Unit,
    dismiss: () -> Unit,
    onImport: (() -> Unit)? = null,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    title: String = stringResource(Res.string.brush_studio_pattern_title),
    importLabel: String = stringResource(Res.string.brush_studio_pattern_import),
    tipPicker: Boolean = false,
    feedback: @Composable BoxScope.() -> Unit = {},
    thumbnail: @Composable (BrushPatternItem) -> Unit,
) {
    DismissBeforeLeaving(dismiss)
    val colors = RevoTheme.colors
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(colors.scrim)
                .clickable(interactionSource = null, indication = null, onClick = dismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(min = 320.dp, max = 560.dp).fillMaxWidth(.88f).fillMaxHeight(.78f)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.panel))
                    .background(colors.panel)
                    .clickable(enabled = false) {}
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        color = textMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (onImport != null) {
                        val interaction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier.pressScale(interaction)
                                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                                .background(colors.panelHi)
                                .clickable(interactionSource = interaction, indication = null, onClick = onImport)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(painterResource(Res.drawable.ic_plus), null, Modifier.size(13.dp), textMain)
                            Text(
                                importLabel,
                                color = textMain,
                                fontSize = 11.5.sp,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    RevoIconButton(
                        stringResource(Res.string.common_close), dismiss, size = 28.dp, iconSize = 16.dp,
                    ) { _, size ->
                        Icon(painterResource(Res.drawable.ic_x), null, Modifier.size(size), textSub)
                    }
                }
                // Only an explicit tile selection closes the picker. Import updates the active asset in place.
                PaintingPatternGrid(patterns, selected, {
                    onSelect(it)
                    dismiss()
                }, onImport != null, textMain, textSub, tipPicker, thumbnail)
            }
            feedback()
        }
    }
}

@Composable
internal fun PaintingPatternGrid(
    patterns: List<BrushPatternItem>,
    selected: String,
    onSelect: (String) -> Unit,
    allowCustom: Boolean,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    tipPicker: Boolean = false,
    thumbnail: @Composable (BrushPatternItem) -> Unit,
) {
    val colors = RevoTheme.colors
    // Import changes the active asset in place. Keep the chosen category even if it hides that asset.
    var category by remember(allowCustom) { mutableIntStateOf(0) }
    if (allowCustom) {
        Spacer(Modifier.height(10.dp))
        val categories = listOf(
            Res.string.brush_studio_tip_filter_all,
            Res.string.brush_studio_tip_filter_builtin,
            Res.string.brush_studio_tip_filter_custom,
        )
        RevoSegmentedBar(
            count = categories.size,
            selectedIndex = category,
            onSelect = { category = it },
            modifier = Modifier.fillMaxWidth().height(32.dp),
            trackColor = colors.panelHi,
            pillColor = colors.accent,
        ) { idx, active ->
            Text(
                text = stringResource(categories[idx]),
                color = if (active) colors.onAccent else textSub,
                fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val displayed = remember(category, patterns, tipPicker) {
        when (category) {
            // The generated mask has no filename. Keep it reachable in long built-in libraries.
            1 -> patterns.filterNot { it.isCustom }.let { builtins ->
                if (tipPicker) builtins.sortedBy { it.filename.isNotEmpty() } else builtins
            }
            2 -> patterns.filter { it.isCustom }
            else -> patterns
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(0.8.dp).background(colors.text.copy(alpha = 0.06f)))
    Spacer(Modifier.height(12.dp))
    // Short Latin metrics must not pull later rows above the adjacent CJK labels.
    val labelHeight = with(LocalDensity.current) { 14.sp.toDp() }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 72.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(displayed, key = { it.filename }) { item ->
            val active = item.filename == selected
            val interaction = remember { MutableInteractionSource() }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.pressScale(interaction)
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                    .background(if (active) colors.accent.copy(alpha = 0.18f) else colors.panelHi)
                    .clickable(interactionSource = interaction, indication = null) { onSelect(item.filename) }
                    .padding(6.dp),
            ) {
                Box(
                    modifier = Modifier.size(56.dp)
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).background(colors.panel),
                    contentAlignment = Alignment.Center,
                ) {
                    BrushAssetCheckerboard(Modifier.fillMaxSize(), tip = tipPicker)
                    thumbnail(item)
                }
                Text(
                    text = item.displayName(),
                    color = if (active) colors.accent else textMain,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().heightIn(min = labelHeight).wrapContentHeight(),
                )
            }
        }
    }
}
