// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

private val rowHeight = 48.dp

internal class ToolbarDraft<T : Any>(val catalog: List<T>, pinned: List<T>) {
    val ordered = mutableStateListOf<T>()
    private var enabled by mutableStateOf(emptySet<T>())
    var dragging by mutableStateOf<T?>(null)
        private set
    private var snapshot: List<T>? = null

    init { reset(pinned) }

    fun reset(pins: List<T>) {
        finish()
        val items = pins.filter { it in catalog }.distinct()
        enabled = items.toSet()
        ordered.clear()
        ordered.addAll(items + catalog.filterNot { it in enabled })
    }

    val count get() = enabled.size
    fun checked(tool: T) = tool in enabled
    fun toggle(tool: T, checked: Boolean) {
        enabled = if (checked) enabled + tool else enabled - tool
    }
    fun enableAll(checked: Boolean) {
        enabled = if (checked) catalog.toSet() else emptySet()
    }
    fun begin(tool: T) {
        snapshot = ordered.toList()
        dragging = tool
    }
    fun move(index: Int): Boolean {
        val from = ordered.indexOf(dragging ?: return false)
        if (from < 0 || from == index || index !in ordered.indices) return false
        ordered.add(index, ordered.removeAt(from))
        return true
    }
    fun finish(cancel: Boolean = false) {
        if (cancel) snapshot?.let { original ->
            ordered.clear()
            ordered.addAll(original)
        }
        dragging = null
        snapshot = null
    }
    fun result() = (snapshot ?: ordered).filter { it in enabled }
}

/** The host owns custom icon files and plugin rows. Dragging only changes this dialog's draft. */
@Composable
fun <T : Any> PaintingToolbarCustomizer(
    catalog: List<T>,
    pinned: List<T>,
    defaults: List<T>,
    key: (T) -> String,
    label: @Composable (T) -> String,
    icon: @Composable (T, Color) -> Unit,
    onSave: (List<T>) -> Unit,
    modifier: Modifier = Modifier,
    custom: (T) -> Boolean = { false },
    onEditIcon: ((T) -> Unit)? = null,
    onImportIcons: (() -> Unit)? = null,
    onResetIcons: (() -> Unit)? = null,
    extrasCount: Int = 0,
    enabledExtras: Int = 0,
    selectExtras: (Boolean) -> Unit = {},
    extras: LazyListScope.() -> Unit = {},
) {
    val draft = remember(catalog, pinned) { ToolbarDraft(catalog, pinned) }
    val colors = RevoTheme.colors
    val small = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val dialog = RevoSmoothCornerShape(RevoTheme.corners.dialog)
    fun save() = onSave(draft.result())

    Dialog(onDismissRequest = ::save, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ::save,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 420.dp).heightIn(max = 560.dp).fillMaxWidth(.90f).fillMaxHeight(.75f)
                    .clip(dialog).background(colors.panel).glassBorder(dialog)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            ) {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(Res.string.tool_customize_title), Modifier.weight(1f), colors.text,
                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Box(Modifier.size(32.dp).clip(small).clickable(onClick = ::save), Alignment.Center) {
                        Icon(
                            painterResource(Res.drawable.ic_x), stringResource(Res.string.common_close),
                            Modifier.size(18.dp), colors.icon,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ToolbarPill(stringResource(Res.string.tool_customize_reset_default)) {
                            draft.reset(defaults)
                            selectExtras(false)
                        }
                        if (onImportIcons != null) {
                            ToolbarPill(stringResource(Res.string.tool_icon_pack_import), onImportIcons)
                        }
                        if (onResetIcons != null) {
                            ToolbarPill(stringResource(Res.string.tool_customize_reset_icons), onResetIcons)
                        }
                        ToolbarPill(stringResource(Res.string.tool_customize_enable_all)) {
                            draft.enableAll(true)
                            selectExtras(true)
                        }
                        ToolbarPill(stringResource(Res.string.tool_customize_disable_all)) {
                            draft.enableAll(false)
                            selectExtras(false)
                        }
                    }
                    Text(
                        "${draft.count + enabledExtras}/${catalog.size + extrasCount}",
                        color = colors.subText, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                }
                ReorderableToolbarList(draft, key, extras, Modifier.fillMaxWidth().weight(1f)) {
                        tool, dragHandle, row ->
                    val enabled = draft.checked(tool)
                    val customIcon = custom(tool)
                    val title = label(tool)
                    Row(
                        row.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(36.dp, rowHeight).pointerHoverIcon(PointerIcon.Hand).then(dragHandle),
                            Alignment.Center,
                        ) {
                            Icon(
                                painterResource(Res.drawable.ic_menu),
                                stringResource(Res.string.tool_customize_drag_reorder),
                                Modifier.size(16.dp), colors.subText.copy(alpha = .6f),
                            )
                        }
                        val badge = if (customIcon) colors.accent.copy(alpha = .14f)
                            else colors.panelHi.copy(alpha = .7f)
                        val border = if (customIcon) colors.accent.copy(alpha = .6f)
                            else colors.subText.copy(alpha = .2f)
                        val edit = if (onEditIcon == null) Modifier else Modifier
                            .pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = title }
                            .clickable(onClickLabel = stringResource(Res.string.tool_customize_edit_icon)) {
                                onEditIcon(tool)
                            }
                        Box(
                            Modifier.size(34.dp).clip(small).background(badge)
                                .border(if (customIcon) 1.dp else .5.dp, border, small).then(edit),
                            Alignment.Center,
                        ) { icon(tool, if (enabled) colors.accent else colors.icon) }
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clickable { draft.toggle(tool, !enabled) },
                            Alignment.CenterStart,
                        ) {
                            Text(
                                title, color = if (enabled) colors.text else colors.subText, fontSize = 14.sp,
                                fontWeight = if (enabled) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        RevoSwitch(enabled, { draft.toggle(tool, it) }, Modifier.scale(.85f))
                    }
                }
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    Alignment.CenterEnd,
                ) {
                    Box(
                        Modifier.clip(small).background(colors.accent).clickable(onClick = ::save)
                            .padding(horizontal = 24.dp, vertical = 7.dp),
                    ) {
                        Text(
                            stringResource(Res.string.common_done), color = colors.onAccent,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun <T : Any> ReorderableToolbarList(
    draft: ToolbarDraft<T>,
    key: (T) -> String,
    extras: LazyListScope.() -> Unit,
    modifier: Modifier,
    row: @Composable (T, Modifier, Modifier) -> Unit,
) {
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rowPx = with(density) { rowHeight.toPx() }
    val speed = with(density) { 12.dp.toPx() }
    var height by remember { mutableFloatStateOf(0f) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var floatingTop by remember { mutableFloatStateOf(0f) }
    var autoScroll by remember { mutableFloatStateOf(0f) }
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion

    fun reorder() {
        val visible = list.layoutInfo.visibleItemsInfo
        val center = floatingTop + rowPx / 2f
        val nearest = visible.minByOrNull { kotlin.math.abs(it.offset + it.size / 2f - center) } ?: return
        if (draft.move(nearest.index.coerceAtMost(draft.ordered.lastIndex))) {
            // Keep the viewport in place when its first visible key moves to a different row.
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(draft.dragging, autoScroll != 0f) {
        val tool = draft.dragging ?: return@LaunchedEffect
        if (autoScroll == 0f) return@LaunchedEffect
        // Scroll on the same frame clock as list layout. Retain the 12 dp / 16 ms speed across refresh rates.
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            if (draft.dragging != tool || autoScroll == 0f) break
            val steps = ((now - last) / 16_000_000f).coerceIn(0f, 2f)
            last = now
            if (list.scrollBy(autoScroll * steps) != 0f) reorder()
        }
    }
    Box(modifier.onGloballyPositioned { height = it.size.height.toFloat() }) {
        LazyColumn(
            state = list, userScrollEnabled = draft.dragging == null, modifier = Modifier.fillMaxSize(),
        ) {
            items(draft.ordered, key = key) { tool ->
                val moving = draft.dragging == tool
                val background by animateColorAsState(
                    when {
                        moving -> colors.accent.copy(alpha = .12f)
                        draft.checked(tool) -> colors.panel.copy(alpha = .35f)
                        else -> Color.Transparent
                    },
                    animationSpec = motion.colorSpec(), label = "toolPin",
                )
                val handle = Modifier.pointerInput(draft, tool, density) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key(tool) }
                            floatingTop = item?.offset?.toFloat() ?: 0f
                            offsetY = offset.y
                            fingerY = floatingTop + offsetY
                            autoScroll = 0f
                            draft.begin(tool)
                        },
                        onDragEnd = { draft.finish() },
                        onDragCancel = { draft.finish(cancel = true) },
                    ) { change, amount ->
                        change.consume()
                        fingerY += amount.y
                        val maxY = (height - rowPx).coerceAtLeast(0f)
                        floatingTop = (fingerY - offsetY).coerceIn(0f, maxY)
                        val up = (rowPx - floatingTop).coerceAtLeast(0f)
                        val down = (floatingTop + rowPx - maxY).coerceAtLeast(0f)
                        autoScroll = ((down - up) / rowPx).coerceIn(-1f, 1f) * speed
                        reorder()
                    }
                }
                row(
                    tool, handle, Modifier.animateItem(
                        fadeInSpec = null, placementSpec = motion.enterSpring(), fadeOutSpec = null,
                    )
                        .fillMaxWidth().height(rowHeight).background(background)
                        .graphicsLayer { alpha = if (moving) .25f else 1f },
                )
            }
            extras()
        }
        draft.dragging?.let { tool ->
            val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
            row(
                tool, Modifier, Modifier.offset { IntOffset(0, floatingTop.roundToInt()) }
                    .fillMaxWidth().height(rowHeight).scale(1.02f).clip(shape).background(colors.panelHi)
                    .border(1.dp, colors.accent.copy(alpha = .6f), shape),
            )
        }
    }
}

@Composable
private fun ToolbarPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.xs)).background(RevoTheme.colors.panel)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, color = RevoTheme.colors.subText, fontSize = 11.sp)
    }
}
